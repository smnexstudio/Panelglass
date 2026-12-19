package com.smnexstudio.panelglass.core.engine

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.engine.llm.CustomOpenAiEngine
import com.smnexstudio.panelglass.core.engine.llm.GeminiEngine
import com.smnexstudio.panelglass.core.engine.llm.OpenRouterEngine
import com.smnexstudio.panelglass.core.engine.local.ByteLevel
import com.smnexstudio.panelglass.core.engine.local.LlmRunner
import com.smnexstudio.panelglass.core.engine.local.ModelStore
import com.smnexstudio.panelglass.core.engine.local.ChatPrompt
import com.smnexstudio.panelglass.core.engine.local.LocalEngines
import com.smnexstudio.panelglass.core.engine.local.LocalLlmEngine
import com.smnexstudio.panelglass.core.engine.local.LocalModel
import com.smnexstudio.panelglass.core.engine.local.ModelStores
import com.smnexstudio.panelglass.core.data.download.SystemDownloads
import com.smnexstudio.panelglass.core.engine.local.LocalPrompt
import com.smnexstudio.panelglass.core.engine.mt.DeepLEngine
import com.smnexstudio.panelglass.core.engine.mt.GoogleTranslateEngine
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionItem
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TranslateRequest
import android.app.ActivityManager
import com.smnexstudio.panelglass.core.engine.local.DeviceMemory
import com.smnexstudio.panelglass.core.engine.local.GpuPrecision
import com.smnexstudio.panelglass.core.engine.local.LoadChoice
import com.smnexstudio.panelglass.core.model.GpuPrecisionChoice
import com.smnexstudio.panelglass.core.model.QwenBackend
import com.smnexstudio.panelglass.core.model.Settings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.robolectric.Shadows.shadowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A prompt as one string, for comparing what a runner was given. */
private fun ChatPrompt.flat() = system + "\n" + user

/** Robolectric (JUnit 4 via vintage) because the on-device engine and model store take a Context. */
@RunWith(RobolectricTestRunner::class)
class RegistryAndQwenTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val ds = MemoryDataStore()
    private val keys = testKeyStore(ds)
    private val settings = testSettings(ds)
    private val support = testSupport()
    private val locals = LocalEngines(context, ModelStores(context, SystemDownloads(context)))
    private val qwen = locals[LocalModel.QWEN15]

    private fun registry() = EngineRegistry(
        locals, GeminiEngine(support, keys, settings), CustomOpenAiEngine(support, keys, settings),
        DeepLEngine(support, keys),
        GoogleTranslateEngine(), OpenRouterEngine(support, keys, settings), keys, settings,
    )

    private fun items(n: Int) = List(n) { RegionItem(it, "img", RegionKind.ENCLOSED, "文$it") }

    // ---- selection rule ------------------------------------------------------------------------

    @Test
    fun defaultSelectionIsGoogleTranslate() = runBlocking {
        val r = registry().resolveSelected()
        assertTrue(r is EngineResolution.Ready && r.engine.id == EngineId.GOOGLE)
    }

    @Test
    fun googleTranslateNeedsNoKey() = runBlocking {
        settings.setEngine(EngineId.GOOGLE)
        val r = registry().resolveSelected()
        assertTrue(r is EngineResolution.Ready && r.engine.id == EngineId.GOOGLE)
    }

    @Test
    fun selectedKeyedEngineResolvesWhenItsKeyExists() = runBlocking {
        keys.set(EngineId.GEMINI, "AIza")
        settings.setEngine(EngineId.GEMINI)
        val r = registry().resolveSelected()
        assertTrue(r is EngineResolution.Ready && r.engine.id == EngineId.GEMINI)
    }

    @Test
    fun selectedEngineWithoutKeyIsMissingKeyNotAFallback() = runBlocking {
        settings.setEngine(EngineId.GEMINI)
        val r = registry().resolveSelected()
        assertTrue(r is EngineResolution.Failed && (r.failure as? EngineFailure.MissingKey)?.engine == EngineId.GEMINI)
    }

    @Test
    fun onlyGeminiGoogleCustomAndOnDeviceModelsAreOfferedAndAPlannedEngineNeverResolves() = runBlocking {
        assertEquals(
            setOf(
                EngineId.QWEN15_LOCAL, EngineId.GEMMA4_LOCAL,
                EngineId.GEMINI, EngineId.GOOGLE, EngineId.CUSTOM,
            ),
            EngineId.entries.filter { it.offered }.toSet(),
        )
        // Selected in an older version, key and all: it says so instead of quietly becoming another engine.
        keys.set(EngineId.OPENROUTER, "sk-or"); settings.setEngine(EngineId.OPENROUTER)
        val r = registry().resolveSelected()
        assertTrue(r is EngineResolution.Failed && r.failure is EngineFailure.Unavailable && r.failure.engine == EngineId.OPENROUTER)
        // Claude, OpenAI, DeepSeek and Papago were removed on 2026-11-13 (Custom AI reaches the OpenAI-compatible
        // ones): a name saved by an older version reads back as the default engine.
        ds.edit { it[stringPreferencesKey("engineId")] = "CLAUDE" }
        assertEquals(com.smnexstudio.panelglass.core.model.Settings().engineId, settings.current().engineId)
    }

    @Test
    fun removingTheSelectedEnginesKeyLeavesSelectionAndReportsMissingKey() = runBlocking {
        keys.set(EngineId.GEMINI, "AIza"); settings.setEngine(EngineId.GEMINI)
        keys.set(EngineId.GEMINI, null)
        assertEquals(EngineId.GEMINI, settings.current().engineId)
        val r = registry().resolveSelected()
        assertTrue(r is EngineResolution.Failed && r.failure is EngineFailure.MissingKey)
    }

    @Test
    fun geminiResolvesWithItsDefaultModelUntilTheUserNamesOne() = runBlocking {
        keys.set(EngineId.GEMINI, "AIza")
        assertEquals("gemini-flash-latest", settings.current().modelFor(EngineId.GEMINI))
        assertTrue(registry().resolve(EngineId.GEMINI) is EngineResolution.Ready)
        settings.setModel(EngineId.GEMINI, " gemini-3.5-flash-lite ")
        assertEquals("gemini-3.5-flash-lite", settings.current().modelFor(EngineId.GEMINI))
        settings.setModel(EngineId.GEMINI, "")
        assertEquals("gemini-flash-latest", settings.current().modelFor(EngineId.GEMINI))
    }

    // ---- on-device engine ----------------------------------------------------------------------

    private class ScriptedRunner(private val replies: Iterator<String>, private val counts: Boolean = false) : LlmRunner {
        val prompts = ArrayList<String>()
        override suspend fun complete(chat: ChatPrompt): String { prompts += chat.flat(); return replies.next() }
        /** One token per character, like the engine's own fallback, but through the tokenizer seam. */
        override fun tokens(text: String): Int? = if (counts) text.length else null
    }

    @Test
    fun chunksByTokenBudgetNotJustByCount() = runBlocking {
        // Five 500-char items: each costs ~1508 tokens against a 4096 cache, so two fit per call, never three.
        val items = List(5) { RegionItem(it, "img", RegionKind.ENCLOSED, "あ".repeat(500)) }
        val replies = listOf("0: a\n1: b", "2: c\n3: d", "4: e")
        val runner = ScriptedRunner(replies.iterator(), counts = true)
        qwen.runnerFactory = { runner }
        val out = qwen.translate(TranslateRequest(items, Lang.JA, Lang.EN))
        assertEquals(listOf("a", "b", "c", "d", "e"), out.map { it.text })
        assertEquals(3, runner.prompts.size)
        // Prompt plus the reply allowance must fit the cache for every chunk, else the reply is cut mid-JSON.
        for (p in runner.prompts) assertTrue(p.length + 2 * 500 * 2 + 48 <= LocalModel.QWEN15.maxTokens)
    }

    @Test
    fun compactPayloadIsNumberedLinesWithSfxMarked() {
        val payload = LocalPrompt.payload(listOf(
            RegionItem(0, "img", RegionKind.ENCLOSED, "文\nです"),
            RegionItem(1, "img", RegionKind.SFX, "ドン"),
        ))
        // A bubble's own line breaks must not split it into two numbered lines.
        assertEquals("0: 文 です\n1: (SFX) ドン", payload)
        assertTrue(!payload.contains("imageId"))
    }

    @Test
    fun lineParserIsLenientButDropsEchoesAndStrayNumbers() {
        val items = items(4)
        val reply = "Sure!\n0: \"Hello.\"\n1) Where?\n2: まだ日本語だ\n7: not asked for\n3：(SFX) BAM"
        val got = LocalPrompt.parse(reply, items, Lang.EN)
        assertEquals(mapOf(0 to "Hello.", 1 to "Where?", 3 to "BAM"), got)
        // Into Japanese, CJK in the reply is the translation, not an echo.
        assertEquals("まだ日本語だ", LocalPrompt.parse(reply, items, Lang.JA)[2])
        // The old JSON shape still parses.
        assertEquals(mapOf(0 to "a", 1 to "b"), LocalPrompt.parse("""[{"i":0,"text":"a"},{"i":1,"text":"b"}]""", items(2), Lang.EN))
    }

    @Test
    fun replyIsCompleteOnceEveryLineIsFinishedOrTheModelInventsMore() {
        val items = listOf(RegionItem(4, "img", RegionKind.ENCLOSED, "文"), RegionItem(5, "img", RegionKind.ENCLOSED, "字"))
        assertTrue(!LocalPrompt.replyComplete("4: Hel", items))
        assertTrue(!LocalPrompt.replyComplete("4: Hello\n5: Wor", items))       // last line still being written
        assertTrue(LocalPrompt.replyComplete("4: Hello\n5: World\n", items))
        assertTrue(LocalPrompt.replyComplete("4: Hello\n5: World\n6", items))
        assertTrue(LocalPrompt.replyComplete("4: Hello\n6: made up", items))   // numbering beyond the request
        assertTrue(!LocalPrompt.replyComplete("Sure:\n", items))
        assertTrue(LocalPrompt.replyComplete("x".repeat(LocalPrompt.maxReplyChars(items) + 1), items))
    }

    @Test
    fun missingModelIsATypedFailure() = runBlocking {
        val e = try { qwen.translate(TranslateRequest(items(1), Lang.JA, Lang.EN)); null } catch (e: EngineException) { e }
        assertTrue(e?.failure is EngineFailure.ModelMissing)
    }

    @Test
    fun largeRequestsAreChunked() = runBlocking {
        val n = LocalLlmEngine.CHUNK * 2 + 3
        val replies = ArrayList<String>()
        var offset = 0
        // Items keep their global `i` inside each chunk, so the model's reply must echo those, not 0-based ones.
        for (size in listOf(LocalLlmEngine.CHUNK, LocalLlmEngine.CHUNK, 3)) {
            replies += (0 until size).joinToString("\n") { "${offset + it}: t${offset + it}" }
            offset += size
        }
        val runner = ScriptedRunner(replies.iterator())
        qwen.runnerFactory = { runner }
        val out = qwen.translate(TranslateRequest(items(n), Lang.JA, Lang.EN))
        assertEquals(3, runner.prompts.size)
        assertEquals(n, out.size)
        assertEquals("t${n - 1}", out.last().text)
        assertEquals(n - 1, out.last().i)
    }

    @Test
    fun unusableReplyFallsBackToPlainPerItemPromptsWithoutARepairRound() = runBlocking {
        val runner = ScriptedRunner(listOf("I cannot do that", "Hello there", "Thanks").iterator())
        qwen.runnerFactory = { runner }
        val out = qwen.translate(TranslateRequest(items(2), Lang.JA, Lang.EN))
        assertEquals(listOf("Hello there", "Thanks"), out.map { it.text })
        assertEquals(3, runner.prompts.size)
        assertEquals(LocalPrompt.plain(items(2)[0], TranslateRequest(items(2), Lang.JA, Lang.EN)).flat(), runner.prompts[1])
    }

    @Test
    fun partialReplyKeepsWhatParsedAndRetriesOnlyTheRest() = runBlocking {
        // Item 1 is skipped and item 2 echoed back in Japanese: only those two cost an extra generation.
        val runner = ScriptedRunner(listOf("0: One\n2: 日本語のまま\n3: Four", "Two", "Three").iterator())
        qwen.runnerFactory = { runner }
        val out = qwen.translate(TranslateRequest(items(4), Lang.JA, Lang.EN))
        assertEquals(listOf("One", "Two", "Three", "Four"), out.map { it.text })
        assertEquals(3, runner.prompts.size)
        assertTrue(runner.prompts[1].endsWith(LocalPrompt.plain(items(4)[1], TranslateRequest(items(4), Lang.JA, Lang.EN)).user))
    }

    /** The GPT-2 byte stand-ins a runtime can leave in place of a split UTF-8 character. */
    private fun standIns(s: String): String {
        val map = HashMap<Int, Char>()
        var n = 0
        for (b in 0..255) {
            val printable = b in 0x21..0x7E || b in 0xA1..0xAC || b in 0xAE..0xFF
            map[b] = if (printable) b.toChar() else (256 + n++).toChar()
        }
        return s.toByteArray(Charsets.UTF_8).joinToString("") { map.getValue(it.toInt() and 0xFF).toString() }
    }

    @Test
    fun byteLevelStandInsAreDecodedBack() {
        assertEquals("HIS NAME IS VANJé", ByteLevel.repair("HIS NAME IS VANJ" + standIns("é")))
        assertEquals("0: जी हाँ", ByteLevel.repair("0: ज" + standIns("ी हाँ")))
    }

    @Test
    fun realLatinTextIsLeftAlone() {
        assertEquals("Café © 2024", ByteLevel.repair("Café © 2024"))
        assertEquals("Good morning.", ByteLevel.repair("Good morning."))
    }

    @Test
    fun repliesAreRepairedBeforeParsing() = runBlocking {
        val runner = ScriptedRunner(listOf("0: " + standIns("नमस्ते")).iterator())
        qwen.runnerFactory = { runner }
        val out = qwen.translate(TranslateRequest(items(1), Lang.JA, Lang.HI))
        assertEquals("नमस्ते", out.single().text)
    }

    // ---- LiteRT-LM models ----------------------------------------------------------------------

    /** Records the prompt it was given (not rendered: LiteRT-LM applies the model's own template) and counts closes. */
    private class TemplateFreeRunner(private val reply: String) : LlmRunner {
        val prompts = ArrayList<ChatPrompt>()
        var closed = 0
        override suspend fun complete(prompt: ChatPrompt): String { prompts += prompt; return reply }
        override fun close() { closed++ }
    }

    @Test
    fun everyOnDeviceModelResolvesWithoutAKey() = runBlocking {
        for (id in LocalModel.entries.map { it.engineId }) {
            val r = registry().resolve(id)
            assertTrue("$id", r is EngineResolution.Ready && r.engine.id == id)
            assertTrue(id.isLocalLlm)
        }
    }

    @Test
    fun aLiteRtLmModelGetsTheSystemTextAndPayloadAsSeparateTurns() = runBlocking {
        val gemma = locals[LocalModel.GEMMA4]
        val runner = TemplateFreeRunner("0: Good morning.\n1: How do you know that?")
        gemma.runnerFactory = { runner }
        val req = TranslateRequest(listOf(RegionItem(0, "img", RegionKind.ENCLOSED, "おはよう"), RegionItem(1, "img", RegionKind.ENCLOSED, "何で知ってんだ?")), Lang.JA, Lang.EN)
        val out = gemma.translate(req)
        assertEquals(listOf("Good morning.", "How do you know that?"), out.map { it.text })
        val p = runner.prompts.single()
        assertEquals(LocalPrompt.system(req), p.system)
        assertEquals("0: おはよう\n1: 何で知ってんだ?", p.user)
        // Every generation is capped by its own reply budget: reasoning a model keeps to itself cannot run on.
        assertEquals(LocalPrompt.maxReplyTokens(req.items), p.maxReplyTokens)
    }

    /** The phone holds one on-device LLM: loading another releases the one in memory. */
    @Test
    fun loadingOneModelReleasesTheOther() = runBlocking {
        val a = TemplateFreeRunner("0: a"); val b = TemplateFreeRunner("0: b")
        qwen.runnerFactory = { a }
        locals[LocalModel.GEMMA4].runnerFactory = { b }
        qwen.translate(TranslateRequest(items(1), Lang.JA, Lang.EN))
        assertEquals(0, a.closed)
        locals[LocalModel.GEMMA4].translate(TranslateRequest(items(1), Lang.JA, Lang.EN))
        assertEquals(1, a.closed)
        assertEquals(0, b.closed)
    }

    /** Every catalogue entry is pinned: a commit in its URL, a SHA-256, and a file name no retired name reuses. */
    @Test
    fun everyModelFileIsPinnedAndNoneIsRetired() {
        for (m in LocalModel.entries) {
            assertTrue(m.name, Regex("/resolve/[0-9a-f]{40}/").containsMatchIn(m.url))
            assertTrue(m.name, Regex("^[0-9a-f]{64}$").matches(m.sha256))
            assertTrue(m.name, m.fileName !in LocalModel.RETIRED_FILES)
            assertTrue(m.name, m.engineId.isLocalLlm)
        }
        // The 2025 Qwen 2.5 file cannot run on LiteRT-LM 0.18+: it is deleted on start, not adopted.
        assertTrue("qwen2.5-1.5b-instruct-q8.litertlm" in LocalModel.RETIRED_FILES)
        // Qwen3 0.6B / 1.7B and LFM3 1.7B were dropped: a file of theirs left on the phone is deleted too.
        assertTrue("qwen3-0.6b-wi4b32.litertlm" in LocalModel.RETIRED_FILES && "qwen3-1.7b-wi4b32.litertlm" in LocalModel.RETIRED_FILES)
        assertTrue("lfm3-1.7b-mixed-int4-ekv2048.litertlm" in LocalModel.RETIRED_FILES)
    }

    @Test
    fun aTranslationLabelBeforeTheLineIsDropped() {
        val got = LocalPrompt.parse("0: Translation: It's raining.\n1: translation：Wait!", items(2), Lang.EN)
        assertEquals(mapOf(0 to "It's raining.", 1 to "Wait!"), got)
        // The format's own placeholder copied back is no translation: the line is asked again alone.
        assertEquals(emptyMap<Int, String>(), LocalPrompt.parse("0: translation\n1: Translation", items(2), Lang.ES))
    }

    @Test
    fun withoutThinkingKeepsOnlyTheAnswer() {
        assertEquals("0: Hi", LocalPrompt.withoutThinking("<think>a\nb</think>\n0: Hi"))
        assertEquals("", LocalPrompt.withoutThinking("<think>still going"))
        assertEquals("0: Hi\n", LocalPrompt.withoutThinking("0: Hi\n<think>more"))
        assertEquals("42", LocalPrompt.withoutThinking("17 + 25 = 42.</think>42"))
        assertEquals("0: Hi", LocalPrompt.withoutThinking("0: Hi"))
    }

    /** Settings › Models › Qwen runs on applies at the next call: a runner loaded on the other backend is reloaded once. */
    @Test
    fun changingQwensBackendReloadsTheModelOnItsNextCall() = runBlocking {
        locals.bindSettings(settings)
        settings.setQwenBackend(QwenBackend.GPU)
        val loaded = mutableListOf<TemplateFreeRunner>()
        qwen.runnerFactory = { TemplateFreeRunner("0: a").also { loaded += it } }
        val req = TranslateRequest(items(1), Lang.JA, Lang.EN)
        qwen.translate(req)
        qwen.translate(req)
        assertEquals(1, loaded.size)
        settings.setQwenBackend(QwenBackend.CPU)
        qwen.translate(req)
        assertEquals(2, loaded.size)
        assertEquals(1, loaded[0].closed)
        qwen.translate(req)
        assertEquals(2, loaded.size)
        assertEquals(QwenBackend.CPU, settings.current().qwenBackend)
    }

    /**
     * The CPU is the default on every phone, an 8 GB one too (on 0.20.1 it was as fast as the GPU and pinned a
     * fraction of its memory); only an explicit GPU choice uses the GPU.
     */
    @Test
    fun theCpuIsTheDefaultOnEveryPhone() {
        val am = context.getSystemService(ActivityManager::class.java)
        shadowOf(am).setMemoryInfo(ActivityManager.MemoryInfo().apply { totalMem = (11.5 * (1L shl 30)).toLong() })
        assertEquals(QwenBackend.CPU, Settings().qwenBackend)
        assertTrue(DeviceMemory.qwenOnCpu(QwenBackend.CPU))
        assertTrue(!DeviceMemory.qwenOnCpu(QwenBackend.GPU))
    }

    /**
     * Every model follows Where models run, Gemma 4 included. Faster replies (MTP) only reaches a model whose file has
     * the heads (Gemma 4), only on the GPU, only while switched on; precision is carried as chosen.
     */
    @Test
    fun loadChoiceFollowsSettingsAndMtpIsGemma4OnTheGpuOnly() {
        val cpu = Settings()
        val gpu = Settings(qwenBackend = QwenBackend.GPU, gpuPrecision = GpuPrecisionChoice.FULL)
        for (m in LocalModel.entries) assertEquals(m.name, LoadChoice(cpuOnly = true), DeviceMemory.loadChoice(m, cpu))
        assertEquals(LoadChoice(false, GpuPrecisionChoice.FULL, mtp = true), DeviceMemory.loadChoice(LocalModel.GEMMA4, gpu))
        assertEquals(LoadChoice(false, GpuPrecisionChoice.FULL, mtp = false), DeviceMemory.loadChoice(LocalModel.QWEN15, gpu))
        assertEquals(false, DeviceMemory.loadChoice(LocalModel.GEMMA4, gpu.copy(fasterReplies = false)).mtp)
        assertEquals(listOf(LocalModel.GEMMA4), LocalModel.entries.filter { it.mtp })
    }

    /** Gemma 4 now follows the setting too, and a changed precision or Faster replies reloads it on its next call. */
    @Test
    fun gemma4ReloadsWhenPrecisionOrFasterRepliesChange() = runBlocking {
        locals.bindSettings(settings)
        val gemma = locals[LocalModel.GEMMA4]
        val loaded = mutableListOf<TemplateFreeRunner>()
        gemma.runnerFactory = { TemplateFreeRunner("0: a").also { loaded += it } }
        val req = TranslateRequest(items(1), Lang.JA, Lang.EN)
        gemma.translate(req)
        assertEquals(LoadChoice(cpuOnly = true), gemma.loadChoice())
        settings.setQwenBackend(QwenBackend.GPU)
        gemma.translate(req)
        assertEquals(2, loaded.size)
        settings.setGpuPrecision(GpuPrecisionChoice.HALF)
        gemma.translate(req)
        assertEquals(3, loaded.size)
        settings.setFasterReplies(false)
        gemma.translate(req)
        gemma.translate(req)
        assertEquals(4, loaded.size)
        assertEquals(LoadChoice(false, GpuPrecisionChoice.HALF, mtp = false), gemma.loadChoice())
    }

    @Test
    fun theGpuRunsFloat16EverywhereButAdreno() {
        // Qualcomm (Adreno) by its SoC maker, or by the board platform when the maker is not set.
        assertTrue(GpuPrecision.isQualcomm("QTI", "qcom"))
        assertTrue(GpuPrecision.isQualcomm("Qualcomm", ""))
        assertTrue(GpuPrecision.isQualcomm("unknown", "qcom"))
        // MediaTek (Mali), Google Tensor, Samsung Exynos and an unreadable value: float16.
        assertTrue(!GpuPrecision.isQualcomm("Mediatek", "mt6897"))
        assertTrue(!GpuPrecision.isQualcomm("Google", "zuma"))
        assertTrue(!GpuPrecision.isQualcomm("Samsung", "s5e9945"))
        assertTrue(!GpuPrecision.isQualcomm(null, null))
    }

    /** Suspends inside the generation until [gate] opens, so a test can act while the model is busy. */
    private class GatedRunner : LlmRunner {
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var closed = 0
        override suspend fun complete(prompt: ChatPrompt): String { started.complete(Unit); gate.await(); return "0: a" }
        override fun close() { closed++ }
    }

    /** Home mid-translation: the busy model is not released at once, but shortly after its last call. */
    @Test
    fun aModelBusyWhenTheUiIsHiddenIsReleasedAfterItsLastCall() = runBlocking {
        val r = GatedRunner()
        qwen.runnerFactory = { r }
        locals.releaseGraceMs = 50
        val call = launch(Dispatchers.Default) { qwen.translate(TranslateRequest(items(1), Lang.JA, Lang.EN)) }
        r.started.await()
        locals.onHidden()
        assertEquals(0, r.closed)
        r.gate.complete(Unit); call.join()
        // Released shortly after the call: wait for that, not for a fixed time.
        withTimeout(5_000) { while (r.closed == 0) delay(10) }
        assertEquals(1, r.closed)
    }

    /** Back on screen before the call ends: the model is kept for the reader. */
    @Test
    fun comingBackBeforeTheCallEndsKeepsTheModel() = runBlocking {
        val r = GatedRunner()
        qwen.runnerFactory = { r }
        locals.releaseGraceMs = 50
        val call = launch(Dispatchers.Default) { qwen.translate(TranslateRequest(items(1), Lang.JA, Lang.EN)) }
        r.started.await()
        locals.onHidden()
        locals.onVisible()
        r.gate.complete(Unit); call.join()
        delay(500)
        assertEquals(0, r.closed)
    }

    @Test
    fun gemma4TranslatesTheOcrTextLikeQwen() {
        assertTrue(!EngineId.GEMMA4_LOCAL.readsCrops && !locals[LocalModel.GEMMA4].acceptsImages)
    }

    @Test
    fun escapedQuotesAndAddedSfxNotesAreCleanedFromReplies() {
        val reply = "0: people to see!\\\"\n1: I'm... (SFX: coughing)"
        assertEquals(mapOf(0 to "people to see!\"", 1 to "I'm..."), LocalPrompt.parse(reply, items(2), Lang.EN))
    }

    @Test
    fun onlyGemma4AsksForAnEightGbPhone() {
        assertEquals(listOf(LocalModel.GEMMA4), LocalModel.entries.filter { it.minRamGb >= 8 })
        assertTrue(LocalModel.entries.none { it.maxTokens > 4096 })
        assertEquals(LocalModel.GEMMA4, LocalModel.of(EngineId.GEMMA4_LOCAL))
    }
}
