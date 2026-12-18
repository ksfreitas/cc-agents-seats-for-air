package br.com.ksfreitas.ccagentsseatsforair.shared

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Writes the one `env` entry the plugin adds to `~/.claude/settings.json`: `CLAUDE_CODE_ENTRYPOINT`, which
 * tells Claude Code that it runs inside an IDE. No other key of the file is changed.
 */
object IdeEntrypointSetting {
    /** Name of the variable in the `env` block. */
    const val KEY = "CLAUDE_CODE_ENTRYPOINT"

    /** Value written for [KEY]. */
    const val VALUE = "claude-vscode"

    /** Result of [ensure]. */
    enum class Outcome {
        /** The entry was missing and has been written. */
        ADDED,

        /** The entry already exists with any value; the file was not changed. */
        ALREADY_SET,

        /** The file cannot be read or written as a JSON object, or its link cannot be resolved; nothing is written. */
        SKIPPED_UNREADABLE,

        /** The `env` value exists but is not a JSON object; nothing was written. */
        SKIPPED_ENV_NOT_OBJECT,
    }

    /**
     * Adds `env.CLAUDE_CODE_ENTRYPOINT` = [VALUE] to the settings file at [settingsFile]. An existing user value
     * wins: when `env` already has [KEY] with any value, the file is not changed. A missing file, and its folder,
     * is created with only the `env` block. A symbolic link is followed and the file it points to is written, so
     * the link stays a link. The file is never renamed aside, even when it cannot be parsed.
     *
     * Never throws. An unreadable file, a root that is not a JSON object, an `env` that is not a JSON object, or a
     * failed read or write returns [Outcome.SKIPPED_UNREADABLE] or [Outcome.SKIPPED_ENV_NOT_OBJECT].
     */
    fun ensure(settingsFile: Path): Outcome {
        // A dangling link is not treated as missing: toRealPath() fails, so the link is not replaced by a new file.
        val path = try {
            val exists = Files.exists(settingsFile) || Files.isSymbolicLink(settingsFile)
            if (exists) settingsFile.toRealPath() else settingsFile
        } catch (_: IOException) {
            return Outcome.SKIPPED_UNREADABLE
        }
        // Set by the transform below, because update() returns the object and not the outcome.
        var outcome = Outcome.SKIPPED_UNREADABLE
        return try {
            JsonFiles.update(path, default = { JsonObject(emptyMap()) }, quarantine = false) { root ->
                val env = root["env"]
                when {
                    env != null && env !is JsonObject -> {
                        outcome = Outcome.SKIPPED_ENV_NOT_OBJECT
                        root
                    }
                    env is JsonObject && env.containsKey(KEY) -> {
                        outcome = Outcome.ALREADY_SET
                        root
                    }
                    else -> {
                        outcome = Outcome.ADDED
                        val currentEnv: Map<String, JsonElement> = if (env is JsonObject) env else emptyMap()
                        val newEnv = LinkedHashMap<String, JsonElement>(currentEnv)
                        newEnv[KEY] = JsonPrimitive(VALUE)
                        // Keeps the root's key order; "env" keeps its place when it exists and is appended when not.
                        val copy = LinkedHashMap<String, JsonElement>(root)
                        copy["env"] = JsonObject(newEnv)
                        JsonObject(copy)
                    }
                }
            }
            outcome
        } catch (_: CorruptJsonException) {
            Outcome.SKIPPED_UNREADABLE
        } catch (_: IOException) {
            Outcome.SKIPPED_UNREADABLE
        }
    }
}
