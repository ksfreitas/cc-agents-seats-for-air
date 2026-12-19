package br.com.ksfreitas.ccagentsseatsforair.settings

import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirBundle
import br.com.ksfreitas.ccagentsseatsforair.air.PromptSuggestionWatcher
import br.com.ksfreitas.ccagentsseatsforair.catalog.AgentCatalogService
import br.com.ksfreitas.ccagentsseatsforair.catalog.CatalogTexts
import br.com.ksfreitas.ccagentsseatsforair.claude.ClaudeCli
import br.com.ksfreitas.ccagentsseatsforair.icons.MascotIcons
import br.com.ksfreitas.ccagentsseatsforair.profiles.ProfileService
import br.com.ksfreitas.ccagentsseatsforair.shared.AuthState
import br.com.ksfreitas.ccagentsseatsforair.shared.ClaudeLocator
import br.com.ksfreitas.ccagentsseatsforair.shared.CorruptJsonException
import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import br.com.ksfreitas.ccagentsseatsforair.shared.NameError
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfileStore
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
import javax.swing.DefaultCellEditor
import javax.swing.DefaultListCellRenderer
import javax.swing.Icon
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JTable
import javax.swing.ListSelectionModel
import javax.swing.table.TableCellRenderer

/**
 * Settings > AI > Air > CC Agents Seats for Air: the Claude accounts (add, rename, remove, reorder, sign in,
 * sign out, refresh, repair sharing), the claude executable path, the prompt suggestions option, the Terminal
 * MCP column and the icon color column. Sign In and Sign Out are enabled by the state of the selected account.
 *
 * All edits (accounts: add, rename, remove, reorder; claude path; prompt suggestions; Terminal MCP column; icon
 * color) are saved only with OK or Apply, and dropped by Cancel. Sign In, Sign Out, Refresh Status and Repair
 * Sharing act at once.
 * Service, process and locator calls run on pooled threads; the UI is updated on the EDT.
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

    /**
     * The icon color of each account, shown as the mascot in that color with its name. Editing it only records the
     * pick, and Apply saves it. An account added in this dialog shows the color it will get, see [shownIconColors].
     */
    private val iconColorColumn = object : ColumnInfo<Row, MascotColor>(CcAgentsSeatsForAirBundle.message("settings.column.iconColor")) {
        override fun valueOf(item: Row): MascotColor = shownIconColors()[item.profile.id] ?: MascotColor.ORANGE

        override fun setValue(item: Row, value: MascotColor) {
            pendingColors[item.profile.id] = value
            // Makes the Settings dialog ask isModified() again, so that Apply is enabled.
            ActivityTracker.getInstance().inc()
        }

        override fun isCellEditable(item: Row): Boolean = true

        override fun getColumnClass(): Class<*> = MascotColor::class.java

        override fun getTooltipText(): String = CcAgentsSeatsForAirBundle.message("settings.column.iconColor.tooltip")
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

    /** Icon color of each account, keyed by profile id: what profiles.json has. Filled by [updateIconColors]. */
    private val savedColors: MutableMap<String, MascotColor> = mutableMapOf()

    /**
     * Icon color picks not applied yet, keyed by profile id. Like [pendingTerminalMcp], they live outside [Row], because
     * a status check replaces the rows while the user is editing them.
     */
    private val pendingColors: MutableMap<String, MascotColor> = mutableMapOf()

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

    private val tableModel = ListTableModel<Row>(nameColumn, iconColorColumn, stateColumn, methodColumn, terminalMcpColumn)
    private val table = JBTable(tableModel).apply {
        setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
        // The Terminal MCP column is narrow: its preferred and maximum width are its header text plus some padding.
        val header = tableHeader
        val columnWidth = header.getFontMetrics(header.font).stringWidth(terminalMcpColumn.name) + JBUI.scale(16)
        columnModel.getColumn(tableModel.columnCount - 1).apply {
            preferredWidth = columnWidth
            maxWidth = columnWidth
        }
        // The icon color column is the second one. It fits its header or its widest color (icon, gap and name), plus
        // some padding for the drop-down arrow.
        val metrics = header.getFontMetrics(header.font)
        val widestColor = MascotColor.entries.maxOf { metrics.stringWidth(CcAgentsSeatsForAirBundle.message(it.bundleKey)) }
        val colorContentWidth = MascotIcons.of(MascotColor.ORANGE).iconWidth + JBUI.scale(4) + widestColor
        val colorColumnWidth = maxOf(metrics.stringWidth(iconColorColumn.name), colorContentWidth) + JBUI.scale(32)
        columnModel.getColumn(1).apply {
            preferredWidth = colorColumnWidth
            maxWidth = colorColumnWidth
            cellRenderer = MascotColorCellRenderer()
            cellEditor = DefaultCellEditor(colorComboBox())
        }
        // The drop-down is taller than a text row, so the rows grow to fit it and it is not clipped.
        rowHeight = maxOf(rowHeight, colorComboBox().preferredSize.height)
    }

    /** The accounts as the table shows them (the draft over the saved ones); used by the name check. EDT only. */
    private var profiles: List<Profile> = emptyList()

    /** The accounts as profiles.json had them at the last load. EDT only. */
    private var savedProfiles: List<Profile> = emptyList()

    /**
     * The account edits not saved yet: renames, additions, removals and the order. Shown in the table, reported by
     * [isModified], and written by [apply] only. EDT only.
     */
    private var draft = AccountDraft()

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

    /** Runs the sign-in status checks, at most 4 at a time, so repeated reloads do not stack processes. */
    private val statusExecutor = AppExecutorUtil.createBoundedApplicationPoolExecutor("CC Agents Seats for Air status", 4)

    /**
     * Serial queue (one thread) for the writes of [apply] and the reloads, so the writes keep their order and a
     * reload does not read the file while a save is running.
     */
    private val reorderExecutor = AppExecutorUtil.createBoundedApplicationPoolExecutor("CC Agents Seats for Air reorder", 1)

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
        // Reset drops the account, Terminal MCP and icon color edits at once, so they are gone even if the reload below fails.
        pendingTerminalMcp.clear()
        pendingColors.clear()
        draft = AccountDraft()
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
     * and the prompt suggestion option. The Terminal MCP and icon color columns are not bound to the DSL, so their
     * pending edits are checked here, and so are the account edits of the draft.
     */
    override fun isModified(): Boolean =
        super.isModified() ||
            terminalMcpChanges(savedTerminalMcp, pendingTerminalMcp).isNotEmpty() ||
            colorChanges(savedColors, pendingColors).isNotEmpty() ||
            draft.isModified(savedProfiles)

    /**
     * Saves every pending edit: the account draft, the changed executable path, prompt suggestion option, Terminal
     * MCP column and icon color column. The draft is planned on the EDT, then written on [reorderExecutor] in this
     * order, each write in its own [runSave]: account removals, renames, additions, the account order (only when every
     * addition and removal succeeded, since its ids must all exist), the Terminal MCP values (edits of a draft account
     * are sent under its real id), the icon colors (every added account, and the changed saved ones), the claude path,
     * and the prompt suggestion option; the prompt suggestion watcher follows the option.
     * On the EDT afterwards, the draft drops what was saved, the saved fields move for the saves that succeeded, a
     * failure and the items that could not be shared are reported, and the accounts reload from the file.
     */
    override fun apply() {
        super.apply()
        val path = claudePathText.trim()
        val suggestions = promptSuggestionsValue
        val terminalChanges = terminalMcpChanges(savedTerminalMcp, pendingTerminalMcp)
        val iconColorChanges = colorChanges(savedColors, pendingColors)
        val pathChanged = path != savedClaudePath
        val suggestionsChanged = suggestions != savedPromptSuggestions
        val plan = draft.plan(savedProfiles)
        // Each added account is sent with the color it shows in the table, so it always gets an explicit color.
        val shownColors = shownIconColors()
        val addedColors = plan.additions.associate { it.id to (shownColors[it.id] ?: MascotColor.ORANGE) }
        if (!pathChanged && !suggestionsChanged && terminalChanges.isEmpty() && iconColorChanges.isEmpty() && plan.isEmpty) return

        val app = ApplicationManager.getApplication()
        reorderExecutor.execute {
            val service = ProfileService.getInstance()
            val failures = mutableListOf<String>()
            val removed = mutableSetOf<String>()
            val renamed = mutableSetOf<String>()
            // Draft id -> the real id that the service gave to the added account.
            val added = mutableMapOf<String, String>()
            val notShared = mutableListOf<String>()
            for ((id, deleteData) in plan.removals) {
                if (runSave(failures) { service.remove(id, deleteData) }) removed.add(id)
            }
            for ((id, name) in plan.renames) {
                if (runSave(failures) { service.rename(id, name) }) renamed.add(id)
            }
            for ((draftId, draftName) in plan.additions) {
                runSave(failures) {
                    val (created, link) = service.add(draftName)
                    added[draftId] = created.id
                    notShared.addAll(link.notShared)
                }
            }
            // The order names every account of the table, so it is written only when all the removals and additions
            // succeeded; otherwise it stays in the draft.
            var orderSaved = false
            if (plan.orderChanged && removed.size == plan.removals.size && added.size == plan.additions.size) {
                val order = plan.finalOrder.map { added[it] ?: it }
                orderSaved = runSave(failures) { service.reorder(order) }
            }
            // Terminal MCP edits of removed accounts are dropped; edits of a draft account follow its real id, and are
            // dropped when its addition failed.
            val removedPlanned = plan.removals.map { it.first }.toSet()
            val values = mutableMapOf<String, Boolean>()
            for ((id, value) in terminalChanges) {
                if (AccountDraft.isDraftId(id)) {
                    added[id]?.let { values[it] = value }
                } else if (id !in removedPlanned) {
                    values[id] = value
                }
            }
            val terminalSaved = values.isNotEmpty() && runSave(failures) { service.setUseTerminalMcp(values) }
            // Icon colors follow the same rules: every added account is sent with its shown color under its real id, and a
            // saved account only when its color was changed. The colors of a removed account are dropped.
            val colorValues = mutableMapOf<String, MascotColor>()
            for ((draftId, color) in addedColors) {
                added[draftId]?.let { colorValues[it] = color }
            }
            for ((id, color) in iconColorChanges) {
                if (id !in removedPlanned) colorValues[id] = color
            }
            val colorsSaved = colorValues.isNotEmpty() && runSave(failures) { service.setIconColors(colorValues) }
            val pathSaved = pathChanged && runSave(failures) { service.setClaudePath(path.takeIf { it.isNotEmpty() }) }
            val suggestionsSaved = suggestionsChanged && runSave(failures) { service.setPromptSuggestions(suggestions) }
            if (suggestionsSaved) PromptSuggestionWatcher.getInstance().apply(suggestions)
            app.invokeLater({
                draft = draft.afterApply(
                    plan,
                    AccountApplyResult(
                        removed = removed,
                        renamed = renamed,
                        added = added,
                        orderSaved = orderSaved,
                    ),
                )
                if (pathSaved) savedClaudePath = path
                if (terminalSaved) {
                    // An edit made while the save ran holds a different value and stays pending.
                    val (newSaved, newPending) = terminalMcpAfterSave(savedTerminalMcp, pendingTerminalMcp, values)
                    replaceContents(savedTerminalMcp, newSaved)
                    replaceContents(pendingTerminalMcp, newPending)
                }
                if (colorsSaved) {
                    // An edit made while the save ran holds another color and stays pending.
                    val (newSaved, newPending) = colorsAfterSave(savedColors, pendingColors, colorValues)
                    replaceContents(savedColors, newSaved)
                    replaceContents(pendingColors, newPending)
                }
                // A draft account that was added now has a real id: its draft entries are no longer needed.
                for (draftId in added.keys) {
                    savedTerminalMcp.remove(draftId)
                    pendingTerminalMcp.remove(draftId)
                    savedColors.remove(draftId)
                    pendingColors.remove(draftId)
                }
                if (suggestionsSaved) savedPromptSuggestions = suggestions
                if (failures.isNotEmpty()) {
                    Messages.showErrorDialog(
                        CcAgentsSeatsForAirBundle.message("settings.saveFailed", failures.joinToString("; ")),
                        CcAgentsSeatsForAirBundle.message("settings.displayName"),
                    )
                }
                if (notShared.isNotEmpty()) {
                    Messages.showWarningDialog(
                        CcAgentsSeatsForAirBundle.message("settings.notShared", notShared.joinToString(", ")),
                        CcAgentsSeatsForAirBundle.message("settings.displayName"),
                    )
                }
                // After OK the page is already disposed: skip the reload, so no claude status checks run for a closed page.
                if (table.isShowing) reload(bindValues = false)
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
     * EDT: moves the selected account by [delta] rows in the draft and keeps the selection on it. Nothing is saved
     * here; [apply] writes the new order. The guard ignores a move past the first or the last row.
     */
    private fun moveSelected(delta: Int) {
        val row = table.selectedRow
        val target = row + delta
        if (row < 0 || target < 0 || target >= tableModel.rowCount) return
        draft = draft.move(tableModel.items[row].profile.id, delta, savedProfiles)
        refreshTable()
    }

    /**
     * Adds an account after asking for its name. The account is a draft until [apply]; it is the last row of the
     * table, and that row is selected.
     */
    private fun addAccount() {
        val name = askName(CcAgentsSeatsForAirBundle.message("settings.add.title"), "", null) ?: return
        draft = draft.add(name)
        refreshTable()
        val last = tableModel.rowCount - 1
        table.setRowSelectionInterval(last, last)
    }

    /** Renames the selected account after asking for its new name. The rename is a draft until [apply]. */
    private fun renameAccount() {
        val profile = selectedRow()?.profile ?: return
        val name = askName(CcAgentsSeatsForAirBundle.message("settings.rename.title"), profile.name, profile.id) ?: return
        draft = draft.rename(profile.id, name, savedProfiles)
        refreshTable()
    }

    /**
     * Removes the selected account after the confirmation. The default account cannot be removed. The removal, and
     * the choice to delete its data, are a draft until [apply].
     */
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
        draft = draft.remove(profile.id, dialog.deleteData)
        pendingTerminalMcp.remove(profile.id)
        pendingColors.remove(profile.id)
        refreshTable()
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
     * Reloads the accounts and their status. The list is shown at once with the "checking" state,
     * then each status is checked on the bounded [statusExecutor] and its row is replaced as it
     * arrives. A corrupt profiles.json is shown as an error and stops the reload. With [bindValues]
     * the bound values are also taken from profiles.json (page open and reset); otherwise the unsaved
     * edits of the draft and the Terminal MCP column are kept. The load runs on [reorderExecutor], after
     * the writes of [apply] already queued. The claude locate and the status checks run on other pooled
     * threads, so a slow claude does not delay the writes.
     */
    private fun reload(bindValues: Boolean) {
        val generation = ++reloadGeneration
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
                if (generation == reloadGeneration) showChecking(config, bindValues)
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

    /**
     * EDT: replaces the row of the same profile id in the table; the rows of the other profiles are kept. The row keeps
     * the profile it shows, so a pending rename of the account is not lost when its status arrives.
     */
    private fun replaceRow(row: Row) {
        val index = tableModel.items.indexOfFirst { it.profile.id == row.profile.id }
        if (index >= 0) tableModel.setItem(index, row.copy(profile = tableModel.items[index].profile))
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
        savedProfiles = config.profiles
        val view = draft.view(config.profiles)
        profiles = view
        updateTerminalMcp(ProfilesConfig(claudePath = null, profiles = view), bindValues)
        updateIconColors(view, bindValues)
        // The account selected before the reload stays selected; on page open with no selection, the first row is selected.
        val selectedId = selectedRow()?.profile?.id
        tableModel.items = view.map { draftOrCheckingRow(it) }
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
     * EDT: rebuilds the accounts table from the draft over the saved accounts, without reading the file. Rows of
     * saved accounts keep their status; rows of draft accounts show the pending state. The selection stays on the same
     * account when it is still listed; if it vanished, the row at the same index is selected (clamped), or none when
     * the table is empty. The Terminal MCP maps follow the shown accounts, so a removed account's edit is dropped.
     */
    private fun refreshTable() {
        val view = draft.view(savedProfiles)
        profiles = view
        val selectedIndex = table.selectedRow
        val selectedId = selectedRow()?.profile?.id
        updateTerminalMcp(ProfilesConfig(claudePath = null, profiles = view), bindValues = false)
        updateIconColors(view, bindValues = false)
        val existing = tableModel.items.associateBy { it.profile.id }
        tableModel.items = view.map { p -> existing[p.id]?.copy(profile = p) ?: draftOrCheckingRow(p) }
        val index = if (selectedId == null) -1 else tableModel.items.indexOfFirst { it.profile.id == selectedId }
        when {
            index >= 0 -> table.setRowSelectionInterval(index, index)
            selectedIndex >= 0 && tableModel.rowCount > 0 -> {
                val row = minOf(selectedIndex, tableModel.rowCount - 1)
                table.setRowSelectionInterval(row, row)
            }
            else -> table.clearSelection()
        }
        ActivityTracker.getInstance().inc()
    }

    /**
     * The row of [profile] before its status is known: "checking" for a saved account, which gets a status check,
     * and "not saved yet" for a draft account, which does not (checked stays false, so Sign In and Sign Out stay off).
     */
    private fun draftOrCheckingRow(profile: Profile): Row =
        if (AccountDraft.isDraftId(profile.id)) {
            Row(profile, CcAgentsSeatsForAirBundle.message("settings.state.pending"), "—")
        } else {
            Row(profile, CcAgentsSeatsForAirBundle.message("settings.state.checking"), "")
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
    private fun <V> replaceContents(target: MutableMap<String, V>, source: Map<String, V>) {
        target.clear()
        target.putAll(source)
    }

    /**
     * EDT: takes the icon color of each saved account from the loaded accounts, as [updateTerminalMcp] does for the
     * Terminal MCP values. Draft accounts are left out of [savedColors], so the colors they will get do not count as
     * used. With [bindValues] (page open and reset) the pending picks are dropped; otherwise they are kept, and only the
     * accounts without a pending pick take the file's color. Accounts that no longer exist are dropped from both maps.
     */
    private fun updateIconColors(accounts: List<Profile>, bindValues: Boolean) {
        val ids = accounts.map { it.id }.toSet()
        val keptPending: Map<String, MascotColor> = if (bindValues) emptyMap() else pendingColors.filterKeys { it in ids }
        val newSaved = savedColors.filterKeys { it in ids }.toMutableMap()
        for (profile in accounts) {
            if (!AccountDraft.isDraftId(profile.id) && profile.id !in keptPending) newSaved[profile.id] = profile.iconColor
        }
        replaceContents(savedColors, newSaved)
        replaceContents(pendingColors, keptPending)
    }

    /**
     * EDT: the icon color each account of the table shows, keyed by profile id, in table order. A pending pick wins over
     * the saved color. An account that is not saved yet, without a pending pick, shows the first color not used by the
     * saved accounts or by the draft accounts above it.
     */
    private fun shownIconColors(): Map<String, MascotColor> {
        val shown = mutableMapOf<String, MascotColor>()
        val draftColorsAbove = mutableListOf<MascotColor>()
        for (row in tableModel.items) {
            val id = row.profile.id
            if (AccountDraft.isDraftId(id)) {
                val color = colorValue(id, pendingColors, savedColors, draftColor(savedColors.values, draftColorsAbove))
                draftColorsAbove.add(color)
                shown[id] = color
            } else {
                shown[id] = colorValue(id, pendingColors, savedColors, MascotColor.ORANGE)
            }
        }
        return shown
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

/** A drop-down of the palette colors, each one drawn as its mascot icon and its name. Used by the icon color column. */
private fun colorComboBox(): JComboBox<MascotColor> =
    JComboBox(MascotColor.entries.toTypedArray()).apply {
        renderer = MascotColorRenderer()
    }

/** Draws a palette color as its mascot icon and its name. */
private class MascotColorRenderer : DefaultListCellRenderer() {
    override fun getListCellRendererComponent(
        list: JList<*>?,
        value: Any?,
        index: Int,
        isSelected: Boolean,
        cellHasFocus: Boolean,
    ): Component {
        val label = super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus) as JLabel
        val color = value as? MascotColor
        label.icon = color?.let { MascotIcons.of(it) }
        label.text = color?.let { CcAgentsSeatsForAirBundle.message(it.bundleKey) } ?: ""
        return label
    }
}

/**
 * Draws a cell of the icon color column as the same drop-down the editor opens, because JBTable ignores
 * ColumnInfo renderers. It owns one drop-down and sets it to the cell's color each time.
 */
private class MascotColorCellRenderer : TableCellRenderer {
    private val combo = colorComboBox()

    override fun getTableCellRendererComponent(
        table: JTable,
        value: Any?,
        isSelected: Boolean,
        hasFocus: Boolean,
        row: Int,
        column: Int,
    ): Component {
        combo.selectedItem = value as? MascotColor
        combo.background = if (isSelected) table.selectionBackground else table.background
        combo.foreground = if (isSelected) table.selectionForeground else table.foreground
        combo.isEnabled = table.isEnabled
        return combo
    }
}
