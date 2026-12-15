package br.com.ksfreitas.ccagentsseatsforair.startup

import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirEnvironment
import br.com.ksfreitas.ccagentsseatsforair.claude.ClaudeCli
import br.com.ksfreitas.ccagentsseatsforair.icons.ClaudeIconPatch
import br.com.ksfreitas.ccagentsseatsforair.icons.ClaudeIconSetting
import br.com.ksfreitas.ccagentsseatsforair.notifications.CcAgentsSeatsForAirNotifier
import br.com.ksfreitas.ccagentsseatsforair.profiles.ProfileService
import br.com.ksfreitas.ccagentsseatsforair.shared.ClaudeLocator
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs off the EDT whenever a project opens, including the projects already open when the plugin
 * is loaded without a restart. Each time it applies the Claude icon patch when that option is on;
 * the rest runs once per IDE session, when the first project opens. It syncs the Air agent list,
 * warns when claude is missing or older than [ClaudeLocator.MIN_VERSION], and re-links the shared
 * items of every account, warning about the items that still cannot be shared. Warnings only
 * notify; nothing here blocks the IDE.
 */
class CcAgentsSeatsForAirStartup : ProjectActivity {
    override suspend fun execute(project: Project) {
        // appFrameCreated never fires for a plugin loaded without a restart, so the icon patch also runs here (it is idempotent).
        if (ClaudeIconSetting.enabled) ClaudeIconPatch.apply()
        if (!ran.compareAndSet(false, true)) return
        // execute() already runs off the EDT, so the file and process work is done here.
        val result = CcAgentsSeatsForAirEnvironment.syncAgents()
        when {
            result == null && CcAgentsSeatsForAirEnvironment.bridgeJar() == null -> CcAgentsSeatsForAirNotifier.bridgeMissing(project)
            result?.changed == true -> CcAgentsSeatsForAirNotifier.agentsUpdated(project)
        }
        checkClaude(project)
        checkSharing(project)
    }

    /** Warns when claude is not installed, or when the installed version is older than the minimum. */
    private fun checkClaude(project: Project) {
        val claude = ClaudeCli.locate()
        if (claude == null) {
            CcAgentsSeatsForAirNotifier.claudeMissing(project)
            return
        }
        val version = ClaudeCli.version(claude) ?: return
        if (!ClaudeLocator.isSupported(version)) {
            CcAgentsSeatsForAirNotifier.claudeTooOld(project, version, ClaudeLocator.MIN_VERSION)
        }
    }

    /** Re-links the shared items of every account and warns about the ones that still are not shared. */
    private fun checkSharing(project: Project) {
        val notShared = runCatching { ProfileService.getInstance().repairSharing() }.getOrNull() ?: return
        val items = notShared.filterValues { it.isNotEmpty() }
        if (items.isEmpty()) return
        CcAgentsSeatsForAirNotifier.notShared(
            project,
            items.entries.joinToString("; ") { (name, list) -> "$name: ${list.joinToString(", ")}" },
        )
    }

    companion object {
        /** Guards against repeating the sync when more projects open in the same session. */
        private val ran = AtomicBoolean(false)
    }
}
