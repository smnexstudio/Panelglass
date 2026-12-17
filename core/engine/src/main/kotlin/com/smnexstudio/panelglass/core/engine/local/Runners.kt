package com.smnexstudio.panelglass.core.engine.local

import android.content.Context
import android.os.Build
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ActivationDataType
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.smnexstudio.panelglass.core.model.GpuPrecisionChoice
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val TAG = "LocalLlmEngine"
/** After a cancel the native side still has to unwind before its conversation may be closed. */
private const val CANCEL_DRAIN_MS = 5_000L

/**
 * A `.litertlm` model through LiteRT-LM, the runtime of Google's AI Edge Gallery. The file carries its own chat
 * template, so the prompt goes in as a system instruction plus one user turn of a fresh [com.google.ai.edge.litertlm.Conversation]
 * per completion (no history between calls). Unless [choice] says the CPU only, the GPU backend is tried first and the
 * CPU is the fallback, as in the Gallery; emulators go straight to the CPU. On the GPU, [LoadChoice.mtp] (Faster
 * replies, Gemma 4) tries speculative decoding first and the plain GPU if that fails. LiteRT-LM exposes no tokenizer,
 * so [tokens] is null and the engine budgets by characters.
 */
@OptIn(ExperimentalApi::class)
class LiteRtLmRunner(
    context: Context,
    modelPath: String,
    maxTokens: Int,
    choice: LoadChoice = LoadChoice(cpuOnly = false),
    /**
     * The file thinks unless told not to: every conversation turns thinking off. No catalogue model does; it is for a
     * candidate file tried in LlmCompare / LlmBench (`@file … thinks`).
     */
    private val thinks: Boolean = false,
) : LlmRunner {
    private val engine: Engine
    val backend: String
    private val maxOutputTokens = maxTokens / 2

    init {
        val cache = File(context.cacheDir, "litertlm").apply { mkdirs() }.absolutePath
        val gpuFirst = if (choice.mtp) listOf("gpu+mtp", "gpu") else listOf("gpu")
        val candidates = if (choice.cpuOnly || isEmulator()) listOf("cpu") else gpuFirst + "cpu"
        // On the GPU, the precision chosen in Settings; Automatic is float16 except on Adreno (GpuPrecision). The CPU
        // keeps the file's own setting.
        val activation = GpuPrecision.resolve(choice.precision)
        var loaded: Engine? = null
        var used = ""
        for (name in candidates) {
            val started = System.currentTimeMillis()
            val e = Engine(
                if (name == "cpu") {
                    EngineConfig(modelPath = modelPath, backend = Backend.CPU(), maxNumTokens = maxTokens, cacheDir = cache)
                } else {
                    EngineConfig(modelPath = modelPath, backend = Backend.GPU(), maxNumTokens = maxTokens, cacheDir = cache, activationDataType = activation)
                },
            )
            // The flag is read when the engine is set up; only one model loads at a time (LocalEngines' lock).
            val keepMtp = ExperimentalFlags.enableSpeculativeDecoding
            ExperimentalFlags.enableSpeculativeDecoding = name == "gpu+mtp"
            try {
                e.initialize()
                loaded = e; used = name
                val precision = if (name == "cpu") "" else " ($activation)"
                android.util.Log.i(TAG, "LiteRT-LM loaded on $name$precision in ${System.currentTimeMillis() - started} ms")
                break
            } catch (t: Exception) {
                android.util.Log.w(TAG, "LiteRT-LM $name backend failed: ${t::class.simpleName}")
                runCatching { e.close() }
            } finally {
                ExperimentalFlags.enableSpeculativeDecoding = keepMtp
            }
        }
        engine = loaded ?: throw IllegalStateException("LiteRT-LM could not load the model")
        backend = used
    }

    override suspend fun complete(prompt: ChatPrompt): String = complete(prompt) { false }

    override suspend fun complete(prompt: ChatPrompt, done: (String) -> Boolean): String {
        val conversation = engine.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(prompt.system),
                samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.2),
                // A thinking budget of 0 as well made a thinking model's batched replies worse (unnumbered prose): off only.
                thinkingConfig = if (thinks) ThinkingConfig(enableThinking = false) else null,
                // Never an unbounded generation: the call's own reply budget, else half the cache. Reasoning the
                // runtime does not stream (a thinking model once thought unseen for 116 s over one line) counts too.
                maxOutputToken = prompt.maxReplyTokens?.coerceIn(1, maxOutputTokens) ?: maxOutputTokens,
            ),
        )
        val acc = StringBuilder()
        // Reasoning the runtime streams on its thought channel (a thinking model that thinks anyway): never part of the
        // reply, but shown to [done] as a `<think>` block, so a long thought is cut like a long reply.
        val thought = StringBuilder()
        val stopped = AtomicBoolean(false)
        val ended = CountDownLatch(1)
        val started = System.currentTimeMillis()
        var chunks = 0
        try {
            val out = suspendCancellableCoroutine<String> { cont ->
                conversation.sendMessageAsync(prompt.user, object : MessageCallback {
                    override fun onMessage(message: Message) {
                        val piece = message.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
                        val thinking = message.channels.values.joinToString("")
                        val soFar = synchronized(acc) {
                            chunks++
                            // Streamed pieces are deltas; a runtime that resent the whole text so far is handled too.
                            if (acc.isNotEmpty() && piece.length >= acc.length && piece.startsWith(acc)) acc.setLength(0)
                            acc.append(piece); thought.append(thinking)
                            if (thought.isEmpty()) acc.toString() else "<think>$thought</think>$acc"
                        }
                        if (!stopped.get() && done(soFar) && stopped.compareAndSet(false, true)) {
                            ForkJoinPool.commonPool().execute { runCatching { conversation.cancelProcess() } }
                        }
                    }

                    override fun onDone() {
                        ended.countDown()
                        if (cont.isActive) cont.resume(synchronized(acc) { acc.toString() })
                    }

                    override fun onError(throwable: Throwable) {
                        ended.countDown()
                        if (!cont.isActive) return
                        // A generation we stopped ourselves may end as an error: the streamed text is the reply.
                        if (stopped.get()) cont.resume(synchronized(acc) { acc.toString() }) else cont.resumeWithException(throwable)
                    }
                })
                cont.invokeOnCancellation { runCatching { conversation.cancelProcess() } }
            }
            android.util.Log.i(
                TAG,
                "generate ($backend): reply ${out.length} chars / $chunks chunks in ${System.currentTimeMillis() - started} ms" +
                    if (stopped.get()) " (stopped early)" else "",
            )
            return out
        } finally {
            runCatching { ended.await(CANCEL_DRAIN_MS, TimeUnit.MILLISECONDS) }
            runCatching { conversation.close() }
        }
    }

    override fun close() { engine.close() }

    private fun isEmulator(): Boolean =
        Build.FINGERPRINT.contains("generic") || Build.HARDWARE.contains("ranchu") || Build.PRODUCT.contains("sdk_gphone")
}

/**
 * Activation precision for the GPU backend. Float16 (the runtime's default) everywhere but Adreno: there it scrambles
 * or repeats copied digits (LiteRT-LM #4001, #4749) and float32 fixes it. Float32 costs half the decode speed: on the
 * Motorola's Mali-G615, Qwen 2.5 decoded at 5.1 tok/s in float32 against 9.8 in float16 (LlmBench, 2026-12-17).
 * Adreno is Qualcomm's GPU, so it is told by the SoC maker (Build.SOC_MANUFACTURER, API 31 = minSdk), else by the
 * board platform name ("qcom").
 */
internal object GpuPrecision {
    fun forThisPhone(): ActivationDataType = of(Build.SOC_MANUFACTURER, Build.HARDWARE)

    /** Settings' choice: Automatic is [forThisPhone], Half float16, Full float32. */
    fun resolve(choice: GpuPrecisionChoice): ActivationDataType = when (choice) {
        GpuPrecisionChoice.AUTO -> forThisPhone()
        GpuPrecisionChoice.HALF -> ActivationDataType.FLOAT16
        GpuPrecisionChoice.FULL -> ActivationDataType.FLOAT32
    }

    fun of(socManufacturer: String?, hardware: String?): ActivationDataType =
        if (isQualcomm(socManufacturer, hardware)) ActivationDataType.FLOAT32 else ActivationDataType.FLOAT16

    fun isQualcomm(socManufacturer: String?, hardware: String?): Boolean {
        val maker = socManufacturer.orEmpty().trim().lowercase()
        return maker == "qti" || maker.startsWith("qualcomm") || hardware.orEmpty().trim().lowercase() == "qcom"
    }
}
