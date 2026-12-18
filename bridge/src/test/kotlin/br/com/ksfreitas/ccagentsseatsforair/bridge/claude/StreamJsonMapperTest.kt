package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import br.com.ksfreitas.ccagentsseatsforair.bridge.i18n.BridgeMessages
import java.nio.file.Path
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

private const val SESSION_ID = "11111111-1111-1111-1111-111111111111"

/** The task_started line of a background task, as claude 2.1.346 prints it. */
private const val TASK_STARTED =
    """{"type":"system","subtype":"task_started","task_id":"b4dl350fc","run_id":"r1","tool_use_id":"toolu_01VL","description":"Run the background probe","is_backgrounded":true,"task_type":"local_bash","uuid":"u2","session_id":"s"}"""

/** The task_updated line that reports the same task as completed. */
private const val TASK_UPDATED =
    """{"type":"system","subtype":"task_updated","task_id":"b4dl350fc","run_id":"r1","patch":{"status":"completed","end_time":1797292932034},"uuid":"u3","session_id":"s"}"""

/** The task_notification line that reports the same task as completed, with its summary and output file. */
private const val TASK_NOTIFICATION =
    """{"type":"system","subtype":"task_notification","task_id":"b4dl350fc","run_id":"r1","tool_use_id":"toolu_01VL","status":"completed","output_file":"C:\\tmp\\b4dl350fc.output","summary":"Background command \"Run the background probe\" completed (exit code 0)","duration_ms":8248,"uuid":"u4","session_id":"s"}"""

class StreamJsonMapperTest {

    @TempDir
    lateinit var cwd: Path

    private val messages = BridgeMessages("en")

    /** Log lines written by the mapper under test. */
    private val logged = mutableListOf<String>()

    private fun mapper() = StreamJsonMapper(ToolCallMapper(cwd, messages), messages) { logged += it }

    /** Reads a fixture; the CWD placeholder becomes the temp directory with '/' separators. */
    private fun fixture(name: String): List<String> {
        val stream = StreamJsonMapperTest::class.java.getResourceAsStream("/streamjson/$name")
            ?: error("missing fixture $name")
        val text = stream.use { it.readBytes().toString(Charsets.UTF_8) }
        val base = cwd.toString().replace('\\', '/')
        return text.lines().filter { it.isNotBlank() }.map { it.replace("CWD", base) }
    }

    /** Expected agent chunk of the given kind. */
    private fun chunk(kind: String, text: String): MapperOutput.Update =
        MapperOutput.Update(
            buildJsonObject {
                put("sessionUpdate", kind)
                put(
                    "content",
                    buildJsonObject {
                        put("type", "text")
                        put("text", text)
                    },
                )
            },
        )

    /** Expected session/prompt usage object for the given input and output tokens; cache counts are 0. */
    private fun promptUsage(input: Long, output: Long): JsonObject = buildJsonObject {
        put("inputTokens", input)
        put("outputTokens", output)
        put("cachedReadTokens", 0L)
        put("cachedWriteTokens", 0L)
        put("totalTokens", input + output)
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.content

    /** The claudeCode object inside the _meta of this update. */
    private fun JsonObject.claudeCode(): JsonObject =
        (this["_meta"] as JsonObject)["claudeCode"] as JsonObject

    private fun MapperOutput.updateObject(): JsonObject = (this as MapperOutput.Update).update

    /** A top-level task_started line of a subagent; is_backgrounded decides whether the task runs in background. */
    private fun taskStarted(taskId: String, backgrounded: Boolean = true): String =
        """{"type":"system","subtype":"task_started","task_id":"$taskId","tool_use_id":"toolu_$taskId","description":"Reply with the word ok","subagent_type":"general-purpose","is_backgrounded":$backgrounded,"spawn_depth":1,"task_type":"local_agent"}"""

    @Test
    fun textTurnStreamsDeltasWithoutRepeatingTheAssistantMessage() {
        val mapper = mapper()
        val outputs = fixture("text-turn.jsonl").flatMap { mapper.map(it) }

        assertEquals(
            listOf(
                chunk("agent_message_chunk", "Hel"),
                chunk("agent_message_chunk", "lo"),
                chunk("agent_thought_chunk", "Let me think about the greeting."),
                MapperOutput.ResultUsage(used = 17L, size = 200_000L, totalCostUsd = 0.0012),
                MapperOutput.TurnEnd("end_turn", null, promptUsage(12L, 5L)),
            ),
            outputs,
        )
        assertEquals(listOf("init model=claude-sonnet-4-5 version=2.1.318"), logged)
    }

    @Test
    fun toolTurnMapsToolCallsResultsPlanAndSubagentTools() {
        val mapper = mapper()
        val lines = fixture("tool-turn.jsonl")
        val outputs = mutableListOf<MapperOutput>()
        val pendingAfterLine = mutableListOf<List<String>>()
        for (line in lines) {
            outputs.addAll(mapper.map(line))
            pendingAfterLine.add(mapper.pendingToolUses().map { it.id })
        }

        assertEquals(9, outputs.size)

        // toolu_1 is pending right after its tool_use line and resolved by its tool_result line.
        val toolUseLine = lines.indexOfFirst { it.contains("\"type\":\"tool_use\",\"id\":\"toolu_1\"") }
        val resultLine = lines.indexOfFirst { it.contains("\"tool_use_id\":\"toolu_1\"") }
        assertEquals(listOf("toolu_1"), pendingAfterLine[toolUseLine])
        assertTrue(pendingAfterLine[resultLine].isEmpty())
        // toolu_sub is a subagent tool with no result in this fixture, so it stays pending.
        assertEquals(listOf("toolu_sub"), mapper.pendingToolUses().map { it.id })

        assertEquals(chunk("agent_message_chunk", "Reading."), outputs[0])

        val readCall = outputs[1].updateObject()
        assertEquals("tool_call", readCall.str("sessionUpdate"))
        assertEquals("toolu_1", readCall.str("toolCallId"))
        assertEquals("read", readCall.str("kind"))
        assertEquals("Read", readCall.claudeCode().str("toolName"))
        assertFalse(readCall.claudeCode().containsKey("parentToolUseId"))

        assertEquals(
            MapperOutput.Update(
                buildJsonObject {
                    put("sessionUpdate", "tool_call_update")
                    put("toolCallId", "toolu_1")
                    put("status", "completed")
                    put("rawOutput", "file text")
                },
            ),
            outputs[2],
        )

        val bashCall = outputs[3].updateObject()
        assertEquals("tool_call", bashCall.str("sessionUpdate"))
        assertEquals("toolu_2", bashCall.str("toolCallId"))
        assertEquals("execute", bashCall.str("kind"))

        assertEquals(
            MapperOutput.Update(
                buildJsonObject {
                    put("sessionUpdate", "tool_call_update")
                    put("toolCallId", "toolu_2")
                    put("status", "completed")
                    putJsonArray("content") {
                        add(
                            buildJsonObject {
                                put("type", "content")
                                put(
                                    "content",
                                    buildJsonObject {
                                        put("type", "text")
                                        put("text", "a.txt")
                                    },
                                )
                            },
                        )
                    }
                    put("rawOutput", "a.txt")
                },
            ),
            outputs[4],
        )

        assertEquals(
            MapperOutput.Update(
                buildJsonObject {
                    put("sessionUpdate", "plan")
                    putJsonArray("entries") {
                        add(
                            buildJsonObject {
                                put("content", "x")
                                put("priority", "medium")
                                put("status", "in_progress")
                            },
                        )
                    }
                },
            ),
            outputs[5],
        )

        // The subagent line contributes its tool_call only; its text is not in the chat.
        val subagentCall = outputs[6].updateObject()
        assertEquals("tool_call", subagentCall.str("sessionUpdate"))
        assertEquals("toolu_sub", subagentCall.str("toolCallId"))
        assertEquals("Bash", subagentCall.claudeCode().str("toolName"))
        assertEquals("toolu_9", subagentCall.claudeCode().str("parentToolUseId"))
        assertFalse(outputs.any { it is MapperOutput.Update && it.update.toString().contains("subagent says hi") })

        assertEquals(MapperOutput.ResultUsage(used = 52L, size = 200_000L, totalCostUsd = 0.004), outputs[7])
        assertEquals(MapperOutput.TurnEnd("end_turn", null, promptUsage(95L, 41L)), outputs[8])
    }

    @Test
    fun repeatedToolUseIdIsEmittedOnce() {
        val mapper = mapper()
        val line = """{"type":"assistant","message":{"id":"msg_dup","content":[{"type":"tool_use","id":"toolu_dup","name":"Bash","input":{"command":"ls"}}]},"parent_tool_use_id":null}"""

        val first = mapper.map(line)
        val second = mapper.map(line)

        assertEquals(1, first.count { it is MapperOutput.Update })
        assertTrue(second.isEmpty())
        assertEquals(listOf("toolu_dup"), mapper.pendingToolUses().map { it.id })
    }

    @Test
    fun errorTurnEndsWithLocalizedErrorText() {
        val mapper = mapper()
        val outputs = fixture("error-turn.jsonl").flatMap { mapper.map(it) }

        assertEquals(2, outputs.size)
        assertEquals(MapperOutput.ResultUsage(used = 0L, size = 200_000L, totalCostUsd = 0.0003), outputs[0])
        val end = outputs[1] as MapperOutput.TurnEnd
        assertEquals("end_turn", end.stopReason)
        assertEquals(messages.get("turn.error", "error_during_execution"), end.errorText)
        assertEquals(promptUsage(12L, 0L), end.promptUsage)
        assertTrue(end.isError)
        assertTrue(end.errorText.orEmpty().contains("error_during_execution"))
    }

    @Test
    fun maxTurnsResultMapsToMaxTurnRequests() {
        val outputs = mapper().map(
            """{"type":"result","subtype":"error_max_turns","is_error":true,"session_id":"$SESSION_ID"}""",
        )

        assertEquals(
            listOf(
                MapperOutput.ResultUsage(used = 0L, size = 200_000L, totalCostUsd = null),
                MapperOutput.TurnEnd("max_turn_requests", null, null, isError = true),
            ),
            outputs,
        )
    }

    @Test
    fun resultWithoutSubtypeReportsLocalizedUnknownErrorInPortuguese() {
        val portuguese = BridgeMessages("pt-BR")
        val mapper = StreamJsonMapper(ToolCallMapper(cwd, portuguese), portuguese) { }

        val outputs = mapper.map("""{"type":"result","is_error":true,"session_id":"$SESSION_ID"}""")

        val end = outputs.filterIsInstance<MapperOutput.TurnEnd>().single()
        assertTrue(end.errorText.orEmpty().contains("erro desconhecido"))
    }

    @Test
    fun longToolResultIsTruncatedTo4000CharactersWithEllipsis() {
        val mapper = mapper()
        mapper.map(
            """{"type":"assistant","message":{"id":"msg_big","content":[{"type":"tool_use","id":"toolu_big","name":"Bash","input":{"command":"ls"}}]},"parent_tool_use_id":null}""",
        )
        val big = "x".repeat(5000)

        val outputs = mapper.map(
            """{"type":"user","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"toolu_big","content":"$big","is_error":false}]},"parent_tool_use_id":null}""",
        )

        val expectedText = "x".repeat(4000) + "\n…"
        assertEquals(
            listOf(
                MapperOutput.Update(
                    buildJsonObject {
                        put("sessionUpdate", "tool_call_update")
                        put("toolCallId", "toolu_big")
                        put("status", "completed")
                        putJsonArray("content") {
                            add(
                                buildJsonObject {
                                    put("type", "content")
                                    put(
                                        "content",
                                        buildJsonObject {
                                            put("type", "text")
                                            put("text", expectedText)
                                        },
                                    )
                                },
                            )
                        }
                        put("rawOutput", big)
                    },
                ),
            ),
            outputs,
        )
    }

    @Test
    fun rawOutputIsSetForEveryToolKindAndCutAt20000Characters() {
        val mapper = mapper()
        mapper.map(
            """{"type":"assistant","message":{"id":"msg_raw","content":[{"type":"tool_use","id":"toolu_read","name":"Read","input":{"file_path":"a.txt"}},{"type":"tool_use","id":"toolu_big","name":"Bash","input":{"command":"ls"}}]},"parent_tool_use_id":null}""",
        )

        val read = mapper.map(
            """{"type":"user","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"toolu_read","content":[{"type":"text","text":"file text"}],"is_error":false}]},"parent_tool_use_id":null}""",
        ).single().updateObject()
        assertEquals("file text", read.str("rawOutput"))
        assertFalse(read.containsKey("content"))

        val big = "y".repeat(25_000)
        val bash = mapper.map(
            """{"type":"user","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"toolu_big","content":"$big","is_error":false}]},"parent_tool_use_id":null}""",
        ).single().updateObject()
        assertEquals("y".repeat(20_000) + "…", bash.str("rawOutput"))
    }

    @Test
    fun invalidJsonReturnsNothingAndLogsOnlyTheType() {
        val mapper = mapper()

        assertEquals(emptyList<MapperOutput>(), mapper.map("not json"))
        assertEquals(listOf("ignored line type=invalid"), logged)
    }

    @Test
    fun subagentToolUseMapsToToolCallWithParentMeta() {
        val mapper = mapper()

        val outputs = mapper.map(
            """{"type":"assistant","message":{"id":"msg_sub","content":[{"type":"text","text":"working"},{"type":"tool_use","id":"toolu_child","name":"Read","input":{"file_path":"a.txt"}}]},"parent_tool_use_id":"toolu_parent"}""",
        )

        assertEquals(1, outputs.size)
        val call = outputs.single().updateObject()
        assertEquals("tool_call", call.str("sessionUpdate"))
        assertEquals("toolu_child", call.str("toolCallId"))
        assertEquals("Read", call.claudeCode().str("toolName"))
        assertEquals("toolu_parent", call.claudeCode().str("parentToolUseId"))
        assertEquals(
            "toolu_parent",
            call.claudeCode().getValue("toolResponse").jsonObject.str("parentToolUseId"),
        )
        assertEquals(listOf("toolu_child"), mapper.pendingToolUses().map { it.id })
    }

    @Test
    fun subagentTextThinkingAndPartialChunksAreDropped() {
        val mapper = mapper()
        val lines = listOf(
            """{"type":"stream_event","event":{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"partial"}},"parent_tool_use_id":"toolu_parent"}""",
            """{"type":"assistant","message":{"id":"msg_sub2","content":[{"type":"thinking","thinking":"hmm"},{"type":"text","text":"done"}]},"parent_tool_use_id":"toolu_parent"}""",
            """{"type":"system","subtype":"init","parent_tool_use_id":"toolu_parent"}""",
            """{"type":"result","subtype":"success","is_error":false,"parent_tool_use_id":"toolu_parent","total_cost_usd":9.0}""",
        )

        assertEquals(emptyList<MapperOutput>(), lines.flatMap { mapper.map(it) })
    }

    @Test
    fun subagentToolResultMapsToUpdateWithParentMeta() {
        val mapper = mapper()
        mapper.map(
            """{"type":"assistant","message":{"id":"msg_c","content":[{"type":"tool_use","id":"toolu_child","name":"Bash","input":{"command":"ls"}}]},"parent_tool_use_id":"toolu_parent"}""",
        )

        val outputs = mapper.map(
            """{"type":"user","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"toolu_child","content":"a.txt","is_error":false}]},"parent_tool_use_id":"toolu_parent"}""",
        )

        val update = outputs.single().updateObject()
        assertEquals("tool_call_update", update.str("sessionUpdate"))
        assertEquals("toolu_child", update.str("toolCallId"))
        assertEquals("completed", update.str("status"))
        assertEquals("a.txt", update.str("rawOutput"))
        assertEquals("toolu_parent", update.claudeCode().str("parentToolUseId"))
        assertEquals(
            "toolu_parent",
            update.claudeCode().getValue("toolResponse").jsonObject.str("parentToolUseId"),
        )
        assertFalse(update.claudeCode().containsKey("toolName"))
        assertTrue(mapper.pendingToolUses().isEmpty())
    }

    @Test
    fun topLevelToolCallCarriesToolNameAndIsAsyncForAgentAndTask() {
        val mapper = mapper()

        val outputs = mapper.map(
            """{"type":"assistant","message":{"id":"msg_t","content":[{"type":"tool_use","id":"toolu_r","name":"Read","input":{"file_path":"a.txt"}},{"type":"tool_use","id":"toolu_a","name":"Agent","input":{"prompt":"x","run_in_background":true}},{"type":"tool_use","id":"toolu_k","name":"Task","input":{"description":"y","run_in_background":false}}]},"parent_tool_use_id":null}""",
        )

        val (read, agent, task) = outputs.map { it.updateObject() }
        assertEquals("Read", read.claudeCode().str("toolName"))
        assertFalse(read.claudeCode().containsKey("parentToolUseId"))
        assertFalse(read.claudeCode().containsKey("isAsync"))
        assertEquals("Agent", agent.claudeCode().str("toolName"))
        assertEquals("true", agent.claudeCode().str("isAsync"))
        assertEquals("Task", task.claudeCode().str("toolName"))
        assertEquals("false", task.claudeCode().str("isAsync"))
    }

    @Test
    fun backgroundedToolCallCarriesJetbrainsAsyncMetaAndKeepsClaudeCodeMeta() {
        val mapper = mapper()

        val outputs = mapper.map(
            """{"type":"assistant","message":{"id":"msg_bg","content":[{"type":"tool_use","id":"toolu_pw","name":"PowerShell","input":{"command":"Start-Sleep 5","run_in_background":true}},{"type":"tool_use","id":"toolu_fg","name":"Bash","input":{"command":"ls","run_in_background":false}}]},"parent_tool_use_id":null}""",
        )

        val (background, foreground) = outputs.map { it.updateObject() }
        assertEquals("PowerShell", background.claudeCode().str("toolName"))
        val asyncMeta = (background["_meta"] as JsonObject)["jetbrains"]!!.jsonObject["air"]!!.jsonObject
            .getValue("asyncTasks").jsonObject
        assertEquals("true", (asyncMeta.getValue("backgrounded") as JsonPrimitive).content)
        assertFalse((foreground["_meta"] as JsonObject).containsKey("jetbrains"))
    }

    @Test
    fun resultReportsContextUsedWindowSizeAndCost() {
        val mapper = mapper()
        mapper.map(
            """{"type":"assistant","message":{"id":"msg_u","content":[{"type":"text","text":"Hi"}],"usage":{"input_tokens":1000,"cache_creation_input_tokens":200,"cache_read_input_tokens":300,"output_tokens":50}},"parent_tool_use_id":null}""",
        )
        // A subagent message does not change the context of the top-level turn.
        mapper.map(
            """{"type":"assistant","message":{"id":"msg_s","content":[{"type":"text","text":"sub"}],"usage":{"input_tokens":5,"output_tokens":5}},"parent_tool_use_id":"toolu_x"}""",
        )

        val outputs = mapper.map(
            """{"type":"result","subtype":"success","is_error":false,"total_cost_usd":0.25,"usage":{"input_tokens":12,"output_tokens":5},"modelUsage":{"claude-opus":{"contextWindow":1000000},"claude-haiku":{"contextWindow":200000}}}""",
        )

        assertEquals(
            listOf(
                MapperOutput.ResultUsage(used = 1550L, size = 1_000_000L, totalCostUsd = 0.25),
                MapperOutput.TurnEnd("end_turn", null, promptUsage(12L, 5L)),
            ),
            outputs,
        )
    }

    @Test
    fun manualCompactReportsThePostCompactSizeNotThePreCompactUsage() {
        val mapper = mapper()
        mapper.map(
            """{"type":"assistant","message":{"id":"msg_pre","role":"assistant","content":[{"type":"text","text":"hi"}],"usage":{"input_tokens":1000,"output_tokens":50,"cache_read_input_tokens":400000,"cache_creation_input_tokens":2000}},"parent_tool_use_id":null,"session_id":"$SESSION_ID"}""",
        )
        val boundary = mapper.map(
            """{"type":"system","subtype":"compact_boundary","session_id":"$SESSION_ID","compact_metadata":{"trigger":"manual","pre_tokens":453000,"post_tokens":8135}}""",
        )

        val outputs = mapper.map(
            """{"type":"result","subtype":"success","is_error":false,"session_id":"$SESSION_ID"}""",
        )

        assertEquals(emptyList<MapperOutput>(), boundary)
        assertEquals(
            listOf(
                MapperOutput.ResultUsage(used = 8135L, size = 200_000L, totalCostUsd = null),
                MapperOutput.TurnEnd("end_turn", null, null),
            ),
            outputs,
        )
    }

    @Test
    fun autoCompactMidTurnKeepsTheUsageOfTheNextAssistantMessage() {
        val mapper = mapper()
        mapper.map(
            """{"type":"system","subtype":"compact_boundary","session_id":"$SESSION_ID","compact_metadata":{"trigger":"auto","pre_tokens":190000,"post_tokens":8135}}""",
        )
        mapper.map(
            """{"type":"assistant","message":{"id":"msg_after","role":"assistant","content":[{"type":"text","text":"hi"}],"usage":{"input_tokens":100,"output_tokens":20,"cache_read_input_tokens":0,"cache_creation_input_tokens":0}},"parent_tool_use_id":null,"session_id":"$SESSION_ID"}""",
        )

        val outputs = mapper.map(
            """{"type":"result","subtype":"success","is_error":false,"session_id":"$SESSION_ID"}""",
        )

        // The context of the new request is its input, cache creation, cache read and output tokens: 100 + 0 + 0 + 20.
        assertEquals(
            listOf(
                MapperOutput.ResultUsage(used = 120L, size = 200_000L, totalCostUsd = null),
                MapperOutput.TurnEnd("end_turn", null, null),
            ),
            outputs,
        )
    }

    @Test
    fun compactBoundaryWithoutPostTokensReportsZeroUsedAndDropsThePreCompactUsage() {
        val mapper = mapper()
        mapper.map(
            """{"type":"assistant","message":{"id":"msg_big","role":"assistant","content":[{"type":"text","text":"hi"}],"usage":{"input_tokens":1000,"output_tokens":50,"cache_read_input_tokens":400000,"cache_creation_input_tokens":2000}},"parent_tool_use_id":null,"session_id":"$SESSION_ID"}""",
        )
        val boundary = mapper.map(
            """{"type":"system","subtype":"compact_boundary","session_id":"$SESSION_ID","compact_metadata":{"trigger":"manual","pre_tokens":453000}}""",
        )

        val outputs = mapper.map(
            """{"type":"result","subtype":"success","is_error":false,"session_id":"$SESSION_ID"}""",
        )

        assertEquals(emptyList<MapperOutput>(), boundary)
        assertEquals(
            listOf(
                MapperOutput.ResultUsage(used = 0L, size = 200_000L, totalCostUsd = null),
                MapperOutput.TurnEnd("end_turn", null, null),
            ),
            outputs,
        )
    }

    @Test
    fun assistantWithoutUsageAfterCompactDropsThePostCompactSize() {
        val mapper = mapper()
        val boundary = mapper.map(
            """{"type":"system","subtype":"compact_boundary","session_id":"$SESSION_ID","compact_metadata":{"trigger":"auto","pre_tokens":190000,"post_tokens":8135}}""",
        )
        // A top-level assistant message is a real request, so the post-compact size no longer applies, even without usage.
        mapper.map(
            """{"type":"assistant","message":{"id":"msg_nousage","role":"assistant","content":[{"type":"text","text":"hi"}]},"parent_tool_use_id":null,"session_id":"$SESSION_ID"}""",
        )

        val outputs = mapper.map(
            """{"type":"result","subtype":"success","is_error":false,"session_id":"$SESSION_ID"}""",
        )

        assertEquals(emptyList<MapperOutput>(), boundary)
        assertEquals(
            listOf(
                MapperOutput.ResultUsage(used = 0L, size = 200_000L, totalCostUsd = null),
                MapperOutput.TurnEnd("end_turn", null, null),
            ),
            outputs,
        )
    }

    @Test
    fun subagentAssistantAfterCompactDoesNotTakeOver() {
        val mapper = mapper()
        val boundary = mapper.map(
            """{"type":"system","subtype":"compact_boundary","session_id":"$SESSION_ID","compact_metadata":{"trigger":"auto","pre_tokens":190000,"post_tokens":8135}}""",
        )
        // A subagent message does not change the context of the top-level turn, so the post-compact size stays.
        mapper.map(
            """{"type":"assistant","message":{"id":"msg_sub_after","role":"assistant","content":[{"type":"text","text":"sub"}],"usage":{"input_tokens":1000,"output_tokens":50,"cache_read_input_tokens":400000,"cache_creation_input_tokens":2000}},"parent_tool_use_id":"toolu_x","session_id":"$SESSION_ID"}""",
        )

        val outputs = mapper.map(
            """{"type":"result","subtype":"success","is_error":false,"session_id":"$SESSION_ID"}""",
        )

        assertEquals(emptyList<MapperOutput>(), boundary)
        assertEquals(
            listOf(
                MapperOutput.ResultUsage(used = 8135L, size = 200_000L, totalCostUsd = null),
                MapperOutput.TurnEnd("end_turn", null, null),
            ),
            outputs,
        )
    }

    @Test
    fun compactBoundaryWithStringPostTokensReportsZeroAndIsLoggedByTrigger() {
        val mapper = mapper()
        val boundary = mapper.map(
            """{"type":"system","subtype":"compact_boundary","session_id":"$SESSION_ID","compact_metadata":{"trigger":"manual","post_tokens":"8135"}}""",
        )

        val outputs = mapper.map(
            """{"type":"result","subtype":"success","is_error":false,"session_id":"$SESSION_ID"}""",
        )

        assertEquals(emptyList<MapperOutput>(), boundary)
        assertEquals(
            listOf(
                MapperOutput.ResultUsage(used = 0L, size = 200_000L, totalCostUsd = null),
                MapperOutput.TurnEnd("end_turn", null, null),
            ),
            outputs,
        )
        // The boundary is logged by its trigger and is not reported as an ignored subtype.
        assertTrue(logged.contains("compact_boundary trigger=manual"))
        assertTrue(logged.none { it.startsWith("ignored system subtype=compact_boundary") })
    }

    @Test
    fun compactBoundaryWithoutMetadataReportsZero() {
        val mapper = mapper()
        val boundary = mapper.map(
            """{"type":"system","subtype":"compact_boundary","session_id":"$SESSION_ID"}""",
        )

        val outputs = mapper.map(
            """{"type":"result","subtype":"success","is_error":false,"session_id":"$SESSION_ID"}""",
        )

        assertEquals(emptyList<MapperOutput>(), boundary)
        assertEquals(
            listOf(
                MapperOutput.ResultUsage(used = 0L, size = 200_000L, totalCostUsd = null),
                MapperOutput.TurnEnd("end_turn", null, null),
            ),
            outputs,
        )
        assertTrue(logged.contains("compact_boundary trigger=unknown"))
    }

    @Test
    fun rateLimitEventMapsToPlanLimitWithResetInSeconds() {
        val mapper = mapper()

        val outputs = mapper.map(
            """{"type":"rate_limit_event","rate_limit_info":{"status":"allowed_warning","rateLimitType":"five_hour","resetsAt":1767225600000,"utilization":0.85}}""",
        )

        assertEquals(
            listOf(MapperOutput.PlanLimit("five_hour", "allowed_warning", 0.85, 1_767_225_600L)),
            outputs,
        )
        assertEquals(listOf("rate_limit_event type=five_hour status=allowed_warning"), logged)
    }

    @Test
    fun rateLimitEventFromSubagentIsHandledAndWithoutTypeIsSkipped() {
        val mapper = mapper()

        val weekly = mapper.map(
            """{"type":"rate_limit_event","parent_tool_use_id":"toolu_x","rate_limit_info":{"status":"rejected","rateLimitType":"seven_day","resetsAt":1767225600}}""",
        )
        val untyped = mapper.map("""{"type":"rate_limit_event","rate_limit_info":{"status":"rejected"}}""")

        assertEquals(listOf(MapperOutput.PlanLimit("seven_day", "rejected", null, 1_767_225_600L)), weekly)
        assertEquals(emptyList<MapperOutput>(), untyped)
        assertEquals(
            listOf(
                "rate_limit_event type=seven_day status=rejected",
                "rate_limit_event type=none status=rejected",
            ),
            logged,
        )
    }

    @Test
    fun rateLimitEventWithUnifiedWindowsMapsEachWindowWithItsOwnFigures() {
        val mapper = mapper()

        val outputs = mapper.map(
            """{"type":"rate_limit_event","rate_limit_info":{"status":"allowed","resetsAt":1797270000,"rateLimitType":"five_hour","overageStatus":"rejected","isUsingOverage":false,"unifiedWindows":{"five_hour":{"utilization":0.01,"resetsAt":1797270000,"status":"allowed"},"seven_day":{"utilization":0.09,"resetsAt":1797638400,"status":"allowed"}}}}""",
        )

        assertEquals(
            listOf(
                MapperOutput.PlanLimit("five_hour", "allowed", 0.01, 1_797_270_000L),
                MapperOutput.PlanLimit("seven_day", "allowed", 0.09, 1_797_638_400L),
            ),
            outputs,
        )
        assertEquals(listOf("rate_limit_event type=five_hour status=allowed"), logged)
    }

    @Test
    fun claudeRateLimitLineWithUnifiedWindowsYieldsOnlyTheTwoWindows() {
        val mapper = mapper()

        val outputs = mapper.map(
            """{"type":"rate_limit_event","rate_limit_info":{"status":"allowed","resetsAt":1797306000,"rateLimitType":"five_hour","overageStatus":"rejected","isUsingOverage":false,"unifiedWindows":{"five_hour":{"utilization":0.05,"resetsAt":1797306000,"status":"allowed"},"seven_day":{"utilization":0.1,"resetsAt":1797638400,"status":"allowed"}}},"uuid":"u1","session_id":"s"}""",
        )

        assertEquals(
            listOf(
                MapperOutput.PlanLimit("five_hour", "allowed", 0.05, 1_797_306_000L),
                MapperOutput.PlanLimit("seven_day", "allowed", 0.1, 1_797_638_400L),
            ),
            outputs,
        )
    }

    @Test
    fun rateLimitEventWithoutTypeMapsOnlyUnifiedWindows() {
        val mapper = mapper()

        val outputs = mapper.map(
            """{"type":"rate_limit_event","rate_limit_info":{"status":"allowed","unifiedWindows":{"five_hour":{"utilization":0.2,"resetsAt":1797270000000,"status":"allowed_warning"}}}}""",
        )

        assertEquals(
            listOf(MapperOutput.PlanLimit("five_hour", "allowed_warning", 0.2, 1_797_270_000L)),
            outputs,
        )
        assertEquals(listOf("rate_limit_event type=none status=allowed"), logged)
    }

    @Test
    fun unifiedWindowWithoutStatusTakesTheTopLevelStatus() {
        val mapper = mapper()

        val outputs = mapper.map(
            """{"type":"rate_limit_event","rate_limit_info":{"status":"rejected","rateLimitType":"five_hour","unifiedWindows":{"seven_day":{"utilization":0.5,"resetsAt":1797638400}}}}""",
        )

        // The top-level window is not sent when unifiedWindows is present; the entry without a status takes "rejected".
        assertEquals(
            listOf(MapperOutput.PlanLimit("seven_day", "rejected", 0.5, 1_797_638_400L)),
            outputs,
        )
        assertEquals(listOf("rate_limit_event type=five_hour status=rejected"), logged)
    }

    @Test
    fun backgroundTaskStartedSpawnsAnAsyncTaskThatCanBeStopped() {
        val mapper = mapper()

        val outputs = mapper.map(TASK_STARTED)

        val spawned = outputs.single().updateObject()
        assertEquals("async_task_spawned", spawned.str("sessionUpdate"))
        assertEquals("b4dl350fc", spawned.str("asyncTaskId"))
        assertEquals("Run the background probe", spawned.str("name"))
        assertEquals("local_bash", spawned.str("taskType"))
        assertEquals("Run the background probe", spawned.str("description"))
        assertEquals("true", spawned.str("canStop"))
        assertEquals("toolu_01VL", spawned.str("toolCallId"))
        assertEquals("true", spawned.str("showInTranscript"))
        assertEquals(1, mapper.activeBackgroundTaskCount())
        assertTrue(mapper.isActiveBackgroundTask("b4dl350fc"))
        assertEquals(listOf("task task_started type=local_bash state=running"), logged)

        // A task id that was spawned already is not spawned again.
        assertEquals(emptyList<MapperOutput>(), mapper.map(TASK_STARTED))
    }

    @Test
    fun foregroundTaskStartedYieldsNothingAndIsNotCounted() {
        val mapper = mapper()

        val outputs = mapper.map(taskStarted("fg1", backgrounded = false))

        assertEquals(emptyList<MapperOutput>(), outputs)
        assertEquals(0, mapper.activeBackgroundTaskCount())
        assertEquals(emptyList<String>(), logged)
    }

    @Test
    fun taskUpdatedAndTaskNotificationOfOneCompletionSendExactlyOneTerminalStateWithItsSummary() {
        val mapper = mapper()

        val outputs = listOf(TASK_STARTED, TASK_UPDATED, TASK_NOTIFICATION).flatMap { mapper.map(it) }

        // task_updated only remembers the terminal state; the task_notification sends it, with the summary.
        val states = outputs.map { it.updateObject() }.filter { it.str("sessionUpdate") == "async_task_state_update" }
        assertEquals(1, states.size)
        val terminal = states.single()
        assertEquals("b4dl350fc", terminal.str("asyncTaskId"))
        assertEquals("completed", terminal.str("state"))
        assertEquals("Background command \"Run the background probe\" completed (exit code 0)", terminal.str("summary"))
        assertEquals("C:\\tmp\\b4dl350fc.output", terminal.str("outputFilePath"))
        assertEquals("toolu_01VL", terminal.str("toolCallId"))
        assertEquals(0, mapper.activeBackgroundTaskCount())
        assertEquals(
            listOf(
                "task task_started type=local_bash state=running",
                "task task_updated type=local_bash state=completed",
                "task task_notification type=local_bash state=completed",
            ),
            logged,
        )
    }

    @Test
    fun taskUpdatedTerminalAloneSendsNothingAndKeepsTheTaskCountedUntilNotified() {
        val mapper = mapper()
        mapper.map(TASK_STARTED)

        assertEquals(emptyList<MapperOutput>(), mapper.map(TASK_UPDATED))

        assertEquals(1, mapper.activeBackgroundTaskCount())
        assertFalse(mapper.isActiveBackgroundTask("b4dl350fc"))
    }

    @Test
    fun backgroundTasksChangedWithoutATaskSettlesItsRememberedTerminalStateWithoutSummary() {
        val mapper = mapper()
        mapper.map(TASK_STARTED)
        mapper.map(TASK_UPDATED)
        val listed = """{"type":"system","subtype":"background_tasks_changed","tasks":[]}"""

        val settled = mapper.map(listed).single().updateObject()

        assertEquals("async_task_state_update", settled.str("sessionUpdate"))
        assertEquals("b4dl350fc", settled.str("asyncTaskId"))
        assertEquals("completed", settled.str("state"))
        assertFalse(settled.containsKey("summary"))
        assertEquals(0, mapper.activeBackgroundTaskCount())
        assertEquals(emptyList<MapperOutput>(), mapper.map(listed))
    }

    @Test
    fun taskNotificationWinsOverARememberedTerminalState() {
        val mapper = mapper()
        mapper.map(TASK_STARTED)
        mapper.map(TASK_UPDATED)

        val update = mapper.map(
            """{"type":"system","subtype":"task_notification","task_id":"b4dl350fc","status":"killed","summary":"Killed"}""",
        ).single().updateObject()

        assertEquals("stopped", update.str("state"))
        assertEquals("Killed", update.str("summary"))
        assertEquals(0, mapper.activeBackgroundTaskCount())
    }

    @Test
    fun failActiveBackgroundTasksUsesTheRememberedTerminalStateOrFailed() {
        val mapper = mapper()
        mapper.map(TASK_STARTED)
        mapper.map(TASK_UPDATED)
        mapper.map(taskStarted("bg7"))

        val settled = mapper.failActiveBackgroundTasks()

        assertEquals(listOf("b4dl350fc", "bg7"), settled.map { it.update.str("asyncTaskId") })
        assertEquals(listOf("completed", "failed"), settled.map { it.update.str("state") })
        assertEquals(0, mapper.activeBackgroundTaskCount())
    }

    @Test
    fun taskNotificationOfAKilledTaskSendsStoppedStateWithItsSummary() {
        val mapper = mapper()
        mapper.map(taskStarted("bg3"))

        val outputs = mapper.map(
            """{"type":"system","subtype":"task_notification","task_id":"bg3","status":"killed","summary":"Killed by the user"}""",
        )

        val update = outputs.single().updateObject()
        assertEquals("async_task_state_update", update.str("sessionUpdate"))
        assertEquals("bg3", update.str("asyncTaskId"))
        assertEquals("stopped", update.str("state"))
        assertEquals("Killed by the user", update.str("summary"))
        assertEquals(0, mapper.activeBackgroundTaskCount())
    }

    @Test
    fun completedTaskNotificationSendsSummaryOutputFileAndToolCallId() {
        val mapper = mapper()
        mapper.map(taskStarted("bg2"))

        val outputs = mapper.map(
            """{"type":"system","subtype":"task_notification","task_id":"bg2","run_id":"r1","tool_use_id":"toolu_bg2","status":"completed","output_file":"out.txt","summary":"ok","summary_is_report":true,"usage":{"total_tokens":20010,"tool_uses":0,"duration_ms":1279}}""",
        )

        val update = outputs.single().updateObject()
        assertEquals("async_task_state_update", update.str("sessionUpdate"))
        assertEquals("bg2", update.str("asyncTaskId"))
        assertEquals("completed", update.str("state"))
        assertEquals("ok", update.str("summary"))
        assertEquals("out.txt", update.str("outputFilePath"))
        assertEquals("toolu_bg2", update.str("toolCallId"))
        assertEquals(0, mapper.activeBackgroundTaskCount())
    }

    @Test
    fun taskNotificationForUnknownIdYieldsNothing() {
        val mapper = mapper()

        val outputs = mapper.map(
            """{"type":"system","subtype":"task_notification","task_id":"nope","status":"completed","summary":"ok"}""",
        )

        assertEquals(emptyList<MapperOutput>(), outputs)
        assertEquals(emptyList<String>(), logged)
    }

    @Test
    fun taskUpdatedRunningIsSentOnlyForAnActiveTask() {
        val mapper = mapper()
        mapper.map(TASK_STARTED)
        val running = """{"type":"system","subtype":"task_updated","task_id":"b4dl350fc","patch":{"status":"running"}}"""

        val update = mapper.map(running).single().updateObject()

        assertEquals("async_task_state_update", update.str("sessionUpdate"))
        assertEquals("running", update.str("state"))
        assertEquals(1, mapper.activeBackgroundTaskCount())
        assertEquals(emptyList<MapperOutput>(), mapper.map(taskStarted("fg1", backgrounded = false)))
        assertEquals(
            emptyList<MapperOutput>(),
            mapper.map("""{"type":"system","subtype":"task_updated","task_id":"fg1","patch":{"status":"running"}}"""),
        )
    }

    @Test
    fun backgroundTasksChangedSpawnsUnknownTasksWithoutToolCallId() {
        val mapper = mapper()
        val changed = """{"type":"system","subtype":"background_tasks_changed","tasks":[{"task_id":"b4dl350fc","run_id":"r1","task_type":"local_bash","description":"Run the background probe","start_time":1797292923793}]}"""

        val spawned = mapper.map(changed).single().updateObject()

        assertEquals("async_task_spawned", spawned.str("sessionUpdate"))
        assertEquals("b4dl350fc", spawned.str("asyncTaskId"))
        assertFalse(spawned.containsKey("toolCallId"))
        assertEquals(emptyList<MapperOutput>(), mapper.map(changed))
        assertEquals(1, mapper.activeBackgroundTaskCount())
        assertEquals(
            listOf("task background_tasks_changed type=local_bash state=running"),
            logged,
        )
    }

    @Test
    fun failPendingToolCallsFailsEachPendingToolUseOnceAndForgetsIt() {
        val mapper = mapper()
        mapper.map(
            """{"type":"assistant","message":{"id":"msg_fail","content":[{"type":"tool_use","id":"toolu_a","name":"Bash","input":{"command":"ls"}},{"type":"tool_use","id":"toolu_b","name":"Read","input":{"file_path":"a.txt"}}]},"parent_tool_use_id":null}""",
        )
        // toolu_b gets its result, so only toolu_a is still pending when the process is gone.
        mapper.map(
            """{"type":"user","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"toolu_b","content":"done","is_error":false}]},"parent_tool_use_id":null}""",
        )

        val failed = mapper.failPendingToolCalls()

        assertEquals(
            listOf(
                buildJsonObject {
                    put("sessionUpdate", "tool_call_update")
                    put("toolCallId", "toolu_a")
                    put("status", "failed")
                },
            ),
            failed,
        )
        assertTrue(mapper.pendingToolUses().isEmpty())
        assertTrue(mapper.failPendingToolCalls().isEmpty())
    }

    @Test
    fun failActiveBackgroundTasksFailsEachActiveTaskAndClearsThem() {
        val mapper = mapper()
        mapper.map(taskStarted("bg4"))
        mapper.map(taskStarted("bg5"))

        val failed = mapper.failActiveBackgroundTasks()

        assertEquals(listOf("bg4", "bg5"), failed.map { it.update.str("asyncTaskId") })
        assertTrue(failed.all { it.update.str("sessionUpdate") == "async_task_state_update" })
        assertTrue(failed.all { it.update.str("state") == "failed" })
        assertEquals(0, mapper.activeBackgroundTaskCount())
        assertTrue(mapper.failActiveBackgroundTasks().isEmpty())
    }

    @Test
    fun ignoredSystemSubtypesAreLoggedBySubtypeAndSilentOnesAreNot() {
        val mapper = mapper()
        val lines = listOf(
            """{"type":"system","subtype":"hook_started","hook_name":"x"}""",
            """{"type":"system","subtype":"thinking_tokens","tokens":42}""",
            """{"type":"system","subtype":"task_summary","summary":"x"}""",
            """{"type":"system","subtype":"post_turn_summary"}""",
        )

        assertEquals(emptyList<MapperOutput>(), lines.flatMap { mapper.map(it) })
        assertEquals(listOf("ignored system subtype=hook_started"), logged)
    }

    @Test
    fun controlResponseIsIgnoredAndLoggedOnlyAsControlResponse() {
        val mapper = mapper()

        val outputs = mapper.map(
            """{"type":"control_response","response":{"subtype":"success","request_id":"r1"}}""",
        )

        assertEquals(emptyList<MapperOutput>(), outputs)
        assertEquals(listOf("control_response"), logged)
    }

    @Test
    fun opensTurnIsTrueOnlyForTopLevelInitAndAssistantLines() {
        val mapper = mapper()

        assertTrue(mapper.opensTurn("""{"type":"system","subtype":"init","model":"m","claude_code_version":"2.1.346"}"""))
        assertTrue(mapper.opensTurn("""{"type":"assistant","message":{"id":"msg_x","content":[]},"parent_tool_use_id":null}"""))
        assertFalse(mapper.opensTurn("""{"type":"assistant","message":{"id":"msg_x","content":[]},"parent_tool_use_id":"toolu_x"}"""))
        assertFalse(mapper.opensTurn(TASK_NOTIFICATION))
        assertFalse(mapper.opensTurn("""{"type":"result","subtype":"success","is_error":false}"""))
        assertFalse(mapper.opensTurn("not json"))
    }

    @Test
    fun backgroundSubtypesWithoutSpawnedTasksYieldNothingAndLogNothing() {
        val mapper = mapper()
        val lines = listOf(
            """{"type":"system","subtype":"task_updated","task_id":"bg6","patch":{"status":"running"}}""",
            """{"type":"system","subtype":"background_tasks_changed"}""",
            """{"type":"system","subtype":"thinking_tokens","tokens":42}""",
        )

        assertEquals(emptyList<MapperOutput>(), lines.flatMap { mapper.map(it) })
        assertEquals(emptyList<String>(), logged)
    }

    @Test
    fun streamedTextBlocksSeparatedByToolUseGetBreakOnlyOnTheSecondBlock() {
        val mapper = mapper()
        val lines = listOf(
            """{"type":"stream_event","event":{"type":"message_start","message":{"id":"msg_brk1","role":"assistant","content":[]}},"parent_tool_use_id":null}""",
            """{"type":"stream_event","event":{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}},"parent_tool_use_id":null}""",
            """{"type":"stream_event","event":{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Fim."}},"parent_tool_use_id":null}""",
            """{"type":"stream_event","event":{"type":"content_block_stop","index":0},"parent_tool_use_id":null}""",
            """{"type":"stream_event","event":{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"toolu_brk1","name":"Read","input":{}}},"parent_tool_use_id":null}""",
            """{"type":"stream_event","event":{"type":"content_block_stop","index":1},"parent_tool_use_id":null}""",
            """{"type":"stream_event","event":{"type":"content_block_start","index":2,"content_block":{"type":"text","text":""}},"parent_tool_use_id":null}""",
            """{"type":"stream_event","event":{"type":"content_block_delta","index":2,"delta":{"type":"text_delta","text":"Antes"}},"parent_tool_use_id":null}""",
        )

        val outputs = lines.flatMap { mapper.map(it) }

        assertEquals(
            listOf(
                chunk("agent_message_chunk", "Fim."),
                chunk("agent_message_chunk", "\n\nAntes"),
            ),
            outputs,
        )
    }

    @Test
    fun firstTextBlockOfTurnGetsNoParagraphBreak() {
        val mapper = mapper()

        val outputs = mapper.map(
            """{"type":"assistant","message":{"id":"msg_first","content":[{"type":"text","text":"Primeiro."}]},"parent_tool_use_id":null}""",
        )

        assertEquals(listOf(chunk("agent_message_chunk", "Primeiro.")), outputs)
    }

    @Test
    fun textBlockAfterTextEndingWithNewlineGetsNoParagraphBreak() {
        val mapper = mapper()
        val lines = listOf(
            """{"type":"stream_event","event":{"type":"message_start","message":{"id":"msg_nl1","role":"assistant","content":[]}},"parent_tool_use_id":null}""",
            """{"type":"stream_event","event":{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}},"parent_tool_use_id":null}""",
            """{"type":"stream_event","event":{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Linha.\n"}},"parent_tool_use_id":null}""",
            """{"type":"stream_event","event":{"type":"content_block_stop","index":0},"parent_tool_use_id":null}""",
            """{"type":"stream_event","event":{"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}},"parent_tool_use_id":null}""",
            """{"type":"stream_event","event":{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"Depois"}},"parent_tool_use_id":null}""",
        )

        val outputs = lines.flatMap { mapper.map(it) }

        assertEquals(
            listOf(
                chunk("agent_message_chunk", "Linha.\n"),
                chunk("agent_message_chunk", "Depois"),
            ),
            outputs,
        )
    }

    @Test
    fun nonStreamedTextBlocksGetBreakFromTheSecondOn() {
        val mapper = mapper()

        val first = mapper.map(
            """{"type":"assistant","message":{"id":"msg_n1","content":[{"type":"text","text":"Fim."}]},"parent_tool_use_id":null}""",
        )
        val second = mapper.map(
            """{"type":"assistant","message":{"id":"msg_n2","content":[{"type":"text","text":"Antes"}]},"parent_tool_use_id":null}""",
        )

        assertEquals(listOf(chunk("agent_message_chunk", "Fim.")), first)
        assertEquals(listOf(chunk("agent_message_chunk", "\n\nAntes")), second)
    }

    @Test
    fun startTurnResetsTextStateSoTheFirstTextOfTheNextTurnHasNoBreak() {
        val mapper = mapper()
        val turnOne = listOf(
            """{"type":"stream_event","event":{"type":"message_start","message":{"id":"msg_r1","role":"assistant","content":[]}},"parent_tool_use_id":null}""",
            """{"type":"stream_event","event":{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}},"parent_tool_use_id":null}""",
            """{"type":"stream_event","event":{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Fim."}},"parent_tool_use_id":null}""",
            """{"type":"stream_event","event":{"type":"message_start","message":{"id":"msg_r2","role":"assistant","content":[]}},"parent_tool_use_id":null}""",
        )
        assertEquals(listOf(chunk("agent_message_chunk", "Fim.")), turnOne.flatMap { mapper.map(it) })

        mapper.startTurn()
        val outputs = mapper.map(
            """{"type":"assistant","message":{"id":"msg_r3","content":[{"type":"text","text":"Início."}]},"parent_tool_use_id":null}""",
        )

        assertEquals(listOf(chunk("agent_message_chunk", "Início.")), outputs)
    }

    @Test
    fun promptSuggestionMapsToPromptSuggestionOutput() {
        val outputs = mapper().map(
            """{"type":"prompt_suggestion","suggestion":"Run the tests","uuid":"u","session_id":"s"}""",
        )

        assertEquals(listOf(MapperOutput.PromptSuggestion("Run the tests")), outputs)
    }

    @Test
    fun blankPromptSuggestionYieldsNothingAndLogsOnlyThat() {
        val mapper = mapper()

        val outputs = mapper.map(
            """{"type":"prompt_suggestion","suggestion":"   ","uuid":"u","session_id":"s"}""",
        )

        assertEquals(emptyList<MapperOutput>(), outputs)
        assertEquals(listOf("prompt_suggestion without text"), logged)
    }

    @Test
    fun promptSuggestionFallsBackToTheTextField() {
        val outputs = mapper().map("""{"type":"prompt_suggestion","text":"x"}""")

        assertEquals(listOf(MapperOutput.PromptSuggestion("x")), outputs)
    }

    @Test
    fun longPromptSuggestionIsCutTo4000Characters() {
        val outputs = mapper().map(
            """{"type":"prompt_suggestion","suggestion":"${"x".repeat(5000)}","uuid":"u","session_id":"s"}""",
        )

        assertEquals(listOf(MapperOutput.PromptSuggestion("x".repeat(4000))), outputs)
    }

    @Test
    fun promptSuggestionIsTrimmed() {
        val outputs = mapper().map(
            """{"type":"prompt_suggestion","suggestion":"  Run the tests  ","uuid":"u","session_id":"s"}""",
        )

        assertEquals(listOf(MapperOutput.PromptSuggestion("Run the tests")), outputs)
    }

    @Test
    fun longPromptSuggestionIsNotCutInsideASurrogatePair() {
        // The 4000-character cut would end on the high surrogate at index 3999, so that char is dropped with the cut.
        val text = "x".repeat(3999) + "😀"
        val outputs = mapper().map(
            """{"type":"prompt_suggestion","suggestion":"$text","uuid":"u","session_id":"s"}""",
        )

        assertEquals(listOf(MapperOutput.PromptSuggestion("x".repeat(3999))), outputs)
    }
}
