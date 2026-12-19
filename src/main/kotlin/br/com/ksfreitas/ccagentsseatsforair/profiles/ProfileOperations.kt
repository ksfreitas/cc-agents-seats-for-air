package br.com.ksfreitas.ccagentsseatsforair.profiles

import br.com.ksfreitas.ccagentsseatsforair.acp.SyncResult
import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfileStore
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfileValidationException
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfilesConfig
import com.intellij.openapi.diagnostic.logger
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * The logic behind [ProfileService]: CRUD on profiles.json, the shared links of each profile config
 * dir, and the sync of the Air agents after every change. Every environment dependency is a
 * parameter, so the logic can run against a temporary home in tests without the IDE.
 *
 * All methods do file and process IO; call them off the EDT.
 */
internal class ProfileOperations(
    /** Plugin data locations, read on each call. */
    private val paths: () -> CcAgentsSeatsForAirPaths,
    /** Name of the default profile, used when profiles.json has to be created. */
    private val defaultName: () -> String,
    /** Finds the claude executable, or null when it is not installed. */
    private val locateClaude: () -> Path?,
    /** Runs `claude auth logout` for a profile. */
    private val logout: (Path, Profile) -> Unit,
    /** Syncs the Air agents; null when the sync could not run. */
    private val sync: () -> SyncResult?,
    /** Called when the agent list changed. */
    private val onAgentsChanged: () -> Unit,
    /** Called with the profile folder when some of its files could not be deleted. */
    private val onDataNotDeleted: (Path) -> Unit,
    /** Deletes a profile folder; returns false when something is left behind. */
    private val deleteDir: (ConfigDirLinker, Path) -> Boolean = { linker, dir -> linker.deleteProfileDir(dir) },
) {

    /** Reads profiles.json, creating the default profile when it is missing. */
    fun load(): ProfilesConfig = store().load(defaultName())

    /**
     * Adds a profile, prepares its config dir (shared items) and syncs the Air agents.
     * Throws [ProfileValidationException] for a bad name.
     */
    fun add(name: String): Pair<Profile, LinkResult> {
        val profile = store().add(name)
        val link = ConfigDirLinker(paths().defaultClaudeDir).prepare(Path.of(profile.configDir!!))
        syncAgents()
        return profile to link
    }

    /**
     * Renames a profile; its id and folder are kept. Throws [ProfileValidationException] for a bad name.
     */
    fun rename(id: String, newName: String): Profile {
        val renamed = store().rename(id, newName)
        syncAgents()
        return renamed
    }

    /**
     * Removes the profile. The id is validated first: it must be a plain slug, must not be the
     * default id, and its folder must sit directly under profilesDir. Otherwise throws
     * [IllegalArgumentException] and changes nothing. When [deleteData] is true and the profile has
     * its own config dir, runs `claude auth logout` for it (errors ignored, only when claude is
     * found) and deletes its profile folder. Its usage file is deleted in every case, so the account stops
     * showing in the status bar. Nothing else is deleted.
     */
    fun remove(id: String, deleteData: Boolean) {
        require(isSafeId(id)) { "Invalid profile id" }
        val profile = load().find(id)
        store().remove(id)
        deleteUsageFile(id)
        if (deleteData && profile != null && profile.configDir != null) {
            locateClaude()?.let { claude -> runCatching { logout(claude, profile) } }
            val dir = paths().profilesDir.resolve(id)
            if (!deleteDir(ConfigDirLinker(paths().defaultClaudeDir), dir)) onDataNotDeleted(dir)
        }
        syncAgents()
    }

    /**
     * Saves the order of the profiles and syncs the Air agents. Ids not listed keep their relative order at the end.
     */
    fun reorder(ids: List<String>) {
        store().reorder(ids)
        syncAgents()
    }

    /** Sets the claude executable path; null or blank means automatic detection. */
    fun setClaudePath(path: String?) {
        store().setClaudePath(path)
        syncAgents()
    }

    /**
     * Sets, for each profile id in [values], whether that account's chats also get the terminal's user-scope MCP
     * servers. The bridge rereads profiles.json on each turn, so the Air agents are not synced.
     */
    fun setUseTerminalMcp(values: Map<String, Boolean>) {
        store().setUseTerminalMcp(values)
    }

    /**
     * Sets, for each profile id in [values], the color of that account's mascot. The catalog depends on the color,
     * so the Air agents are synced after the save.
     */
    fun setIconColors(values: Map<String, MascotColor>) {
        store().setIconColors(values)
        syncAgents()
    }

    /**
     * Sets whether Claude Code's next-prompt suggestions are shown. The bridge rereads profiles.json on each
     * turn, so the Air agents are not synced.
     */
    fun setPromptSuggestions(value: Boolean) {
        store().setPromptSuggestions(value)
    }

    /**
     * Re-applies the shared links for every profile with its own config dir (missing ones only), the default
     * one included, and returns, per profile name, the item names that are not shared.
     */
    fun repairSharing(): Map<String, List<String>> {
        val linker = ConfigDirLinker(paths().defaultClaudeDir)
        val notShared = LinkedHashMap<String, List<String>>()
        for ((_, name, configDir) in load().profiles) {
            val dir = configDir ?: continue
            notShared[name] = linker.prepare(Path.of(dir)).notShared
        }
        syncAgents()
        return notShared
    }

    private fun store(): ProfileStore = ProfileStore(paths())

    /** True when [id] is a plain slug, not the default id, and maps to a folder directly under profilesDir. */
    private fun isSafeId(id: String): Boolean {
        if (id == Profile.DEFAULT_ID) return false
        if (!SAFE_ID.matches(id)) return false
        val profilesDir = paths().profilesDir
        return profilesDir.resolve(id).normalize().parent == profilesDir.normalize()
    }

    /**
     * Deletes the usage file of profile [id]. A file that cannot be deleted is logged by exception class only,
     * because the message of the exception can contain the path.
     */
    private fun deleteUsageFile(id: String) {
        try {
            Files.deleteIfExists(paths().usageFile(id))
        } catch (e: IOException) {
            log.warn("Could not delete the usage file of a removed profile: ${e.javaClass.simpleName}")
        }
    }

    /** Syncs the Air agents and reports the change only when the agent registry actually changed. */
    private fun syncAgents() {
        val result = sync()
        if (result?.changed == true) onAgentsChanged()
    }

    private companion object {
        /** Profile ids as ProfileStore generates them: lowercase words joined by single hyphens. */
        val SAFE_ID = Regex("^[a-z0-9]+(-[a-z0-9]+)*$")

        val log = logger<ProfileOperations>()
    }
}
