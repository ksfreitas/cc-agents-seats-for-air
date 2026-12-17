package br.com.ksfreitas.ccagentsseatsforair.catalog

import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirBundle

/** Texts of the catalog mode that the Settings page and the notifications share. */
object CatalogTexts {
    /** Status line when the catalog is serving the accounts. */
    fun statusActive(): String = CcAgentsSeatsForAirBundle.message("settings.catalog.status.active")

    /** Status line while the catalog mode is starting in the background. */
    fun statusStarting(): String = CcAgentsSeatsForAirBundle.message("settings.catalog.status.starting")

    /** Status line when the catalog is not running. */
    fun statusOff(): String = CcAgentsSeatsForAirBundle.message("settings.catalog.status.off")

    /** Status line when the catalog could not start; [reasonText] comes from [failureReason]. */
    fun statusFailed(reasonText: String): String =
        CcAgentsSeatsForAirBundle.message("settings.catalog.status.failed", reasonText)

    /** Label of the button that refreshes the catalog. */
    fun refresh(): String = CcAgentsSeatsForAirBundle.message("settings.catalog.refresh")

    /** The user-facing explanation of [reason]: why the accounts are not in Air and what to do. */
    fun failureReason(reason: FailureReason): String = when (reason) {
        FailureReason.NO_KEY -> CcAgentsSeatsForAirBundle.message("notification.catalog.failed.noKey")
        FailureReason.FOREIGN_REGISTRY ->
            CcAgentsSeatsForAirBundle.message("notification.catalog.failed.foreignRegistry")
        FailureReason.NO_OFFICIAL -> CcAgentsSeatsForAirBundle.message("notification.catalog.failed.noOfficial")
        FailureReason.UNSUPPORTED_PLATFORM ->
            CcAgentsSeatsForAirBundle.message("notification.catalog.failed.unsupportedPlatform")
        FailureReason.SERVER -> CcAgentsSeatsForAirBundle.message("notification.catalog.failed.server")
        FailureReason.NO_BRIDGE -> CcAgentsSeatsForAirBundle.message("notification.catalog.failed.noBridge")
    }

    /** The status line for [state]. */
    fun status(state: CatalogState): String = when (state) {
        CatalogState.Off -> statusOff()
        CatalogState.Starting -> statusStarting()
        CatalogState.Active -> statusActive()
        is CatalogState.Failed -> statusFailed(failureReason(state.reason))
    }
}
