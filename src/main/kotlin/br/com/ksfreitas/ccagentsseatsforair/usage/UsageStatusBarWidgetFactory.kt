package br.com.ksfreitas.ccagentsseatsforair.usage

import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirBundle
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory

/** Registers the Claude Seat usage widget in the status bar; see the statusBarWidgetFactory entry in plugin.xml. */
class UsageStatusBarWidgetFactory : StatusBarWidgetFactory {
    override fun getId(): String = UsageStatusBarWidget.WIDGET_ID

    override fun getDisplayName(): String = CcAgentsSeatsForAirBundle.message("usage.widget.name")

    override fun isAvailable(project: Project): Boolean = true

    override fun createWidget(project: Project): StatusBarWidget = UsageStatusBarWidget(project)

    override fun disposeWidget(widget: StatusBarWidget) {
        Disposer.dispose(widget)
    }
}
