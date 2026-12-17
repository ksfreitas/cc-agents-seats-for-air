package br.com.ksfreitas.ccagentsseatsforair.catalog

import com.intellij.openapi.util.registry.Registry
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.MissingResourceException

/**
 * Access to the IDE Registry, kept behind an interface so that [AirRegistryKey]
 * can be tested with an in-memory fake.
 */
interface RegistryAccess {
    /** Returns true when the Registry defines [key]. */
    fun hasKey(key: String): Boolean

    /** Returns the value of [key], or an empty string when the key is missing. */
    fun get(key: String): String

    /** Sets the value of [key]. */
    fun set(key: String, value: String)

    /** Resets [key] to its default value. */
    fun reset(key: String)
}

/**
 * [RegistryAccess] backed by the public IntelliJ Platform Registry API.
 */
object IdeRegistryAccess : RegistryAccess {
    // Registry.getAll() is internal API, so a missing key is detected through the public RegistryValue.asString, which throws for it.
    override fun hasKey(key: String): Boolean =
        try {
            Registry.get(key).asString()
            true
        } catch (_: MissingResourceException) {
            false
        }

    override fun get(key: String): String =
        if (hasKey(key)) Registry.get(key).asString() else ""

    override fun set(key: String, value: String) {
        Registry.get(key).setValue(value)
    }

    override fun reset(key: String) {
        Registry.get(key).resetToDefault()
    }
}

/**
 * Owns the two Registry keys that let JetBrains Air read the plugin's local ACP catalog.
 *
 * Caution: `air.acp.registry.path` and `air.acp.registry.url` belong to JetBrains Air.
 * They are not documented and may change or disappear in any Air version. This class is
 * the only place in the plugin that reads or writes them. Callers must treat a missing
 * key as "not available"; the catalog then fails and the accounts are not in Air.
 *
 * A registry path is "ours" when it lies inside [catalogDir], the plugin folder that
 * holds the catalog files, or when it is a catalog file this plugin wrote on another
 * machine or operating system (see [isOurs]).
 */
class AirRegistryKey(
    private val catalogDir: Path,
    private val access: RegistryAccess = IdeRegistryAccess,
) {
    companion object {
        /** Registry key that Air reads for a local catalog file. */
        const val PATH_KEY = "air.acp.registry.path"

        /** Registry key that Air reads for a remote catalog URL. */
        const val URL_KEY = "air.acp.registry.url"

        /** File name that this plugin gives its catalog files, for example registry-e158db1752d0.json. */
        private val CATALOG_FILE_NAME = Regex("""registry-[0-9a-f]+\.json""")
    }

    /** True when the path key exists in this IDE, so the catalog mode can be attempted. */
    fun isAvailable(): Boolean = access.hasKey(PATH_KEY)

    /**
     * True when the catalog key can be used without overriding someone else's setting:
     * the URL key is blank (or missing), and the path key is blank or is ours (see [isOurs]).
     */
    fun isFreeOrOurs(): Boolean {
        if (valueOf(URL_KEY).isNotBlank()) return false
        val path = valueOf(PATH_KEY)
        return path.isBlank() || isOurs(path)
    }

    /** Points the Air catalog key at [file], stored as an absolute, normalized path. */
    fun point(file: Path) {
        access.set(PATH_KEY, file.toAbsolutePath().normalize().toString())
    }

    /**
     * Gives the path key back to its default, but only when the current value is ours: a path
     * inside [catalogDir], or a catalog file this plugin wrote on another machine or operating
     * system (see [isOurs]). A foreign or blank value is left untouched.
     */
    fun reset() {
        if (isOurs(valueOf(PATH_KEY))) access.reset(PATH_KEY)
    }

    /** Returns the value of [key], or an empty string when the key is missing. */
    private fun valueOf(key: String): String =
        if (access.hasKey(key)) access.get(key) else ""

    /**
     * True when [value] is ours: a valid path inside [catalogDir], or a catalog file this plugin
     * wrote on another machine or operating system. Blank text is not ours. Text that is not a
     * valid path is not inside [catalogDir], but it can still be a catalog file from another OS.
     */
    private fun isOurs(value: String): Boolean {
        if (value.isBlank()) return false
        val path = try {
            Path.of(value).toAbsolutePath().normalize()
        } catch (_: InvalidPathException) {
            null
        }
        if (path != null && path.startsWith(catalogDir.toAbsolutePath().normalize())) return true
        // Settings Sync copies the Registry key across machines and operating systems, so the
        // value can be a Windows path on macOS, or the reverse. Path.of() does not treat such a
        // path as inside catalogDir, so the last three segments are checked, split on either
        // separator. Empty segments are ignored and nothing is trimmed.
        val segments = value.split('/', '\\').filter { it.isNotEmpty() }
        if (segments.size < 3) return false
        val (folder, catalog, file) = segments.takeLast(3)
        return folder == ".cc-agents-seats-for-air" && catalog == "catalog" && CATALOG_FILE_NAME.matches(file)
    }
}
