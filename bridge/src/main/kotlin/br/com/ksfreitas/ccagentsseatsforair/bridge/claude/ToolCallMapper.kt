package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import br.com.ksfreitas.ccagentsseatsforair.bridge.i18n.BridgeMessages
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Result of mapping one tool_use block: at most one of the two is non-null. Both are the inner "update" objects of session/update (they include "sessionUpdate"). */
data class MappedTool(val toolCall: JsonObject?, val plan: JsonObject?)

/** Files at or above this size do not contribute their old content to a Write diff. */
private const val MAX_DIFF_BYTES = 1_000_000L

/** Claude Code credentials file name; its content is never read, not even for a diff. */
private const val CREDENTIALS_FILE = ".credentials.json"

/** The terminal claude's state file in the user home. It can hold an API key and server secrets. */
private const val CLAUDE_STATE_FILE = ".claude.json"

/** Bash titles are cut so that the cut text, ellipsis included, stays within this many characters. */
private const val MAX_TITLE_CHARS = 120

/**
 * Maps Claude Code tool_use blocks to ACP tool_call updates.
 * TodoWrite produces a plan update instead of a tool_call.
 * With [readFiles] false no file is read, so a Write diff has no old text (used when replaying saved transcripts).
 */
class ToolCallMapper(
    private val cwd: Path,
    private val messages: BridgeMessages,
    private val readFiles: Boolean = true,
) {

    /** Maps one tool_use block; TodoWrite yields a plan and no tool_call. */
    fun map(toolUseId: String, name: String, input: JsonObject): MappedTool {
        if (name == "TodoWrite") {
            return MappedTool(toolCall = null, plan = planOf(input))
        }
        return MappedTool(toolCall = toolCallOf(toolUseId, name, input), plan = null)
    }

    /** ACP tool kind for a Claude tool name. */
    fun kindOf(name: String): String = when (name) {
        "Read" -> "read"
        "Edit", "MultiEdit", "Write", "NotebookEdit" -> "edit"
        "Bash" -> "execute"
        "Glob", "Grep" -> "search"
        "WebFetch", "WebSearch" -> "fetch"
        "Task", "Agent" -> "think"
        "ExitPlanMode" -> "switch_mode"
        else -> "other"
    }

    /**
     * Path shown in titles: relative to cwd when inside it (with '/' separators),
     * otherwise the absolute path as given.
     */
    fun displayPath(path: String): String {
        val base = cwd.normalize()
        val target = try {
            base.resolve(path).normalize()
        } catch (_: InvalidPathException) {
            return path
        }
        if (!target.startsWith(base)) return path
        return base.relativize(target).joinToString("/")
    }

    /** Private view of one tool: title, content blocks and location paths. */
    private class ToolSpec(
        val title: String,
        val content: List<JsonElement> = emptyList(),
        val locations: List<String> = emptyList(),
    )

    private fun toolCallOf(toolUseId: String, name: String, input: JsonObject): JsonObject {
        val spec = specOf(name, input)
        return buildJsonObject {
            put("sessionUpdate", "tool_call")
            put("toolCallId", toolUseId)
            put("title", spec.title)
            put("kind", kindOf(name))
            put("status", "pending")
            if (spec.content.isNotEmpty()) {
                putJsonArray("content") { spec.content.forEach { add(it) } }
            }
            if (spec.locations.isNotEmpty()) {
                putJsonArray("locations") {
                    spec.locations.forEach { add(buildJsonObject { put("path", it) }) }
                }
            }
            put("rawInput", input)
        }
    }

    /** Title, content and locations for each Claude tool; the kind comes from [kindOf]. */
    private fun specOf(name: String, input: JsonObject): ToolSpec {
        val mcp = mcpParts(name)
        if (mcp != null) return ToolSpec(title = "${mcp.first}: ${mcp.second}")
        return when (name) {
            "Read" -> {
                val file = input.text("file_path")
                ToolSpec(title = messages.get("tool.read", displayPath(file)), locations = pathList(file))
            }
            "Edit" -> {
                val file = input.text("file_path")
                val pairs = listOf(input.text("old_string") to input.text("new_string"))
                ToolSpec(
                    title = messages.get("tool.edit", displayPath(file)),
                    content = diffs(file, pairs),
                    locations = pathList(file),
                )
            }
            "MultiEdit" -> {
                val file = input.text("file_path")
                val pairs = input.objects("edits").map { it.text("old_string") to it.text("new_string") }
                ToolSpec(
                    title = messages.get("tool.edit", displayPath(file)),
                    content = diffs(file, pairs),
                    locations = pathList(file),
                )
            }
            "Write" -> {
                val file = input.text("file_path")
                val pairs = listOf(existingText(file) to input.text("content"))
                ToolSpec(
                    title = messages.get("tool.write", displayPath(file)),
                    content = diffs(file, pairs),
                    locations = pathList(file),
                )
            }
            "NotebookEdit" -> {
                val notebook = input.text("notebook_path")
                ToolSpec(title = messages.get("tool.edit", displayPath(notebook)), locations = pathList(notebook))
            }
            "Bash" -> {
                val command = input.text("command")
                val description = input.text("description")
                val title = description.ifBlank { command }
                ToolSpec(
                    title = truncateTitle(title),
                    content = listOf(textBlock("```\n$command\n```")),
                )
            }
            "Glob", "Grep" -> {
                val pattern = input.text("pattern")
                ToolSpec(title = "$name: $pattern")
            }
            "WebFetch" -> {
                val url = input.text("url")
                ToolSpec(title = messages.get("tool.fetch", url))
            }
            "WebSearch" -> {
                val query = input.text("query")
                ToolSpec(title = messages.get("tool.search", query))
            }
            "Task", "Agent" -> {
                val description = input.text("description")
                ToolSpec(title = description.ifBlank { name })
            }
            "ExitPlanMode" -> {
                val plan = input.text("plan")
                ToolSpec(
                    title = messages.get("tool.exitPlan"),
                    content = if (plan.isBlank()) emptyList() else listOf(textBlock(plan)),
                )
            }
            else -> ToolSpec(title = name)
        }
    }

    /** Plan update for TodoWrite; statuses other than in_progress and completed become "pending". */
    private fun planOf(input: JsonObject): JsonObject = buildJsonObject {
        put("sessionUpdate", "plan")
        putJsonArray("entries") {
            input.objects("todos").forEach { todo ->
                add(
                    buildJsonObject {
                        put("content", todo.text("content"))
                        put("priority", "medium")
                        put("status", planStatus(todo.text("status")))
                    },
                )
            }
        }
    }

    /** One diff block per (old, new) pair; none when the path is blank. */
    private fun diffs(path: String, pairs: List<Pair<String?, String>>): List<JsonElement> {
        if (path.isBlank()) return emptyList()
        return pairs.map { (oldText, newText) ->
            buildJsonObject {
                put("type", "diff")
                put("path", path)
                put("oldText", JsonPrimitive(oldText))
                put("newText", newText)
            }
        }
    }

    /**
     * Current text of an existing UTF-8 file below 1 MB; null when absent, too large, unreadable or refused.
     * Only files under [cwd] are read. A path is refused without any file system call when it is a UNC or device
     * path, drive-relative, or names a Windows device; otherwise it is refused when it resolves outside [cwd], and
     * when its real path (through links) lies outside the real path of [cwd].
     * Claude credential files and the `.claude.json` state file are never read, also when reached through a link: the
     * requested path and the resolved target are both checked by name, so they always yield null.
     * Nothing is read at all when [readFiles] is false.
     */
    private fun existingText(file: String): String? {
        if (!readFiles || file.isBlank()) return null
        if (isUncOrDevicePath(file) || isDriveRelative(file) || isWindowsDeviceName(file)) return null
        return try {
            val base = cwd.toAbsolutePath().normalize()
            val path = base.resolve(file).normalize()
            if (!path.startsWith(base)) return null
            // Never read Claude credential files or ~/.claude.json, even to show a diff.
            if (isRefusedName(path.fileName?.toString())) return null
            if (!Files.exists(path)) return null
            val real = path.toRealPath()
            if (!real.startsWith(base.toRealPath())) return null
            if (isRefusedName(real.fileName?.toString())) return null
            if (Files.size(real) >= MAX_DIFF_BYTES) return null
            Files.readString(real, StandardCharsets.UTF_8)
        } catch (_: IOException) {
            null
        } catch (_: InvalidPathException) {
            null
        }
    }

    /** Text content block wrapping [text]. */
    private fun textBlock(text: String): JsonElement = buildJsonObject {
        put("type", "content")
        put(
            "content",
            buildJsonObject {
                put("type", "text")
                put("text", text)
            },
        )
    }
}

/** String field, or "" when it is missing, null or not a primitive. */
private fun JsonObject.text(key: String): String =
    (this[key] as? JsonPrimitive)?.contentOrNull ?: ""

/** Object elements of an array field; empty when the field is missing or not an array. */
private fun JsonObject.objects(key: String): List<JsonObject> =
    (this[key] as? JsonArray)?.filterIsInstance<JsonObject>() ?: emptyList()

/** Single-element list for a non-blank path, empty otherwise. */
private fun pathList(path: String): List<String> = if (path.isBlank()) emptyList() else listOf(path)

/** Cuts [text] to [MAX_TITLE_CHARS] characters, ending with an ellipsis when cut. */
private fun truncateTitle(text: String): String =
    if (text.length <= MAX_TITLE_CHARS) text else text.take(MAX_TITLE_CHARS - 1) + "…"

/**
 * True when [name] is the Claude credentials file name. Ignores case and trailing dots or spaces,
 * which Windows strips from file names.
 */
private fun isCredentialsName(name: String?): Boolean =
    name?.trimEnd('.', ' ')?.equals(CREDENTIALS_FILE, ignoreCase = true) == true

/** True when [name] is the `.claude.json` state file name, with the same case and trailing dot or space handling. */
private fun isClaudeStateName(name: String?): Boolean =
    name?.trimEnd('.', ' ')?.equals(CLAUDE_STATE_FILE, ignoreCase = true) == true

/** True for a file name whose content the diff preview must never read. */
private fun isRefusedName(name: String?): Boolean = isCredentialsName(name) || isClaudeStateName(name)

/** Windows device names, refused as the file name of a path with or without an extension. */
private val WINDOWS_DEVICE_NAMES =
    setOf("CON", "PRN", "AUX", "NUL") + (1..9).flatMap { listOf("COM$it", "LPT$it") }

/** A drive letter not followed by a separator, such as "C:foo", which is relative to the current folder of that drive. */
private val DRIVE_RELATIVE = Regex("^[A-Za-z]:(?![\\\\/])")

/**
 * True for UNC paths ("\\server\share" or "//server/share") and for device paths ("\\?\" and "\\.\"). The device forms
 * start with two backslashes too; they are listed so that the refusal does not depend on the UNC rule.
 */
private fun isUncOrDevicePath(file: String): Boolean =
    file.startsWith("\\\\") || file.startsWith("//") || file.startsWith("\\\\?\\") || file.startsWith("\\\\.\\")

/** True when [file] starts with a drive letter and no separator after it, such as "C:foo" or "C:". */
private fun isDriveRelative(file: String): Boolean = DRIVE_RELATIVE.containsMatchIn(file)

/**
 * True when the last segment of [file] is a Windows device name, such as "NUL", "con.txt" or "lpt1.log". The name
 * before the first dot is compared without trailing spaces, as Windows does, and in upper case.
 */
private fun isWindowsDeviceName(file: String): Boolean {
    val name = file.split('/', '\\').last()
    return name.substringBefore('.').trimEnd(' ').uppercase() in WINDOWS_DEVICE_NAMES
}

/** Splits "mcp__<srv>__<tool>" into (srv, tool); null for any other name. */
private fun mcpParts(name: String): Pair<String, String>? {
    if (!name.startsWith("mcp__")) return null
    val parts = name.split("__")
    if (parts.size < 3) return null
    return parts[1] to parts.drop(2).joinToString("__")
}

/** Maps a Claude todo status to an ACP plan status. */
private fun planStatus(raw: String): String = when (raw) {
    "in_progress", "completed" -> raw
    else -> "pending"
}
