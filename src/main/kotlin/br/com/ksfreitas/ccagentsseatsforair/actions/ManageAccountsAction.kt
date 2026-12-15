package br.com.ksfreitas.ccagentsseatsforair.actions

import br.com.ksfreitas.ccagentsseatsforair.settings.CcAgentsSeatsForAirConfigurable
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.DumbAwareAction

/** Opens the account settings from the Tools menu or Find Action. */
class ManageAccountsAction : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun actionPerformed(e: AnActionEvent) {
        ShowSettingsUtil.getInstance().showSettingsDialog(e.project, CcAgentsSeatsForAirConfigurable::class.java)
    }
}
