package com.smnexstudio.panelglass.feature.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.IntRect
import com.smnexstudio.panelglass.core.model.PageResult
import com.smnexstudio.panelglass.core.model.Patch
import com.smnexstudio.panelglass.core.model.Settings
import com.smnexstudio.panelglass.core.pipeline.Stage
import com.smnexstudio.panelglass.core.pipeline.TranslationPipeline
import com.smnexstudio.panelglass.core.model.TranslateConfig
import com.smnexstudio.panelglass.core.pipeline.RegionOfInterest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** A box in document CSS pixels. */
data class DocBox(val x: Float, val y: Float, val w: Float, val h: Float)

/** A translation kept compressed, placed as fractions of its image's box. It is never dropped for memory. */
class StoredPatch(val id: Long, val fx: Float, val fy: Float, val fw: Float, val fh: Float, val webp: ByteArray)

/** One image's translations. [aspect] (height / width) says when the page's box really shows that image. */
data class TranslatedImage(val aspect: Float, val patches: List<StoredPatch>)

enum class RunPhase { OFFSCREEN, SCROLLING, FINISHED }

/** What the bar and the ring show, and what the overlay draws. [active] while any of it is on the page. */
data class PageRun(
    val active: Boolean = false,
    val phase: RunPhase = RunPhase.FINISHED,
    val percent: Int = 0,
    val done: Int = 0,
    val total: Int = 0,
    val failed: Int = 0,
    /** Pages beyond the per-run limit. */
    val remaining: Int = 0,
    val message: RunMessage? = null,
    /** Set when a run ended with pages the engine could not translate. */
    val failure: EngineFailure? = null,
    /** The engine refused for now: the run waits [waitSeconds] and tries again by itself. */
    val waiting: EngineFailure? = null,
    val waitSeconds: Int = 0,
    val images: Map<String, TranslatedImage> = emptyMap(),
    val boxes: Map<String, DocBox> = emptyMap(),
) {
    val running: Boolean get() = phase != RunPhase.FINISHED
}

enum class RunMessage { WIFI_ONLY, NO_PAGES, PAUSED, STOPPED, CHANGED }

/** What the run needs from the reader; the view model provides it. */
interface PageHost {
    fun config(): TranslateConfig?
    /** What a translation made now would depend on; a run made with another one is out of date. */
    fun signature(): String
    fun settings(): Settings
    fun pageUrl(): String
    fun metered(): Boolean
    fun userAgent(): String
    suspend fun scan(): PageScan?
    suspend fun download(url: String, pageUrl: String, userAgent: String): ByteArray
    suspend fun translate(
        bitmap: Bitmap, cfg: TranslateConfig, imageId: String, roi: RegionOfInterest?, wholePage: Boolean,
        group: String, onStage: (Stage) -> Unit, onPatch: (Patch) -> Unit,
    ): Result<PageResult>
    suspend fun capture(): ViewportCapture?
    suspend fun scrollTo(y: Int)
    suspend fun scrollY(): Int
    suspend fun scale(): Float
    suspend fun shrink(key: String, factor: Float)
    suspend fun unshrink()
    fun keepScreenOn(on: Boolean)
    /** Where the progress ring sits in a capture [width] pixels wide: its number is not comic text. */
    fun ownControls(width: Int): IntRect
}

/** The page's picture could not be had or is not the page: only reading it from the screen is left. */
private class UnreadableImage(cause: Throwable? = null) : Exception(cause)

/** The pseudo image of a page without images (a canvas reader): its patches are placed in document pixels. */
const val WHOLE_DOCUMENT = "document"

/**
 * "Translate whole page": every page image is downloaded and translated without scrolling; what could not be
 * downloaded is read by scrolling to it, when the setting allows.
 */
class WholePageTranslator(private val scope: CoroutineScope, private val host: PageHost) {

    private val _run = MutableStateFlow(PageRun())
    val run: StateFlow<PageRun> = _run

    private var job: Job? = null
    private var follow: Job? = null
    /** Counts the runs: a body can end before [job] is assigned (an immediate dispatcher). */
    private var runId = 0
    /** A page change or Stop: a run still finishing must not write into the next one. */
    @Volatile private var generation = 0
    @Volatile private var restoreScroll = true
    private val ids = AtomicLong()
    private val finished = HashSet<String>()
    /** No engine call before this time (elapsed ms): one refusal holds every worker back. */
    @Volatile private var coolUntil = 0L

    val active: Boolean get() = _run.value.active
    val running: Boolean get() = job?.let { it.isActive && !it.isCancelled } == true

    /** [PageHost.signature] when the shown translations were started. */
    private var madeWith = ""

    /**
     * The settings behind the shown translations changed: stop, take them off the page and say so. Nothing is sent to
     * an engine until the user asks.
     */
    fun dropIfChanged() {
        if (!active || madeWith == host.signature()) return
        clear()
        madeWith = host.signature()
        _run.value = PageRun(active = true, message = RunMessage.CHANGED)
    }

    fun start() {
        val cfg = host.config() ?: return
        if (running) return
        val gen = generation
        restoreScroll = true
        madeWith = host.signature()
        _run.update { it.copy(active = true, phase = RunPhase.OFFSCREEN, percent = 0, done = 0, total = 0, failed = 0, remaining = 0, message = null, failure = null, waiting = null) }
        follow()
        val previous = job
        val mine = ++runId
        job = scope.launch {
            previous?.join()
            host.keepScreenOn(true)
            try {
                Run(cfg, gen).execute()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w(TAG, "run failed: ${e::class.simpleName}")
                write(gen) { it.copy(message = RunMessage.STOPPED) }
            } finally {
                host.keepScreenOn(false)
                // A retry may already have replaced this run: only the current one says it has ended.
                if (mine == runId) write(gen) { it.copy(phase = RunPhase.FINISHED, waiting = null) }
            }
        }
    }

    /** Stops the work; what is already translated stays on the page. */
    fun cancel(restore: Boolean = true) {
        if (!running) return
        restoreScroll = restore
        job?.cancel()
    }

    /** A touch while the app is scrolling the page: the user takes over. Downloads are not touched by it. */
    fun onUserTouch() { if (_run.value.phase == RunPhase.SCROLLING) cancel(restore = false) }

    /** Stops and forgets everything: a new page, Stop, or a new translation of this one. */
    fun clear() {
        generation++
        restoreScroll = false
        job?.cancel()
        follow?.cancel(); follow = null
        synchronized(finished) { finished.clear() }
        _run.value = PageRun()
    }

    private inline fun write(gen: Int, change: (PageRun) -> PageRun) {
        _run.update { if (gen == generation) change(it) else it }
    }

    /** Keeps the boxes of the translated images where the page's layout has them now. */
    private fun follow() {
        if (follow?.isActive == true) return
        follow = scope.launch {
            while (true) {
                delay(FOLLOW_MS)
                val state = _run.value
                if (!state.active || state.images.isEmpty()) continue
                val scan = host.scan() ?: continue
                place(generation, scan)
            }
        }
    }

    private fun place(gen: Int, scan: PageScan) {
        val boxes = HashMap<String, DocBox>(scan.images.size + 1)
        scan.images.forEach { boxes[it.k] = DocBox(it.x, it.y, it.w, it.h) }
        boxes[WHOLE_DOCUMENT] = DocBox(0f, 0f, 1f, 1f)
        write(gen) { if (it.boxes == boxes) it else it.copy(boxes = boxes) }
    }

    /** One run: its pages and what became of them. Download rounds first, then retries, then the scroll fallback. */
    private inner class Run(private val cfg: TranslateConfig, private val gen: Int) {
        private val settings = host.settings()
        private val pageUrl = host.pageUrl()
        private val group = TranslationPipeline.cacheGroup(pageUrl)
        private val agent = host.userAgent()
        private val progress = RunProgress()
        private val done = AtomicInteger()
        // Pages the engine could not translate, and pages whose picture could not be had. Only the latter are scrolled to.
        private val failed = LinkedHashMap<String, PageImage>()
        private val unreadable = LinkedHashMap<String, PageImage>()
        private var lastFailure: EngineFailure? = null
        private val why = HashMap<String, EngineFailure>()
        private var workers = settings.scanPagesAtOnce
        private var found = false

        suspend fun execute() {
            if (settings.scanWifiOnly && host.metered()) {
                write(gen) { it.copy(message = RunMessage.WIFI_ONLY) }
                return
            }
            coolUntil = 0L
            if (rounds()) fallback()
        }

        private fun report() {
            val failures = synchronized(failed) { failed.size + unreadable.size }
            write(gen) { it.copy(percent = progress.percent(), done = done.get(), total = progress.total(), failed = failures) }
        }

        /** Round after round: new pages first (a reader may add them meanwhile), then the ones the engine refused.
         * False when a failure ended the run. */
        private suspend fun rounds(): Boolean {
            val limit = settings.scanMaxPages.takeIf { it > 0 } ?: Int.MAX_VALUE
            var taken = 0
            var stale = 0
            while (true) {
                val scan = host.scan() ?: break
                place(gen, scan)
                val pages = PagePlan.pages(scan)
                found = found || pages.isNotEmpty()
                val fresh = synchronized(failed) {
                    pages.filter { p -> synchronized(finished) { p.k !in finished } && p.k !in failed && p.k !in unreadable }
                }
                val batch = PagePlan.order(fresh, scan.sy, scan.vh).take(limit - taken)
                write(gen) { it.copy(remaining = fresh.size - batch.size) }
                val again = synchronized(failed) { failed.values.filter { PagePlan.isTransient(why[it.k]) } }
                if (batch.isEmpty() && again.isEmpty()) break
                val before = done.get()
                if (batch.isNotEmpty()) {
                    taken += batch.size
                    batch.forEach { progress.add(it.k) }
                    report()
                    if (!pass(batch)) return end(lastFailure, false)
                } else {
                    val reasons = synchronized(failed) { again.mapNotNull { why[it.k] } }
                    val failure = reasons.firstOrNull { it is EngineFailure.RateLimited } ?: reasons.firstOrNull() ?: break
                    val wait = PagePlan.retryDelay(failure, stale) ?: break
                    pause(gen, failure, wait)
                    if (!pass(again)) return end(lastFailure, false)
                    stale = if (done.get() > before) 0 else stale + 1
                }
            }
            return end(if (synchronized(failed) { failed.isEmpty() }) null else lastFailure, true)
        }

        private fun end(failure: EngineFailure?, result: Boolean): Boolean {
            synchronized(failed) { failed.keys.toList() }.forEach { progress.set(it, 1f) }
            report()
            write(gen) { it.copy(failure = failure, waiting = null, waitSeconds = 0) }
            return result
        }

        /** Translates [batch]; returns false when a failure that ends the run came up. */
        private suspend fun pass(batch: List<PageImage>): Boolean {
            var goOn = true
            runQueue(batch, settings.scanPagesAtOnce, { workers }) { page ->
                var failure: EngineFailure? = null
                var noPicture: PageImage? = null
                try {
                    translateImage(page, cfg, gen, pageUrl, agent, group, progress, ::report) { workers = 1 }
                    synchronized(finished) { finished += page.k }
                    done.incrementAndGet()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: BlockedImage) {
                    // An advertisement on the block lists: not a page.
                    synchronized(finished) { finished += page.k }
                    done.incrementAndGet()
                } catch (e: UnreadableImage) {
                    noPicture = page
                } catch (e: EngineException) {
                    failure = e.failure
                } catch (e: OutOfMemoryError) {
                    workers = 1
                    failure = EngineFailure.Unavailable(cfg.engineId, "Out of memory")
                } catch (e: Exception) {
                    // Not a download problem: the type only, never the address.
                    android.util.Log.w(TAG, "page failed: ${e::class.simpleName}")
                    failure = EngineFailure.Unavailable(cfg.engineId, e::class.simpleName ?: "error")
                }
                synchronized(failed) {
                    failed.remove(page.k)
                    failure?.let { failed[page.k] = page; why[page.k] = it; lastFailure = it }
                    if (noPicture != null) unreadable[page.k] = page
                }
                if (failure == null) progress.set(page.k, 1f)
                report()
                goOn = !PagePlan.endsRun(failure)
                goOn
            }
            return goOn
        }

        /** Scroll for what could not be downloaded, or for a reader that has no page images at all (canvas). */
        private suspend fun fallback() {
            val targets: List<PageImage?> = when {
                unreadable.isNotEmpty() -> unreadable.values.sortedBy { it.y }
                !found && synchronized(finished) { finished.isEmpty() } -> listOf(null)
                else -> emptyList()
            }
            if (targets.isEmpty()) return
            if (!settings.scanScrollFallback) {
                unreadable.keys.forEach { progress.set(it, 1f) }
                report()
                if (!found) write(gen) { it.copy(message = RunMessage.NO_PAGES) }
                return
            }
            scrollScan(targets, cfg, gen, settings, group, progress, done, unreadable, failed, ::report)
        }
    }

    /** Waits out a refusal, counting down in the bar. */
    private suspend fun pause(gen: Int, failure: EngineFailure, millis: Long) {
        var left = (millis + 999) / 1000
        while (left > 0) {
            write(gen) { it.copy(waiting = failure, waitSeconds = left.toInt()) }
            delay(1_000L)
            left--
        }
        write(gen) { it.copy(waiting = null, waitSeconds = 0) }
    }

    private suspend fun cool() {
        val left = coolUntil - android.os.SystemClock.elapsedRealtime()
        if (left > 0) delay(left)
    }

    /** The picture of a page, tried three times: a slow or busy image host is not yet a page to scroll to. */
    private suspend fun picture(page: PageImage, pageUrl: String, agent: String): ByteArray {
        var attempt = 0
        while (true) {
            try {
                return host.download(page.u, pageUrl, agent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: BlockedImage) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w(TAG, "download failed: ${e::class.simpleName} ${e.message?.takeIf { it.startsWith("HTTP ") }.orEmpty()}")
                if (++attempt >= 3) throw UnreadableImage(e)
                delay(2_000L * attempt)
            }
        }
    }

    /** One image: download, decode (in slices when tall), translate. */
    private suspend fun translateImage(
        page: PageImage, cfg: TranslateConfig, gen: Int, pageUrl: String, agent: String, group: String,
        progress: RunProgress, report: () -> Unit, slowDown: () -> Unit,
    ) {
        val bytes = picture(page, pageUrl, agent)
        progress.set(page.k, 0.1f); report()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0 || width.toLong() * height > MAX_PIXELS) throw UnreadableImage()
        // A host that refuses the download may answer with a placeholder picture instead of the page.
        if (page.nw > 0 && page.nh > 0) {
            val shown = page.nh.toFloat() / page.nw
            if (kotlin.math.abs(height.toFloat() / width - shown) > shown * 0.05f) throw UnreadableImage()
        }
        val aspect = height.toFloat() / width
        write(gen) { it.copy(images = it.images + (page.k to TranslatedImage(aspect, emptyList()))) }
        // Small pictures that slipped through (a spacer, a banner) have nothing to read.
        if (width < MIN_PAGE_WIDTH || height < MIN_PAGE_HEIGHT) return

        val segments = PagePlan.segments(width, height)
        val sample = if (width >= 2400) 2 else 1
        var region: BitmapRegionDecoder? = null
        try {
            if (segments.size > 1) region = withContext(Dispatchers.Default) { BitmapRegionDecoder.newInstance(bytes, 0, bytes.size) }
            for ((index, seg) in segments.withIndex()) {
                val bitmap = withContext(Dispatchers.Default) {
                    val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
                    val r = region
                    if (r != null) r.decodeRegion(Rect(0, seg.top, width, seg.bottom), options)
                    else BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                } ?: throw UnreadableImage()
                try {
                    val bh = bitmap.height
                    val bw = bitmap.width
                    val span = (seg.bottom - seg.top).toFloat()
                    val roi = if (segments.size == 1) null else RegionOfInterest(
                        include = listOf(IntRect(0, ((seg.coreTop - seg.top) / span * bh).toInt(), bw, ((seg.coreBottom - seg.top) / span * bh).toInt())),
                        exclude = emptyList(), done = emptyList(),
                    )
                    var attempt = 0
                    while (true) {
                        cool()
                        val patches = ArrayList<StoredPatch>()
                        val result = host.translate(
                            bitmap, cfg, "page", roi, true, group,
                            { stage ->
                                val part = when (stage) { Stage.DETECT -> 0.1f; Stage.TRANSLATE -> 0.4f; Stage.RENDER -> 0.8f; else -> 0f }
                                progress.set(page.k, 0.1f + 0.9f * (index + part) / segments.size); report()
                            },
                        ) { patch ->
                            val stored = StoredPatch(
                                ids.incrementAndGet(),
                                patch.xPct / 100f,
                                (seg.top + patch.yPct / 100f * span) / height,
                                patch.wPct / 100f,
                                patch.hPct / 100f * span / height,
                                patch.webp,
                            )
                            patches += stored
                            add(gen, page.k, aspect, stored)
                        }
                        val error = result.exceptionOrNull() ?: break
                        val failure = (error as? EngineException)?.failure
                        remove(gen, page.k, patches)
                        if (failure is EngineFailure.RateLimited) {
                            slowDown()
                            coolUntil = android.os.SystemClock.elapsedRealtime() + failure.retryAfterMs.coerceIn(2_000L, 60_000L)
                        }
                        if (!PagePlan.isTransient(failure) || attempt >= 2) throw error
                        attempt++
                        if (failure !is EngineFailure.RateLimited) delay(2_000L * attempt)
                    }
                    progress.set(page.k, 0.1f + 0.9f * (index + 1f) / segments.size); report()
                } finally {
                    bitmap.recycle()
                }
            }
        } finally {
            region?.recycle()
        }
    }

    private fun add(gen: Int, key: String, aspect: Float, patch: StoredPatch) = write(gen) {
        val image = it.images[key] ?: TranslatedImage(aspect, emptyList())
        it.copy(images = it.images + (key to image.copy(patches = image.patches + patch)))
    }

    private fun remove(gen: Int, key: String, patches: List<StoredPatch>) = write(gen) {
        val image = it.images[key] ?: return@write it
        val gone = patches.map { p -> p.id }.toSet()
        it.copy(images = it.images + (key to image.copy(patches = image.patches.filterNot { p -> p.id in gone })))
    }

    /** The fallback: scroll to each target (null: the whole document) and translate what is on screen. */
    private suspend fun scrollScan(
        targets: List<PageImage?>, cfg: TranslateConfig, gen: Int, settings: Settings, group: String,
        progress: RunProgress, done: AtomicInteger, unreadable: MutableMap<String, PageImage>,
        failed: Map<String, PageImage>, report: () -> Unit,
    ) {
        val start = host.scrollY()
        var stops = 0
        write(gen) { it.copy(phase = RunPhase.SCROLLING) }
        try {
            for (target in targets) {
                val key = target?.k ?: WHOLE_DOCUMENT
                progress.add(key)
                var offset = 0f
                var shrunk = false
                var complete = false
                var errors = false
                var waits = 0
                var refusals = 0
                while (stops < MAX_STOPS) {
                    var scan = host.scan() ?: break
                    var scale = host.scale()
                    var box = if (target == null) DocBox(0f, 0f, scan.vw, scan.dh)
                    else scan.images.firstOrNull { it.k == key }?.let { DocBox(it.x, it.y, it.w, it.h) } ?: break
                    // Never past the end of the page: a WebView would show blank space there.
                    host.scrollTo((minOf(box.y + offset, maxOf(0f, scan.dh - scan.vh)) * scale).toInt())
                    delay(SETTLE_MS)
                    scan = host.scan() ?: break
                    scale = host.scale()
                    if (target != null) {
                        val now = scan.images.firstOrNull { it.k == key } ?: break
                        // A lazy image is a short placeholder until it has loaded.
                        if (now.nw == 0) {
                            if (++waits > MAX_LOAD_WAITS) break
                            continue
                        }
                        if (settings.scanZoomOut && !shrunk) {
                            val factor = PagePlan.zoomFactor(now.nw, now.w, scale)
                            if (factor < 1f) {
                                shrunk = true
                                host.shrink(key, factor)
                                continue
                            }
                        }
                        box = DocBox(now.x, now.y, now.w, now.h)
                    }
                    place(gen, scan)
                    val capture = host.capture()
                    if (capture == null) {
                        write(gen) { it.copy(message = RunMessage.PAUSED) }
                        return
                    }
                    stops++
                    cool()
                    val failure = translateCapture(capture, key, box, target == null, cfg, gen, group)
                    if (failure != null) {
                        if (PagePlan.endsRun(failure)) { write(gen) { it.copy(failure = failure) }; return }
                        // The same stop again after a wait; what it already translated is left out of the next capture.
                        val wait = PagePlan.retryDelay(failure, refusals++)
                        if (wait != null) { pause(gen, failure, wait); continue }
                        errors = true
                        write(gen) { it.copy(failure = failure) }
                    }
                    refusals = 0
                    val view = scan.vh
                    // The last stop shows the bottom of the target, or the page will not scroll any further.
                    val bottom = if (target == null) scan.dh else box.y + box.h
                    val height = if (target == null) scan.dh else box.h
                    progress.set(key, ((scan.sy + view - box.y) / maxOf(1f, height)).coerceIn(0f, 0.99f)); report()
                    if (scan.sy + view >= bottom - 1f) { complete = true; break }
                    val next = offset + view * 0.7f
                    val before = scan.sy
                    host.scrollTo((minOf(box.y + next, maxOf(0f, scan.dh - scan.vh)) * scale).toInt())
                    delay(150L)
                    if ((host.scan()?.sy ?: before) <= before + 1f) break
                    offset = next
                }
                if (complete && !errors) {
                    unreadable.remove(key)
                    synchronized(finished) { finished += key }
                    done.incrementAndGet()
                }
                progress.set(key, 1f)
                write(gen) { it.copy(failed = failed.size + unreadable.size) }
                report()
                if (stops >= MAX_STOPS) break
            }
        } finally {
            withContext(NonCancellable) {
                host.unshrink()
                if (restoreScroll) host.scrollTo(start)
            }
        }
    }

    private suspend fun translateCapture(
        c: ViewportCapture, key: String, box: DocBox, wholeDocument: Boolean, cfg: TranslateConfig, gen: Int, group: String,
    ): EngineFailure? {
        try {
            val w = c.bitmap.width
            val h = c.bitmap.height
            fun view(x: Float, y: Float, bw: Float, bh: Float) = IntRect(
                (x * c.scale).toInt() - c.scrollX, (y * c.scale).toInt() - c.scrollY,
                ((x + bw) * c.scale).toInt() - c.scrollX, ((y + bh) * c.scale).toInt() - c.scrollY,
            )
            val image = _run.value.images[key]
            val done = image?.patches.orEmpty().map {
                if (wholeDocument) view(it.fx, it.fy, it.fw, it.fh)
                else view(box.x + it.fx * box.w, box.y + it.fy * box.h, it.fw * box.w, it.fh * box.h)
            }
            val include = if (wholeDocument) c.images else listOf(view(box.x, box.y, box.w, box.h))
            val aspect = if (wholeDocument) 0f else box.h / maxOf(1f, box.w)
            write(gen) { if (key in it.images) it else it.copy(images = it.images + (key to TranslatedImage(aspect, emptyList()))) }
            val result = host.translate(c.bitmap, cfg, "screen", RegionOfInterest(include = include, exclude = c.overlays + host.ownControls(w), done = done), false, group, {}) { patch ->
                val x = (c.scrollX + patch.xPct / 100f * w) / c.scale
                val y = (c.scrollY + patch.yPct / 100f * h) / c.scale
                val pw = patch.wPct / 100f * w / c.scale
                val ph = patch.hPct / 100f * h / c.scale
                val stored =
                    if (wholeDocument) StoredPatch(ids.incrementAndGet(), x, y, pw, ph, patch.webp)
                    else StoredPatch(ids.incrementAndGet(), (x - box.x) / box.w, (y - box.y) / box.h, pw / box.w, ph / box.h, patch.webp)
                add(gen, key, aspect, stored)
            }
            return (result.exceptionOrNull() as? EngineException)?.failure
        } finally {
            c.bitmap.recycle()
        }
    }

    private companion object {
        const val TAG = "WholePage"
        const val FOLLOW_MS = 600L
        const val SETTLE_MS = 800L
        const val MAX_STOPS = 3_000
        const val MAX_LOAD_WAITS = 15
        const val MAX_PIXELS = 100_000_000L
        const val MIN_PAGE_WIDTH = 300
        const val MIN_PAGE_HEIGHT = 200
    }
}

/** Decoded bitmaps of the patches near the screen, bounded by bytes; the compressed patches themselves all stay. */
class PatchBitmaps(private val maxBytes: Int = 48 * 1024 * 1024) {
    private val cache = object : android.util.LruCache<Long, ImageBitmap>(maxBytes) {
        override fun sizeOf(key: Long, value: ImageBitmap) = value.width * value.height * 4
    }

    operator fun get(id: Long): ImageBitmap? = cache.get(id)

    fun decode(patch: StoredPatch) {
        if (cache.get(patch.id) != null) return
        BitmapFactory.decodeByteArray(patch.webp, 0, patch.webp.size)?.let { cache.put(patch.id, it.asImageBitmap()) }
    }
}
