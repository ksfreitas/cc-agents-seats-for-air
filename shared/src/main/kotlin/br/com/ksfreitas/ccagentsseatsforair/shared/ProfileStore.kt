package br.com.ksfreitas.ccagentsseatsforair.shared

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.text.Normalizer
import java.time.Instant

/**
 * Reads and writes profiles.json. Call [load] once at startup with the bundle's default name,
 * so that a newly created default profile gets the localized name.
 */
class ProfileStore(
    private val paths: CcAgentsSeatsForAirPaths,
    private val clock: () -> Instant = Instant::now,
    private val random: java.util.Random = java.security.SecureRandom(),
) {
    /**
     * Loads profiles.json; when missing, without a "default" profile, without a configDir for the default profile,
     * or with configDir values under a legacy home, it is normalized and persisted. Legacy configDir values are
     * moved to the current home. A default profile without a configDir is given its own folder, and that is
     * persisted too. Throws CorruptJsonException when profiles.json exists but cannot be parsed; the file is left
     * untouched.
     */
    fun load(defaultName: String = DEFAULT_NAME): ProfilesConfig {
        val current = JsonFiles.readObject(paths.profilesFile, quarantine = false) { JsonObject(emptyMap()) }
        val complete = profilesOf(current).find { it.id == Profile.DEFAULT_ID }?.configDir != null &&
            rawProfiles(current).all { rehomeProfile(it) == it }
        if (complete) return parse(current)
        val updated = JsonFiles.update(paths.profilesFile, { JsonObject(emptyMap()) }, quarantine = false) { old ->
            normalize(old, defaultName)
        }
        return parse(updated)
    }

    /** Adds a profile with a generated id and returns it. Throws [ProfileValidationException] for a bad name. */
    fun add(name: String): Profile {
        var created: Profile? = null
        JsonFiles.update(paths.profilesFile, { JsonObject(emptyMap()) }, quarantine = false) { old ->
            val root = normalize(old, DEFAULT_NAME)
            val existing = profilesOf(root)
            validateName(name, existing)?.let { throw ProfileValidationException(it) }
            val trimmed = name.trim()
            val id = newId(trimmed, existing)
            val profile = Profile(
                id = id,
                name = trimmed,
                configDir = CcAgentsSeatsForAirPaths.toPortable(paths.profileConfigDir(id)),
                createdAt = clock().toString(),
                iconColor = MascotColor.firstUnused(existing.map { it.iconColor }),
            )
            created = profile
            val raw = rawProfiles(root)
            raw.add(profile.toJson())
            withProfiles(root, raw)
        }
        return checkNotNull(created) { "profile was not created" }
    }

    /** Renames a profile (id and folder are kept). Throws for an unknown id or an invalid name. */
    fun rename(id: String, newName: String): Profile {
        var renamed: Profile? = null
        JsonFiles.update(paths.profilesFile, { JsonObject(emptyMap()) }, quarantine = false) { old ->
            val root = normalize(old, DEFAULT_NAME)
            val existing = profilesOf(root)
            val target = existing.find { it.id == id }
                ?: throw IllegalArgumentException("Unknown profile: $id")
            validateName(newName, existing, exceptId = id)?.let { throw ProfileValidationException(it) }
            val trimmed = newName.trim()
            val raw = rawProfiles(root)
            val index = raw.indexOfFirst { (it as? JsonObject)?.string("id") == id }
            // Keep unknown fields of the profile object; only the name changes.
            val original = raw[index] as JsonObject
            raw[index] = JsonObject(original + ("name" to JsonPrimitive(trimmed)))
            renamed = target.copy(name = trimmed)
            withProfiles(root, raw)
        }
        return checkNotNull(renamed) { "profile was not renamed" }
    }

    /** Removes a profile from the list. The default profile cannot be removed; an unknown id is a no-op. */
    fun remove(id: String) {
        require(id != Profile.DEFAULT_ID) { "The default profile cannot be removed" }
        mutate { root ->
            val raw = rawProfiles(root).filterNot { (it as? JsonObject)?.string("id") == id }
            withProfiles(root, raw)
        }
    }

    /**
     * Sets the order of the profiles: the ids in [ids] come first, in the order given. Unknown and repeated ids
     * are ignored; the profiles not listed keep their current relative order after them. Unknown fields of the
     * profile objects are kept.
     */
    fun reorder(ids: List<String>) {
        mutate { root ->
            val raw = rawProfiles(root)
            val wanted = ids.distinct()
            val listed = wanted.flatMap { id -> raw.filter { (it as? JsonObject)?.string("id") == id } }
            val rest = raw.filter { element ->
                val id = (element as? JsonObject)?.string("id")
                id == null || id !in wanted
            }
            withProfiles(root, listed + rest)
        }
    }

    /** Sets the path to the claude executable; null or blank means automatic detection. */
    fun setClaudePath(path: String?) {
        val value = path?.trim()?.takeIf { it.isNotEmpty() }
        mutate { root -> JsonObject(root + ("claudePath" to jsonString(value))) }
    }

    /** Sets whether claude runs with prompt suggestions, and the plugin fills Air's chat input with the suggestion. */
    fun setPromptSuggestions(value: Boolean) {
        mutate { root -> JsonObject(root + ("promptSuggestions" to JsonPrimitive(value))) }
    }

    /**
     * Sets, for each profile id in [values], whether that account's chats also get the terminal's user-scope MCP
     * servers from ~/.claude.json. Ids that are not in the file are ignored; unknown fields of the profile objects
     * are kept.
     */
    fun setUseTerminalMcp(values: Map<String, Boolean>) {
        mutate { root ->
            val raw = rawProfiles(root).map { element ->
                val profile = element as? JsonObject ?: return@map element
                val value = profile.string("id")?.let { values[it] } ?: return@map element
                JsonObject(profile + ("useTerminalMcp" to JsonPrimitive(value)))
            }
            withProfiles(root, raw)
        }
    }

    /**
     * Sets, for each profile id in [values], the color of that account's mascot icon. Ids that are not in the file are
     * ignored; unknown fields of the profile objects are kept.
     */
    fun setIconColors(values: Map<String, MascotColor>) {
        mutate { root ->
            val raw = rawProfiles(root).map { element ->
                val profile = element as? JsonObject ?: return@map element
                val value = profile.string("id")?.let { values[it] } ?: return@map element
                JsonObject(profile + ("iconColor" to JsonPrimitive(value.key)))
            }
            withProfiles(root, raw)
        }
    }

    /** Applies [transform] to the normalized file content and persists the result under the file lock. */
    private fun mutate(transform: (JsonObject) -> JsonObject) {
        JsonFiles.update(paths.profilesFile, { JsonObject(emptyMap()) }, quarantine = false) { old ->
            transform(normalize(old, DEFAULT_NAME))
        }
    }

    /**
     * Fills missing fields and the default profile, gives the default profile its own folder, moves legacy
     * configDir values to the current home, and keeps unknown top-level fields.
     */
    private fun normalize(old: JsonObject, defaultName: String): JsonObject {
        val raw = rawProfiles(old).map { withOwnDefaultFolder(rehomeProfile(it)) }.toMutableList()
        if (raw.none { (it as? JsonObject)?.string("id") == Profile.DEFAULT_ID }) {
            val ownFolder = CcAgentsSeatsForAirPaths.toPortable(paths.profileConfigDir(Profile.DEFAULT_ID))
            raw.add(0, Profile(Profile.DEFAULT_ID, defaultName, ownFolder, clock().toString()).toJson())
        }
        return withProfiles(old, raw)
    }

    /**
     * Returns [element] with its configDir moved from a legacy home to the same relative path under the current
     * home. Other elements, and profiles whose configDir is not under a legacy home, are returned as they are.
     */
    private fun rehomeProfile(element: JsonElement): JsonElement {
        val profile = element as? JsonObject ?: return element
        val configDir = profile.string("configDir") ?: return element
        val moved = rehomedConfigDir(configDir) ?: return element
        return JsonObject(profile + ("configDir" to JsonPrimitive(moved)))
    }

    /**
     * Returns the portable form of [configDir] under the current home when it lies under a legacy home, or null
     * when it does not, when it is not an absolute path, or when it already names the same place.
     */
    private fun rehomedConfigDir(configDir: String): String? {
        val path = try {
            Path.of(configDir).normalize()
        } catch (_: InvalidPathException) {
            return null
        }
        if (!path.isAbsolute) return null
        for (name in CcAgentsSeatsForAirPaths.LEGACY_HOME_DIR_NAMES) {
            val legacy = paths.userHome.resolve(name).normalize()
            if (!path.startsWith(legacy)) continue
            val target = paths.home.resolve(legacy.relativize(path)).normalize()
            return if (target == path) null else CcAgentsSeatsForAirPaths.toPortable(target)
        }
        return null
    }

    /**
     * Returns [element] with the default profile given its own config folder when its configDir is missing or JSON
     * null. The default account does not use ~/.claude as its config folder: Air's built-in Claude Code
     * integration watches ~/.claude/projects, and that would list every chat of the default account twice. A configDir
     * set by hand, including one that points to ~/.claude, is kept. Any other configDir, including a hand-edited one,
     * and any other element, is returned as it is.
     */
    private fun withOwnDefaultFolder(element: JsonElement): JsonElement {
        val profile = element as? JsonObject ?: return element
        if (profile.string("id") != Profile.DEFAULT_ID) return element
        val configDir = profile["configDir"]
        if (configDir != null && configDir !is JsonNull) return element
        val ownFolder = CcAgentsSeatsForAirPaths.toPortable(paths.profileConfigDir(Profile.DEFAULT_ID))
        return JsonObject(profile + ("configDir" to JsonPrimitive(ownFolder)))
    }

    /** Returns a copy of [root] with the given profile list and the standard top-level fields. */
    private fun withProfiles(
        root: JsonObject,
        raw: List<JsonElement>,
    ): JsonObject = JsonObject(
        root + mapOf(
            "version" to JsonPrimitive(1),
            "claudePath" to jsonString(root.string("claudePath")),
            "promptSuggestions" to JsonPrimitive(root.bool("promptSuggestions") ?: false),
            "profiles" to JsonArray(raw),
        )
    )

    /**
     * Returns a mutable copy of the "profiles" array of [root]. A missing key gives an empty list; a value
     * that is not an array throws CorruptJsonException, because rewriting it would discard its content.
     */
    private fun rawProfiles(root: JsonObject): MutableList<JsonElement> {
        val value = root["profiles"] ?: return mutableListOf()
        return (value as? JsonArray)?.toMutableList()
            ?: throw CorruptJsonException(paths.profilesFile)
    }

    private fun profilesOf(root: JsonObject): List<Profile> =
        rawProfiles(root).mapNotNull { element -> (element as? JsonObject)?.let { Profile.fromJson(it) } }

    private fun parse(root: JsonObject): ProfilesConfig = ProfilesConfig(
        claudePath =root.string("claudePath")?.takeIf { it.isNotBlank() },
        promptSuggestions = root.bool("promptSuggestions") ?: false,
        profiles = profilesOf(root),
    )

    /** Builds "<slug>-<4 hex digits>" and retries until the id is not taken. */
    private fun newId(name: String, taken: List<Profile>): String {
        val prefix = slugify(name)
        var id: String
        do {
            id = "$prefix-${random.nextInt(0x10000).toString(16).padStart(4, '0')}"
        } while (taken.any { it.id == id })
        return id
    }

    companion object {
        /** Maximum length of a profile name, in characters. */
        const val MAX_NAME = 40

        private const val DEFAULT_NAME = "Default"
        private const val FALLBACK_SLUG = "profile"
        private val COMBINING_MARKS = Regex("\\p{Mn}+")
        private val NON_ALPHANUMERIC = Regex("[^a-z0-9]+")

        /**
         * Returns the reason [name] is invalid, or null when it is valid.
         * The name is trimmed first; [exceptId] is excluded from the duplicate check.
         */
        fun validateName(name: String, existing: List<Profile>, exceptId: String? = null): NameError? {
            val trimmed = name.trim()
            if (trimmed.isEmpty()) return NameError.EMPTY
            if (trimmed.length > MAX_NAME) return NameError.TOO_LONG
            if (trimmed.any { it == '·' || it.isISOControl() }) return NameError.INVALID_CHAR
            val duplicate = existing.any { it.id != exceptId && it.name.equals(trimmed, ignoreCase = true) }
            return if (duplicate) NameError.DUPLICATE else null
        }

        /**
         * Turns a name into an id prefix: accents removed, lowercase, runs of non [a-z0-9]
         * replaced by '-', at most [MAX_NAME] characters. Returns "profile" when nothing is left.
         */
        fun slugify(name: String): String {
            val plain = Normalizer.normalize(name, Normalizer.Form.NFD).replace(COMBINING_MARKS, "")
            val slug = plain.lowercase()
                .replace(NON_ALPHANUMERIC, "-")
                .trim('-')
                .take(MAX_NAME)
                .trimEnd('-')
            return slug.ifEmpty { FALLBACK_SLUG }
        }
    }
}

/** Encodes a nullable string as a JSON string, or JSON null. */
private fun jsonString(value: String?): JsonElement = if (value == null) JsonNull else JsonPrimitive(value)
