package br.com.ksfreitas.ccagentsseatsforair.startup

import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirEnvironment
import br.com.ksfreitas.ccagentsseatsforair.air.PromptSuggestionWatcher
import br.com.ksfreitas.ccagentsseatsforair.catalog.AgentCatalogService
import br.com.ksfreitas.ccagentsseatsforair.claude.ClaudeCli
import br.com.ksfreitas.ccagentsseatsforair.icons.ChatTabIconRefresher
import br.com.ksfreitas.ccagentsseatsforair.notifications.CcAgentsSeatsForAirNotifier
import br.com.ksfreitas.ccagentsseatsforair.profiles.ProfileService
import br.com.ksfreitas.ccagentsseatsforair.shared.ClaudeLocator
import br.com.ksfreitas.ccagentsseatsforair.shared.IdeEntrypointSetting
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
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
        // Per project, so it sits above the once-per-session guard below, which returns for every project after the first.
        // Its own try, so a failure here never stops the steps below.
        try {
            project.service<ChatTabIconRefresher>().start()
        } catch (e: Exception) {
            log.warn("The chat tab colors could not be started: ${e.javaClass.simpleName}")
        }
        if (!ran.compareAndSet(false, true)) return
        // Its own try, so a failure here never stops the steps below.
        try {
            startPromptSuggestions()
        } catch (e: Exception) {
            log.warn("The prompt suggestions could not be started: ${e.javaClass.simpleName}")
        }
        // Its own try, so a failure here never stops the steps below.
        try {
            ensureIdeEntrypointInUserSettings()
        } catch (e: Exception) {
            log.warn("The IDE entrypoint setting could not be written: ${e.javaClass.simpleName}")
        }
        clearObsoletePreferences()
        // execute() already runs off the EDT, so the file and process work is done here.
        val result = CcAgentsSeatsForAirEnvironment.syncAgents()
        if (result?.changed == true) CcAgentsSeatsForAirNotifier.agentsUpdated(project)
        checkClaude(project)
        checkSharing(project)
        // appFrameCreated does not fire for a plugin that is loaded without a restart, so start the catalog
        // mode here too. It does nothing when it is already running.
        AgentCatalogService.getInstance().start()
    }

    /**
     * Starts the prompt suggestion watcher when its option is on, and stops it otherwise. profiles.json is read
     * here, off the EDT; a profiles.json that cannot be read counts as the option being off.
     */
    private fun startPromptSuggestions() {
        val enabled = runCatching { ProfileService.getInstance().load().promptSuggestions }.getOrDefault(false)
        PromptSuggestionWatcher.getInstance().apply(enabled)
    }

    /**
     * Adds `CLAUDE_CODE_ENTRYPOINT` = `claude-vscode` to the `env` block of `~/.claude/settings.json`, so that
     * Claude Code identifies the IDE. A value the user already set is kept. Only the outcome name is logged.
     */
    private fun ensureIdeEntrypointInUserSettings() {
        val settingsFile = CcAgentsSeatsForAirEnvironment.paths.defaultClaudeDir.resolve("settings.json")
        ensureIdeEntrypoint(settingsFile)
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

        private val log = logger<CcAgentsSeatsForAirStartup>()
    }
}

/** Removes the IDE preferences of options the plugin dropped, so they do not linger. */
internal fun clearObsoletePreferences(properties: PropertiesComponent = PropertiesComponent.getInstance()) {
    // Removes the setting of the dropped Claude icon patch.
    properties.unsetValue("cc-agents-seats-for-air.claudeIcon")
    // Removes the setting of the dropped legacy agents option.
    properties.unsetValue("cc-agents-seats-for-air.legacyAgents")
    // Removes the setting of the dropped catalog mode option; the catalog is always on.
    properties.unsetValue("cc-agents-seats-for-air.catalogMode")
}

/** Logger of the top-level startup functions, which cannot reach the companion's private logger. */
private val ideEntrypointLog = logger<CcAgentsSeatsForAirStartup>()

/**
 * Adds `CLAUDE_CODE_ENTRYPOINT` to the `env` block of [settingsFile] through [IdeEntrypointSetting.ensure], and logs
 * the outcome by name only: a warning when the file was skipped, an info line otherwise. Returns the outcome.
 */
internal fun ensureIdeEntrypoint(settingsFile: Path): IdeEntrypointSetting.Outcome {
    val outcome = IdeEntrypointSetting.ensure(settingsFile)
    val message = "The IDE entrypoint setting: ${outcome.name}"
    when (outcome) {
        IdeEntrypointSetting.Outcome.SKIPPED_UNREADABLE,
        IdeEntrypointSetting.Outcome.SKIPPED_ENV_NOT_OBJECT -> ideEntrypointLog.warn(message)
        else -> ideEntrypointLog.info(message)
    }
    return outcome
}
