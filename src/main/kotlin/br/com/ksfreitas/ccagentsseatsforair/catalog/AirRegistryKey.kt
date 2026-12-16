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
 * key as "not available" and keep the `acp.json` fallback working.
 *
 * A registry path is "ours" when it lies inside [catalogDir], the plugin folder that
 * holds the catalog files.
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
    }

    /** True when the path key exists in this IDE, so the catalog mode can be attempted. */
    fun isAvailable(): Boolean = access.hasKey(PATH_KEY)

    /**
     * True when the catalog key can be used without overriding someone else's setting:
     * the URL key is blank (or missing), and the path key is blank or lies inside [catalogDir].
     */
    fun isFreeOrOurs(): Boolean {
        if (valueOf(URL_KEY).isNotBlank()) return false
        val path = valueOf(PATH_KEY)
        return path.isBlank() || isInsideCatalogDir(path)
    }

    /** Points the Air catalog key at [file], stored as an absolute, normalized path. */
    fun point(file: Path) {
        access.set(PATH_KEY, file.toAbsolutePath().normalize().toString())
    }

    /**
     * Gives the path key back to its default, but only when the current value is ours.
     * A foreign or blank value is left untouched.
     */
    fun reset() {
        if (isInsideCatalogDir(valueOf(PATH_KEY))) access.reset(PATH_KEY)
    }

    /** Returns the value of [key], or an empty string when the key is missing. */
    private fun valueOf(key: String): String =
        if (access.hasKey(key)) access.get(key) else ""

    /**
     * True when [value] is a valid path inside [catalogDir]. Blank text and text that is
     * not a valid path are not inside.
     */
    private fun isInsideCatalogDir(value: String): Boolean {
        if (value.isBlank()) return false
        val path = try {
            Path.of(value).toAbsolutePath().normalize()
        } catch (_: InvalidPathException) {
            return false
        }
        return path.startsWith(catalogDir.toAbsolutePath().normalize())
    }
}
