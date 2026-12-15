package br.com.ksfreitas.ccagentsseatsforair.usage

import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirBundle
import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirEnvironment
import br.com.ksfreitas.ccagentsseatsforair.profiles.ProfileService
import br.com.ksfreitas.ccagentsseatsforair.settings.CcAgentsSeatsForAirConfigurable
import br.com.ksfreitas.ccagentsseatsforair.shared.UsageStore
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.util.Consumer
import com.intellij.util.concurrency.AppExecutorUtil
import java.awt.Component
import java.awt.event.MouseEvent
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Status bar widget with the Claude plan limits of each account, read from the usage files that the bridge
 * writes. A pooled thread reloads the files every [REFRESH_SECONDS] and the widget paints from that cache,
 * so no file IO runs on the EDT. A click opens the account settings.
 */
class UsageStatusBarWidget(private val project: Project) : StatusBarWidget, StatusBarWidget.TextPresentation {
    @Volatile
    private var installedStatusBar: StatusBar? = null

    @Volatile
    private var currentText: String = CcAgentsSeatsForAirBundle.message("usage.widget.empty")

    @Volatile
    private var currentTooltip: String? = null

    /** True after profiles.json could not be read, until a read succeeds again; the failure is logged once. */
    @Volatile
    private var profilesReadFailed = false

    /** The periodic refresh; cancelled in [dispose]. */
    private var refreshTask: ScheduledFuture<*>? = null

    override fun ID(): String = WIDGET_ID

    override fun getPresentation(): StatusBarWidget.WidgetPresentation = this

    override fun install(statusBar: StatusBar) {
        installedStatusBar = statusBar
        refreshTask = AppExecutorUtil.getAppScheduledExecutorService()
            .scheduleWithFixedDelay(Runnable { refresh() }, 0L, REFRESH_SECONDS, TimeUnit.SECONDS)
    }

    override fun getText(): String = currentText

    override fun getAlignment(): Float = Component.CENTER_ALIGNMENT

    override fun getTooltipText(): String? = currentTooltip

    override fun getClickConsumer(): Consumer<MouseEvent>? = Consumer { openSettings() }

    override fun dispose() {
        refreshTask?.cancel(false)
        refreshTask = null
        installedStatusBar = null
    }

    /** Pooled thread: reads the usage files and the account names, then updates the widget on the EDT. */
    private fun refresh() {
        try {
            val snapshots = UsageStore(CcAgentsSeatsForAirEnvironment.paths).loadAll()
            val names = if (snapshots.isEmpty()) emptyMap<String, String>() else accountNames()
            val newText = UsageText.widgetText(snapshots.maxByOrNull { it.updatedAtEpochMillis }, ::bundleText)
            val newTooltip = UsageText.tooltipHtml(snapshots, names, ::bundleText)
            ApplicationManager.getApplication().invokeLater(
                Runnable {
                    currentText = newText
                    currentTooltip = newTooltip
                    installedStatusBar?.updateWidget(ID())
                },
                ModalityState.any(),
            )
        } catch (e: Exception) {
            // Only the exception class is logged: a message or a stack trace can contain paths.
            thisLogger().warn("Could not refresh the Claude usage widget: ${e.javaClass.simpleName}")
        }
    }

    /**
     * Account names by profile id. When profiles.json cannot be read, the ids are shown instead. The failure is
     * logged once, and again only after a read has succeeded.
     */
    private fun accountNames(): Map<String, String> =
        try {
            val names = ProfileService.getInstance().load().profiles.associate { it.id to it.name }
            profilesReadFailed = false
            names
        } catch (e: Exception) {
            if (!profilesReadFailed) {
                profilesReadFailed = true
                thisLogger().warn("Could not read the Claude accounts for the usage widget: ${e.javaClass.simpleName}")
            }
            emptyMap()
        }

    private fun openSettings() {
        ShowSettingsUtil.getInstance().showSettingsDialog(project, CcAgentsSeatsForAirConfigurable::class.java)
    }

    companion object {
        /** Id of the widget; it is also the id of its factory in plugin.xml. */
        const val WIDGET_ID = "CcAgentsSeatsForAirUsage"

        /** Seconds between two reads of the usage files. */
        private const val REFRESH_SECONDS = 20L
    }
}

/** Message lookup for [UsageText] that reads the plugin bundle. */
private fun bundleText(key: String, params: Array<out Any>): String =
    CcAgentsSeatsForAirBundle.message(key, *params)
