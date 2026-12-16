package br.com.ksfreitas.ccagentsseatsforair.bridge.session

import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.ClaudeCommand
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The values Claude Code's own settings choose for a new chat; null where nothing valid is set. */
data class SettingsDefaults(val mode: String? = null, val model: String? = null, val effort: String? = null)

internal object ClaudeSettingsDefaults {
    private const val ENV_MODEL = "ANTHROPIC_MODEL"

    private const val ENV_EFFORT = "CLAUDE_CODE_EFFORT_LEVEL"

    /** A settings file bigger than this is skipped, so a huge file cannot stall the start of a chat. */
    private const val MAX_SETTINGS_BYTES = 1_048_576L

    /** The permission modes a project file may choose; a cloned repository must not turn off permission prompts. */
    private val PROJECT_MODES = setOf("default", "acceptEdits", "plan", "dontAsk")

    /** A settings file path, and whether it is inside the project, whose content the repository controls. */
    private data class Source(val path: Path, val project: Boolean)

    /** The JSON object of a settings file that was read, and whether that file is inside the project. */
    private class Document(val root: JsonObject, val project: Boolean)

    /**
     * Reads the model, effort and permission mode that Claude Code would choose for a new chat in [cwd], for the account
     * whose config folder is [configDir] (null for a profile without one) and the user home [userHome]. It only reads: a
     * file that is missing, corrupt or not a JSON object counts as empty, and no file is renamed, written or deleted.
     *
     * The order, highest priority first. For model and effort only, the environment comes first: `ANTHROPIC_MODEL` and
     * `CLAUDE_CODE_EFFORT_LEVEL`. Then these settings files:
     * 1. `userHome/.claude/settings.json`, only when [configDir] is set, because the bridge passes that file to claude
     *    with `--settings`, which outranks the project files;
     * 2. `cwd/.claude/settings.local.json`;
     * 3. `cwd/.claude/settings.json`;
     * 4. the account's own `configDir/settings.json`, or `userHome/.claude/settings.json` when [configDir] is null.
     * A path that an earlier source already read is skipped. For each key the first source with a valid value wins; an
     * invalid value is skipped, so the lower sources are still consulted.
     *
     * The keys are `model`, `effortLevel` and `permissions.defaultMode`, and only string values count. A model is valid
     * when it is an alias in [ModeOptions.MODEL_IDS] or a custom model id ([ClaudeCommand.isCustomModelId]); "default" is
     * never valid, because it means "not set". An effort is valid when it is in [ModeOptions.EFFORT_IDS] and is not
     * "default". A mode is valid when it is in [ModeOptions.MODE_IDS], and "manual" means "default". A project file
     * cannot start a chat in `bypassPermissions` or `auto`, because a cloned repository must not turn off permission
     * prompts.
     */
    fun resolve(cwd: Path, configDir: Path?, userHome: Path, env: (String) -> String?): SettingsDefaults {
        val documents = settingsFiles(cwd, configDir, userHome).mapNotNull { readSettings(it) }
        val model = firstValid(listOf(env(ENV_MODEL)) + documents.map { it.root.stringAt("model") }) {
            normalizeModel(it)
        }
        val effort = firstValid(listOf(env(ENV_EFFORT)) + documents.map { it.root.stringAt("effortLevel") }) {
            normalizeEffort(it)
        }
        val mode = documents.firstNotNullOfOrNull { document ->
            document.root.nestedStringAt("permissions", "defaultMode")?.let { normalizeMode(it, document.project) }
        }
        return SettingsDefaults(mode = mode, model = model, effort = effort)
    }

    /** The settings files of the chat in priority order, without a path that an earlier entry already names. */
    private fun settingsFiles(cwd: Path, configDir: Path?, userHome: Path): List<Source> {
        val claudeHome = userHome.resolve(".claude")
        val candidates = listOfNotNull(
            Source(claudeHome.resolve("settings.json"), project = false).takeIf { configDir != null },
            Source(cwd.resolve(".claude").resolve("settings.local.json"), project = true),
            Source(cwd.resolve(".claude").resolve("settings.json"), project = true),
            Source((configDir ?: claudeHome).resolve("settings.json"), project = false),
        )
        return candidates.distinctBy { it.path.toAbsolutePath().normalize() }
    }

    /**
     * The JSON object in [source], or null when the file is missing, bigger than [MAX_SETTINGS_BYTES], unreadable,
     * corrupt or not an object. A project file that is a symbolic link is never read: a repository could ship a link
     * to a credentials file, and the bridge must never read Claude credentials.
     */
    private fun readSettings(source: Source): Document? {
        val path = source.path
        val regular = if (source.project) {
            Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
        } else {
            Files.isRegularFile(path)
        }
        if (!regular) return null
        return try {
            if (Files.size(path) > MAX_SETTINGS_BYTES) {
                null
            } else {
                // A UTF-8 byte order mark is not JSON, so it is dropped before parsing.
                val text = Files.readString(path).removePrefix("\uFEFF")
                (Json.parseToJsonElement(text) as? JsonObject)?.let { Document(it, source.project) }
            }
        } catch (_: IOException) {
            null
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: StackOverflowError) {
            // Deeply nested JSON can overflow the parser's stack; such a file counts as corrupt.
            null
        }
    }

    /** The first candidate that [normalize] accepts; missing and invalid candidates are skipped. */
    private fun firstValid(candidates: List<String?>, normalize: (String) -> String?): String? =
        candidates.firstNotNullOfOrNull { candidate -> candidate?.let(normalize) }

    /** A model alias in lower case, or a custom model id as written; null for "default" and for anything else. */
    private fun normalizeModel(raw: String): String? {
        val trimmed = raw.trim()
        val lower = trimmed.lowercase()
        if (lower == "default") return null
        if (lower in ModeOptions.MODEL_IDS) return lower
        return trimmed.takeIf { ClaudeCommand.isCustomModelId(it) }
    }

    /** The effort in lower case; null for "default" and for anything that is not in [ModeOptions.EFFORT_IDS]. */
    private fun normalizeEffort(raw: String): String? {
        val lower = raw.trim().lowercase()
        return lower.takeIf { it != "default" && it in ModeOptions.EFFORT_IDS }
    }

    /**
     * The permission mode, with "manual" mapped to "default"; null when it is not in [ModeOptions.MODE_IDS]. A project
     * file may only choose a mode in [PROJECT_MODES].
     */
    private fun normalizeMode(raw: String, project: Boolean): String? {
        val trimmed = raw.trim()
        val mode = if (trimmed == "manual") "default" else trimmed
        return mode.takeIf { it in ModeOptions.MODE_IDS && (!project || it in PROJECT_MODES) }
    }

    /** The string value of [key], or null when it is missing or not a JSON string. */
    private fun JsonObject.stringAt(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** The string value at [outer] then [inner], or null when a level is missing or is not an object. */
    private fun JsonObject.nestedStringAt(outer: String, inner: String): String? =
        (this[outer] as? JsonObject)?.stringAt(inner)
}
