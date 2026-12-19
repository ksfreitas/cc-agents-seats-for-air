package br.com.ksfreitas.ccagentsseatsforair.usage

import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirBundle
import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirEnvironment
import br.com.ksfreitas.ccagentsseatsforair.air.AirChatTab
import br.com.ksfreitas.ccagentsseatsforair.air.AirPromptInput
import br.com.ksfreitas.ccagentsseatsforair.profiles.ProfileService
import br.com.ksfreitas.ccagentsseatsforair.settings.CcAgentsSeatsForAirConfigurable
import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import br.com.ksfreitas.ccagentsseatsforair.shared.SessionAccountLookup
import br.com.ksfreitas.ccagentsseatsforair.shared.UsageStore
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.CustomStatusBarWidget
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.util.concurrency.AppExecutorUtil
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.swing.JComponent

/**
 * Status bar widget with the Claude Seat usage of ONE account: the bars of its 5-hour and weekly windows. The account
 * is the one of the Air chat tab selected in this project window. The widget is hidden when the selected editor is
 * not a chat of this plugin, or when its account cannot be told.
 *
 * The flow is selection -> account -> usage. A selection change, or the periodic refresh, calls [requestRefresh]. On
 * the EDT that call reads the selected file (cheap, no IO) and hands it to a pooled thread. The pooled thread maps the
 * chat to its account ([ChatAccountResolver]), reads that account's usage file ([UsageStore]) and sends the bars and
 * the tooltip back to the EDT. All file IO runs on pooled threads, never on the EDT.
 *
 * Every request takes a sequence number. A result is applied only while its number is still the latest one, so a
 * slow read for an earlier selection cannot overwrite the result of a newer one. A click opens the plugin settings.
 *
 * Besides the periodic refresh, a pooled timer checks the bridge's files every [CHANGE_CHECK_MILLIS], through
 * [checkFiles]. When one of them changed, it calls [requestRefresh]: the widget also refreshes within about half a
 * second after the bridge writes session-accounts.json, profiles.json or a usage file.
 */
class UsageStatusBarWidget(private val project: Project) : StatusBarWidget, CustomStatusBarWidget {
    /** The graphic; hidden until a chat of this plugin is selected and its usage has been read. */
    private val component: UsageBarsComponent = UsageBarsComponent(::openSettings).apply { isVisible = false }

    /** Bumped on the EDT by every request, and on [dispose]; a result is applied only if it still matches. */
    private val sequence = AtomicLong(0L)

    /** Agent ids whose "no account" warning is logged; it is logged once per agent id for the widget lifetime. */
    private val unmatchedLogged: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Set once a failed refresh is logged; cleared by the next refresh that succeeds. */
    private val failureLogged = AtomicBoolean(false)

    /** The periodic refresh; cancelled in [dispose]. */
    @Volatile
    private var refreshTask: ScheduledFuture<*>? = null

    /** The periodic file check; cancelled in [dispose]. */
    @Volatile
    private var changeTask: ScheduledFuture<*>? = null

    /** The last [UsageFilesStamp] seen by [checkFiles]; null until the first check. */
    @Volatile
    private var lastStamp: String? = null

    /** Set once a failed file check is logged; it is logged once for the widget lifetime. */
    private val stampFailureLogged = AtomicBoolean(false)

    override fun ID(): String = WIDGET_ID

    override fun install(statusBar: StatusBar) {
        project.messageBus.connect(this).subscribe(
            FileEditorManagerListener.FILE_EDITOR_MANAGER,
            object : FileEditorManagerListener {
                override fun selectionChanged(event: FileEditorManagerEvent) {
                    requestRefresh()
                }
            },
        )
        refreshTask = AppExecutorUtil.getAppScheduledExecutorService()
            .scheduleWithFixedDelay({ requestRefresh() }, 0L, REFRESH_SECONDS, TimeUnit.SECONDS)
        changeTask = AppExecutorUtil.getAppScheduledExecutorService()
            .scheduleWithFixedDelay({ checkFiles() }, CHANGE_CHECK_MILLIS, CHANGE_CHECK_MILLIS, TimeUnit.MILLISECONDS)
    }

    override fun getComponent(): JComponent = component

    override fun dispose() {
        refreshTask?.cancel(false)
        refreshTask = null
        changeTask?.cancel(false)
        changeTask = null
        // Any result still on its way to the EDT is now stale and is dropped.
        sequence.incrementAndGet()
    }

    /**
     * Any thread: asks for a refresh. The selected file is read on the EDT, which is where the editor manager is safe
     * to query; the rest of the work moves to a pooled thread.
     */
    private fun requestRefresh() {
        ApplicationManager.getApplication().invokeLater(
            {
                val seq = sequence.incrementAndGet()
                val tab = AirPromptInput.chatTabOf(FileEditorManager.getInstance(project).selectedEditor?.file)
                AppExecutorUtil.getAppExecutorService().execute { compute(seq, tab) }
            },
            ModalityState.any(),
            project.disposed,
        )
    }

    /**
     * Pooled thread, every [CHANGE_CHECK_MILLIS]: stats the bridge's files and calls [requestRefresh] when they changed
     * since the last check. The first check only records the stamp. The check reads no file content, and it does no IO
     * on the EDT. A failure is logged once, by its exception class, and never escapes: an exception would end the
     * schedule.
     */
    private fun checkFiles() {
        try {
            val stamp = UsageFilesStamp.of(CcAgentsSeatsForAirEnvironment.paths)
            val previous = lastStamp
            if (stamp != previous) {
                lastStamp = stamp
                // The first check has no earlier stamp to compare with, so it only records one.
                if (previous != null) requestRefresh()
            }
        } catch (e: Exception) {
            // Only the exception class is logged: a message or a stack trace can contain paths.
            if (stampFailureLogged.compareAndSet(false, true)) {
                thisLogger().warn("Could not check the Claude usage files: ${e.javaClass.simpleName}")
            }
        }
    }

    /**
     * Pooled thread: maps [tab] to its account, reads that account's usage, and publishes the result for [seq]. A
     * request that is already superseded skips the reads. A null [tab] hides the widget without any read. A failure
     * hides the widget, so that the figures of an earlier chat never stay on screen. It is logged by its exception
     * class only, once until a refresh succeeds.
     */
    private fun compute(seq: Long, tab: AirChatTab?) {
        // A newer request already replaced this one: skip the file reads.
        if (seq != sequence.get()) return
        try {
            val result = if (tab == null) {
                ChatUsage.Hidden(false)
            } else {
                // Pooled thread, never the EDT: fills the session id of a chat born in the new-chat screen (see AirPromptInput).
                val resolvedTab = AirPromptInput.withCatalogSessionId(tab)
                val profiles = ProfileService.getInstance().load().profiles
                val paths = CcAgentsSeatsForAirEnvironment.paths
                ChatUsageResolver.resolve(
                    resolvedTab,
                    profiles,
                    SessionAccountLookup(paths)::accountsOf,
                    UsageStore(paths)::load,
                )
            }
            failureLogged.set(false)
            when (result) {
                is ChatUsage.Hidden -> {
                    if (result.warn && unmatchedLogged.add(tab?.agentId ?: "none")) {
                        thisLogger().warn(unmatchedLog(tab?.agentId))
                    }
                    publish(seq, null)
                }
                is ChatUsage.Shown -> {
                    val bars = UsageBars.model(result.snapshot)
                    val tooltip = UsageText.tooltipHtml(result.snapshot, result.accountName, ::bundleText)
                    publish(seq, Triple(bars, tooltip, result.color))
                }
            }
        } catch (e: Exception) {
            // A failed refresh hides the widget so the previous chat's figures never stay on screen.
            // Only the exception class is logged: a message or a stack trace can contain paths.
            if (failureLogged.compareAndSet(false, true)) {
                thisLogger().warn("Could not refresh the Claude usage widget: ${e.javaClass.simpleName}")
            }
            publish(seq, null)
        }
    }

    /**
     * Any thread: hands the result to the EDT, where it is applied only if [seq] is still the latest request. A null
     * [content] hides the widget; otherwise it is the bars, the tooltip and the mascot color to show.
     */
    private fun publish(seq: Long, content: Triple<UsageBarsModel, String, MascotColor>?) {
        ApplicationManager.getApplication().invokeLater(
            {
                if (seq == sequence.get()) {
                    if (content == null) {
                        component.isVisible = false
                    } else {
                        val (bars, tooltip, color) = content
                        component.show(bars, tooltip, color)
                        component.isVisible = true
                    }
                    (component.parent as? JComponent)?.revalidate()
                    component.parent?.repaint()
                }
            },
            ModalityState.any(),
            project.disposed,
        )
    }

    private fun openSettings() {
        ShowSettingsUtil.getInstance().showSettingsDialog(project, CcAgentsSeatsForAirConfigurable::class.java)
    }

    companion object {
        /** Id of the widget; it is also the id of its factory in plugin.xml. */
        const val WIDGET_ID = "CcAgentsSeatsForAirUsage"

        /** Seconds between two periodic refreshes; a selection change refreshes at once in between. */
        private const val REFRESH_SECONDS = 20L

        /**
         * Milliseconds between two checks of the bridge's files ([checkFiles]). A check only stats the files, so a
         * short period is cheap. It is what lets the widget follow an account switch or a finished reply quickly.
         */
        private const val CHANGE_CHECK_MILLIS = 500L

        /** Warning logged once per agent id when a chat of this plugin cannot be matched to a Claude account. */
        private fun unmatchedLog(agentId: String?): String =
            "Could not match the selected Air chat (agent id: ${agentId ?: "none"}) to a Claude account; " +
                "the usage widget is hidden."
    }
}

/** Message lookup for [UsageText] that reads the plugin bundle. */
private fun bundleText(key: String, params: Array<out Any>): String =
    CcAgentsSeatsForAirBundle.message(key, *params)
