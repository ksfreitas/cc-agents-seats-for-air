package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import br.com.ksfreitas.ccagentsseatsforair.bridge.i18n.BridgeMessages
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Turns a saved claude transcript into the session/update objects that replay the conversation to the client
 * (session/load): the user's prompts as user_message_chunk, and the assistant's text, thinking, tool calls and tool
 * results as a fresh [StreamJsonMapper] maps them. Subagent (sidechain) lines and meta lines are skipped. Nothing is
 * logged and the file is only read.
 */
class TranscriptReplay(private val cwd: Path, private val messages: BridgeMessages) {

    /** The replay updates of [transcript], in file order. An unreadable file yields what was read before the error. */
    fun updates(transcript: Path): List<JsonObject> {
        // Replayed Writes must not show the file as it is today as their old text, so no file is read for a diff.
        val mapper = StreamJsonMapper(ToolCallMapper(cwd, messages, readFiles = false), messages)
        val out = mutableListOf<JsonObject>()
        try {
            Files.newBufferedReader(transcript, StandardCharsets.UTF_8).use { reader ->
                for (line in reader.lineSequence()) {
                    replayLine(line, mapper, out)
                }
            }
        } catch (_: IOException) {
            // The file could not be read completely: the updates collected so far are kept.
        } catch (_: UncheckedIOException) {
            // Same as above: the reader failed while reading lines.
        }
        return out
    }

    /** Adds the updates of one transcript line to [out]. Blank, invalid, sidechain and meta lines add nothing. */
    private fun replayLine(line: String, mapper: StreamJsonMapper, out: MutableList<JsonObject>) {
        if (line.isBlank()) return
        val root = parse(line) ?: return
        if (root.flagField("isSidechain") || root.flagField("isMeta")) return
        when (root.stringField("type")) {
            "user" -> userLine(line, root, mapper, out)
            "assistant" -> out.addAll(updatesOf(mapper.map(line)))
        }
    }

    /**
     * A user line: each text that is a prompt (see [promptText]) starts a turn (once per line) and is replayed as
     * user_message_chunk. A slash command wrapper is replayed as its command prompt, such as "/NAME ARGS". A line
     * with a tool_result block is also passed to the mapper, which replays the result.
     */
    private fun userLine(line: String, root: JsonObject, mapper: StreamJsonMapper, out: MutableList<JsonObject>) {
        val message = root["message"] as? JsonObject ?: return
        when (val content = message["content"]) {
            is JsonPrimitive -> {
                val prompt = if (content.isString) promptText(content.content) else null
                if (prompt != null) {
                    mapper.startTurn()
                    out.add(userMessageChunk(prompt))
                }
            }
            is JsonArray -> {
                var turnStarted = false
                for (block in content) {
                    val obj = block as? JsonObject ?: continue
                    if (obj.stringField("type") != "text") continue
                    val text = obj.stringField("text") ?: continue
                    val prompt = promptText(text) ?: continue
                    if (!turnStarted) {
                        mapper.startTurn()
                        turnStarted = true
                    }
                    out.add(userMessageChunk(prompt))
                }
                if (content.any { (it as? JsonObject)?.stringField("type") == "tool_result" }) {
                    out.addAll(updatesOf(mapper.map(line)))
                }
            }
            else -> Unit
        }
    }
}

/** The command name of a slash command wrapper, read from its tag; the contents may span lines. */
private val COMMAND_NAME = Regex("<command-name>(.*?)</command-name>", RegexOption.DOT_MATCHES_ALL)

/** The arguments of a slash command wrapper, read from its tag; the contents may span lines. */
private val COMMAND_ARGS = Regex("<command-args>(.*?)</command-args>", RegexOption.DOT_MATCHES_ALL)

/**
 * The prompt that [text] stands for, or null when it is none: a slash command wrapper gives its command prompt (see
 * [commandPrompt]); any other text is the prompt when it is not blank and does not start with '<' once trimmed.
 */
private fun promptText(text: String): String? {
    commandPrompt(text)?.let { return it }
    val trimmed = text.trim()
    return if (trimmed.isNotEmpty() && !trimmed.startsWith('<')) text else null
}

/**
 * The prompt that a slash command wrapper stands for: the command name, with "/" put in front when it has none,
 * followed by a space and the trimmed arguments when there are any. Null when [text] has no command-name tag, or
 * when the tag is blank. Claude saves a prompt that started with a slash command as
 * `<command-name>/NAME</command-name>`, optionally with a `<command-args>` tag.
 */
private fun commandPrompt(text: String): String? {
    val name = COMMAND_NAME.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val command = if (name.startsWith("/")) name else "/$name"
    val args = COMMAND_ARGS.find(text)?.groupValues?.get(1)?.trim().orEmpty()
    return if (args.isEmpty()) command else "$command $args"
}

/** The user_message_chunk update that replays one prompt text. */
private fun userMessageChunk(text: String): JsonObject = buildJsonObject {
    put("sessionUpdate", "user_message_chunk")
    put(
        "content",
        buildJsonObject {
            put("type", "text")
            put("text", text)
        },
    )
}

/** The inner update objects of [outputs]; the other kinds of output are not replayed. */
private fun updatesOf(outputs: List<MapperOutput>): List<JsonObject> =
    outputs.filterIsInstance<MapperOutput.Update>().map { it.update }

/** Parses one line as a JSON object; null when it is not valid JSON or not an object. */
private fun parse(line: String): JsonObject? =
    try {
        Json.parseToJsonElement(line) as? JsonObject
    } catch (_: Exception) {
        null
    }

/** String value of [key], or null when it is missing, null or not a string. */
private fun JsonObject.stringField(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

/** True when [key] holds the JSON boolean true. */
private fun JsonObject.flagField(key: String): Boolean =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true
