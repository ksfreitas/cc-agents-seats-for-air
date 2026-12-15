package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import br.com.ksfreitas.ccagentsseatsforair.bridge.i18n.BridgeMessages
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class TranscriptReplayTest {

    @TempDir
    lateinit var cwd: Path

    private val messages = BridgeMessages("en")

    /** Writes [lines] as a transcript file and returns the replay updates of it. */
    private fun replay(vararg lines: String): List<JsonObject> {
        val file = cwd.resolve("transcript.jsonl")
        Files.write(file, lines.toList(), StandardCharsets.UTF_8)
        return TranscriptReplay(cwd, messages).updates(file)
    }

    /** Expected update of the given kind that carries one text content block. */
    private fun chunk(kind: String, text: String): JsonObject = buildJsonObject {
        put("sessionUpdate", kind)
        put(
            "content",
            buildJsonObject {
                put("type", "text")
                put("text", text)
            },
        )
    }

    /** String value of [key], or null when it is missing or not a string. */
    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.content

    @Test
    fun promptAndAssistantTextAreReplayedInOrder() {
        val updates = replay(
            """{"type":"user","message":{"role":"user","content":"hello"}}""",
            """{"type":"assistant","message":{"id":"m1","role":"assistant","content":[{"type":"text","text":"Hi"}]}}""",
        )

        assertEquals(
            listOf(
                chunk("user_message_chunk", "hello"),
                chunk("agent_message_chunk", "Hi"),
            ),
            updates,
        )
    }

    @Test
    fun toolUseAndItsResultAreReplayedAsToolCallAndCompletedUpdate() {
        val updates = replay(
            """{"type":"assistant","message":{"id":"m2","role":"assistant","content":[{"type":"tool_use","id":"t1","name":"Bash","input":{"command":"ls"}}]}}""",
            """{"type":"user","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"t1","content":"out"}]}}""",
        )

        assertEquals(2, updates.size)
        assertEquals("tool_call", updates[0].str("sessionUpdate"))
        assertEquals("t1", updates[0].str("toolCallId"))
        assertEquals("tool_call_update", updates[1].str("sessionUpdate"))
        assertEquals("t1", updates[1].str("toolCallId"))
        assertEquals("completed", updates[1].str("status"))
    }

    @Test
    fun sidechainMetaTagAndInvalidLinesAreSkipped() {
        val updates = replay(
            """{"type":"user","isSidechain":true,"message":{"role":"user","content":"subagent prompt"}}""",
            """{"type":"assistant","isSidechain":true,"message":{"id":"s1","role":"assistant","content":[{"type":"text","text":"subagent answer"}]}}""",
            """{"type":"user","isMeta":true,"message":{"role":"user","content":"meta text"}}""",
            """{"type":"user","message":{"role":"user","content":"<ide_selection>x</ide_selection>"}}""",
            "{not json",
            "   ",
            """{"type":"user","message":{"role":"user","content":"hello"}}""",
            """{"type":"assistant","message":{"id":"m1","role":"assistant","content":[{"type":"text","text":"Hi"}]}}""",
        )

        assertEquals(
            listOf(
                chunk("user_message_chunk", "hello"),
                chunk("agent_message_chunk", "Hi"),
            ),
            updates,
        )
    }

    @Test
    fun replayedWriteDoesNotReadTheFileAsItIsToday() {
        Files.writeString(cwd.resolve("notes.txt"), "today content")

        val updates = replay(
            """{"type":"assistant","message":{"id":"m3","role":"assistant","content":[{"type":"tool_use","id":"t2","name":"Write","input":{"file_path":"notes.txt","content":"new content"}}]}}""",
        )

        val diff = updates.first().getValue("content").jsonArray.single().jsonObject
        assertEquals(JsonNull, diff.getValue("oldText"))
        assertEquals("new content", diff.str("newText"))
    }

    @Test
    fun slashCommandLineReplaysAsItsCommandPrompt() {
        val updates = replay(
            """{"type":"user","message":{"role":"user","content":"<command-message>ks-codereview is running…</command-message>\n<command-name>/ks-codereview</command-name>\n<command-args>SGM 123 --target x</command-args>"}}""",
        )

        assertEquals(listOf(chunk("user_message_chunk", "/ks-codereview SGM 123 --target x")), updates)
    }
}
