package br.com.ksfreitas.ccagentsseatsforair.air

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Reads one prompt suggestion file written by the bridge: `{"sessionId": "...", "text": "...", "createdAt": <epoch ms>}`.
 * The parsing is pure (no IO), so the inbox and the tests call the same code. Only the kotlinx-serialization
 * JSON tree API is used.
 */
internal object PromptSuggestionFile {
    /** A suggestion of one chat: the ACP session id it belongs to and the text to put in the input box. */
    data class Suggestion(val sessionId: String, val text: String)

    /**
     * A file dated more than this many milliseconds before or after now is stale or bogus and is ignored. The bridge
     * writes the file as soon as it accepts the suggestion and the watcher polls every 300 ms, so a fresh file is far
     * younger; the margin tolerates a clock that runs a little behind.
     */
    private const val MAX_SKEW_MS = 10_000L

    /** Longest text kept, in characters. */
    private const val MAX_TEXT_CHARS = 4000

    /**
     * Session ids must be canonical UUIDs (8-4-4-4-12 hex digits); anything else, a path for instance, is refused,
     * so a match against the open chats is never made on a partial id.
     */
    private val SESSION_ID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    /**
     * Returns the suggestion in [json], or null when the file is not a JSON object, the session id is not a canonical
     * UUID, the text is blank or not a string, the creation time is missing or not a number, or the creation time is
     * more than 10 s before or after [now] (epoch ms). The text is trimmed and cut to 4000 characters.
     */
    fun parse(json: String, now: Long): Suggestion? {
        val root = try {
            Json.parseToJsonElement(json)
        } catch (_: SerializationException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        val obj = root as? JsonObject ?: return null
        val sessionId = obj.stringField("sessionId")?.takeIf { SESSION_ID.matches(it) } ?: return null
        val text = obj.stringField("text")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val createdAt = (obj["createdAt"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: return null
        // Written as two range checks, not as abs(now - createdAt): the subtraction can overflow for extreme values.
        if (createdAt < now - MAX_SKEW_MS || createdAt > now + MAX_SKEW_MS) return null
        return Suggestion(sessionId, cut(text))
    }

    /** The string value of [key], or null when the key is missing or its value is not a JSON string. */
    private fun JsonObject.stringField(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** Cuts [text] to [MAX_TEXT_CHARS], without leaving half of a surrogate pair at the end. */
    private fun cut(text: String): String {
        if (text.length <= MAX_TEXT_CHARS) return text
        val end = if (text[MAX_TEXT_CHARS - 1].isHighSurrogate()) MAX_TEXT_CHARS - 1 else MAX_TEXT_CHARS
        return text.substring(0, end)
    }
}
