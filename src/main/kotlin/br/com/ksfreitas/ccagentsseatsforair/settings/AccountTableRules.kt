package br.com.ksfreitas.ccagentsseatsforair.settings

import br.com.ksfreitas.ccagentsseatsforair.shared.AuthState
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfilesConfig

// Pure rules of the accounts table of the settings page, kept apart from the platform
// classes so they can be unit tested.

/**
 * Text of the sign-in method column. claude's "none", an empty or a blank value is shown as a dash.
 */
internal fun methodText(raw: String?): String = raw?.takeIf { it.isNotBlank() && !it.equals("none", ignoreCase = true) } ?: "—"

/**
 * True when Sign In is enabled for [row]: the row is selected, its status check has answered, and the
 * account is not signed in (signed out, expired or unknown). Without a row, or while still checking, it is off.
 */
internal fun signInEnabled(row: CcAgentsSeatsForAirConfigurable.Row?): Boolean =
    row != null && row.checked && row.authState != AuthState.CONNECTED

/**
 * True when Sign Out is enabled for [row]: the row is selected, its status check has answered, and the
 * account is signed in. Without a row, or while still checking, it is off.
 */
internal fun signOutEnabled(row: CcAgentsSeatsForAirConfigurable.Row?): Boolean =
    row != null && row.checked && row.authState == AuthState.CONNECTED

/**
 * Returns [config] with its accounts in the order of [current] (the order of the table). Accounts that are
 * not in [current] go to the end, in the order of the file; ids of [current] that are not in the file are
 * ignored. The claude path and the MCP option are kept. Pure, so it can run on the EDT.
 */
internal fun withCurrentOrder(config: ProfilesConfig, current: List<Profile>): ProfilesConfig {
    val rank = current.withIndex().associate { (index, profile) -> profile.id to index }
    // sortedBy is stable, so accounts missing from the table keep their file order at the end.
    return config.copy(profiles = config.profiles.sortedBy { rank[it.id] ?: Int.MAX_VALUE })
}
