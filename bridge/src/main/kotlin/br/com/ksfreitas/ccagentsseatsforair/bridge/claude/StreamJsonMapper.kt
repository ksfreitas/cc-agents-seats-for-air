package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import br.com.ksfreitas.ccagentsseatsforair.bridge.i18n.BridgeMessages
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** One item produced by [StreamJsonMapper.map], in the order it must reach the client. */
sealed interface MapperOutput {
    /** Inner session/update object (has "sessionUpdate"). */
    data class Update(val update: JsonObject) : MapperOutput

    /**
     * End of the turn; errorText (already localized) is shown to the user as an agent message before ending.
     * promptUsage is the usage of the result in the shape of the session/prompt response, or null.
     * isError is true when the result reports an error: a subtype other than success, or is_error set.
     */
    data class TurnEnd(
        val stopReason: String,
        val errorText: String?,
        val promptUsage: JsonObject? = null,
        val isError: Boolean = false,
    ) : MapperOutput

    /**
     * Context and cost figures of a top-level result, sent as usage_update before the turn ends.
     * totalCostUsd is claude's cumulative cost for its process, or null when the result reports none.
     */
    data class ResultUsage(val used: Long, val size: Long, val totalCostUsd: Double?) : MapperOutput

    /**
     * One plan-limit window from a rate_limit_event. resetsAtEpochSeconds is null when claude sent no reset time.
     * utilization is as claude reports it (a fraction or a percentage).
     */
    data class PlanLimit(
        val type: String,
        val status: String,
        val utilization: Double?,
        val resetsAtEpochSeconds: Long?,
    ) : MapperOutput

    /** A predicted next user prompt, sent by claude after a turn when --prompt-suggestions is on. */
    data class PromptSuggestion(val text: String) : MapperOutput
}

/** A tool_use announced as tool_call that has not received its tool_result yet. */
data class PendingToolUse(val id: String, val name: String, val input: JsonObject)

/** Tool result text is cut to this many characters before it is sent. */
private const val MAX_RESULT_CHARS = 4000

/** rawOutput of a tool_call_update is cut to this many characters before it is sent. */
private const val MAX_RAW_OUTPUT_CHARS = 20_000

/** A prompt suggestion is cut to this many characters before it is sent. */
private const val MAX_SUGGESTION_CHARS = 4000

/**
 * [text] cut to MAX_SUGGESTION_CHARS. A cut that would end on a high surrogate drops that char too,
 * so a surrogate pair is never split and the text stays valid UTF-16.
 */
private fun cutSuggestion(text: String): String {
    if (text.length <= MAX_SUGGESTION_CHARS) return text
    var end = MAX_SUGGESTION_CHARS
    if (Character.isHighSurrogate(text[end - 1])) end -= 1
    return text.substring(0, end)
}

/** Context window reported for a result whose modelUsage names no contextWindow. */
private const val DEFAULT_CONTEXT_WINDOW = 200_000L

/** A rate_limit_event reset above this value is in milliseconds, not in seconds. */
private const val MILLIS_THRESHOLD = 100_000_000_000L

/** Only these tool kinds send the text of their tool_result to the client. */
private val RESULT_TEXT_KINDS = setOf("execute", "search", "fetch", "think", "other")

/** Usage fields that make up the context of a request; their sum is usage_update.used. */
private val CONTEXT_FIELDS = listOf(
    "input_tokens",
    "cache_creation_input_tokens",
    "cache_read_input_tokens",
    "output_tokens",
)

/** Async task states that end a task. A terminal state is sent once per task. */
private val TERMINAL_STATES = setOf("completed", "failed", "stopped")

/** system subtypes that are dropped without a log line. */
private val SILENT_SYSTEM_SUBTYPES = setOf("thinking_tokens", "task_summary", "post_turn_summary")

/**
 * Maps the stream-json lines printed by `claude -p` to ACP session/update objects, turn ends and
 * usage figures. Subagent lines (non-null parent_tool_use_id) keep only their tool_use and tool_result
 * blocks, so that their tools show in the chat while their text stays out of it.
 * Background tasks are mapped to async task updates (async_task_spawned and async_task_state_update).
 * Every public method runs under the same lock.
 */
class StreamJsonMapper(
    private val tools: ToolCallMapper,
    private val messages: BridgeMessages,
    private val log: (String) -> Unit = {},
) {
    private val lock = Any()

    /** Message ids announced by message_start in the current turn. */
    private val streamedIds = HashSet<String>()

    /** Every tool_use id seen in this mapper's lifetime; a repeated id is emitted once. */
    private val seenToolUseIds = HashSet<String>()

    /** Tool uses waiting for their tool_result, keyed by id in arrival order. */
    private val pending = LinkedHashMap<String, PendingToolUse>()

    /**
     * Usage of the last top-level assistant message; the next result reports the context from it.
     * A compact_boundary clears it.
     */
    private var lastAssistantUsage: JsonObject? = null

    /** Context size that claude reports right after a compaction; used until the next top-level assistant message. */
    private var postCompactTokens: Long? = null

    /** Background tasks spawned whose terminal update is not sent yet, as task_id to task type, in arrival order. */
    private val asyncTasks = LinkedHashMap<String, String>()

    /**
     * Terminal state seen in task_updated for a task in asyncTasks. Its terminal update waits for the task_notification
     * (which carries the summary), or for a fallback that settles the task.
     */
    private val rememberedTerminal = LinkedHashMap<String, String>()

    /** Every task_id spawned in this mapper's lifetime; a repeated id is never spawned again. */
    private val spawnedTaskIds = HashSet<String>()

    /** True once a text chunk was sent in the current turn. */
    private var textEmitted = false

    /** Whether the text chunk sent last in the current turn ends with whitespace. */
    private var lastTextEndsWithWhitespace = false

    /** Set when a new text block starts after text was sent; the first text delta of that block gets the break. */
    private var breakPending = false

    /** Maps one stdout line. Never throws: invalid/unknown lines are logged (type only) and return emptyList(). */
    fun map(line: String): List<MapperOutput> = synchronized(lock) { mapLocked(line) }

    /** Tool uses announced as tool_call that have not received a tool_result yet, oldest first. Thread-safe. */
    fun pendingToolUses(): List<PendingToolUse> = synchronized(lock) { pending.values.toList() }

    /**
     * For a process that is gone and will send no tool_result: one tool_call_update with status "failed" per pending tool
     * use, oldest first, in the shape that toolResult uses. Then every pending tool use is forgotten. Thread-safe.
     */
    fun failPendingToolCalls(): List<JsonObject> = synchronized(lock) {
        val failed = pending.keys.map { toolUseId ->
            buildJsonObject {
                put("sessionUpdate", "tool_call_update")
                put("toolCallId", toolUseId)
                put("status", "failed")
            }
        }
        pending.clear()
        failed
    }

    /** Clears per-turn state (streamed message ids and the text state). Pending tool uses are kept. */
    fun startTurn() {
        synchronized(lock) {
            streamedIds.clear()
            textEmitted = false
            lastTextEndsWithWhitespace = false
            breakPending = false
        }
    }

    /**
     * Background tasks that were spawned and whose terminal update is not sent yet. A task with a remembered terminal
     * state still counts until its update is sent, so the claude process is kept while it is pending. Thread-safe.
     */
    fun activeBackgroundTaskCount(): Int = synchronized(lock) { asyncTasks.size }

    /** True when [taskId] is a background task that is not in a terminal state yet. Thread-safe. */
    fun isActiveBackgroundTask(taskId: String): Boolean = synchronized(lock) {
        asyncTasks.containsKey(taskId) && !rememberedTerminal.containsKey(taskId)
    }

    /**
     * Settles every active background task, oldest first, then forgets them all: a task with a remembered terminal
     * state gets that state, every other task gets "failed". Returns an empty list when none is active. Thread-safe.
     */
    fun failActiveBackgroundTasks(): List<MapperOutput.Update> = synchronized(lock) {
        val failed = asyncTasks.keys.map { taskId ->
            MapperOutput.Update(stateObject(taskId, rememberedTerminal[taskId] ?: "failed", null, null, null))
        }
        asyncTasks.clear()
        rememberedTerminal.clear()
        failed
    }

    /**
     * True for a top-level system/init or assistant line, the lines with which claude starts a turn on its own
     * (after a background task finished). Reads no state, so it needs no lock. An invalid line is false.
     */
    fun opensTurn(line: String): Boolean {
        val root = parse(line) as? JsonObject ?: return false
        if (root.stringField("parent_tool_use_id") != null) return false
        return when (root.stringField("type")) {
            "assistant" -> true
            "system" -> root.stringField("subtype") == "init"
            else -> false
        }
    }

    private fun mapLocked(line: String): List<MapperOutput> {
        val root = parse(line) as? JsonObject
        if (root == null) {
            logIgnored(null)
            return emptyList()
        }
        val type = root.stringField("type")
        if (type == "rate_limit_event") return mapRateLimit(root)
        val parent = root.stringField("parent_tool_use_id")
        if (parent != null) return mapSubagent(type, root, parent)
        return when (type) {
            "system" -> mapSystem(root)
            "stream_event" -> mapStreamEvent(root)
            "assistant" -> mapAssistant(root, parent = null)
            "user" -> mapUser(root, parent = null)
            "result" -> mapResult(root)
            "control_response" -> {
                // Claude's answer to a control_request written by the bridge; nothing in it is shown.
                log("control_response")
                emptyList()
            }
            "prompt_suggestion" -> mapPromptSuggestion(root)
            else -> {
                logIgnored(type)
                emptyList()
            }
        }
    }

    /**
     * A subagent line maps only its assistant tool_use blocks and its user tool_result blocks. Its text,
     * thinking and partial chunks, and its system and result lines, are dropped.
     */
    private fun mapSubagent(type: String?, root: JsonObject, parent: String): List<MapperOutput> = when (type) {
        "assistant" -> mapAssistant(root, parent)
        "user" -> mapUser(root, parent)
        else -> emptyList()
    }

    /** Parses one line; null when it is not valid JSON. */
    private fun parse(line: String): JsonElement? =
        try {
            Json.parseToJsonElement(line)
        } catch (_: Exception) {
            null
        }

    /**
     * system/init is logged with model and version. The background task subtypes are mapped to async task updates.
     * compact_boundary resets the context figures: post_tokens is the context used until the next top-level assistant
     * message, so a result that follows a compaction does not report the size from before it.
     * Other subtypes are ignored; the ones in SILENT_SYSTEM_SUBTYPES are dropped silently, the rest are logged by subtype.
     */
    private fun mapSystem(root: JsonObject): List<MapperOutput> {
        return when (val subtype = root.stringField("subtype")) {
            "init" -> {
                val model = root.stringField("model") ?: "unknown"
                val version = root.stringField("claude_code_version") ?: "unknown"
                log("init model=$model version=$version")
                emptyList()
            }
            "task_started" -> taskStarted(root)
            "task_updated" -> taskUpdated(root)
            "task_notification" -> taskNotification(root)
            "background_tasks_changed" -> backgroundTasksChanged(root)
            "compact_boundary" -> {
                val metadata = root["compact_metadata"] as? JsonObject
                postCompactTokens = metadata?.number("post_tokens")?.toLong()
                lastAssistantUsage = null
                log("compact_boundary trigger=${metadata?.stringField("trigger") ?: "unknown"}")
                emptyList()
            }
            else -> {
                if (subtype == null || subtype !in SILENT_SYSTEM_SUBTYPES) {
                    log("ignored system subtype=${subtype ?: "none"}")
                }
                emptyList()
            }
        }
    }

    /** task_started of a background task spawns it. A foreground task (is_backgrounded false) is not shown. */
    private fun taskStarted(root: JsonObject): List<MapperOutput> {
        val taskId = root.stringField("task_id") ?: return emptyList()
        val backgrounded = (root["is_backgrounded"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true
        if (!backgrounded) return emptyList()
        return spawnTask(
            taskId = taskId,
            taskType = root.stringField("task_type"),
            description = root.stringField("description"),
            toolUseId = root.stringField("tool_use_id"),
            event = "task_started",
        )
    }

    /**
     * background_tasks_changed lists the background tasks of claude. A task with a remembered terminal state that the
     * list no longer names is settled now with that state and no summary. Each listed task that was not spawned yet is
     * spawned, without a tool call id; a listed task that is known already is ignored.
     */
    private fun backgroundTasksChanged(root: JsonObject): List<MapperOutput> {
        val listed = root.objectsField("tasks")
        val listedIds = listed.mapNotNull { it.stringField("task_id") }.toSet()
        val out = mutableListOf<MapperOutput>()
        for ((taskId, state) in rememberedTerminal.filterKeys { it !in listedIds }) {
            val type = asyncTasks[taskId] ?: "task"
            log("task background_tasks_changed type=$type state=$state")
            forget(taskId)
            out.add(MapperOutput.Update(stateObject(taskId, state, null, null, null)))
        }
        for (task in listed) {
            val taskId = task.stringField("task_id") ?: continue
            out.addAll(
                spawnTask(
                    taskId = taskId,
                    taskType = task.stringField("task_type"),
                    description = task.stringField("description"),
                    toolUseId = null,
                    event = "background_tasks_changed",
                ),
            )
        }
        return out
    }

    /**
     * Spawns the background task [taskId] once, as async_task_spawned: it is named by its description (or its type),
     * can be stopped, and is shown in the transcript. A task id that was spawned before yields nothing.
     */
    private fun spawnTask(
        taskId: String,
        taskType: String?,
        description: String?,
        toolUseId: String?,
        event: String,
    ): List<MapperOutput> {
        if (!spawnedTaskIds.add(taskId)) return emptyList()
        val type = taskType ?: "task"
        asyncTasks[taskId] = type
        log("task $event type=$type state=running")
        val spawned = buildJsonObject {
            put("sessionUpdate", "async_task_spawned")
            put("asyncTaskId", taskId)
            put("name", description ?: type)
            put("taskType", type)
            put("description", description ?: "")
            put("canStop", true)
            if (toolUseId != null) put("toolCallId", toolUseId)
            put("showInTranscript", true)
        }
        return listOf(MapperOutput.Update(spawned))
    }

    /**
     * task_updated with a patch status: the new state of an active background task. A running state is sent as it is.
     * A terminal state is only remembered: the task_notification of the same completion sends it with the summary, and
     * a fallback settles it when no notification comes. Other lines yield nothing.
     */
    private fun taskUpdated(root: JsonObject): List<MapperOutput> {
        val taskId = root.stringField("task_id") ?: return emptyList()
        val type = asyncTasks[taskId] ?: return emptyList()
        val state = stateOf((root["patch"] as? JsonObject)?.stringField("status")) ?: return emptyList()
        log("task task_updated type=$type state=$state")
        if (state in TERMINAL_STATES) {
            rememberedTerminal[taskId] = state
            return emptyList()
        }
        // A task that already has a terminal state is not moved back to a running one.
        if (rememberedTerminal.containsKey(taskId)) return emptyList()
        return listOf(MapperOutput.Update(stateObject(taskId, state, null, null, null)))
    }

    /**
     * task_notification of a background task: its state, with the summary, the output file and the tool call id. It is
     * the terminal update of the task, so it wins over a state remembered from task_updated. A task that already got its
     * terminal update, or was never spawned, yields nothing.
     */
    private fun taskNotification(root: JsonObject): List<MapperOutput> {
        val taskId = root.stringField("task_id") ?: return emptyList()
        val type = asyncTasks[taskId] ?: return emptyList()
        val state = stateOf(root.stringField("status")) ?: return emptyList()
        log("task task_notification type=$type state=$state")
        if (state in TERMINAL_STATES) forget(taskId)
        return listOf(
            MapperOutput.Update(
                stateObject(
                    taskId,
                    state,
                    root.stringField("summary"),
                    root.stringField("output_file"),
                    root.stringField("tool_use_id"),
                ),
            ),
        )
    }

    /** Forgets a task whose terminal update was sent or settled, so it is no longer active. Caller holds [lock]. */
    private fun forget(taskId: String) {
        asyncTasks.remove(taskId)
        rememberedTerminal.remove(taskId)
    }

    /** The inner async_task_state_update object; null fields are left out. */
    private fun stateObject(
        taskId: String,
        state: String,
        summary: String?,
        outputFile: String?,
        toolUseId: String?,
    ): JsonObject = buildJsonObject {
        put("sessionUpdate", "async_task_state_update")
        put("asyncTaskId", taskId)
        put("state", state)
        if (summary != null) put("summary", summary)
        if (outputFile != null) put("outputFilePath", outputFile)
        if (toolUseId != null) put("toolCallId", toolUseId)
    }

    /**
     * message_start marks a message as streamed; text and thinking deltas become chunks. A message_start, or a
     * text content_block_start, after text was sent in the turn starts a new text block, so its first text
     * gets a paragraph break before it.
     */
    private fun mapStreamEvent(root: JsonObject): List<MapperOutput> {
        val event = root["event"] as? JsonObject ?: return emptyList()
        return when (event.stringField("type")) {
            "message_start" -> {
                val id = (event["message"] as? JsonObject)?.stringField("id")
                if (id != null) streamedIds.add(id)
                if (textEmitted) breakPending = true
                emptyList()
            }
            "content_block_start" -> {
                val block = event["content_block"] as? JsonObject
                if (block?.stringField("type") == "text" && textEmitted) breakPending = true
                emptyList()
            }
            "content_block_delta" -> mapDelta(event["delta"] as? JsonObject)
            else -> emptyList()
        }
    }

    /** text_delta and thinking_delta become agent chunks; other deltas are ignored. */
    private fun mapDelta(delta: JsonObject?): List<MapperOutput> {
        if (delta == null) return emptyList()
        return when (delta.stringField("type")) {
            "text_delta" -> {
                val text = delta.stringField("text")
                // Only the first non-empty delta of a new text block carries the pending break.
                val newBlock = breakPending && !text.isNullOrEmpty()
                if (newBlock) breakPending = false
                textChunk(text, newBlock)
            }
            "thinking_delta" -> chunkOf("agent_thought_chunk", delta.stringField("thinking"))
            else -> emptyList()
        }
    }

    /**
     * Assistant message. A top-level message maps its text and thinking blocks when they were not streamed.
     * Both levels map tool_use blocks. A top-level message also sets the usage that the next result reports.
     * A top-level message also drops the post-compact size (`postCompactTokens`), so the two are never both set.
     */
    private fun mapAssistant(root: JsonObject, parent: String?): List<MapperOutput> {
        val message = root["message"] as? JsonObject ?: return emptyList()
        if (parent == null) {
            lastAssistantUsage = message["usage"] as? JsonObject
            // A real request now measures the context, so the post-compact size no longer applies.
            postCompactTokens = null
        }
        val streamed = message.stringField("id")?.let { streamedIds.contains(it) } == true
        val out = mutableListOf<MapperOutput>()
        for (block in message.objectsField("content")) {
            when (block.stringField("type")) {
                "text" -> {
                    if (parent == null && !streamed) {
                        // A text block of a message that was not streamed is always a new block.
                        out.addAll(textChunk(block.stringField("text"), newBlock = true))
                    }
                }
                "thinking" -> {
                    if (parent == null && !streamed) {
                        out.addAll(chunkOf("agent_thought_chunk", block.stringField("thinking")))
                    }
                }
                "tool_use" -> out.addAll(toolUse(block, parent))
            }
        }
        return out
    }

    /**
     * First sighting of a tool_use id: maps it and records it as pending when it becomes a tool_call.
     * [parent] is the parent_tool_use_id of a subagent line, or null for a top-level one. A top-level tool_call
     * with run_in_background set is marked as backgrounded in its _meta.
     */
    private fun toolUse(block: JsonObject, parent: String?): List<MapperOutput> {
        val id = block.stringField("id") ?: return emptyList()
        val name = block.stringField("name") ?: return emptyList()
        if (!seenToolUseIds.add(id)) return emptyList()
        val input = block["input"] as? JsonObject ?: JsonObject(emptyMap())
        val mapped = tools.map(id, name, input)
        val out = mutableListOf<MapperOutput>()
        val toolCall = mapped.toolCall
        if (toolCall != null) {
            var call = toolCall.withClaudeMeta(toolCallMeta(name, input, parent))
            if (parent == null && (input["run_in_background"] as? JsonPrimitive)?.booleanOrNull == true) {
                call = call.withBackgroundedMeta()
            }
            out.add(MapperOutput.Update(call))
            pending[id] = PendingToolUse(id, name, input)
        }
        val plan = mapped.plan
        if (plan != null) out.add(MapperOutput.Update(plan))
        return out
    }

    /** tool_result blocks complete pending tool uses; other blocks are ignored. */
    private fun mapUser(root: JsonObject, parent: String?): List<MapperOutput> {
        val message = root["message"] as? JsonObject ?: return emptyList()
        val out = mutableListOf<MapperOutput>()
        for (block in message.objectsField("content")) {
            if (block.stringField("type") != "tool_result") continue
            val update = toolResult(block, parent)
            if (update != null) out.add(update)
        }
        return out
    }

    /**
     * tool_call_update for a pending tool use; null when the tool_use_id is not pending. Every such update
     * carries the whole result text as rawOutput. The text shown as content is unchanged.
     */
    private fun toolResult(block: JsonObject, parent: String?): MapperOutput? {
        val toolUseId = block.stringField("tool_use_id") ?: return null
        val call = pending.remove(toolUseId) ?: return null
        val failed = (block["is_error"] as? JsonPrimitive)?.booleanOrNull == true
        val raw = resultText(block["content"])
        val shown = if (tools.kindOf(call.name) in RESULT_TEXT_KINDS) raw else ""
        val update = buildJsonObject {
            put("sessionUpdate", "tool_call_update")
            put("toolCallId", toolUseId)
            put("status", if (failed) "failed" else "completed")
            if (shown.isNotBlank()) {
                putJsonArray("content") {
                    add(
                        buildJsonObject {
                            put("type", "content")
                            put(
                                "content",
                                buildJsonObject {
                                    put("type", "text")
                                    put("text", truncate(shown))
                                },
                            )
                        },
                    )
                }
            }
            put("rawOutput", cutRaw(raw))
        }
        return MapperOutput.Update(update.withClaudeMeta(parentMeta(parent)))
    }

    /** Text of a tool_result: a string as is, or the "text" blocks of an array joined by newlines. */
    private fun resultText(raw: JsonElement?): String = when (raw) {
        is JsonPrimitive -> if (raw.isString) raw.content else ""
        is JsonArray -> raw.mapNotNull { textOf(it) }.joinToString("\n")
        else -> ""
    }

    /** The "text" field of a text block; null for other blocks. */
    private fun textOf(element: JsonElement): String? {
        val block = element as? JsonObject ?: return null
        return if (block.stringField("type") == "text") block.stringField("text") else null
    }

    /** Cuts [text] to MAX_RESULT_CHARS characters and marks the cut with an ellipsis line. */
    private fun truncate(text: String): String =
        if (text.length <= MAX_RESULT_CHARS) text else text.take(MAX_RESULT_CHARS) + "\n…"

    /** Cuts the rawOutput text to MAX_RAW_OUTPUT_CHARS characters and marks the cut with an ellipsis. */
    private fun cutRaw(text: String): String =
        if (text.length <= MAX_RAW_OUTPUT_CHARS) text else text.take(MAX_RAW_OUTPUT_CHARS) + "…"

    /**
     * A top-level result gives the context and cost figures (usage_update) and ends the turn. A success ends it
     * with end_turn; error_max_turns has its own stop reason; other errors add a localized message. Every error
     * ends with isError set.
     */
    private fun mapResult(root: JsonObject): List<MapperOutput> {
        val subtype = root.stringField("subtype")
        val failed = (root["is_error"] as? JsonPrimitive)?.booleanOrNull == true
        val promptUsage = (root["usage"] as? JsonObject)?.let { promptUsageOf(it) }
        val isError = !(subtype == "success" && !failed)
        val end = when {
            !isError -> MapperOutput.TurnEnd("end_turn", null, promptUsage)
            subtype == "error_max_turns" -> MapperOutput.TurnEnd("max_turn_requests", null, promptUsage, isError = true)
            else -> MapperOutput.TurnEnd(
                "end_turn",
                messages.get("turn.error", subtype ?: messages.get("turn.error.unknown")),
                promptUsage,
                isError = true,
            )
        }
        return listOf(resultUsage(root), end)
    }

    /**
     * Context used: the summed usage of the last top-level assistant message, or else the post-compact size from
     * compact_boundary, or 0 when neither is known. Also the context window of the largest model in modelUsage
     * (200000 when none names one) and the cost that the result reports.
     */
    private fun resultUsage(root: JsonObject): MapperOutput.ResultUsage {
        val used = lastAssistantUsage?.let { usage ->
            CONTEXT_FIELDS.fold(0L) { sum, key -> sum + usage.tokens(key) }
        } ?: postCompactTokens ?: 0L
        val size = (root["modelUsage"] as? JsonObject)?.values
            ?.mapNotNull { model -> (model as? JsonObject)?.number("contextWindow") }
            ?.filter { it > 0.0 }
            ?.maxOrNull()
            ?.toLong()
            ?: DEFAULT_CONTEXT_WINDOW
        return MapperOutput.ResultUsage(used, size, root.number("total_cost_usd"))
    }

    /** The usage of a result in the shape of the session/prompt response; missing counts are 0. */
    private fun promptUsageOf(usage: JsonObject): JsonObject {
        val input = usage.tokens("input_tokens")
        val output = usage.tokens("output_tokens")
        val cachedRead = usage.tokens("cache_read_input_tokens")
        val cachedWrite = usage.tokens("cache_creation_input_tokens")
        return buildJsonObject {
            put("inputTokens", input)
            put("outputTokens", output)
            put("cachedReadTokens", cachedRead)
            put("cachedWriteTokens", cachedWrite)
            put("totalTokens", input + output + cachedRead + cachedWrite)
        }
    }

    /**
     * rate_limit_event: plan-limit windows. When rate_limit_info has unifiedWindows (an object), each entry is one
     * window, keyed by its type (five_hour, seven_day, ...), with its own utilization, resetsAt and status; an entry
     * without a status takes the top-level status. Without unifiedWindows, the top-level rate_limit_info gives the
     * single window named by its rateLimitType. resetsAt is in seconds, or in milliseconds when it is above
     * MILLIS_THRESHOLD. Only the type and the status are logged.
     */
    private fun mapRateLimit(root: JsonObject): List<MapperOutput> {
        val info = root["rate_limit_info"] as? JsonObject
        val type = info?.stringField("rateLimitType")
        val status = info?.stringField("status") ?: "allowed"
        log("rate_limit_event type=${type ?: "none"} status=$status")
        if (info == null) return emptyList()
        val unified = info["unifiedWindows"] as? JsonObject
        if (unified != null) {
            return unified.entries.mapNotNull { (key, value) ->
                val window = value as? JsonObject ?: return@mapNotNull null
                MapperOutput.PlanLimit(
                    key,
                    window.stringField("status") ?: status,
                    window.number("utilization"),
                    window.resetsAtSeconds(),
                )
            }
        }
        if (type == null) return emptyList()
        return listOf(MapperOutput.PlanLimit(type, status, info.number("utilization"), info.resetsAtSeconds()))
    }

    /**
     * prompt_suggestion: the text is in "suggestion" (or "text"), trimmed and cut to MAX_SUGGESTION_CHARS. A blank text
     * is logged without its content and yields nothing. The text itself is never logged.
     */
    private fun mapPromptSuggestion(root: JsonObject): List<MapperOutput> {
        val text = (root.stringField("suggestion") ?: root.stringField("text"))?.trim()
        if (text.isNullOrBlank()) {
            log("prompt_suggestion without text")
            return emptyList()
        }
        return listOf(MapperOutput.PromptSuggestion(cutSuggestion(text)))
    }

    /**
     * Agent message chunk for non-empty [text]; null or empty text yields nothing and changes no state.
     * When [newBlock] is true and the text sent earlier in the turn does not end with whitespace, the text
     * gets a paragraph break first, so that two text blocks do not run together. The sent text is recorded
     * for the next block.
     */
    private fun textChunk(text: String?, newBlock: Boolean): List<MapperOutput> {
        if (text.isNullOrEmpty()) return emptyList()
        val breakBefore = newBlock && textEmitted && !lastTextEndsWithWhitespace
        val sent = if (breakBefore) "\n\n$text" else text
        textEmitted = true
        lastTextEndsWithWhitespace = sent.last().isWhitespace()
        return chunkOf("agent_message_chunk", sent)
    }

    /** One agent chunk for non-empty [text]; nothing for null or empty text. */
    private fun chunkOf(kind: String, text: String?): List<MapperOutput> {
        if (text.isNullOrEmpty()) return emptyList()
        return listOf(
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
            ),
        )
    }

    /** Logs only the line type ("invalid" when there is none), never the line itself. */
    private fun logIgnored(type: String?) {
        log("ignored line type=${type ?: "invalid"}")
    }
}

/** String value of [key], or null when it is missing, null or not a string. */
private fun JsonObject.stringField(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

/** Object elements of an array field; empty when the field is missing or not an array. */
private fun JsonObject.objectsField(key: String): List<JsonObject> =
    (this[key] as? JsonArray)?.filterIsInstance<JsonObject>() ?: emptyList()

/** Double value of a number field, or null when it is missing or not a JSON number. */
private fun JsonObject.number(key: String): Double? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

/** resetsAt of a rate-limit window in epoch seconds; above MILLIS_THRESHOLD it is milliseconds. Null when missing. */
private fun JsonObject.resetsAtSeconds(): Long? =
    number("resetsAt")?.toLong()?.let { if (it > MILLIS_THRESHOLD) it / 1000 else it }

/** Token count of a usage field; a missing or non-numeric field counts as 0. */
private fun JsonObject.tokens(key: String): Long = number(key)?.toLong() ?: 0L

/** Air async task state of a claude task status; null for a status that is not mapped. */
private fun stateOf(status: String?): String? = when (status) {
    "running" -> "running"
    "paused" -> "paused"
    "completed" -> "completed"
    "failed", "error" -> "failed"
    "killed", "stopped", "cancelled" -> "stopped"
    else -> null
}

/** Merges [claudeCode] into the claudeCode object of this update's _meta, keeping the entries already there. */
private fun JsonObject.withClaudeMeta(claudeCode: Map<String, JsonElement>): JsonObject {
    if (claudeCode.isEmpty()) return this
    val meta = this["_meta"] as? JsonObject ?: JsonObject(emptyMap())
    val merged = (meta["claudeCode"] as? JsonObject ?: JsonObject(emptyMap())) + claudeCode
    return JsonObject(this + ("_meta" to JsonObject(meta + ("claudeCode" to JsonObject(merged)))))
}

/**
 * Sets _meta.jetbrains.air.asyncTasks.backgrounded to true on this update, keeping every other entry of _meta
 * (the claudeCode object included).
 */
private fun JsonObject.withBackgroundedMeta(): JsonObject {
    val meta = this["_meta"] as? JsonObject ?: JsonObject(emptyMap())
    val jetbrains = meta["jetbrains"] as? JsonObject ?: JsonObject(emptyMap())
    val air = jetbrains["air"] as? JsonObject ?: JsonObject(emptyMap())
    val asyncTasks = air["asyncTasks"] as? JsonObject ?: JsonObject(emptyMap())
    val asyncMeta = JsonObject(asyncTasks + ("backgrounded" to JsonPrimitive(true)))
    val airMeta = JsonObject(air + ("asyncTasks" to asyncMeta))
    val jetbrainsMeta = JsonObject(jetbrains + ("air" to airMeta))
    return JsonObject(this + ("_meta" to JsonObject(meta + ("jetbrains" to jetbrainsMeta))))
}

/** claudeCode entries of a tool_call: its tool name, isAsync for Agent and Task, and the parent of a subagent line. */
private fun toolCallMeta(name: String, input: JsonObject, parent: String?): Map<String, JsonElement> {
    val meta = linkedMapOf<String, JsonElement>("toolName" to JsonPrimitive(name))
    if (name == "Agent" || name == "Task") {
        meta["isAsync"] = JsonPrimitive((input["run_in_background"] as? JsonPrimitive)?.booleanOrNull == true)
    }
    return meta + parentMeta(parent)
}

/** parentToolUseId and toolResponse entries of an update from a subagent line; none for a top-level line. */
private fun parentMeta(parent: String?): Map<String, JsonElement> {
    if (parent == null) return emptyMap()
    return mapOf(
        "parentToolUseId" to JsonPrimitive(parent),
        "toolResponse" to buildJsonObject { put("parentToolUseId", parent) },
    )
}
