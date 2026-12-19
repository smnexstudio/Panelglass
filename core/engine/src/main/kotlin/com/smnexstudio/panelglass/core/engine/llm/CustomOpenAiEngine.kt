package com.smnexstudio.panelglass.core.engine.llm

import com.smnexstudio.panelglass.core.data.prefs.SettingsRepository
import com.smnexstudio.panelglass.core.data.secure.SecureKeyStore
import com.smnexstudio.panelglass.core.engine.http.HttpEngineSupport
import com.smnexstudio.panelglass.core.model.CustomEndpoint
import com.smnexstudio.panelglass.core.model.EngineException
import com.smnexstudio.panelglass.core.model.EngineFailure
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.Lang
import com.smnexstudio.panelglass.core.model.Settings
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The user's own OpenAI-compatible server (the "Custom AI" engine).
 *
 * The base address and the model id come from Settings, the key from the key store. The request is the plain Chat
 * Completions shape with text only: the on-device OCR does the reading, so no image, crop or SFX montage is ever
 * attached. The address is used exactly as the user wrote it — no version segment is appended — and the completions
 * path is added by this engine, so both `https://host/v1` and a pasted `https://host/v1/chat/completions` work.
 *
 * Two fields are optional: `temperature`, and reasoning turned off (`reasoning: {enabled: false}` for OpenRouter,
 * `reasoning_effort: "none"` elsewhere): many models reason by default, and translating needs none of it. A server
 * that refuses the request with a 400 is asked once more without both, and that address and model are then always
 * sent the plain request.
 *
 * A reasoning model counts its thinking against `max_tokens`: one that spends the whole reply cap thinking answers
 * with no text and `finish_reason: "length"`. That call is made once more with [REASONING_ROOM] tokens more.
 */
@Singleton
class CustomOpenAiEngine @Inject constructor(
    support: HttpEngineSupport,
    keys: SecureKeyStore,
    private val settings: SettingsRepository,
) : LlmEngine(support, keys) {
    override val id = EngineId.CUSTOM
    /** Text only: the crops and the SFX montage stay on the phone. */
    override val acceptsImages: Boolean get() = false

    /**
     * The retry stands on its own.
     *
     * A server at home may rewrite a multi-turn history — the original input dropped, the order reversed — so a
     * retry that asks "your previous reply was wrong" cannot work. The retry carries the input with it instead.
     */
    override val selfContainedRetry: Boolean get() = true

    /** The address of the last call, so the connection warm-up reaches the same host. */
    @Volatile private var lastBase: String = ""
    override val warmUrl: String get() = lastBase.trimEnd('/') + "/"

    /**
     * Lets a test point the engine at a plain HTTP MockWebServer. Production never sets it: the address must be
     * HTTPS, and the switch is off unless a test turns it on.
     */
    var allowHttpForTests: Boolean = false

    /** The normalized base address from Settings, or null when the user has not set a usable one. */
    private fun baseUrl(s: Settings): String? = CustomEndpoint.normalize(s.customBaseUrl, allowHttpForTests)

    override suspend fun warmUp(src: Lang, tgt: Lang) {
        val base = baseUrl(settings.current()) ?: return
        lastBase = base
        support.warm(warmUrl)
    }

    override suspend fun complete(apiKey: String, system: String, turns: List<Turn>, maxOutputTokens: Int): String {
        val s = settings.current()
        val model = s.modelFor(id)
        if (model.isBlank()) throw EngineException(EngineFailure.Unavailable(id, "No model configured"))
        val base = baseUrl(s) ?: throw EngineException(EngineFailure.Unavailable(id, "No server address configured"))
        lastBase = base
        val url = CustomEndpoint.completionsUrl(base)

        val headers = mapOf(
            "Authorization" to "Bearer $apiKey",
            "Content-Type" to "application/json",
        )
        // "Wait for a reply": the server sends nothing until its whole reply is written, so the read timeout follows it.
        val http = support.withReadTimeout(s.customTimeoutMs)
        val shape = "$base|$model"
        val openRouter = CustomEndpoint.host(base, allowHttpForTests) == OPENROUTER_HOST

        suspend fun send(cap: Int): JsonElement {
            val optional = shape !in plainShapes
            return try {
                http.post(id, url, headers, requestBody(model, system, turns, cap, optional, openRouter))
            } catch (e: EngineException) {
                // A 400 that names the request (not the key) is the server refusing a field of ours: send it once more
                // without the optional fields, and keep to the plain request for this address and model.
                val refused = e.failure as? EngineFailure.Unavailable
                if (!optional || refused == null || !refused.reason.startsWith("HTTP 400")) throw e
                plainShapes.add(shape)
                http.post(id, url, headers, requestBody(model, system, turns, cap, optional = false, openRouter))
            }
        }

        var reply = send(maxOutputTokens)
        if (contentOf(reply) == null && finishReasonOf(reply) == "length") {
            // The cap went on thinking: one more call with room for it. The reason only, never the text.
            runCatching { android.util.Log.i(TAG, "reply cut before any text; asking once more with room to reason") }
            reply = send(maxOutputTokens + REASONING_ROOM)
        }
        return contentOf(reply) ?: run {
            runCatching { android.util.Log.w(TAG, "reply has no text (finish_reason=${finishReasonOf(reply)})") }
            throw EngineException(EngineFailure.Malformed(id))
        }
    }

    /** Address + model pairs whose server refused the optional fields: they get the plain request. */
    private val plainShapes: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private fun finishReasonOf(reply: JsonElement): String? = reply.at("choices")?.at(0)?.at("finish_reason")?.asString()

    /**
     * The text of the reply.
     *
     * The reply is read from `choices[0].message.content`, as every OpenAI-compatible server writes it. Some
     * servers write that content as a list of parts instead of a string, so the text of the text parts is joined.
     */
    private fun contentOf(reply: JsonElement): String? {
        val content = reply.at("choices")?.at(0)?.at("message")?.at("content") ?: return null
        if (content is JsonArray) {
            val text = content.mapNotNull { part ->
                val o = part as? JsonObject ?: return@mapNotNull null
                if ((o["type"]?.asString() ?: "text") != "text") return@mapNotNull null
                o["text"]?.asString()
            }.joinToString("")
            return text.ifEmpty { null }
        }
        return content.asString()?.takeIf { it.isNotBlank() }
    }

    /** The element at [key] of an object, or at [index] of a list. */
    private fun JsonElement.at(key: String): JsonElement? = (this as? JsonObject)?.get(key)
    private fun JsonElement.at(index: Int): JsonElement? = (this as? JsonArray)?.getOrNull(index)
    private fun JsonElement.asString(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    internal companion object {
        private const val TAG = "CustomOpenAiEngine"
        const val OPENROUTER_HOST = "openrouter.ai"

        /** Extra reply tokens for the one call made again after a reasoning model thought through the whole cap. */
        const val REASONING_ROOM = 4096

        /**
         * The Chat Completions request: the model, the system prompt, the turns as plain text messages. With
         * [optional], also `temperature` and reasoning turned off, in OpenRouter's shape when [openRouter].
         */
        fun requestBody(
            model: String, system: String, turns: List<Turn>, maxOutputTokens: Int, optional: Boolean, openRouter: Boolean,
        ) = buildJsonObject {
            put("model", JsonPrimitive(model))
            put("max_tokens", JsonPrimitive(maxOutputTokens))
            if (optional) {
                put("temperature", JsonPrimitive(0.2))
                if (openRouter) put("reasoning", buildJsonObject { put("enabled", JsonPrimitive(false)) })
                else put("reasoning_effort", JsonPrimitive("none"))
            }
            put("messages", buildJsonArray {
                add(message("system", system))
                for (t in turns) add(message(t.role, t.text))
            })
        }

        private fun message(role: String, text: String) = buildJsonObject {
            put("role", JsonPrimitive(role))
            put("content", JsonPrimitive(text))
        }
    }
}
