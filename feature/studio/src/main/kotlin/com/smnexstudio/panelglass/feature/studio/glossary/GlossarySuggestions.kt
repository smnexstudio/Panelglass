package com.smnexstudio.panelglass.feature.studio.glossary

import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.repo.GlossaryRepository
import com.smnexstudio.panelglass.core.data.repo.StudioRepository
import com.smnexstudio.panelglass.core.engine.llm.GlossarySuggester
import com.smnexstudio.panelglass.core.engine.llm.TermContract
import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.RegionKind
import com.smnexstudio.panelglass.core.model.TermSuggestion
import com.smnexstudio.panelglass.feature.studio.translate.StudioTranslator
import javax.inject.Inject
import javax.inject.Provider

/** Where a glossary suggestion stands, for the manga screen. */
sealed interface SuggestState {
    data object Idle : SuggestState
    data object Working : SuggestState
    /** The terms to review, from [chapters] chapters; empty when none recurred. */
    data class Ready(val terms: List<TermSuggestion>, val chapters: Int) : SuggestState
    /** No chapter of the manga has a translated bubble yet. */
    data object NothingTranslated : SuggestState
    data class Failed(val failure: EngineFailure) : SuggestState
}

/**
 * Glossary suggestions for one Studio manga: its translated bubbles (newest chapters first, sound effects left out)
 * go to the selected engine once, and what comes back is only offered; [add] saves what the user ticked, never over a
 * term already in the glossary.
 */
class GlossarySuggestions @Inject constructor(
    private val repo: StudioRepository,
    private val glossary: GlossaryRepository,
    private val settings: SettingsRepository,
    private val suggester: Provider<GlossarySuggester>,
) {
    /** The call; a test swaps it for scripted terms. */
    internal var call: suspend (EngineId, Lang, Lang, List<ContextPair>, List<GlossaryEntry>) -> List<TermSuggestion> =
        { engine, src, tgt, lines, existing -> suggester.get().suggest(engine, src, tgt, lines, existing) }

    /** The manga's translated lines in its target language, newest chapter first, each with its chapter's id. */
    internal suspend fun lines(mangaId: Long): List<Pair<Long, ContextPair>> {
        val manga = repo.getManga(mangaId) ?: return emptyList()
        return repo.chapterList(mangaId).asReversed()
            .filter { (it.language ?: manga.tgtLang) == manga.tgtLang }
            .flatMap { chapter ->
                repo.pageList(chapter.id).flatMap { page ->
                    repo.bubbleList(page.id)
                        .filter { !it.ignored && it.kind != RegionKind.SFX && it.sourceText.isNotBlank() && it.translatedText.isNotBlank() }
                        .map { chapter.id to ContextPair(it.sourceText.trim(), it.translatedText.trim()) }
                }
            }
    }

    suspend fun suggest(mangaId: Long): SuggestState {
        val manga = repo.getManga(mangaId) ?: return SuggestState.Idle
        val all = lines(mangaId)
        if (all.isEmpty()) return SuggestState.NothingTranslated
        val sent = TermContract.budget(all.map { it.second })
        val chapters = all.take(sent.size).map { it.first }.distinct().size
        return try {
            val existing = glossary.entries(StudioTranslator.seriesKey(mangaId))
            SuggestState.Ready(call(settings.current().engineId, manga.srcLang, manga.tgtLang, sent, existing), chapters)
        } catch (e: EngineException) {
            SuggestState.Failed(e.failure)
        }
    }

    /** Saves [chosen] to the manga's glossary; a source already there (any case) keeps its saved rendering. */
    suspend fun add(mangaId: Long, chosen: List<GlossaryEntry>) {
        val key = StudioTranslator.seriesKey(mangaId)
        val have = glossary.entries(key).map { it.source.trim().lowercase() }.toMutableSet()
        for (e in chosen) {
            if (e.source.isBlank() || e.target.isBlank() || !have.add(e.source.trim().lowercase())) continue
            glossary.upsert(e.copy(id = 0, seriesKey = key))
        }
    }
}
