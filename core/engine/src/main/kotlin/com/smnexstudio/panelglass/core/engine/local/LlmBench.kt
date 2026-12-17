package com.smnexstudio.panelglass.core.engine.local

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Debug
import android.os.PowerManager
import com.google.ai.edge.litertlm.ActivationDataType
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Debug benchmark behind [LlmCompare] (`@bench <reps>` in its trigger file): the CPU / GPU matrix on one model file,
 * straight on LiteRT-LM with the app's own engine settings (thinking off; B / D / E always float32, the app's Adreno
 * setting, whatever this phone's GPU: [GpuPrecision]), outside the app's
 * engines and pipeline. Each test runs [reps] times and logs every run, then the medians:
 *
 *   A CPU cold, B GPU cold (a new engine per run: load + init + one short call)
 *   C CPU warm, D GPU warm (one engine, one untimed call first, then short calls)
 *   F CPU warm long, E GPU warm long (the same warm engine, a prompt of about 1,000 tokens)
 *   G GPU warm and H GPU warm long with speculative decoding (MTP), only with `@bench <reps> mtp`
 *   D16 / E16: D and E with the runtime default float16 activations, only with `@bench <reps> fp16`
 *   G16 / H16: G and H in float16, with both `mtp` and `fp16`
 *   `quick` skips A, B, D and E (the cold tests and the float32 GPU ones): C / F, then the passes asked for
 *
 * Per run: engine construction ("load") and `initialize()` ("init") wall times, the runtime's own init time, time to
 * first token, prefill and decode token counts and tokens/s (`Conversation.getBenchmarkInfo`, on while the bench runs
 * via `ExperimentalFlags.enableBenchmark`), the call's wall time, this process's peak PSS and GPU memory over the run,
 * and the battery temperature and thermal status at its end. Replies are capped at [REPLY_TOKENS] so decode lengths
 * match. Prompts are invented lines only.
 */
@OptIn(ExperimentalApi::class)
object LlmBench {
    private const val REPLY_TOKENS = 128
    private const val COOL_DOWN_MS = 20_000L

    private class Run(
        val loadMs: Long?, val initMs: Long?, val runtimeInitS: Double?, val ttftS: Double,
        val prefillTokens: Int, val prefillTps: Double, val decodeTokens: Int, val decodeTps: Double,
        val totalMs: Long, val pssMb: Int, val gpuMb: Int, val tempC: Double, val thermal: Int,
        /** The reply, logged for the first run of each test so speed is never read without what was written. */
        val reply: String = "",
        /** Peak private dirty (what other apps lose) and the device's lowest available memory over the run, MB. */
        val pinnedMb: Int = 0,
        val availMb: Int = 0,
    )

    suspend fun run(
        context: Context, label: String, modelPath: String, maxTokens: Int, thinks: Boolean,
        lines: List<String>, reps: Int, mtp: Boolean, fp16: Boolean, log: (String) -> Unit,
        /** Skip the cold tests and the float32 GPU ones (A, B, D, E): only C / F, then the fp16 and MTP passes. */
        quick: Boolean = false,
    ) = withContext(Dispatchers.Default) {
        val short = numbered(lines.take(8))
        // About 1,000 prompt tokens: 48 lines, the set numbered again and again (within a 2,048-token cache).
        val long = numbered(generateSequence { lines }.flatten().take(48).toList())
        val system = "Translate each numbered line into English. Answer with the same numbers, one line each, nothing else."
        val cache = File(context.cacheDir, "litertlm").apply { mkdirs() }.absolutePath
        val keepFlag = ExperimentalFlags.enableBenchmark
        ExperimentalFlags.enableBenchmark = true
        try {
            log("== bench $label: ${reps}x each, replies capped at $REPLY_TOKENS tokens, device ${Thermal.read(context)}")
            for (gpu in if (quick) listOf(false) else listOf(false, true)) {
                val name = if (gpu) "GPU" else "CPU"
                fun config() = if (gpu) {
                    EngineConfig(modelPath = modelPath, backend = Backend.GPU(), maxNumTokens = maxTokens, cacheDir = cache, activationDataType = ActivationDataType.FLOAT32)
                } else {
                    EngineConfig(modelPath = modelPath, backend = Backend.CPU(), maxNumTokens = maxTokens, cacheDir = cache)
                }
                // Cold: a new engine every run.
                if (!quick) {
                    test(context, "${if (gpu) "B" else "A"} $name cold (JA→EN, 8 lines)", log) {
                        List(reps) {
                            cooled(context)
                            measure(context) {
                                val t0 = System.currentTimeMillis()
                                val engine = Engine(config())
                                val t1 = System.currentTimeMillis()
                                engine.initialize()
                                val t2 = System.currentTimeMillis()
                                try { call(engine, system, short, thinks, t1 - t0, t2 - t1) } finally { engine.close() }
                            }
                        }
                    }
                }
                // Warm: one engine, one call first.
                cooled(context)
                val engine = Engine(config()).also { it.initialize() }
                try {
                    call(engine, system, short, thinks, null, null)
                    test(context, "${if (gpu) "D" else "C"} $name warm (JA→EN, 8 lines)", log) {
                        List(reps) { cooled(context); measure(context) { call(engine, system, short, thinks, null, null) } }
                    }
                    test(context, "${if (gpu) "E" else "F"} $name warm, long prompt", log) {
                        List(reps) { cooled(context); measure(context) { call(engine, system, long, thinks, null, null) } }
                    }
                } finally {
                    engine.close()
                }
            }
            if (fp16) {
                // The GPU with the runtime's default activations (float16, the app's setting on every GPU but Adreno), against D / E.
                runCatching {
                    cooled(context)
                    val engine = Engine(EngineConfig(modelPath = modelPath, backend = Backend.GPU(), maxNumTokens = maxTokens, cacheDir = cache))
                        .also { it.initialize() }
                    try {
                        call(engine, system, short, thinks, null, null)
                        test(context, "D16 GPU warm, float16", log) {
                            List(reps) { cooled(context); measure(context) { call(engine, system, short, thinks, null, null) } }
                        }
                        test(context, "E16 GPU warm, long prompt, float16", log) {
                            List(reps) { cooled(context); measure(context) { call(engine, system, long, thinks, null, null) } }
                        }
                    } finally {
                        engine.close()
                    }
                }.onFailure { log("   float16 failed: ${it::class.simpleName}: ${it.message}") }
            }
            if (mtp) {
                // Speculative decoding (MTP) on the GPU, which Google's Android guide recommends for every GPU task; a
                // file without MTP heads fails or runs as before. Only for the engine created while the flag is on.
                val keepMtp = ExperimentalFlags.enableSpeculativeDecoding
                ExperimentalFlags.enableSpeculativeDecoding = true
                try {
                    // G / H in float32; with `fp16` also G16 / H16 in the runtime's default float16.
                    for (half in if (fp16) listOf(false, true) else listOf(false)) {
                        val tag = if (half) "16" else ""
                        val precision = if (half) ", float16" else ""
                        try {
                            cooled(context)
                            val engine = Engine(
                                if (half) {
                                    EngineConfig(modelPath = modelPath, backend = Backend.GPU(), maxNumTokens = maxTokens, cacheDir = cache)
                                } else {
                                    EngineConfig(modelPath = modelPath, backend = Backend.GPU(), maxNumTokens = maxTokens, cacheDir = cache, activationDataType = ActivationDataType.FLOAT32)
                                },
                            ).also { it.initialize() }
                            try {
                                call(engine, system, short, thinks, null, null)
                                test(context, "G$tag GPU warm, MTP$precision", log) {
                                    List(reps) { cooled(context); measure(context) { call(engine, system, short, thinks, null, null) } }
                                }
                                test(context, "H$tag GPU warm, long prompt, MTP$precision", log) {
                                    List(reps) { cooled(context); measure(context) { call(engine, system, long, thinks, null, null) } }
                                }
                            } finally {
                                engine.close()
                            }
                        } catch (t: Throwable) {
                            log("   MTP$precision failed: ${t::class.simpleName}: ${t.message}")
                        }
                    }
                } finally {
                    ExperimentalFlags.enableSpeculativeDecoding = keepMtp
                }
            }
        } catch (t: Throwable) {
            log("   bench failed: ${t::class.simpleName}: ${t.message}")
        } finally {
            ExperimentalFlags.enableBenchmark = keepFlag
        }
    }

    private fun numbered(lines: List<String>) = lines.mapIndexed { i, t -> "$i: $t" }.joinToString("\n")

    /** One call on a fresh conversation, timed by the runtime and by the wall clock. */
    private fun call(engine: Engine, system: String, user: String, thinks: Boolean, loadMs: Long?, initMs: Long?): Run {
        val conversation = engine.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(system),
                samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.2),
                thinkingConfig = if (thinks) ThinkingConfig(enableThinking = false) else null,
                maxOutputToken = REPLY_TOKENS,
            ),
        )
        try {
            val t0 = System.currentTimeMillis()
            val message = conversation.sendMessage(user)
            val total = System.currentTimeMillis() - t0
            val b = conversation.getBenchmarkInfo()
            val reply = message.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
            return Run(
                loadMs, initMs, b.initTimeInSecond.takeIf { loadMs != null }, b.timeToFirstTokenInSecond,
                b.lastPrefillTokenCount, b.lastPrefillTokensPerSecond, b.lastDecodeTokenCount, b.lastDecodeTokensPerSecond,
                total, 0, 0, 0.0, 0, LocalPrompt.withoutThinking(reply),
            )
        } finally {
            conversation.close()
        }
    }

    /** Runs [block] with a memory sampler; the run's peak PSS / GPU and the temperature at its end are added. */
    private suspend fun measure(context: Context, block: () -> Run): Run = coroutineScope {
        var pss = 0; var gpu = 0; var pinned = 0; var avail = Int.MAX_VALUE
        val am = context.getSystemService(ActivityManager::class.java)
        val sampler = launch(Dispatchers.Default) {
            while (isActive) {
                val mi = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
                pss = maxOf(pss, mi.totalPss / 1024)
                gpu = maxOf(gpu, (mi.getMemoryStat("summary.graphics")?.toIntOrNull() ?: 0) / 1024)
                pinned = maxOf(pinned, mi.totalPrivateDirty / 1024)
                avail = minOf(avail, (ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.availMem / 1_048_576).toInt())
                delay(300)
            }
        }
        val r = try { block() } finally { sampler.cancel() }
        val th = Thermal.read(context)
        Run(r.loadMs, r.initMs, r.runtimeInitS, r.ttftS, r.prefillTokens, r.prefillTps, r.decodeTokens, r.decodeTps,
            r.totalMs, pss, gpu, th.tempC, th.status, r.reply, pinned, if (avail == Int.MAX_VALUE) 0 else avail)
    }

    private suspend fun test(context: Context, name: String, log: (String) -> Unit, runs: suspend () -> List<Run>) {
        log("-- $name (start: ${Thermal.read(context)})")
        val all = runCatching { runs() }.getOrElse { log("   failed: ${it::class.simpleName}: ${it.message}"); return }
        all.forEachIndexed { i, r -> log("   run ${i + 1}: ${row(r)}") }
        // What was written, not only how fast: the first run's reply, and whether every run wrote the same (greedy).
        log("   reply (run 1)${if (all.all { it.reply == all[0].reply }) ", same in every run" else ", DIFFERS between runs"}:")
        all[0].reply.lines().filter { it.isNotBlank() }.forEach { log("     | $it") }
        log("   median: " + row(Run(
            med(all.mapNotNull { it.loadMs?.toDouble() })?.toLong(), med(all.mapNotNull { it.initMs?.toDouble() })?.toLong(),
            med(all.mapNotNull { it.runtimeInitS }), med(all.map { it.ttftS })!!,
            med(all.map { it.prefillTokens.toDouble() })!!.toInt(), med(all.map { it.prefillTps })!!,
            med(all.map { it.decodeTokens.toDouble() })!!.toInt(), med(all.map { it.decodeTps })!!,
            med(all.map { it.totalMs.toDouble() })!!.toLong(), med(all.map { it.pssMb.toDouble() })!!.toInt(),
            med(all.map { it.gpuMb.toDouble() })!!.toInt(), med(all.map { it.tempC })!!, all.maxOf { it.thermal },
            pinnedMb = med(all.map { it.pinnedMb.toDouble() })!!.toInt(), availMb = all.minOf { it.availMb },
        )) + " (device available: lowest of the runs)")
    }

    private fun row(r: Run) = buildString {
        if (r.loadMs != null) append("load ${r.loadMs} ms, init ${r.initMs} ms (runtime ${"%.2f".format(r.runtimeInitS ?: 0.0)} s), ")
        append("TTFT ${"%.2f".format(r.ttftS)} s, prefill ${r.prefillTokens} tok @ ${"%.0f".format(r.prefillTps)} tok/s, ")
        append("decode ${r.decodeTokens} tok @ ${"%.1f".format(r.decodeTps)} tok/s, total ${r.totalMs} ms, ")
        append("peak PSS ${r.pssMb} MB, GPU ${r.gpuMb} MB, pinned ${r.pinnedMb} MB, device available ${r.availMb} MB, battery ${"%.1f".format(r.tempC)} °C, thermal ${r.thermal}")
    }

    private fun med(xs: List<Double>): Double? {
        if (xs.isEmpty()) return null
        val s = xs.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    /** Waits up to [COOL_DOWN_MS] between runs while the phone reports any thermal throttling. */
    private suspend fun cooled(context: Context) {
        val until = System.currentTimeMillis() + COOL_DOWN_MS
        delay(2_000)
        while (Thermal.read(context).status > PowerManager.THERMAL_STATUS_NONE && System.currentTimeMillis() < until) delay(2_000)
    }

    private data class Thermal(val tempC: Double, val status: Int, val headroom: Float) {
        override fun toString() = "battery ${"%.1f".format(tempC)} °C, thermal status $status, headroom ${"%.2f".format(headroom)}"

        companion object {
            fun read(context: Context): Thermal {
                val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val temp = (battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
                val pm = context.getSystemService(PowerManager::class.java)
                return Thermal(temp, pm.currentThermalStatus, pm.getThermalHeadroom(0))
            }
        }
    }
}
