package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import br.com.ksfreitas.ccagentsseatsforair.shared.ClaudeLocator
import java.net.URI
import java.net.URISyntaxException
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Command, environment and working directory for one `claude` process. */
data class ClaudeLaunch(val command: List<String>, val env: Map<String, String>, val workDir: Path)

/** Builds the `claude` process command and converts ACP prompts into stream-json input lines. */
object ClaudeCommand {
    /** MCP tool that `claude` calls to ask the user for permission. */
    const val PERMISSION_TOOL = "mcp__cc-agents-seats-for-air__approve"

    private val MODES = setOf("default", "acceptEdits", "auto", "dontAsk", "plan", "bypassPermissions")

    private val MODELS = setOf("default", "fable", "opus", "sonnet", "haiku")

    private val EFFORTS = setOf("default", "low", "medium", "high", "xhigh", "max")

    private val FALLBACK_MODELS = setOf("none", "opus", "sonnet", "haiku")

    private val CHROME_VALUES = setOf("default", "on", "off")

    private val SAFE_MODE_VALUES = setOf("off", "on")

    private val MAX_BUDGET_VALUES = setOf("none", "1", "5", "10", "25", "50")

    /** A full model id or alias such as `claude-opus-5-5` or `opus[1m]`; the first character is alphanumeric so the value can never be read as a CLI flag. */
    private val CUSTOM_MODEL_ID = Regex("^[A-Za-z0-9][A-Za-z0-9._:\\[\\]-]{0,79}$")

    /** Leading slash in front of a Windows drive letter, as in "/C:/x". */
    private val WINDOWS_DRIVE_PREFIX = Regex("^/(?=[A-Za-z]:)")

    /**
     * Builds the launch for one session. [resume] selects `--resume`; otherwise `--session-id` is used.
     * [model], [effort] and [autocompact] add `--model`, `--effort` and `--autocompact` right after
     * `--permission-mode`, each unless it is "default", "default" or "auto".
     * [fallbackModel] adds `--fallback-model` only when it is not "none", [model] is not "default" (the
     * account default cannot be compared with it), and it differs from [model]. [chrome] adds
     * `--chrome` for "on" and `--no-chrome` for "off". [safeMode] adds `--safe-mode` for "on". [maxBudget]
     * adds `--max-budget-usd` unless it is "none". These four follow `--autocompact`.
     * When [promptSuggestions] is true, `--prompt-suggestions` follows `--include-partial-messages` and the launch
     * environment gets CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=1.
     * `--settings` is added only when [configDir] is set and `userHome/.claude/settings.json` exists.
     * A [model] is accepted when it is one of the aliases or a custom model id (see [isCustomModelId]). Throws
     * [IllegalArgumentException] when [mode], [model], [effort], [fallbackModel], [chrome], [safeMode] or [maxBudget]
     * is not accepted, or when [autocompact] is neither "auto" nor a token count of at least 100000.
     */
    fun build(
        claude: Path,
        sessionId: String,
        resume: Boolean,
        mode: String,
        model: String = "default",
        effort: String = "default",
        autocompact: String = "auto",
        fallbackModel: String = "none",
        chrome: String = "default",
        safeMode: String = "off",
        maxBudget: String = "none",
        promptSuggestions: Boolean = false,
        mcpConfig: Path,
        terminalMcpConfig: Path? = null,
        configDir: String?,
        userHome: Path,
        cwd: Path,
        baseEnv: Map<String, String> = System.getenv(),
        isWindows: Boolean = ClaudeLocator.isWindowsOs(),
    ): ClaudeLaunch {
        require(mode in MODES) { "Unsupported permission mode: $mode" }
        require(model in MODELS || isCustomModelId(model)) { "Unsupported model: $model" }
        require(effort in EFFORTS) { "Unsupported effort: $effort" }
        require(autocompact == "auto" || isAutocompactTokens(autocompact)) {
            "Unsupported autocompact: $autocompact"
        }
        require(fallbackModel in FALLBACK_MODELS) { "Unsupported fallback model: $fallbackModel" }
        require(chrome in CHROME_VALUES) { "Unsupported chrome setting: $chrome" }
        require(safeMode in SAFE_MODE_VALUES) { "Unsupported safe mode: $safeMode" }
        require(maxBudget in MAX_BUDGET_VALUES) { "Unsupported spending limit: $maxBudget" }
        val args = mutableListOf(
            "-p",
            "--input-format", "stream-json",
            "--output-format", "stream-json",
            "--verbose",
            "--include-partial-messages",
        )
        if (promptSuggestions) args += "--prompt-suggestions"
        args += listOf(
            if (resume) "--resume" else "--session-id", sessionId,
            "--permission-mode", mode,
        )
        if (model != "default") args += listOf("--model", model)
        if (effort != "default") args += listOf("--effort", effort)
        if (autocompact != "auto") args += listOf("--autocompact", autocompact)
        if (fallbackModel != "none" && model != "default" && fallbackModel != model) {
            args += listOf("--fallback-model", fallbackModel)
        }
        if (chrome == "on") args += "--chrome"
        if (chrome == "off") args += "--no-chrome"
        if (safeMode == "on") args += "--safe-mode"
        if (maxBudget != "none") args += listOf("--max-budget-usd", maxBudget)
        args += "--mcp-config"
        // The terminal's ~/.claude.json goes first and the generated file last. claude keeps the last definition
        // of a server name, so a terminal server can't shadow the permission server or a server Air sent.
        if (terminalMcpConfig != null) args += terminalMcpConfig.toAbsolutePath().toString()
        args += listOf(
            mcpConfig.toAbsolutePath().toString(),
            "--permission-prompt-tool", PERMISSION_TOOL,
        )
        args += userSettingsArgs(configDir, userHome)
        return ClaudeLaunch(
            command = ClaudeLocator.command(claude, *args.toTypedArray()),
            env = ClaudeLocator.environmentFor(configDir, baseEnv, isWindows)
                .let { if (promptSuggestions) it + ("CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION" to "1") else it },
            workDir = cwd,
        )
    }

    /** True when [value] is a model id outside the fixed list that is still safe to pass as `--model` (see CUSTOM_MODEL_ID). */
    fun isCustomModelId(value: String): Boolean = CUSTOM_MODEL_ID.matches(value)

    /**
     * `--settings <userHome>/.claude/settings.json` for an account with a config folder (every account, the default one
     * included), so that it gets the shared user settings (enabled plugins included); empty for a profile without a config
     * dir (only an old profiles.json has one) or when that file does not exist.
     */
    fun userSettingsArgs(configDir: String?, userHome: Path): List<String> {
        val settings = userHome.resolve(".claude").resolve("settings.json")
        return if (configDir != null && Files.isRegularFile(settings)) listOf("--settings", settings.toString()) else emptyList()
    }

    /** True for a token count of at most nine ASCII digits that is at least 100000. */
    private fun isAutocompactTokens(value: String): Boolean =
        value.length in 1..9 && value.all { it in '0'..'9' } && value.toLong() >= 100_000L

    /**
     * Converts an ACP prompt (an array of content blocks) into one stream-json input line, without a newline.
     * Pieces are joined with a blank line. Throws [IllegalArgumentException] when the result is blank.
     */
    fun promptToUserLine(prompt: JsonArray): String {
        val text = prompt
            .mapNotNull { block -> (block as? JsonObject)?.let { pieceOf(it) } }
            .joinToString("\n\n")
        require(text.isNotBlank()) { "Prompt has no usable content" }
        return buildJsonObject {
            put("type", "user")
            put(
                "message",
                buildJsonObject {
                    put("role", "user")
                    put(
                        "content",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("type", "text")
                                    put("text", text)
                                },
                            )
                        },
                    )
                },
            )
            put("parent_tool_use_id", JsonNull)
        }.toString()
    }

    /**
     * Converts a file:// URI to a path that keeps "/" separators on every OS: "file:///C:/x/y.kt" gives
     * "C:/x/y.kt" and "file:///home/a" gives "/home/a". A URI with a host gives "//host" in front of its path, so
     * "file://server/share/a.kt" gives "//server/share/a.kt"; the host "localhost" (any case) means the local machine
     * and is treated as no host. Percent-encoding is decoded.
     * Returns null for non-file URIs and for malformed URIs.
     */
    fun fileUriToPath(uri: String): String? {
        val parsed = try {
            URI(uri)
        } catch (_: URISyntaxException) {
            return null
        }
        if (parsed.scheme?.equals("file", ignoreCase = true) != true) return null
        val path = parsed.path ?: return null
        val host = parsed.host
        if (!host.isNullOrEmpty() && !host.equals("localhost", ignoreCase = true)) return "//$host$path"
        return WINDOWS_DRIVE_PREFIX.replaceFirst(path, "").takeIf { it.isNotEmpty() }
    }

    /** Text for one content block, or null when the block is ignored. */
    private fun pieceOf(block: JsonObject): String? =
        when (block.string("type")) {
            "text" -> block.string("text")
            "resource_link" -> linkPiece(block)
            "resource" -> resourcePiece(block)
            else -> null
        }

    /** `@path` for file links, `[name](uri)` for any other link. */
    private fun linkPiece(block: JsonObject): String? {
        val uri = block.string("uri") ?: return null
        val path = fileUriToPath(uri)
        if (path != null) return "@$path"
        val name = block.string("name")?.takeIf { it.isNotBlank() } ?: uri
        return "[$name]($uri)"
    }

    /** File block for an embedded resource that carries text; null when it has no text. */
    private fun resourcePiece(block: JsonObject): String? {
        val resource = block["resource"] as? JsonObject ?: return null
        val uri = resource.string("uri") ?: return null
        val text = resource.string("text") ?: return null
        val path = fileUriToPath(uri) ?: uri
        return "\n<file path=\"$path\">\n$text\n</file>\n"
    }

    /** String value of a member, or null when it is missing or JSON null. */
    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
