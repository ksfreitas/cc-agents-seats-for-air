package br.com.ksfreitas.ccagentsseatsforair.settings

import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirBundle
import br.com.ksfreitas.ccagentsseatsforair.air.PromptSuggestionWatcher
import br.com.ksfreitas.ccagentsseatsforair.catalog.AgentCatalogService
import br.com.ksfreitas.ccagentsseatsforair.catalog.CatalogTexts
import br.com.ksfreitas.ccagentsseatsforair.claude.ClaudeCli
import br.com.ksfreitas.ccagentsseatsforair.profiles.ProfileService
import br.com.ksfreitas.ccagentsseatsforair.shared.AuthState
import br.com.ksfreitas.ccagentsseatsforair.shared.ClaudeLocator
import br.com.ksfreitas.ccagentsseatsforair.shared.CorruptJsonException
import br.com.ksfreitas.ccagentsseatsforair.shared.NameError
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfileStore
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfileValidationException
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfilesConfig
import com.intellij.icons.AllIcons
import com.intellij.ide.ActivityTracker
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.InputValidatorEx
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.util.text.HtmlChunk
import com.intellij.ui.ToolbarDecorator
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.table.JBTable
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.ui.ColumnInfo
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.ListTableModel
import java.awt.Component
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.ListSelectionModel

/**
 * Settings > AI > Air > CC Agents Seats for Air: the Claude accounts (add, rename, remove, reorder, sign in,
 * sign out, refresh, repair sharing), the claude executable path, the prompt suggestions option and the Terminal
 * MCP column. Sign In and Sign Out are enabled by the state of the selected account.
 *
 * Account actions take effect at once, while the executable path, prompt suggestions and the Terminal MCP column
 * are saved with Apply. Service, process and locator calls run on pooled threads; the UI is updated on the EDT.
 */
class CcAgentsSeatsForAirConfigurable : BoundConfigurable(CcAgentsSeatsForAirBundle.message("settings.displayName")) {
    /**
     * One row of the accounts table; [state] and [method] are filled after the status check. [authState]
     * is the state the check reported (null while checking or when claude gives none). [checked] is true
     * once the status check answered; a row with [checked] false is still "checking".
     */
    data class Row(
        val profile: Profile,
        var state: String,
        var method: String,
        val authState: AuthState? = null,
        val checked: Boolean = false,
    )

    private val nameColumn = object : ColumnInfo<Row, String>(CcAgentsSeatsForAirBundle.message("settings.column.name")) {
        override fun valueOf(item: Row): String = item.profile.name
    }

    private val stateColumn = object : ColumnInfo<Row, String>(CcAgentsSeatsForAirBundle.message("settings.column.state")) {
        override fun valueOf(item: Row): String = item.state
    }

    private val methodColumn = object : ColumnInfo<Row, String>(CcAgentsSeatsForAirBundle.message("settings.column.method")) {
        override fun valueOf(item: Row): String = item.method
    }

    /** Terminal MCP value of each account, keyed by profile id: what profiles.json has. Filled by [updateTerminalMcp]. */
    private val savedTerminalMcp: MutableMap<String, Boolean> = mutableMapOf()

    /**
     * Terminal MCP edits not applied yet, keyed by profile id. They live in these maps, not in [Row], because a
     * status check replaces the rows while the user is editing them.
     */
    private val pendingTerminalMcp: MutableMap<String, Boolean> = mutableMapOf()

    /**
     * The Terminal MCP checkbox of each account. It shows the pending edit, else the saved value, else the profile's
     * own value. Editing it only records the edit; Apply saves it.
     */
    private val terminalMcpColumn = object : ColumnInfo<Row, Boolean>(CcAgentsSeatsForAirBundle.message("settings.column.terminalMcp")) {
        override fun valueOf(item: Row): Boolean =
            terminalMcpValue(item.profile.id, pendingTerminalMcp, savedTerminalMcp, item.profile.useTerminalMcp)

        override fun setValue(item: Row, value: Boolean) {
            pendingTerminalMcp[item.profile.id] = value
            // Makes the Settings dialog ask isModified() again, so that Apply is enabled.
            ActivityTracker.getInstance().inc()
        }

        override fun isCellEditable(item: Row): Boolean = true

        override fun getColumnClass(): Class<*> = Boolean::class.javaObjectType

        override fun getTooltipText(): String = CcAgentsSeatsForAirBundle.message("settings.column.terminalMcp.tooltip")
    }

    private val tableModel = ListTableModel<Row>(nameColumn, stateColumn, methodColumn, terminalMcpColumn)
    private val table = JBTable(tableModel).apply {
        setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
        // The Terminal MCP column is narrow: its preferred and maximum width are its header text plus some padding.
        val header = tableHeader
        val columnWidth = header.getFontMetrics(header.font).stringWidth(terminalMcpColumn.name) + JBUI.scale(16)
        columnModel.getColumn(tableModel.columnCount - 1).apply {
            preferredWidth = columnWidth
            maxWidth = columnWidth
        }
    }

    /** Profiles of the last load; used by the name check. */
    private var profiles: List<Profile> = emptyList()

    private val claudeField = TextFieldWithBrowseButton().apply {
        addBrowseFolderListener(
            null,
            FileChooserDescriptorFactory.singleFile().withTitle(CcAgentsSeatsForAirBundle.message("settings.claudePath.label")),
        )
    }

    /** Result of the last check of the claude path field, shown under the field. */
    private val claudeInfo = JBLabel()

    /**
     * State of the catalog mode, shown next to its refresh button; set by [updateCatalogStatus] and [refreshCatalog].
     * The text is wrapped as HTML so a long status breaks into lines instead of widening the page.
     */
    private val catalogStatus = JBLabel().apply { isAllowAutoWrapping = true }

    // Values bound to the page controls. They change only on reset (taken from profiles.json) and
    // on apply (taken from the controls); the saved* fields hold what profiles.json has.
    private var claudePathText = ""
    private var promptSuggestionsValue = false
    private var savedClaudePath = ""
    private var savedPromptSuggestions = false

    /**
     * Counts the reloads. A reload, or a status check queued by an older reload, that finds a newer
     * one started is dropped.
     */
    @Volatile
    private var reloadGeneration = 0

    /**
     * Counts the moves of the accounts table. A reload that started before a move shows the table order
     * again, so the list it loaded before the move does not replace the new order.
     */
    @Volatile
    private var moveEpoch = 0

    /** Runs the sign-in status checks, at most 4 at a time, so repeated reloads do not stack processes. */
    private val statusExecutor = AppExecutorUtil.createBoundedApplicationPoolExecutor("CC Agents Seats for Air status", 4)

    /**
     * Serial queue (one thread) for the saves of the account order and the reload that follows them, so quick
     * clicks are written in order and a reload does not read the file before a queued save.
     */
    private val reorderExecutor = AppExecutorUtil.createBoundedApplicationPoolExecutor("CC Agents Seats for Air reorder", 1)

    /**
     * Number of account order saves queued on [reorderExecutor] and not started yet. Counted on the EDT when a
     * save is queued and decremented by the save; see [moveSelected] for how a save uses it.
     */
    private val pendingSaves = java.util.concurrent.atomic.AtomicInteger()

    private lateinit var dialogPanel: DialogPanel

    /** Builds the page. The accounts and the bound values are filled by [reset]. */
    override fun createPanel(): DialogPanel {
        val decorator = ToolbarDecorator.createDecorator(table)
            .setAddAction { addAccount() }
            .setAddActionName(CcAgentsSeatsForAirBundle.message("settings.action.add"))
            .setEditAction { renameAccount() }
            .setEditActionName(CcAgentsSeatsForAirBundle.message("settings.action.rename"))
            .setRemoveAction { removeAccount() }
            .setRemoveActionName(CcAgentsSeatsForAirBundle.message("settings.action.remove"))
            .setRemoveActionUpdater { selectedRow()?.profile?.isDefault == false }
            .setMoveUpAction { moveSelected(-1) }
            .setMoveUpActionUpdater { table.selectedRow > 0 }
            .setMoveDownAction { moveSelected(1) }
            .setMoveDownActionUpdater { table.selectedRow in 0 until tableModel.rowCount - 1 }
            .addExtraAction(
                extraAction(
                    CcAgentsSeatsForAirBundle.message("settings.action.login"),
                    AllIcons.Actions.Execute,
                    enabledWhen = ::signInEnabled,
                ) { signIn() },
            )
            .addExtraAction(
                extraAction(
                    CcAgentsSeatsForAirBundle.message("settings.action.logout"),
                    AllIcons.Actions.Exit,
                    enabledWhen = ::signOutEnabled,
                ) { signOut() },
            )
            .addExtraAction(extraAction(CcAgentsSeatsForAirBundle.message("settings.action.refresh"), AllIcons.Actions.Refresh) { reload(bindValues = false) })
            .addExtraAction(extraAction(CcAgentsSeatsForAirBundle.message("settings.action.repair"), AllIcons.Actions.Checked) { repairSharing() })

        dialogPanel = panel {
            group(CcAgentsSeatsForAirBundle.message("settings.profiles.title")) {
                row { cell(decorator.createPanel()).align(Align.FILL) }.resizableRow()
                row { comment(CcAgentsSeatsForAirBundle.message("settings.profiles.comment")) }
            }
            row(CcAgentsSeatsForAirBundle.message("settings.claudePath.label")) {
                cell(claudeField)
                    .align(AlignX.FILL)
                    .bindText({ claudePathText }, { claudePathText = it })
                button(CcAgentsSeatsForAirBundle.message("settings.claudePath.detect")) { detectClaude() }
            }
            row { cell(claudeInfo) }
            row {
                checkBox(CcAgentsSeatsForAirBundle.message("settings.promptSuggestions"))
                    .comment(CcAgentsSeatsForAirBundle.message("settings.promptSuggestions.comment"))
                    .bindSelected({ promptSuggestionsValue }, { promptSuggestionsValue = it })
            }
            row {
                cell(catalogStatus)
                    .align(AlignX.FILL)
                    .resizableColumn()
                button(CatalogTexts.refresh()) { refreshCatalog() }
            }
        }
        return dialogPanel
    }

    /** Reloads the bound values and the accounts; the framework calls this when the page opens. */
    override fun reset() {
        super.reset()
        // Reset drops the Terminal MCP edits at once, so they are gone even if the reload below fails.
        pendingTerminalMcp.clear()
        updateCatalogStatus()
        reload(bindValues = true)
    }

    /** Makes the status checks still queued skip their work when the page is closed. */
    override fun disposeUIResources() {
        ++reloadGeneration
        super.disposeUIResources()
    }

    /**
     * The DSL bindings compare the controls with the bound values, so the base check covers the executable path
     * and the prompt suggestion option. The Terminal MCP column is not bound to the DSL, so its pending edits are
     * checked here.
     */
    override fun isModified(): Boolean = super.isModified() || terminalMcpChanges(savedTerminalMcp, pendingTerminalMcp).isNotEmpty()

    /**
     * Saves the changed executable path, prompt suggestion option and Terminal MCP column. Each changed save has its
     * own runCatching, all on one pooled thread task, so the writes keep their order. The saved* fields move on the
     * EDT only for the saves that succeeded; a failed save is reported. The prompt suggestion watcher is started
     * or stopped on the same pooled thread, after its option was saved.
     */
    override fun apply() {
        super.apply()
        val path = claudePathText.trim()
        val suggestions = promptSuggestionsValue
        val terminalChanges = terminalMcpChanges(savedTerminalMcp, pendingTerminalMcp)
        val pathChanged = path != savedClaudePath
        val suggestionsChanged = suggestions != savedPromptSuggestions
        if (!pathChanged && !suggestionsChanged && terminalChanges.isEmpty()) return

        val app = ApplicationManager.getApplication()
        app.executeOnPooledThread {
            val service = ProfileService.getInstance()
            val failures = mutableListOf<String>()
            val pathSaved = pathChanged && runSave(failures) { service.setClaudePath(path.takeIf { it.isNotEmpty() }) }
            val terminalSaved = terminalChanges.isNotEmpty() && runSave(failures) { service.setUseTerminalMcp(terminalChanges) }
            val suggestionsSaved = suggestionsChanged && runSave(failures) { service.setPromptSuggestions(suggestions) }
            if (suggestionsSaved) PromptSuggestionWatcher.getInstance().apply(suggestions)
            app.invokeLater({
                if (pathSaved) savedClaudePath = path
                if (terminalSaved) {
                    // An edit made while the save ran holds a different value and stays pending.
                    val (newSaved, newPending) = terminalMcpAfterSave(savedTerminalMcp, pendingTerminalMcp, terminalChanges)
                    replaceContents(savedTerminalMcp, newSaved)
                    replaceContents(pendingTerminalMcp, newPending)
                }
                if (suggestionsSaved) savedPromptSuggestions = suggestions
                if (failures.isNotEmpty()) {
                    Messages.showErrorDialog(
                        CcAgentsSeatsForAirBundle.message("settings.saveFailed", failures.joinToString("; ")),
                        CcAgentsSeatsForAirBundle.message("settings.displayName"),
                    )
                }
            }, ModalityState.any())
        }
        if (pathChanged) refreshClaudeInfo()
    }

    /**
     * Runs one save on the pooled thread. Returns true when it succeeded; a failure is logged and
     * its reason is added to [failures].
     */
    private fun runSave(failures: MutableList<String>, write: () -> Unit): Boolean =
        runCatching(write)
            .onFailure { error ->
                thisLogger().warn("Could not save the CC Agents Seats for Air settings: ${error.javaClass.simpleName}")
                failures.add(error.message ?: error.javaClass.simpleName)
            }
            .isSuccess

    /**
     * EDT: moves the selected account by [delta] rows and keeps the selection on it. The table shows the new
     * order at once; the whole id list is then saved on [reorderExecutor], off the EDT. Saves are coalesced:
     * a save that finds a newer one still queued is skipped, because the newer one carries the latest id list.
     * A failed save is shown and the accounts are reloaded from the file.
     */
    private fun moveSelected(delta: Int) {
        ++moveEpoch
        val row = table.selectedRow
        val target = row + delta
        if (row < 0 || target < 0 || target >= tableModel.rowCount) return
        tableModel.exchangeRows(row, target)
        table.setRowSelectionInterval(target, target)
        profiles = tableModel.items.map { it.profile }
        val ids = profiles.map { it.id }
        ActivityTracker.getInstance().inc()
        val app = ApplicationManager.getApplication()
        pendingSaves.incrementAndGet()
        reorderExecutor.execute(Runnable {
            // A newer save is queued and carries the whole id list, so this one is skipped.
            if (pendingSaves.decrementAndGet() > 0) return@Runnable
            try {
                ProfileService.getInstance().reorder(ids)
            } catch (e: Exception) {
                thisLogger().warn("CC Agents Seats for Air reorder failed: ${e.javaClass.simpleName}")
                app.invokeLater({
                    Messages.showErrorDialog(
                        CcAgentsSeatsForAirBundle.message("settings.saveFailed", e.message ?: e.javaClass.simpleName),
                        CcAgentsSeatsForAirBundle.message("settings.displayName"),
                    )
                    reload(bindValues = false)
                }, ModalityState.any())
            }
        })
    }

    /** Adds an account after asking for its name. */
    private fun addAccount() {
        val title = CcAgentsSeatsForAirBundle.message("settings.add.title")
        val name = askName(title, "", null) ?: return
        runProfileChange(title) { it.add(name).second.notShared }
    }

    /** Renames the selected account after asking for its new name. */
    private fun renameAccount() {
        val profile = selectedRow()?.profile ?: return
        val title = CcAgentsSeatsForAirBundle.message("settings.rename.title")
        val name = askName(title, profile.name, profile.id) ?: return
        runProfileChange(title) {
            it.rename(profile.id, name)
            emptyList()
        }
    }

    /** Removes the selected account. The default account cannot be removed. */
    private fun removeAccount() {
        val profile = selectedRow()?.profile ?: return
        if (profile.isDefault) {
            Messages.showInfoMessage(
                CcAgentsSeatsForAirBundle.message("settings.remove.defaultNotAllowed"),
                CcAgentsSeatsForAirBundle.message("settings.remove.title"),
            )
            return
        }
        val dialog = RemoveAccountDialog(dialogPanel, profile.name)
        if (!dialog.showAndGet()) return
        val deleteData = dialog.deleteData
        runProfileChange(CcAgentsSeatsForAirBundle.message("settings.remove.title")) {
            it.remove(profile.id, deleteData)
            emptyList()
        }
    }

    /** Opens the sign-in dialog for the selected account. claude is located off the EDT. */
    private fun signIn() {
        val profile = selectedRow()?.profile ?: return
        val title = CcAgentsSeatsForAirBundle.message("settings.action.login")
        val app = ApplicationManager.getApplication()
        app.executeOnPooledThread(Runnable {
            val claude = ClaudeCli.locate()
            app.invokeLater(Runnable {
                if (claude == null) {
                    Messages.showErrorDialog(CcAgentsSeatsForAirBundle.message("settings.claudePath.notFound"), title)
                    return@Runnable
                }
                LoginDialog(null, claude, profile).show()
                reload(bindValues = false)
            }, ModalityState.any())
        })
    }

    /**
     * Signs the selected account out. claude runs off the EDT. A failure, including an exception
     * from the sign-out call, is shown as an error; the accounts reload in every case.
     */
    private fun signOut() {
        val profile = selectedRow()?.profile ?: return
        val title = CcAgentsSeatsForAirBundle.message("settings.action.logout")
        val app = ApplicationManager.getApplication()
        app.executeOnPooledThread {
            val claude = ClaudeCli.locate()
            val failure: String? = try {
                val exitCode = claude?.let { ClaudeCli.logout(it, profile) }?.exitCode
                if (exitCode != null && exitCode != 0) CcAgentsSeatsForAirBundle.message("logout.failed", exitCode) else null
            } catch (e: Exception) {
                thisLogger().warn("CC Agents Seats for Air sign-out failed: ${e.javaClass.simpleName}")
                CcAgentsSeatsForAirBundle.message("logout.failed", -1)
            }
            app.invokeLater({
                when {
                    claude == null -> Messages.showErrorDialog(CcAgentsSeatsForAirBundle.message("settings.claudePath.notFound"), title)
                    failure != null -> Messages.showErrorDialog(failure, title)
                }
                reload(bindValues = false)
            }, ModalityState.any())
        }
    }

    /**
     * Re-applies the shared links and reports the items that still are not shared. A corrupt
     * profiles.json is shown as an error instead.
     */
    private fun repairSharing() {
        val app = ApplicationManager.getApplication()
        app.executeOnPooledThread(Runnable {
            val notShared = try {
                ProfileService.getInstance().repairSharing()
            } catch (e: CorruptJsonException) {
                app.invokeLater({
                    Messages.showErrorDialog(
                        CcAgentsSeatsForAirBundle.message("profiles.corrupt", e.path.toString()),
                        CcAgentsSeatsForAirBundle.message("settings.action.repair"),
                    )
                }, ModalityState.any())
                return@Runnable
            }
            val lines = notShared.values
                .filter { it.isNotEmpty() }
                .map { items -> CcAgentsSeatsForAirBundle.message("settings.notShared", items.joinToString(", ")) }
            app.invokeLater({
                val message = if (lines.isEmpty()) {
                    CcAgentsSeatsForAirBundle.message("settings.sharing.ok")
                } else {
                    lines.joinToString("\n")
                }
                Messages.showInfoMessage(message, CcAgentsSeatsForAirBundle.message("settings.action.repair"))
                reload(bindValues = false)
            }, ModalityState.any())
        })
    }

    /** Fills the path field with the claude found by automatic detection. The search runs off the EDT. */
    private fun detectClaude() {
        val app = ApplicationManager.getApplication()
        app.executeOnPooledThread {
            val located = ClaudeLocator.locate(null)?.toString() ?: ""
            app.invokeLater({
                claudeField.text = located
                refreshClaudeInfo()
            }, ModalityState.any())
        }
    }

    /**
     * Queues a catalog refresh and then shows the catalog state. refresh() only queues the work, so the
     * status line is set on the EDT right after it, and again after 1 and 6 seconds.
     */
    private fun refreshCatalog() {
        val app = ApplicationManager.getApplication()
        app.executeOnPooledThread {
            val service = AgentCatalogService.getInstance()
            service.refresh(true)
            app.invokeLater({ updateCatalogStatus() }, ModalityState.any())
        }
        scheduleCatalogStatusUpdates()
    }

    /** EDT: shows the catalog state next to the refresh button. The state is read in memory. */
    private fun updateCatalogStatus() {
        catalogStatus.text = HtmlChunk.text(CatalogTexts.status(AgentCatalogService.getInstance().state)).wrapWith("html").toString()
    }

    /**
     * Shows the catalog state again after 1 and 6 seconds, because the engine works in the background and
     * the state changes after the work queued by [refreshCatalog] has run. Each refresh
     * runs on the EDT and does nothing when the status line is no longer showing, that is, the page is closed.
     */
    private fun scheduleCatalogStatusUpdates() {
        val app = ApplicationManager.getApplication()
        for (delaySeconds in listOf(1L, 6L)) {
            AppExecutorUtil.getAppScheduledExecutorService().schedule({
                app.invokeLater({
                    if (catalogStatus.isShowing) updateCatalogStatus()
                }, ModalityState.any())
            }, delaySeconds, TimeUnit.SECONDS)
        }
    }

    /**
     * Runs a profile change on a pooled thread, then reloads the accounts on the EDT. [work] returns
     * the items that could not be shared (empty when none). A rejected name and a corrupt
     * profiles.json are shown as their messages, any other failure as its message; the reload runs
     * in every case. Items that could not be shared are shown as a warning.
     */
    private fun runProfileChange(errorTitle: String, work: (ProfileService) -> List<String>) {
        val app = ApplicationManager.getApplication()
        app.executeOnPooledThread {
            var error: String? = null
            var notShared: List<String> = emptyList()
            try {
                notShared = work(ProfileService.getInstance())
            } catch (e: ProfileValidationException) {
                error = nameErrorText(e.error)
            } catch (e: CorruptJsonException) {
                error = CcAgentsSeatsForAirBundle.message("profiles.corrupt", e.path.toString())
            } catch (e: Exception) {
                thisLogger().warn("CC Agents Seats for Air account change failed: ${e.javaClass.simpleName}")
                error = e.message ?: e.javaClass.simpleName
            }
            app.invokeLater({
                error?.let { Messages.showErrorDialog(it, errorTitle) }
                if (notShared.isNotEmpty()) {
                    Messages.showWarningDialog(
                        CcAgentsSeatsForAirBundle.message("settings.notShared", notShared.joinToString(", ")),
                        errorTitle,
                    )
                }
                reload(bindValues = false)
            }, ModalityState.any())
        }
    }

    /**
     * Reloads the accounts and their status. The list is shown at once with the "checking" state,
     * then each status is checked on the bounded [statusExecutor] and its row is replaced as it
     * arrives. A corrupt profiles.json is shown as an error and stops the reload. With [bindValues]
     * the bound values are also taken from profiles.json (page open and reset); otherwise unsaved
     * edits are kept. The load runs on [reorderExecutor], after the account order saves already queued.
     * The claude locate and the status checks run on other pooled threads, so a slow claude does not
     * delay the order saves.
     */
    private fun reload(bindValues: Boolean) {
        val generation = ++reloadGeneration
        val startEpoch = moveEpoch
        val app = ApplicationManager.getApplication()
        reorderExecutor.execute(Runnable {
            val config = try {
                ProfileService.getInstance().load()
            } catch (e: CorruptJsonException) {
                app.invokeLater({
                    Messages.showErrorDialog(
                        CcAgentsSeatsForAirBundle.message("profiles.corrupt", e.path.toString()),
                        CcAgentsSeatsForAirBundle.message("settings.displayName"),
                    )
                }, ModalityState.any())
                return@Runnable
            }
            app.invokeLater({
                if (generation == reloadGeneration) {
                    // A move made while the file was being loaded keeps its order in the table.
                    showChecking(if (moveEpoch != startEpoch) withCurrentOrder(config, profiles) else config, bindValues)
                }
            }, ModalityState.any())

            app.executeOnPooledThread(Runnable {
                // claude is located once per reload, before the status checks are queued.
                val claude = ClaudeCli.locate()
                for (profile in config.profiles) {
                    statusExecutor.execute(Runnable {
                        if (generation != reloadGeneration) return@Runnable
                        val status = claude?.let { ClaudeCli.status(it, profile) }
                        val row = Row(profile, stateText(status?.state), methodText(status?.authMethod), status?.state, checked = true)
                        app.invokeLater({
                            if (generation == reloadGeneration) replaceRow(row)
                        }, ModalityState.any())
                    })
                }
            })
        })
    }

    /** EDT: replaces the row of the same profile id in the table; the rows of the other profiles are kept. */
    private fun replaceRow(row: Row) {
        val index = tableModel.items.indexOfFirst { it.profile.id == row.profile.id }
        if (index >= 0) tableModel.setItem(index, row)
        ActivityTracker.getInstance().inc()
    }

    /** EDT: shows the profile list in the table and takes the bound values when asked. */
    private fun showChecking(config: ProfilesConfig, bindValues: Boolean) {
        if (bindValues) {
            claudePathText = config.claudePath.orEmpty()
            promptSuggestionsValue = config.promptSuggestions
            savedClaudePath = claudePathText
            savedPromptSuggestions = promptSuggestionsValue
        }
        updateTerminalMcp(config, bindValues)
        profiles = config.profiles
        // The account selected before the reload stays selected; on page open with no selection, the first row is selected.
        val selectedId = selectedRow()?.profile?.id
        tableModel.items = config.profiles.map { Row(it, CcAgentsSeatsForAirBundle.message("settings.state.checking"), "") }
        if (selectedId != null) {
            val index = tableModel.items.indexOfFirst { it.profile.id == selectedId }
            if (index >= 0) table.setRowSelectionInterval(index, index)
        } else if (bindValues && tableModel.rowCount > 0) {
            table.setRowSelectionInterval(0, 0)
        }
        if (bindValues) {
            if (::dialogPanel.isInitialized) dialogPanel.reset()
            refreshClaudeInfo()
        }
        ActivityTracker.getInstance().inc()
    }

    /**
     * EDT: takes the Terminal MCP value of each account from the loaded profiles. With [bindValues] (page open and
     * reset) the pending edits are dropped. Otherwise they are kept, and only the accounts without a pending edit
     * take the file's value. Accounts that no longer exist are dropped from both maps, so their stale edits cannot
     * keep Apply enabled.
     */
    private fun updateTerminalMcp(config: ProfilesConfig, bindValues: Boolean) {
        val (newSaved, newPending) = reconcileTerminalMcp(savedTerminalMcp, pendingTerminalMcp, config.profiles, bindValues)
        replaceContents(savedTerminalMcp, newSaved)
        replaceContents(pendingTerminalMcp, newPending)
    }

    /** Makes [target] hold exactly the entries of [source]. The map object itself is kept, so the fields keep their identity. */
    private fun replaceContents(target: MutableMap<String, Boolean>, source: Map<String, Boolean>) {
        target.clear()
        target.putAll(source)
    }

    /** Refreshes the line under the path field from the path typed there. The check runs off the EDT. */
    private fun refreshClaudeInfo() {
        val typed = claudeField.text.trim().takeIf { it.isNotEmpty() }
        val app = ApplicationManager.getApplication()
        app.executeOnPooledThread {
            val text = describeClaude(ClaudeLocator.locate(typed))
            app.invokeLater({ claudeInfo.text = text }, ModalityState.any())
        }
    }

    /** Text for the claude line: found with its version, too old, or not found. Call off the EDT. */
    private fun describeClaude(claude: Path?): String {
        val version = claude?.let { ClaudeCli.version(it) }
        return when {
            version == null -> CcAgentsSeatsForAirBundle.message("settings.claudePath.notFound")
            !ClaudeCli.isSupported(version) ->
                CcAgentsSeatsForAirBundle.message("settings.claudePath.tooOld", version, ClaudeLocator.MIN_VERSION)
            else -> CcAgentsSeatsForAirBundle.message("settings.claudePath.found", version)
        }
    }

    /** Localized text of an account state. A null state (claude not found) is unknown. */
    private fun stateText(state: AuthState?): String = when (state) {
        AuthState.CONNECTED -> CcAgentsSeatsForAirBundle.message("settings.state.connected")
        AuthState.DISCONNECTED -> CcAgentsSeatsForAirBundle.message("settings.state.disconnected")
        AuthState.EXPIRED -> CcAgentsSeatsForAirBundle.message("settings.state.expired")
        AuthState.UNKNOWN, null -> CcAgentsSeatsForAirBundle.message("settings.state.unknown")
    }

    /** Localized text for a rejected profile name. */
    private fun nameErrorText(error: NameError): String = when (error) {
        NameError.EMPTY -> CcAgentsSeatsForAirBundle.message("settings.name.empty")
        NameError.TOO_LONG -> CcAgentsSeatsForAirBundle.message("settings.name.tooLong", ProfileStore.MAX_NAME)
        NameError.INVALID_CHAR -> CcAgentsSeatsForAirBundle.message("settings.name.invalidChar")
        NameError.DUPLICATE -> CcAgentsSeatsForAirBundle.message("settings.name.duplicate")
    }

    /** Asks for an account name. [exceptId] is the account being renamed, excluded from the duplicate check. */
    private fun askName(title: String, initial: String, exceptId: String?): String? =
        Messages.showInputDialog(
            CcAgentsSeatsForAirBundle.message("settings.add.prompt"),
            title,
            null,
            initial,
            nameValidator(exceptId),
        )

    /**
     * Name check of the input dialog. It is pure (no IO), so it can run on the EDT with the cached
     * list; the service checks the name again when it saves.
     */
    private fun nameValidator(exceptId: String?): InputValidatorEx = object : InputValidatorEx {
        override fun getErrorText(inputString: String?): String? =
            ProfileStore.validateName(inputString.orEmpty(), profiles, exceptId)?.let { nameErrorText(it) }

        override fun checkInput(inputString: String?): Boolean = getErrorText(inputString) == null

        override fun canClose(inputString: String?): Boolean = checkInput(inputString)
    }

    /** The account selected in the table, or null. */
    private fun selectedRow(): Row? = tableModel.items.getOrNull(table.selectedRow)

    /**
     * An extra toolbar button of the accounts table. [text] is its tooltip. [enabledWhen] decides from the
     * selected row whether the button is enabled; by default it is always enabled.
     */
    private fun extraAction(
        text: String,
        icon: Icon,
        enabledWhen: (Row?) -> Boolean = { true },
        action: () -> Unit,
    ): AnAction =
        object : DumbAwareAction(text, null, icon) {
            override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = enabledWhen(selectedRow())
            }
            override fun actionPerformed(e: AnActionEvent) {
                action()
            }
        }
}

/** Confirms the removal of one account; the option to also delete its data is unchecked by default. */
private class RemoveAccountDialog(parent: Component, accountName: String) : DialogWrapper(parent, true) {
    private val question = CcAgentsSeatsForAirBundle.message("settings.remove.message", accountName)
    private val deleteDataBox = JBCheckBox(CcAgentsSeatsForAirBundle.message("settings.remove.deleteData"), false)

    /** True when the user also asked to delete the account's data. */
    val deleteData: Boolean get() = deleteDataBox.isSelected

    init {
        title = CcAgentsSeatsForAirBundle.message("settings.remove.title")
        init()
    }

    override fun createCenterPanel(): JComponent = panel {
        row { text(question) }
        row { cell(deleteDataBox) }
    }
}
