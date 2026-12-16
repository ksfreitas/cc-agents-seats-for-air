package br.com.ksfreitas.ccagentsseatsforair.startup

import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirEnvironment
import br.com.ksfreitas.ccagentsseatsforair.catalog.AgentCatalogService
import br.com.ksfreitas.ccagentsseatsforair.claude.ClaudeCli
import br.com.ksfreitas.ccagentsseatsforair.notifications.CcAgentsSeatsForAirNotifier
import br.com.ksfreitas.ccagentsseatsforair.profiles.ProfileService
import br.com.ksfreitas.ccagentsseatsforair.shared.ClaudeLocator
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs off the EDT whenever a project opens, including the projects already open when the plugin
 * is loaded without a restart. The work runs once per IDE session, when the first project opens.
 * It syncs the Air agent list, warns when claude is missing or older than [ClaudeLocator.MIN_VERSION],
 * and re-links the shared items of every account, warning about the items that still cannot be
 * shared. Warnings only notify; nothing here blocks the IDE.
 */
class CcAgentsSeatsForAirStartup : ProjectActivity {
    override suspend fun execute(project: Project) {
        if (!ran.compareAndSet(false, true)) return
        // Removes the setting of the dropped Claude icon patch, so the obsolete preference does not linger.
        PropertiesComponent.getInstance().unsetValue("cc-agents-seats-for-air.claudeIcon")
        // Removes the setting of the dropped legacy agents option; LegacyAgentsPolicy decides on its own now.
        PropertiesComponent.getInstance().unsetValue("cc-agents-seats-for-air.legacyAgents")
        // execute() already runs off the EDT, so the file and process work is done here.
        val result = CcAgentsSeatsForAirEnvironment.syncAgents()
        when {
            result == null && CcAgentsSeatsForAirEnvironment.bridgeJar() == null -> CcAgentsSeatsForAirNotifier.bridgeMissing(project)
            result?.changed == true -> CcAgentsSeatsForAirNotifier.agentsUpdated(project)
        }
        checkClaude(project)
        checkSharing(project)
        // appFrameCreated does not fire for a plugin that is loaded without a restart, so start the catalog
        // mode here too. It does nothing when it is already running or the preference is off.
        AgentCatalogService.getInstance().start()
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
        // The first start after the default account got its own config folder asks for a new sign-in,
        // because the sign-in is kept per config folder.
        val defaultDir = runCatching {
            ProfileService.getInstance().load().find(Profile.DEFAULT_ID)?.configDir?.let { Path.of(it) }
        }.getOrNull()
        val defaultDirExisted = defaultDir == null || runCatching { Files.isDirectory(defaultDir) }.getOrDefault(true)
        val notShared = runCatching { ProfileService.getInstance().repairSharing() }.getOrNull() ?: return
        if (!defaultDirExisted && Files.isDirectory(defaultDir)) {
            CcAgentsSeatsForAirNotifier.defaultAccountOwnFolder(project)
        }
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
