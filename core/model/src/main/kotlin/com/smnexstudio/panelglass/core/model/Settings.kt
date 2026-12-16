package com.smnexstudio.panelglass.core.model

/**
 * The LiteRT-LM backend for Qwen. The GPU is ~3× faster but locks ~2.8 GB; on the CPU the weights stay a
 * memory-mapped file the system can reclaim (~0.6 GB pinned). AUTO takes the CPU on phones under 6 GB of RAM
 * (docs/MEMORY_USAGE.md). A GPU the runtime cannot use falls back to the CPU whatever the choice.
 */
enum class QwenBackend { AUTO, GPU, CPU }

data class Settings(
    val defaultSourceLang: Lang = Lang.JA,
    val defaultTargetLang: Lang = Lang.EN,
    /**
     * Explicit provider choice; Google Translate (ML Kit, on-device, no key, no large download) unless the user picks
     * something else.
     */
    val engineId: EngineId = EngineId.GOOGLE,
    /** User-chosen model ids per provider (e.g. `claude-sonnet-4-5`, `openai/gpt-4o-mini`). Not secrets. */
    val models: Map<EngineId, String> = emptyMap(),
    /** BATCHED (default) sends one call per image; SEQUENTIAL does strict 2-back per region. */
    val contextMode: ContextMode = ContextMode.BATCHED,
    val adBlockDefault: Boolean = true,
    /**
     * The reader's lettering font, a Studio font id (`cat:…` bundled, `user:…` the user's own, `sys:…` the phone's);
     * null is Auto, the comic font for the target language (`StudioFonts.defaultFor`).
     */
    val readerFontId: String? = null,
    val sfxMode: SfxMode = SfxMode.REPLACE,
    val freeTextMode: FreeTextMode = FreeTextMode.ERASE,
    val patchQuality: Int = 100,
    val translateOnOpen: Boolean = false,
    val blockListUpdatedAt: Long = 0L,
    val appTheme: AppTheme = AppTheme.DEFAULT,
    /** Where Qwen runs; [QwenBackend.AUTO] decides by the phone's RAM. */
    val qwenBackend: QwenBackend = QwenBackend.AUTO,
    /** Notes for the AI engines on every series (tone, honorifics); a series adds its own in the reader. */
    val translationNotes: String = TranslationNotes.DEFAULT,
    /** Ask GitHub for a newer release once a day at start (Settings › About); the manual check works either way. */
    val autoUpdateCheck: Boolean = true,
    /** A Studio run on an on-device model waits for the charger (Settings › Models); the reader is not affected. */
    val studioOnlyWhileCharging: Boolean = false,
    /** A Studio run on an on-device model waits while the phone reports severe heat; off lets it carry on (issue #38). */
    val studioPauseWhenHot: Boolean = true,
    /**
     * Where a Studio manga with no folder of its own is exported (Settings › Studio): a persisted SAF tree URI, or
     * null for `Download/Panelglass`.
     */
    val studioExportFolder: String? = null,
    /** Models and language packs download over Wi-Fi only (Settings › Models & downloads); off allows mobile data too. */
    val downloadWifiOnly: Boolean = true,
    /** Server address for Custom AI; not a secret. */
    val customBaseUrl: String = "",
    /**
     * How long one Custom AI call may take, in seconds (the key sheet's "Wait for a reply", one of
     * [CUSTOM_TIMEOUTS]): the reader's watchdog and the HTTP read timeout both follow it. A slow model on the user's
     * own computer needs minutes for a long reply (issue #37).
     */
    val customTimeoutSec: Int = DEFAULT_CUSTOM_TIMEOUT_SEC,
) {
    /** [customTimeoutSec] in milliseconds. */
    val customTimeoutMs: Long get() = customTimeoutSec * 1000L

    /**
     * The model to call for [id]: the user's choice, else the provider's default; blank when neither exists. A
     * stored id the provider has since retired (an old default a user saved as-is) resolves to the current default
     * rather than to a 404.
     */
    fun modelFor(id: EngineId): String {
        val stored = models[id]?.trim()?.takeIf { it.isNotEmpty() }
        return if (stored == null || stored in RETIRED_MODELS) id.defaultModel.orEmpty() else stored
    }

    companion object {
        /** Former defaults the providers now refuse ("no longer available to new users"). */
        val RETIRED_MODELS = setOf("gemini-2.5-flash", "gemini-2.0-flash", "gemini-2.0-flash-lite")

        /** The reader's watchdog for every engine, so Custom AI's default changes nothing. */
        const val DEFAULT_CUSTOM_TIMEOUT_SEC = 50
        /** The choices the key sheet offers: 50 s, 2, 5 and 10 minutes. No "never": a hung server would stall the reader. */
        val CUSTOM_TIMEOUTS = listOf(DEFAULT_CUSTOM_TIMEOUT_SEC, 120, 300, 600)

        /** A stored value read back: one of [CUSTOM_TIMEOUTS], else the default. */
        fun customTimeoutOf(stored: Int?): Int = stored?.takeIf { it in CUSTOM_TIMEOUTS } ?: DEFAULT_CUSTOM_TIMEOUT_SEC
    }

    /** Resolves per-site overrides onto the global defaults. */
    fun resolve(site: Site?): TranslateConfig = TranslateConfig(
        src = site?.sourceLang ?: defaultSourceLang,
        tgt = site?.targetLang ?: defaultTargetLang,
        engineId = site?.engineId ?: engineId,
        sfxMode = sfxMode,
        freeTextMode = freeTextMode,
        fontId = readerFontId,
        patchQuality = patchQuality,
        contextMode = contextMode,
        notes = translationNotes,
        customTimeoutMs = customTimeoutMs,
    )
}
