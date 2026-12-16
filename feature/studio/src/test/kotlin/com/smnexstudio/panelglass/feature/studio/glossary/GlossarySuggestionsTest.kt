package com.smnexstudio.panelglass.feature.studio.glossary

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.smnexstudio.panelglass.core.data.db.PanelglassDb
import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.GlossaryRepository
import com.smnexstudio.panelglass.core.data.repo.ImportTarget
import com.smnexstudio.panelglass.core.data.studio.StudioFiles
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.model.Bubble
import com.smnexstudio.panelglass.core.model.Chapter
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Manga
import com.smnexstudio.panelglass.core.model.Pronoun
import com.smnexstudio.panelglass.core.model.Pt
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.StudioPage
import com.smnexstudio.panelglass.core.model.TermSuggestion
import com.smnexstudio.panelglass.feature.studio.MemoryDataStore
import com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.inject.Provider

/**
 * A Studio manga's glossary suggestions over a real database: the newest chapter's lines go first, sound effects,
 * dismissed bubbles and chapters in another language are left out, the selected engine is the one asked, and adding
 * never overwrites a saved term. The engine is scripted; the lines are invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GlossarySuggestionsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: PanelglassDb
    private lateinit var root: File
    private lateinit var repo: StudioRepository
    private lateinit var glossary: GlossaryRepository
    private lateinit var settings: SettingsRepository
    private lateinit var suggestions: GlossarySuggestions

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PanelglassDb::class.java).allowMainThreadQueries().build()
        root = File(context.filesDir, "glossary-test").apply { deleteRecursively(); mkdirs() }
        repo = StudioRepository(db, StudioFiles(File(root, "studio")))
        glossary = GlossaryRepository(db)
        settings = SettingsRepository(MemoryDataStore())
        suggestions = GlossarySuggestions(repo, glossary, settings, Provider { error("the engine is scripted") })
    }

    @After fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    private fun bubble(pageId: Long, order: Int, src: String, tr: String, kind: RegionKind = RegionKind.ENCLOSED, ignored: Boolean = false) =
        Bubble(pageId = pageId, order = order, kind = kind, polygon = listOf(Pt(0f, 0f), Pt(10f, 0f), Pt(10f, 10f)),
            sourceText = src, translatedText = tr, ignored = ignored)

    private val page = StudioPage(chapterId = 0, index = 0, file = "p/original.png", width = 10, height = 10)

    /** A manga with chapter 1 (one line), chapter 2 (lines, an SFX, a dismissed bubble) and chapter 3 in French. */
    private suspend fun manga(): Long {
        val ch1 = repo.import(ImportTarget.NewManga(Manga(title = "Invented", srcLang = Lang.JA, tgtLang = Lang.EN), Chapter(mangaId = 0)), listOf(page))
        val mangaId = repo.getChapter(ch1)!!.mangaId
        repo.addBubble(bubble(repo.pageList(ch1).single().id, 0, "ミラだ", "It's Mira"))
        val ch2 = repo.import(ImportTarget.NewChapter(mangaId, Chapter(mangaId = mangaId)), listOf(page))
        val p2 = repo.pageList(ch2).single().id
        repo.addBubble(bubble(p2, 0, "ミラ、来て", "Mira, come"))
        repo.addBubble(bubble(p2, 1, "ドン", "BOOM", kind = RegionKind.SFX))
        repo.addBubble(bubble(p2, 2, "ゴミ", "junk", ignored = true))
        val ch3 = repo.import(ImportTarget.NewChapter(mangaId, Chapter(mangaId = mangaId, language = Lang.FR)), listOf(page))
        repo.addBubble(bubble(repo.pageList(ch3).single().id, 0, "ミラ", "Mira (fr)"))
        return mangaId
    }

    @Test fun theNewestChapterGoesFirstWithoutSoundEffectsOrOtherLanguages() = runBlocking {
        val id = manga()
        assertEquals(listOf("Mira, come", "It's Mira"), suggestions.lines(id).map { it.second.translation })
    }

    @Test fun theSelectedEngineIsAskedWithTheMangasLanguagesAndGlossary() = runBlocking {
        val id = manga()
        settings.setEngine(EngineId.CUSTOM)
        glossary.upsert(GlossaryEntry(seriesKey = StudioTranslator.seriesKey(id), source = "ゾル", target = "Zol"))
        var asked: Triple<EngineId, Lang, Lang>? = null
        var known: List<String> = emptyList()
        suggestions.call = { engine, src, tgt, _, existing ->
            asked = Triple(engine, src, tgt); known = existing.map { it.source }
            listOf(TermSuggestion("ミラ", "Mira", 2))
        }
        val state = suggestions.suggest(id) as SuggestState.Ready
        assertEquals(Triple(EngineId.CUSTOM, Lang.JA, Lang.EN), asked)
        assertEquals(listOf("ゾル"), known)
        assertEquals(2, state.chapters)
        assertEquals("Mira", state.terms.single().target)
    }

    @Test fun aMangaWithNothingTranslatedSaysSo() = runBlocking {
        val ch = repo.import(ImportTarget.NewManga(Manga(title = "Empty", srcLang = Lang.JA, tgtLang = Lang.EN), Chapter(mangaId = 0)), listOf(page))
        assertEquals(SuggestState.NothingTranslated, suggestions.suggest(repo.getChapter(ch)!!.mangaId))
    }

    @Test fun anEngineFailureIsShownNotThrown() = runBlocking {
        val id = manga()
        suggestions.call = { _, _, _, _, _ -> throw EngineException(EngineFailure.QuotaExceeded(EngineId.GEMINI)) }
        assertEquals(SuggestState.Failed(EngineFailure.QuotaExceeded(EngineId.GEMINI)), suggestions.suggest(id))
    }

    @Test fun addingNeverOverwritesASavedTerm() = runBlocking {
        val id = manga()
        val key = StudioTranslator.seriesKey(id)
        glossary.upsert(GlossaryEntry(seriesKey = key, source = "ミラ", target = "Mira"))
        suggestions.add(id, listOf(
            GlossaryEntry(seriesKey = "", source = "ミラ", target = "Myra"),
            GlossaryEntry(seriesKey = "", source = "図書塔", target = "Book Tower", pronoun = null),
            GlossaryEntry(seriesKey = "", source = "ゾル", target = "Zol", pronoun = Pronoun.HE),
            GlossaryEntry(seriesKey = "", source = "空", target = " "),
        ))
        val saved = glossary.entries(key).associateBy { it.source }
        assertEquals("Mira", saved.getValue("ミラ").target)
        assertEquals(Pronoun.HE, saved.getValue("ゾル").pronoun)
        assertTrue("a blank rendering is not saved", "空" !in saved)
        assertEquals(3, saved.size)
    }
}
