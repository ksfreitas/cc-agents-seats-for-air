package br.com.ksfreitas.ccagentsseatsforair.notifications

import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirBundle
import br.com.ksfreitas.ccagentsseatsforair.catalog.CatalogTexts
import br.com.ksfreitas.ccagentsseatsforair.catalog.FailureReason
import br.com.ksfreitas.ccagentsseatsforair.settings.CcAgentsSeatsForAirConfigurable
import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import java.nio.file.Path

/** Balloon notifications of the plugin. Group id must match the notificationGroup in plugin.xml. */
object CcAgentsSeatsForAirNotifier {
    const val GROUP_ID = "CC Agents Seats for Air"

    /** Tells the user that the plugin removed its old agents from acp.json and that Air drops them after a restart. */
    fun agentsUpdated(project: Project?) {
        Notification(
            GROUP_ID,
            CcAgentsSeatsForAirBundle.message("notification.agentsUpdated.title"),
            CcAgentsSeatsForAirBundle.message("notification.agentsUpdated.content"),
            NotificationType.INFORMATION,
        )
            .addAction(
                NotificationAction.createSimpleExpiring(CcAgentsSeatsForAirBundle.message("notification.action.restart")) {
                    ApplicationManager.getApplication().restart()
                },
            )
            .notify(project)
    }

    /** Tells the user that acp.json is not valid JSON, so the plugin's old entries could not be removed. */
    fun acpJsonInvalid(project: Project?) {
        Notification(
            GROUP_ID,
            CcAgentsSeatsForAirBundle.message("notification.acpJsonInvalid.title"),
            CcAgentsSeatsForAirBundle.message("notification.acpJsonInvalid.content"),
            NotificationType.WARNING,
        ).notify(project)
    }

    /** Tells the user that acp.json could not be written for a reason other than its content; [reason] is shown. */
    fun acpWriteFailed(project: Project?, reason: String) {
        Notification(
            GROUP_ID,
            CcAgentsSeatsForAirBundle.message("notification.acpJsonInvalid.title"),
            CcAgentsSeatsForAirBundle.message("notification.acpWriteFailed.content", reason),
            NotificationType.WARNING,
        ).notify(project)
    }

    /** Tells the user that the claude executable was not found. */
    fun claudeMissing(project: Project?) {
        Notification(
            GROUP_ID,
            CcAgentsSeatsForAirBundle.message("notification.claudeMissing.title"),
            CcAgentsSeatsForAirBundle.message("notification.claudeMissing.content"),
            NotificationType.WARNING,
        ).notify(project)
    }

    /** Tells the user that the installed claude is older than [min]; [version] is the installed one. */
    fun claudeTooOld(project: Project?, version: String, min: String) {
        Notification(
            GROUP_ID,
            CcAgentsSeatsForAirBundle.message("notification.claudeTooOld.title"),
            CcAgentsSeatsForAirBundle.message("notification.claudeTooOld.content", version, min),
            NotificationType.WARNING,
        ).notify(project)
    }

    /** Tells the user that some items could not be shared with ~/.claude; [items] lists them. */
    fun notShared(project: Project?, items: String) {
        Notification(
            GROUP_ID,
            CcAgentsSeatsForAirBundle.message("notification.notShared.title"),
            CcAgentsSeatsForAirBundle.message("settings.notShared", items),
            NotificationType.WARNING,
        ).notify(project)
    }

    /** Tells the user that some files of a deleted account could not be removed; [path] is its folder. */
    fun dataNotDeleted(project: Project?, path: Path) {
        Notification(
            GROUP_ID,
            CcAgentsSeatsForAirBundle.message("notification.dataNotDeleted.title"),
            CcAgentsSeatsForAirBundle.message("profile.remove.dataNotDeleted", path.toString()),
            NotificationType.WARNING,
        ).notify(project)
    }

    /** Tells the user, the first time ever, that the accounts are connectors in Air and need one Install each. */
    fun catalogEnabled() {
        Notification(
            GROUP_ID,
            CcAgentsSeatsForAirBundle.message("notification.catalog.enabled.title"),
            CcAgentsSeatsForAirBundle.message("notification.catalog.enabled.content"),
            NotificationType.INFORMATION,
        ).notify(null)
    }

    /** Tells the user that the catalog could not start, why, and that the accounts are not in Air. */
    fun catalogFailed(reason: FailureReason) {
        Notification(
            GROUP_ID,
            CcAgentsSeatsForAirBundle.message("notification.catalog.failed.title"),
            CatalogTexts.failureReason(reason),
            NotificationType.WARNING,
        )
            .addAction(
                NotificationAction.createSimpleExpiring(CcAgentsSeatsForAirBundle.message("notification.action.openSettings")) {
                    ShowSettingsUtil.getInstance().showSettingsDialog(null, CcAgentsSeatsForAirConfigurable::class.java)
                },
            )
            .notify(null)
    }

    /** Tells the user that the default account now has its own config folder and must be signed in there once. */
    fun defaultAccountOwnFolder(project: Project?) {
        Notification(
            GROUP_ID,
            CcAgentsSeatsForAirBundle.message("notification.defaultAccountOwnFolder.title"),
            CcAgentsSeatsForAirBundle.message("notification.defaultAccountOwnFolder.content"),
            NotificationType.INFORMATION,
        )
            .addAction(
                NotificationAction.createSimpleExpiring(CcAgentsSeatsForAirBundle.message("notification.action.openSettings")) {
                    ShowSettingsUtil.getInstance().showSettingsDialog(project, CcAgentsSeatsForAirConfigurable::class.java)
                },
            )
            .notify(project)
    }
}
