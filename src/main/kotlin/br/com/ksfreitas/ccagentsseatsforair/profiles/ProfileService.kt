package br.com.ksfreitas.ccagentsseatsforair.profiles

import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirBundle
import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirEnvironment
import br.com.ksfreitas.ccagentsseatsforair.claude.ClaudeCli
import br.com.ksfreitas.ccagentsseatsforair.notifications.CcAgentsSeatsForAirNotifier
import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfileValidationException
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfilesConfig
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service

/**
 * Application service for the Claude profiles: CRUD on profiles.json, the shared links of each
 * profile config dir, and the sync of the Air agents after every change.
 *
 * The logic lives in [ProfileOperations]; this class wires it to the production dependencies.
 * All methods do file and process IO; call them off the EDT.
 */
@Service(Service.Level.APP)
class ProfileService {
    private val ops = ProfileOperations(
        paths = { CcAgentsSeatsForAirEnvironment.paths },
        defaultName = { CcAgentsSeatsForAirBundle.message("profile.default.name") },
        locateClaude = { ClaudeCli.locate() },
        logout = { claude, profile -> ClaudeCli.logout(claude, profile) },
        sync = { CcAgentsSeatsForAirEnvironment.syncAgents() },
        onAgentsChanged = { CcAgentsSeatsForAirNotifier.agentsUpdated(null) },
        onDataNotDeleted = { path -> CcAgentsSeatsForAirNotifier.dataNotDeleted(null, path) },
    )

    /** Reads profiles.json, creating the default profile when it is missing. */
    fun load(): ProfilesConfig = ops.load()

    /**
     * Adds a profile, prepares its config dir (shared items) and syncs the Air agents.
     * Throws [ProfileValidationException] for a bad name.
     */
    fun add(name: String): Pair<Profile, LinkResult> = ops.add(name)

    /** Renames a profile; its id and folder are kept. Throws [ProfileValidationException] for a bad name. */
    fun rename(id: String, newName: String): Profile = ops.rename(id, newName)

    /**
     * Removes the profile. Throws [IllegalArgumentException], changing nothing, when the id is not
     * a valid profile id. When [deleteData] is true and the profile has its own config dir, signs
     * it out (errors ignored, only when claude is found) and deletes its profile folder.
     */
    fun remove(id: String, deleteData: Boolean) {
        ops.remove(id, deleteData)
    }

    /** Saves the order of the profiles; ids not listed keep their relative order at the end. */
    fun reorder(ids: List<String>) {
        ops.reorder(ids)
    }

    /** Sets the claude executable path; null or blank means automatic detection. */
    fun setClaudePath(path: String?) {
        ops.setClaudePath(path)
    }

    /**
     * Sets, for each profile id in [values], whether that account's chats also get the terminal's user-scope MCP
     * servers. The bridge rereads profiles.json on each turn, so the Air agents are not synced.
     */
    fun setUseTerminalMcp(values: Map<String, Boolean>) {
        ops.setUseTerminalMcp(values)
    }

    /**
     * Sets, for each profile id in [values], the color of that account's mascot. The Air agents are synced,
     * because the catalog depends on the color.
     */
    fun setIconColors(values: Map<String, MascotColor>) {
        ops.setIconColors(values)
    }

    /** Sets whether Claude Code's next-prompt suggestions are shown in the chat input. */
    fun setPromptSuggestions(value: Boolean) {
        ops.setPromptSuggestions(value)
    }

    /**
     * Re-applies the shared links for every profile with its own config dir, the default one included
     * (missing ones only) and returns, per profile name, the item names that are not shared.
     */
    fun repairSharing(): Map<String, List<String>> = ops.repairSharing()

    companion object {
        /** The application-wide instance. */
        fun getInstance(): ProfileService = service()
    }
}
