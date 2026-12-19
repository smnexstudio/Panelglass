package com.smnexstudio.panelglass.core.engine.local

import android.app.ActivityManager
import android.content.Context
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.GpuPrecisionChoice
import com.smnexstudio.panelglass.core.model.QwenBackend
import com.smnexstudio.panelglass.core.model.Settings

/**
 * The on-device translation models: LiteRT-LM `.litertlm` files, the format Google's AI Edge Gallery uses, downloaded
 * from Hugging Face on first use.
 */
enum class LocalModel(
    val engineId: EngineId,
    val label: String,
    val fileName: String,
    val url: String,
    val bytes: Long,
    /**
     * SHA-256 of the file at the commit pinned in [url] (Hugging Face's `X-Linked-ETag`). A download or a file on
     * disk that does not match is deleted, never loaded. Changing [url] means changing this too.
     */
    val sha256: String,
    /** Token budget shared by prompt and reply; never above the KV cache the file was converted with (`ekv…`). */
    val maxTokens: Int,
    /** Below this much RAM the model is not offered (Gallery's own minimum for the 2.6 GB Gemma 4 file). */
    val minRamGb: Int = 0,
    /**
     * The file carries multi-token prediction heads, so speculative decoding (Settings › Faster replies) can run on the
     * GPU. Only Gemma 4's does: Qwen 2.5 failed to create an engine with it (LlmBench, 2026-12-17).
     */
    val mtp: Boolean = false,
) {
    /**
     * The file as updated for LiteRT-LM 0.18 (chat template with content parts; weights unchanged). The 2025 file it
     * replaces fails every call on 0.18+, so it is retired under its old name ([RETIRED_FILES]) and fetched again.
     */
    QWEN15(
        EngineId.QWEN15_LOCAL, "Qwen 2.5 1.5B", "qwen2.5-1.5b-instruct-q8-lm18.litertlm",
        "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/60257f9f1d00ca1f24cc5ce3b829b4139be1ca2b/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
        1_597_922_856L, "c4a9b7289365ab80fe599b844b77ad253eb3c53fb0e5d963d699146a6f01255e", maxTokens = 4096,
    ),
    GEMMA4(
        EngineId.GEMMA4_LOCAL, "Gemma 4 E2B", "gemma-4-e2b-it.litertlm",
        "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/b3ca0d2f076785a8f4b2219ddbd2bdb99954eae1/gemma-4-E2B-it.litertlm",
        2_588_147_712L, "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c", maxTokens = 4096, minRamGb = 8,
        mtp = true,
    ),
    ;

    /** A partial or truncated file is refused: well over half the published size. */
    val minValidBytes: Long get() = bytes * 7 / 10

    companion object {
        fun of(id: EngineId): LocalModel? = entries.firstOrNull { it.engineId == id }

        /**
         * Files no longer used, deleted on start to give the space back: models no longer offered (Qwen 2.5 0.5B,
         * Gemma 3 1B; Qwen3 0.6B and 1.7B and LFM3 1.7B, tried in December 2026 and dropped: none translated better
         * than Qwen 2.5 or ran lighter by much) and the 2025 Qwen 2.5 1.5B file, which LiteRT-LM 0.18+ cannot run.
         */
        val RETIRED_FILES = listOf(
            "qwen2.5-0.5b-instruct-q8.task", "gemma3-1b-it-int4.litertlm", "qwen2.5-1.5b-instruct-q8.litertlm",
            "qwen3-0.6b-wi4b32.litertlm", "qwen3-1.7b-wi4b32.litertlm", "lfm3-1.7b-mixed-int4-ekv2048.litertlm",
        )
    }
}

/**
 * How a model is loaded: on the CPU only, or the GPU first (CPU as fallback) with [precision] and, for a file that
 * has the heads, speculative decoding ([mtp]). A runner loaded with another choice is released and loaded again.
 */
data class LoadChoice(
    val cpuOnly: Boolean,
    val precision: GpuPrecisionChoice = GpuPrecisionChoice.AUTO,
    val mtp: Boolean = false,
)

/** Physical RAM, for hiding models this device cannot hold. */
object DeviceMemory {
    /**
     * `totalMem` is what the kernel manages, not the marketed size: a phone sold as 8 GB reports about 7.2–7.6 GiB
     * (firmware and carve-outs take the rest). So "8 GB" is tested as ≥ 7 GiB, "6 GB" as ≥ 5 GiB, and so on.
     */
    fun meets(context: Context, marketedGb: Int): Boolean {
        if (marketedGb <= 0) return true
        return totalBytes(context) >= (marketedGb - 1).toLong() * GIB
    }

    fun totalBytes(context: Context): Long {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem
    }

    /**
     * Whether the on-device models skip the GPU: unless the user picked it. On LiteRT-LM 0.20.1 the CPU was as fast as
     * the GPU or faster for every model on the Motorola, and pinned 0.4–0.5 GB against the GPU's 1.6–2.4 GB; the GPU
     * is a manual choice (docs/MEMORY_USAGE.md).
     */
    fun qwenOnCpu(choice: QwenBackend): Boolean = choice != QwenBackend.GPU

    /** Whether the GPU's Automatic precision is full (float32) on this phone: a Qualcomm Adreno GPU. */
    fun gpuAutoIsFull(): Boolean = GpuPrecision.isQualcomm(android.os.Build.SOC_MANUFACTURER, android.os.Build.HARDWARE)

    /** How [model] loads under these settings: the backend, the GPU's precision, and MTP where its file has it. */
    fun loadChoice(model: LocalModel, settings: Settings): LoadChoice {
        val cpu = qwenOnCpu(settings.qwenBackend)
        return LoadChoice(cpuOnly = cpu, precision = settings.gpuPrecision, mtp = !cpu && model.mtp && settings.fasterReplies)
    }

    private const val GIB = 1024L * 1024 * 1024
}
