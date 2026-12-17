package br.com.ksfreitas.ccagentsseatsforair.air

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PromptSuggestionFileTest {
    private val now = 1_800_000_000_000L

    /** A suggestion file as the bridge writes it, built through the JSON tree API. */
    private fun file(
        sessionId: String? = SESSION_ID,
        text: String? = "Run the tests",
        createdAt: Long? = now,
    ): String = buildJsonObject {
        sessionId?.let { put("sessionId", it) }
        text?.let { put("text", it) }
        createdAt?.let { put("createdAt", it) }
    }.toString()

    @Test
    fun validFileGivesTheSuggestion() {
        val suggestion = PromptSuggestionFile.parse(file(), now)
        assertEquals(PromptSuggestionFile.Suggestion(SESSION_ID, "Run the tests"), suggestion)
    }

    @Test
    fun invalidJsonIsRefused() {
        assertNull(PromptSuggestionFile.parse("{not json", now))
    }

    @Test
    fun arrayRootIsRefused() {
        assertNull(PromptSuggestionFile.parse("[1, 2]", now))
    }

    @Test
    fun badSessionIdIsRefused() {
        assertNull(PromptSuggestionFile.parse(file(sessionId = "../x"), now))
    }

    @Test
    fun sessionIdThatIsNotAUuidIsRefused() {
        assertNull(PromptSuggestionFile.parse(file(sessionId = "abc"), now))
    }

    @Test
    fun blankTextIsRefused() {
        assertNull(PromptSuggestionFile.parse(file(text = "   "), now))
    }

    @Test
    fun missingCreatedAtIsRefused() {
        assertNull(PromptSuggestionFile.parse(file(createdAt = null), now))
    }

    @Test
    fun stringCreatedAtIsRefused() {
        val json = buildJsonObject {
            put("sessionId", SESSION_ID)
            put("text", "Run the tests")
            put("createdAt", JsonPrimitive(now.toString()))
        }.toString()
        assertNull(PromptSuggestionFile.parse(json, now))
    }

    @Test
    fun nonStringTextIsRefused() {
        val json = buildJsonObject {
            put("sessionId", SESSION_ID)
            put("text", JsonPrimitive(42))
            put("createdAt", now)
        }.toString()
        assertNull(PromptSuggestionFile.parse(json, now))
    }

    @Test
    fun nineSecondsOldIsAccepted() {
        assertEquals(
            PromptSuggestionFile.Suggestion(SESSION_ID, "Run the tests"),
            PromptSuggestionFile.parse(file(createdAt = now - 9_000), now),
        )
    }

    @Test
    fun elevenSecondsOldIsRefused() {
        assertNull(PromptSuggestionFile.parse(file(createdAt = now - 11_000), now))
    }

    @Test
    fun elevenSecondsInTheFutureIsRefused() {
        assertNull(PromptSuggestionFile.parse(file(createdAt = now + 11_000), now))
    }

    @Test
    fun longTextIsCutToFourThousandChars() {
        val suggestion = PromptSuggestionFile.parse(file(text = "a".repeat(5000)), now)
        assertEquals(4000, suggestion?.text?.length)
    }

    @Test
    fun textIsTrimmed() {
        val suggestion = PromptSuggestionFile.parse(file(text = "  hello  "), now)
        assertEquals("hello", suggestion?.text)
    }

    private companion object {
        /** A canonical UUID session id, as a valid suggestion file carries it. */
        const val SESSION_ID = "3f2504e0-4f89-41d3-9a0c-0305e82c3301"
    }
}
