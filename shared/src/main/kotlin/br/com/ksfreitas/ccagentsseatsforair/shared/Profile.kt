package br.com.ksfreitas.ccagentsseatsforair.shared

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A Claude Code account profile as stored in profiles.json. */
data class Profile(
    val id: String,
    val name: String,
    /**
     * The claude config folder (CLAUDE_CONFIG_DIR) of the account. Every profile has one, the default one included.
     * Null only appears in profiles.json files written by older versions. ProfileStore.load migrates a null on the
     * default profile; a null on another profile is not migrated and means ~/.claude.
     */
    val configDir: String?,
    val createdAt: String,
    /** Whether this account's chats also get the terminal's user-scope MCP servers from ~/.claude.json. */
    val useTerminalMcp: Boolean = true,
    /** Color of this account's mascot icon. Stored by key; a missing or unknown key reads as orange. */
    val iconColor: MascotColor = MascotColor.ORANGE,
) {
    /** True for the built-in profile, the one that cannot be removed. */
    val isDefault: Boolean get() = id == DEFAULT_ID

    /** Serializes this profile to its profiles.json shape. */
    fun toJson(): JsonObject = JsonObject(
        mapOf(
            "id" to JsonPrimitive(id),
            "name" to JsonPrimitive(name),
            "configDir" to (configDir?.let { JsonPrimitive(it) } ?: JsonNull),
            "createdAt" to JsonPrimitive(createdAt),
            "useTerminalMcp" to JsonPrimitive(useTerminalMcp),
            "iconColor" to JsonPrimitive(iconColor.key),
        )
    )

    companion object {
        /** Id of the built-in profile, the one that cannot be removed. */
        const val DEFAULT_ID = "default"

        /** Parses a profile object; returns null when id or name is missing. */
        fun fromJson(o: JsonObject): Profile? {
            val id = o.string("id") ?: return null
            val name = o.string("name") ?: return null
            return Profile(
                id = id,
                name = name,
                configDir = o.string("configDir"),
                createdAt = o.string("createdAt").orEmpty(),
                useTerminalMcp = o.bool("useTerminalMcp") ?: true,
                iconColor = MascotColor.fromKey(o.string("iconColor")) ?: MascotColor.ORANGE,
            )
        }
    }
}

/** Global settings and the profile list read from profiles.json. */
data class ProfilesConfig(
    val claudePath: String?,
    val profiles: List<Profile>,
    /**
     * Whether claude runs with `--prompt-suggestions` and the plugin fills Air's chat input with the suggestion.
     * Off by default.
     */
    val promptSuggestions: Boolean = false,
) {
    /** Returns the profile with the given id, or null. */
    fun find(id: String): Profile? = profiles.firstOrNull { it.id == id }
}

/** Reasons a profile name is rejected. */
enum class NameError { EMPTY, TOO_LONG, INVALID_CHAR, DUPLICATE }

/** Thrown when a profile name fails validation; [error] says why. */
class ProfileValidationException(val error: NameError) : IllegalArgumentException(error.name)
