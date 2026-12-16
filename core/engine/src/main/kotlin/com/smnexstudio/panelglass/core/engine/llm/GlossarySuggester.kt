package com.smnexstudio.panelglass.core.engine.llm

import com.smnexstudio.panelglass.core.engine.EngineRegistry
import com.smnexstudio.panelglass.core.engine.EngineResolution
import com.smnexstudio.panelglass.core.engine.EngineRetry
import com.smnexstudio.panelglass.core.model.ContextPair
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.GlossaryEntry
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.TermSuggestion
import kotlinx.coroutines.delay
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Glossary suggestions from a manga's translated lines (Studio › manga › Glossary & pronouns › Suggest). Cloud
 * engines only ([ENGINES]): the on-device models are too small to pick names out reliably and ML Kit cannot. The
 * engine is the one selected, never another; a transient failure is retried as translations are ([EngineRetry]), a
 * reply that cannot be read is asked for once more, standing on its own.
 */
@Singleton
class GlossarySuggester @Inject constructor(private val registry: EngineRegistry) {

    suspend fun suggest(engine: EngineId, src: Lang, tgt: Lang, lines: List<ContextPair>, existing: List<GlossaryEntry>): List<TermSuggestion> {
        if (engine !in ENGINES) throw EngineException(EngineFailure.Unavailable(engine, NOT_SUPPORTED))
        val llm = when (val r = registry.resolve(engine)) {
            is EngineResolution.Failed -> throw EngineException(r.failure)
            is EngineResolution.Ready -> r.engine as? LlmEngine ?: throw EngineException(EngineFailure.Unavailable(engine, NOT_SUPPORTED))
        }
        return suggest(engine, src, tgt, lines, existing) { system, user, budget -> llm.ask(system, user, budget) }
    }

    companion object {
        /** The engines that can suggest terms. */
        val ENGINES = setOf(EngineId.GEMINI, EngineId.CUSTOM)
        const val NOT_SUPPORTED = "Glossary suggestions need Gemini or Custom AI"

        /** The call itself, behind [ask] (a test scripts the replies). [lines] are newest first. */
        suspend fun suggest(
            engine: EngineId, src: Lang, tgt: Lang, lines: List<ContextPair>, existing: List<GlossaryEntry>,
            ask: suspend (system: String, user: String, maxOutputTokens: Int) -> String,
        ): List<TermSuggestion> {
            val sent = TermContract.budget(lines)
            if (sent.isEmpty()) return emptyList()
            val system = TermContract.systemPrompt(src, tgt)
            val payload = TermContract.payload(sent, existing.map { it.source })
            val first = withRetry { ask(system, payload, TermContract.OUTPUT_TOKENS) }
            val proposed = TermContract.parse(first)
                ?: TermContract.parse(withRetry { ask(system, TermContract.retryMessage(payload), TermContract.OUTPUT_TOKENS) })
                ?: throw EngineException(EngineFailure.Malformed(engine))
            return TermContract.accept(proposed, sent, existing)
        }

        private suspend fun withRetry(call: suspend () -> String): String {
            var attempt = 0
            while (true) {
                try {
                    return call()
                } catch (e: EngineException) {
                    attempt++
                    delay(EngineRetry.delayFor(e.failure, attempt) ?: throw e)
                }
            }
        }
    }
}
