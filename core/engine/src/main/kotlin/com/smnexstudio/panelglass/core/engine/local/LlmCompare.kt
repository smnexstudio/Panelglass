package com.smnexstudio.panelglass.core.engine.local

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Debug tool, inert unless `files/debug-llm-compare` exists: translates the same lines with every installed on-device
 * model, one after the other and outside the pipeline (no watchdog), and writes each model's lines, timings and memory
 * to `files/debug-llm-compare.out` and the `LlmCompare` log tag. The trigger file may hold its own sets: a line
 * `JA EN` (source and target `Lang` names) starts a set, the lines under it are its source lines; empty means the
 * built-in set below. A line `@backends gpu cpu` (or one of them) runs every model on each backend in turn; `@models
 * QWEN15 GEMMA4` limits the run to those [LocalModel] names (`@models none` runs none of them). `@file <name> <model>`
 * also runs a candidate file side-loaded into the models folder, with that catalogue model's prompt and token
 * settings, unverified (try a model before adding it to the catalogue); `@file <name> <model> thinks` also turns the
 * file's thinking off, for a thinking file run through a model that does not think. `@bench 3` (optionally `mtp`)
 * runs [LlmBench]'s CPU / GPU timing matrix on each chosen model instead of the compare (`fp16`: also the GPU on float16; `compare`: the compare as well, after it; `quick`: no cold or float32 GPU tests). Memory is this process's own (`Debug.MemoryInfo`):
 * idle after load and warm-up, then the peak sampled every 300 ms while the sets translate.
 *
 *   adb shell run-as com.smnexstudio.panelglass.debug touch files/debug-llm-compare
 *   (start the app, wait)  adb shell run-as com.smnexstudio.panelglass.debug cat files/debug-llm-compare.out
 */
object LlmCompare {
    private const val TAG = "LlmCompare"

    /** Lines from the chapter proofread in September 2026, where Qwen 0.5B (since removed) and ML Kit both went wrong. */
    private val DEFAULT = listOf(
        Triple(Lang.JA, Lang.EN, listOf(
            "レントちゃんの生み出したアイテムなんでしょ?",
            "そういやレントの姿が見えねぇな",
            "いや知らねぇな",
            "数年前各地の教会を燃やした集団の首謀者",
            "その男の本名がヴァンジェだ",
            "でもそんな名前聞いたことねぇぞ",
            "後悔するヒマがあるなら奴の所にすぐ向かってやれ",
        )),
        Triple(Lang.JA, Lang.HI, listOf("いや知らねぇな", "その男の本名がヴァンジェだ")),
        Triple(Lang.KO, Lang.EN, listOf("예로부터 중원은 싸움이 끊이지 않는 곳이었다.")),
    )

    fun trigger(context: Context): File? = File(context.filesDir, "debug-llm-compare").takeIf { it.isFile }

    suspend fun run(context: Context, engines: LocalEngines, stores: ModelStores) {
        val trigger = trigger(context) ?: return
        val plan = parse(trigger.readLines())
        val sets = plan.sets.ifEmpty { DEFAULT }
        val out = File(context.filesDir, "debug-llm-compare.out")
        out.writeText("")
        fun log(line: String) { android.util.Log.i(TAG, line); out.appendText(line + "\n") }
        log("== device ${mb(totalMem(context))} MB RAM, ${mb(availMem(context))} MB available at start")
        // Catalogue models, then side-loaded candidate files, each run through its host model's prompt and settings.
        val runs = LocalModel.entries.filter { plan.models.isEmpty() || it.name in plan.models }.map { Triple(it, it.label, null as File?) } +
            plan.files.map { (name, host) -> Triple(host, "file $name (as ${host.name})", File(stores[host].modelFile.parentFile, name)) }
        for ((model, label, file) in runs) {
            val fileThinks = file != null && file.name in plan.thinking
            if (file == null && !stores[model].isReady) { log("== $label: not installed"); continue }
            if (file != null && !file.isFile) { log("== $label: no file at models/${file.name}"); continue }
            if (plan.benchReps > 0) {
                // The CPU / GPU benchmark matrix instead of the translation compare (LlmBench).
                engines.all.forEach { it.release() }
                System.gc()
                LlmBench.run(
                    context, label, (file ?: stores[model].modelFile).absolutePath, model.maxTokens, fileThinks,
                    sets.flatMap { it.third }, plan.benchReps, plan.benchMtp, plan.benchFp16, ::log, plan.benchQuick,
                )
                // `compare` also runs the 17-line translation compare (usable lines) on the backends of `@backends`.
                if (!plan.benchCompare) continue
            }
            val engine = engines[model]
            val keep = engine.loadChoice
            val keepFactory = engine.runnerFactory
            var fileChoice = LoadChoice(cpuOnly = false)
            if (file != null) engine.runnerFactory = {
                LiteRtLmRunner(context, file.absolutePath, model.maxTokens, fileChoice, thinks = fileThinks)
            }
            for (backend in plan.backends) {
                engine.release()
                // `default` is what Settings say; `gpu` the GPU at automatic precision without MTP; `cpu` the CPU.
                engine.loadChoice = if (backend == "default") keep else ({ LoadChoice(cpuOnly = backend == "cpu") })
                fileChoice = engine.loadChoice()
                System.gc()
                val before = snapshot(context)
                val t0 = System.currentTimeMillis()
                runCatching { engine.warmUp(Lang.JA, Lang.EN) }.onFailure { log("   load failed: ${it::class.simpleName}: ${it.message}") }
                log("== $label [$backend] load+warm-up ${System.currentTimeMillis() - t0} ms")
                val idle = snapshot(context)
                log("   memory before load: $before")
                log("   memory loaded idle: $idle")
                var peak = idle
                coroutineScope {
                    val sampler = launch(Dispatchers.Default) {
                        while (isActive) { peak = peak.max(snapshot(context)); delay(300) }
                    }
                    for ((src, tgt, lines) in sets) {
                        val items = lines.mapIndexed { i, t -> RegionItem(i, "compare", RegionKind.ENCLOSED, t) }
                        val t1 = System.currentTimeMillis()
                        val result = runCatching { engine.translate(TranslateRequest(items, src, tgt)) }
                        val ms = System.currentTimeMillis() - t1
                        result.onSuccess { got ->
                            log("-- ${src.name}>${tgt.name} ${lines.size} lines in $ms ms")
                            for (item in items) log("  ${item.text}\n    => ${got.firstOrNull { it.i == item.i }?.text}")
                        }.onFailure { log("-- ${src.name}>${tgt.name} FAILED after $ms ms: ${it::class.simpleName}: ${it.message} / ${it.cause?.let { c -> "${c::class.simpleName}: ${c.message}" }}") }
                    }
                    sampler.cancel()
                }
                log("   memory peak translating: $peak")
                engine.release()
                withContext(Dispatchers.Default) { delay(1_500) }
                log("   memory after release: ${snapshot(context)}")
            }
            engine.loadChoice = keep
            engine.runnerFactory = keepFactory
        }
        log("== done")
    }

    /** This process's memory, in MB, and the device's available RAM. */
    data class Mem(val pss: Int, val graphics: Int, val privateDirty: Int, val native: Int, val available: Int) {
        fun max(o: Mem) = Mem(maxOf(pss, o.pss), maxOf(graphics, o.graphics), maxOf(privateDirty, o.privateDirty), maxOf(native, o.native), minOf(available, o.available))
        override fun toString() = "PSS $pss, GPU $graphics, private dirty $privateDirty, native heap $native, device available $available (MB)"
    }

    private fun snapshot(context: Context): Mem {
        val mi = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
        fun stat(key: String) = (mi.getMemoryStat(key)?.toIntOrNull() ?: 0) / 1024
        return Mem(mi.totalPss / 1024, stat("summary.graphics"), mi.totalPrivateDirty / 1024, stat("summary.native-heap"), mb(availMem(context)).toInt())
    }

    private fun memInfo(context: Context) =
        ActivityManager.MemoryInfo().also { (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }
    private fun availMem(context: Context) = memInfo(context).availMem
    private fun totalMem(context: Context) = memInfo(context).totalMem
    private fun mb(bytes: Long) = bytes / 1_048_576

    private class Plan(
        val sets: List<Triple<Lang, Lang, List<String>>>,
        val backends: List<String>,
        val models: Set<String>,
        val files: List<Pair<String, LocalModel>>,
        val thinking: Set<String>,
        val benchReps: Int,
        val benchMtp: Boolean,
        val benchFp16: Boolean,
        val benchCompare: Boolean,
        val benchQuick: Boolean,
    )

    private fun parse(lines: List<String>): Plan {
        val sets = ArrayList<Triple<Lang, Lang, MutableList<String>>>()
        var backends = listOf("default")
        var models = emptySet<String>()
        val files = ArrayList<Pair<String, LocalModel>>()
        val thinking = HashSet<String>()
        var benchReps = 0
        var benchMtp = false
        var benchFp16 = false
        var benchCompare = false
        var benchQuick = false
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val words = line.split(Regex("\\s+"))
            when {
                words[0] == "@backends" -> backends = words.drop(1).filter { it == "gpu" || it == "cpu" }.ifEmpty { backends }
                words[0] == "@models" -> models = words.drop(1).toSet()
                words[0] == "@bench" -> {
                    benchReps = words.getOrNull(1)?.toIntOrNull()?.coerceIn(1, 10) ?: 3
                    benchMtp = "mtp" in words
                    benchFp16 = "fp16" in words
                    benchCompare = "compare" in words
                    benchQuick = "quick" in words
                }
                words[0] == "@file" && words.size in 3..4 && !words[1].contains('/') ->
                    runCatching { LocalModel.valueOf(words[2]) }.getOrNull()?.let {
                        files += words[1] to it
                        if (words.getOrNull(3) == "thinks") thinking += words[1]
                    }
                words.size == 2 && lang(words[0]) != null && lang(words[1]) != null ->
                    sets += Triple(lang(words[0])!!, lang(words[1])!!, ArrayList())
                else -> sets.lastOrNull()?.third?.add(line)
            }
        }
        return Plan(sets.filter { it.third.isNotEmpty() }, backends, models, files, thinking, benchReps, benchMtp, benchFp16, benchCompare, benchQuick)
    }

    private fun lang(name: String) = runCatching { Lang.valueOf(name) }.getOrNull()
}
