package br.com.ksfreitas.ccagentsseatsforair.icons

import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirEnvironment
import br.com.ksfreitas.ccagentsseatsforair.air.AirChatTab
import br.com.ksfreitas.ccagentsseatsforair.profiles.ProfileService
import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import br.com.ksfreitas.ccagentsseatsforair.shared.SessionAccountLookup
import br.com.ksfreitas.ccagentsseatsforair.usage.ChatAccountResolver
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import java.util.concurrent.ConcurrentHashMap

/**
 * Application service that holds, in memory, the mascot color of each account and of each open plugin chat file, so
 * that the tab icon can be painted without any file read.
 *
 * [reload] reads profiles.json and session-accounts.json and must run on a pooled thread. [colorOf] and [colorOfFile]
 * only read memory, so they are safe on the EDT, where the icon patcher calls them. Each project replaces the colors of
 * its own open chat files through [updateFileColors], so two open projects never overwrite each other.
 */
@Service(Service.Level.APP)
class AccountColorIndex {
    /** The profiles, agent ids and session accounts as of the last [reload]. */
    @Volatile
    private var snapshot: Snapshot = Snapshot(emptyMap(), emptyMap(), emptyMap())

    /** Colors of the open chat files, per project, as of each project's last refresh. */
    private val fileColors = ConcurrentHashMap<Project, Map<VirtualFile, FileColor>>()

    /**
     * The color of the account that the chat [sessionId] of agent [agentId] runs on, or null when it cannot be told.
     * Memory only, so it never does IO.
     */
    fun colorOf(agentId: String?, sessionId: String?): MascotColor? = snapshot.colorOf(agentId, sessionId)

    /**
     * The color of the open chat [file] as its project last computed it, with the agent id it was computed for, or
     * null. Memory only.
     */
    fun colorOfFile(file: VirtualFile): FileColor? = fileColors.values.firstNotNullOfOrNull { it[file] }

    /**
     * Reads profiles.json and the accounts of [sessionIds] from session-accounts.json, swaps them in as the snapshot, and
     * returns the snapshot that was swapped in, so that the caller can compute colors from it without racing another
     * project's reload. Pooled thread only. A failure throws, and the snapshot is left as it was.
     */
    internal fun reload(sessionIds: Collection<String>): Snapshot {
        val profiles = ProfileService.getInstance().load().profiles
        val lookup = SessionAccountLookup(CcAgentsSeatsForAirEnvironment.paths)
        val fresh = Snapshot(
            colors = profiles.associate { it.id to it.iconColor },
            agentProfiles = ChatAccountResolver.agentProfiles(profiles.map { it.id }),
            switched = sessionIds.distinct().associateWith { lookup.accountsOf(it) },
        )
        snapshot = fresh
        return fresh
    }

    /**
     * Replaces the colors of the open chat files of [project] with [colors]; an empty map removes them. Any thread.
     */
    fun updateFileColors(project: Project, colors: Map<VirtualFile, FileColor>) {
        if (colors.isEmpty()) fileColors.remove(project) else fileColors[project] = colors
    }

    /**
     * The accounts as of one reload: [colors] maps a profile id to its color, [agentProfiles] maps an agent id to its
     * profile id, and [switched] maps a session id to the accounts it may run on, pending first.
     */
    internal class Snapshot(
        val colors: Map<String, MascotColor>,
        val agentProfiles: Map<String, String>,
        val switched: Map<String, List<String>>,
    ) {
        /**
         * The color of the account that the chat runs on, or null. The account is chosen by
         * [ChatAccountResolver.profileOf]: pending first, then the account in use, then the agent's own profile.
         */
        fun colorOf(agentId: String?, sessionId: String?): MascotColor? {
            val tab = AirChatTab(sessionId, agentId)
            val profileId = ChatAccountResolver.profileOf(tab, { switched[it].orEmpty() }, agentProfiles) ?: return null
            return colors[profileId]
        }
    }

    companion object {
        /** The application-wide instance. */
        fun getInstance(): AccountColorIndex = service()

        /**
         * The cached color of a chat file for [agentId], or null. A cached color counts only for the agent it was
         * computed for. Once the composer switches the tab to another agent, the old color is stale until the next
         * round. Pure.
         */
        fun cachedColor(cached: FileColor?, agentId: String?): MascotColor? =
            if (cached != null && cached.agentId == agentId) cached.color else null
    }
}

/**
 * The mascot color of an open plugin chat file, with the agent id of the tab it was computed for, so that a color is
 * never shown for an agent it does not belong to.
 */
data class FileColor(val agentId: String?, val color: MascotColor)
