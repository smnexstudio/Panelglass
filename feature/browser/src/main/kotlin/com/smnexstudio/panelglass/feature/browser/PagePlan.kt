package com.smnexstudio.panelglass.feature.browser

import com.smnexstudio.panelglass.core.model.EngineFailure
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One image on the page as `__mt.pageImages()` reports it. Boxes are document CSS pixels. */
@Serializable
data class PageImage(
    val k: String, val u: String = "", val x: Float = 0f, val y: Float = 0f, val w: Float = 0f, val h: Float = 0f,
    val nw: Int = 0, val nh: Int = 0, val lazy: Boolean = false, val g: String = "",
)

/** The page's images, its visual viewport (CSS px) and document size. */
@Serializable
data class PageScan(
    val images: List<PageImage> = emptyList(), val sx: Float = 0f, val sy: Float = 0f,
    val vw: Float = 0f, val vh: Float = 0f, val dh: Float = 0f,
)

/** A slice of a tall image: decode [top, bottom), keep only text whose centre is in [coreTop, coreBottom). */
data class Segment(val top: Int, val bottom: Int, val coreTop: Int, val coreBottom: Int)

/** Pure decisions of whole-page translation, testable without a WebView. */
object PagePlan {
    private val json = Json { ignoreUnknownKeys = true }

    /** Parses the bridge's reply (already unquoted); null when it is not one. */
    fun parse(text: String): PageScan? = runCatching { json.decodeFromString(PageScan.serializer(), text) }.getOrNull()

    /**
     * The images that are comic pages: wide on screen or large, plus lazy ones that have not loaded yet but sit in the
     * same container as a page. Icons, avatars, covers in a sidebar and thin banners are left out.
     */
    fun pages(scan: PageScan): List<PageImage> {
        fun banner(i: PageImage) = i.nw > 0 && i.nh in 1..249 && i.nw > i.nh * 3
        fun strong(i: PageImage) =
            !banner(i) && ((i.w >= scan.vw * 0.5f && (i.h >= 150f || i.lazy)) || (i.nw >= 500 && i.nh >= 500))
        val strong = scan.images.filter { it.u.startsWith("https://") && strong(it) }
        val groups = strong.map { it.g }.filter { it.isNotEmpty() }.toSet()
        return scan.images.filter {
            it.u.startsWith("https://") && !banner(it) &&
                (strong(it) || (it.lazy && it.nw == 0 && it.g in groups && (it.w == 0f || it.w >= scan.vw * 0.5f)))
        }.distinctBy { it.k }
    }

    /** What is on screen first, then what is below it, then what is above (nearest first). */
    fun order(images: List<PageImage>, sy: Float, vh: Float): List<PageImage> {
        val visible = images.filter { it.y + it.h > sy && it.y < sy + vh }
        val rest = images - visible.toSet()
        return visible + rest.filter { it.y >= sy + vh }.sortedBy { it.y } + rest.filter { it.y < sy + vh }.sortedByDescending { it.y }
    }

    /**
     * A strip taller than 2.2 widths is translated in slices of 1.5 widths, each decoded with a 0.35-width margin, so a
     * bubble on a boundary is whole in the slice that owns its centre.
     */
    fun segments(width: Int, height: Int): List<Segment> {
        if (width <= 0 || height <= 0) return emptyList()
        if (height <= width * 2.2f) return listOf(Segment(0, height, 0, height))
        val core = (width * 1.5f).toInt()
        val margin = (width * 0.35f).toInt()
        val out = ArrayList<Segment>()
        var y = 0
        while (y < height) {
            var end = minOf(height, y + core)
            if (height - end <= margin) end = height
            out += Segment(maxOf(0, y - margin), minOf(height, end + margin), y, end)
            y = end
        }
        return out
    }

    /**
     * How much an image may be shrunk for the scroll scan without losing source detail: its natural width over the
     * device pixels it is shown at. Never below a half; 1 when unknown or not worth it.
     */
    fun zoomFactor(naturalWidth: Int, boxWidthCss: Float, scale: Float): Float {
        if (naturalWidth <= 0 || boxWidthCss <= 0f || scale <= 0f) return 1f
        val f = (naturalWidth / (boxWidthCss * scale)).coerceIn(0.5f, 1f)
        return if (f > 0.95f) 1f else f
    }

    /** The page's URL without its #fragment. */
    fun pageKey(url: String): String = url.substringBefore('#')

    /** Failures that end a run at once: every further page would fail the same way. */
    fun endsRun(f: EngineFailure?): Boolean =
        f is EngineFailure.MissingKey || f is EngineFailure.QuotaExceeded || f is EngineFailure.PackMissing

    /**
     * Failures that may pass by themselves. A refusal with an HTTP status of its own (a bad request, a missing model)
     * would only repeat, and so would an unusable reply.
     */
    fun isTransient(f: EngineFailure?): Boolean =
        f is EngineFailure.RateLimited || f is EngineFailure.Overloaded || f is EngineFailure.Network ||
            (f is EngineFailure.Unavailable && !f.reason.startsWith("HTTP "))

    /** Rounds in a row that may end with nothing new translated before the run gives up (about five minutes). */
    const val MAX_STALE_ROUNDS = 8

    /**
     * How long to wait before trying failed pages again, or null to give up. [stale] counts the rounds in a row that
     * translated nothing. Only transient failures are retried.
     */
    fun retryDelay(f: EngineFailure, stale: Int): Long? {
        if (!isTransient(f) || stale >= MAX_STALE_ROUNDS) return null
        val step = longArrayOf(3, 8, 20, 40, 60, 60, 60, 60)[stale.coerceAtLeast(0)] * 1000
        val asked = (f as? EngineFailure.RateLimited)?.retryAfterMs ?: 0L
        return maxOf(step, asked.coerceAtMost(120_000L))
    }
}

/** Progress of a run over pages of which each is partly done; [percent] never goes backwards. */
class RunProgress {
    private val pages = HashMap<String, Float>()
    private var shown = 0

    @Synchronized fun add(key: String) { pages.putIfAbsent(key, 0f) }
    @Synchronized fun set(key: String, fraction: Float) { pages[key] = maxOf(pages[key] ?: 0f, fraction.coerceIn(0f, 1f)) }
    @Synchronized fun total(): Int = pages.size
    @Synchronized fun percent(): Int {
        if (pages.isNotEmpty()) shown = maxOf(shown, (pages.values.sum() / pages.size * 100f + 0.001f).toInt().coerceAtMost(100))
        return shown
    }
}
