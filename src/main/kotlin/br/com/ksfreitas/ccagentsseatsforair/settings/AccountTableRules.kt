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

/**
 * Returns the Terminal MCP column edits that are not applied yet: the pending values that differ from the saved ones.
 * Ids that [pending] holds but [saved] does not are ignored, and so are ids whose pending value equals the saved one.
 */
internal fun terminalMcpChanges(saved: Map<String, Boolean>, pending: Map<String, Boolean>): Map<String, Boolean> =
    pending.filter { (id, value) -> saved.containsKey(id) && saved[id] != value }

/**
 * Returns the Terminal MCP state after the accounts were loaded, as the pair (saved, pending). Ids that are not in
 * [profiles] are dropped from both maps. With [bindValues] (page open and reset) the pending edits are dropped too.
 * Otherwise they are kept, and every account without a pending edit takes its profile's value into [saved].
 * The input maps are not changed.
 */
internal fun reconcileTerminalMcp(
    saved: Map<String, Boolean>,
    pending: Map<String, Boolean>,
    profiles: List<Profile>,
    bindValues: Boolean,
): Pair<Map<String, Boolean>, Map<String, Boolean>> {
    val ids = profiles.map { it.id }.toSet()
    val keptPending: Map<String, Boolean> = if (bindValues) emptyMap() else pending.filterKeys { it in ids }
    val newSaved = saved.filterKeys { it in ids }.toMutableMap()
    for (profile in profiles) {
        if (profile.id !in keptPending) newSaved[profile.id] = profile.useTerminalMcp
    }
    return newSaved to keptPending
}

/**
 * Returns the Terminal MCP state after a save that wrote [changes], as the pair (saved, pending). The saved values
 * take [changes]. A pending entry is removed only when it equals the value that was saved; an edit made while the
 * save ran, with another value, stays pending. The input maps are not changed.
 */
internal fun terminalMcpAfterSave(
    saved: Map<String, Boolean>,
    pending: Map<String, Boolean>,
    changes: Map<String, Boolean>,
): Pair<Map<String, Boolean>, Map<String, Boolean>> {
    val newSaved = saved + changes
    // A pending id that has no change keeps its entry, because changes[id] is null then.
    val newPending = pending.filter { (id, value) -> changes[id] != value }
    return newSaved to newPending
}

/**
 * The Terminal MCP value an account shows: its pending edit, else its saved value, else [fallback], the value of its
 * profile. A pending edit wins even when it is false.
 */
internal fun terminalMcpValue(
    id: String,
    pending: Map<String, Boolean>,
    saved: Map<String, Boolean>,
    fallback: Boolean,
): Boolean = pending[id] ?: saved[id] ?: fallback
