package br.com.ksfreitas.ccagentsseatsforair.catalog

import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirBundle

/** Texts of the catalog mode that the Settings page and the notifications share. */
object CatalogTexts {
    /** Label of the check box that turns the catalog mode on. */
    fun mode(): String = CcAgentsSeatsForAirBundle.message("settings.catalogMode")

    /** Comment under the check box. */
    fun modeComment(): String = CcAgentsSeatsForAirBundle.message("settings.catalogMode.comment")

    /** Status line when the catalog is serving the accounts. */
    fun statusActive(): String = CcAgentsSeatsForAirBundle.message("settings.catalog.status.active")

    /** Status line while the catalog mode is starting in the background. */
    fun statusStarting(): String = CcAgentsSeatsForAirBundle.message("settings.catalog.status.starting")

    /** Status line when the catalog mode is off. */
    fun statusOff(): String = CcAgentsSeatsForAirBundle.message("settings.catalog.status.off")

    /** Status line when the catalog mode fell back to acp.json; [reasonText] comes from [fallbackReason]. */
    fun statusFallback(reasonText: String): String =
        CcAgentsSeatsForAirBundle.message("settings.catalog.status.fallback", reasonText)

    /** Label of the button that refreshes the catalog. */
    fun refresh(): String = CcAgentsSeatsForAirBundle.message("settings.catalog.refresh")

    /** The user-facing explanation of [reason]. It also says that the agents stay available through acp.json. */
    fun fallbackReason(reason: FallbackReason): String = when (reason) {
        FallbackReason.NO_KEY -> CcAgentsSeatsForAirBundle.message("notification.catalog.fallback.noKey")
        FallbackReason.FOREIGN_REGISTRY ->
            CcAgentsSeatsForAirBundle.message("notification.catalog.fallback.foreignRegistry")
        FallbackReason.NO_OFFICIAL -> CcAgentsSeatsForAirBundle.message("notification.catalog.fallback.noOfficial")
        FallbackReason.UNSUPPORTED_PLATFORM ->
            CcAgentsSeatsForAirBundle.message("notification.catalog.fallback.unsupportedPlatform")
        FallbackReason.SERVER -> CcAgentsSeatsForAirBundle.message("notification.catalog.fallback.server")
        FallbackReason.NO_BRIDGE -> CcAgentsSeatsForAirBundle.message("notification.catalog.fallback.noBridge")
    }

    /** The status line for [state]. */
    fun status(state: CatalogState): String = when (state) {
        CatalogState.Off -> statusOff()
        CatalogState.Starting -> statusStarting()
        CatalogState.Active -> statusActive()
        is CatalogState.Fallback -> statusFallback(fallbackReason(state.reason))
    }
}
