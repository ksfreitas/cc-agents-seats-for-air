package br.com.ksfreitas.ccagentsseatsforair.settings

import br.com.ksfreitas.ccagentsseatsforair.shared.AuthState
import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile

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

/**
 * Returns the icon color edits that are not applied yet: the pending colors that differ from the saved ones.
 * Ids that [pending] holds but [saved] does not are ignored, and so are ids whose pending color equals the saved one.
 */
internal fun colorChanges(saved: Map<String, MascotColor>, pending: Map<String, MascotColor>): Map<String, MascotColor> =
    pending.filter { (id, color) -> saved.containsKey(id) && saved[id] != color }

/**
 * Returns the icon color state after a save that wrote [changes], as the pair (saved, pending). The saved colors
 * take [changes]. A pending entry is removed only when it equals the color that was saved; an edit made while the
 * save ran, with another color, stays pending. The input maps are not changed.
 */
internal fun colorsAfterSave(
    saved: Map<String, MascotColor>,
    pending: Map<String, MascotColor>,
    changes: Map<String, MascotColor>,
): Pair<Map<String, MascotColor>, Map<String, MascotColor>> {
    val newSaved = saved + changes
    // A pending id that has no change keeps its entry, because changes[id] is null then.
    val newPending = pending.filter { (id, color) -> changes[id] != color }
    return newSaved to newPending
}

/**
 * The icon color an account shows: its pending pick, else its saved color, else [fallback]. A pending pick wins
 * over the saved color.
 */
internal fun colorValue(
    id: String,
    pending: Map<String, MascotColor>,
    saved: Map<String, MascotColor>,
    fallback: MascotColor,
): MascotColor = pending[id] ?: saved[id] ?: fallback

/**
 * The icon color of an account that is not saved yet: the first color not used by a saved account
 * ([savedColors]) or by an earlier account of the draft ([draftColorsSoFar]), see [MascotColor.firstUnused].
 */
internal fun draftColor(savedColors: Collection<MascotColor>, draftColorsSoFar: Collection<MascotColor>): MascotColor =
    MascotColor.firstUnused(savedColors + draftColorsSoFar)

/**
 * What Apply must write for the account list: the result of [AccountDraft.plan]. Ids of [additions] and in
 * [finalOrder] may be draft ids.
 */
internal data class AccountPlan(
    val removals: List<Pair<String, Boolean>>,   // saved id -> also delete data
    val renames: List<Pair<String, String>>,      // saved id -> new (trimmed) name
    val additions: List<Profile>,                 // draft profiles (temporary ids)
    val orderChanged: Boolean,
    val finalOrder: List<String>,                 // ids of the table in display order (draft ids for additions)
) {
    /** True when Apply has nothing to write for the account list. */
    val isEmpty: Boolean get() = removals.isEmpty() && renames.isEmpty() && additions.isEmpty() && !orderChanged
}

/** What a finished Apply did, so [AccountDraft.afterApply] can drop the edits that were saved. */
internal data class AccountApplyResult(
    val removed: Set<String> = emptySet(),        // saved ids whose removal succeeded
    val renamed: Set<String> = emptySet(),        // saved ids whose rename succeeded
    val added: Map<String, String> = emptyMap(),  // draft id -> real id, for additions that succeeded
    val orderSaved: Boolean = false,
)

/**
 * Unsaved edits of the accounts table (add, rename, remove, order). Every operation returns a new draft; nothing is
 * mutated. EDT use only.
 */
internal data class AccountDraft(
    val renames: Map<String, String> = emptyMap(),   // saved id -> new name
    val added: List<Profile> = emptyList(),          // draft profiles, id = DRAFT_PREFIX + counter, configDir null, createdAt "", useTerminalMcp true
    val removed: Map<String, Boolean> = emptyMap(),  // saved id -> deleteData
    val order: List<String>? = null,                 // ids in display order, null while the order was not touched
    val nextDraftId: Int = 0,
) {
    companion object {
        /**
         * Prefix of the temporary ids of accounts that are not saved yet. Real ids are plain slugs, so they never
         * contain ':'.
         */
        const val DRAFT_PREFIX = "new:"

        /** True when [id] is the temporary id of an account that is not saved yet. */
        fun isDraftId(id: String): Boolean = id.startsWith(DRAFT_PREFIX)
    }

    /**
     * The accounts as the table shows them: [saved] without the removed ones, with the pending renames, then the added
     * ones. With an [order], they are sorted by it; ids missing from it go to the end in their natural order.
     */
    fun view(saved: List<Profile>): List<Profile> {
        val combined = saved
            .filter { it.id !in removed }
            .map { profile -> profile.copy(name = renames[profile.id] ?: profile.name) } + added
        val current = order ?: return combined
        val rank = current.withIndex().associate { (index, id) -> id to index }
        // sortedBy is stable, so accounts missing from the order keep their natural order at the end.
        return combined.sortedBy { rank[it.id] ?: Int.MAX_VALUE }
    }

    /** Returns a draft with a new account [name] (trimmed) appended to the added accounts, under a fresh draft id. */
    fun add(name: String): AccountDraft {
        val id = DRAFT_PREFIX + nextDraftId
        val profile = Profile(id = id, name = name.trim(), configDir = null, createdAt = "", useTerminalMcp = true)
        return copy(
            added = added + profile,
            order = order?.plus(id),
            nextDraftId = nextDraftId + 1,
        )
    }

    /**
     * Returns a draft with [id] renamed to [newName] (trimmed). A draft account is renamed in place. A saved account
     * takes the rename, unless the new name equals its saved name: then the pending rename is dropped.
     */
    fun rename(id: String, newName: String, saved: List<Profile>): AccountDraft {
        val name = newName.trim()
        if (isDraftId(id)) {
            return copy(added = added.map { if (it.id == id) it.copy(name = name) else it })
        }
        val savedName = saved.find { it.id == id }?.name
        val newRenames = if (name == savedName) renames - id else renames + (id to name)
        return copy(renames = newRenames)
    }

    /**
     * Returns a draft without the account [id]. A draft account is dropped. A saved account is marked as removed with
     * [deleteData] ("also delete its data"), and its pending rename is dropped.
     */
    fun remove(id: String, deleteData: Boolean): AccountDraft =
        if (isDraftId(id)) {
            copy(added = added.filter { it.id != id }, order = order?.filter { it != id })
        } else {
            copy(
                removed = removed + (id to deleteData),
                renames = renames - id,
                order = order?.filter { it != id },
            )
        }

    /**
     * Returns a draft with the account [id] moved by [delta] positions in the table, swapped with the account at the
     * target position. Returns this draft when [id] is not in the table or the target position is out of range.
     */
    fun move(id: String, delta: Int, saved: List<Profile>): AccountDraft {
        val ids = view(saved).map { it.id }
        val from = ids.indexOf(id)
        val to = from + delta
        if (from < 0 || to !in ids.indices) return this
        val swapped = ids.toMutableList()
        swapped[from] = ids[to]
        swapped[to] = ids[from]
        return copy(order = swapped)
    }

    /**
     * What Apply must write to bring [saved] to this draft: the removals, the renames of saved accounts that are not
     * removed, the additions, and whether the table order differs from the saved order after removals and additions.
     */
    fun plan(saved: List<Profile>): AccountPlan {
        val savedIds = saved.map { it.id }.toSet()
        val removals = removed.filterKeys { it in savedIds }.map { (id, deleteData) -> id to deleteData }
        val renamesToWrite = renames.filterKeys { it in savedIds && it !in removed }.map { (id, name) -> id to name }
        val viewIds = view(saved).map { it.id }
        val expected = saved.map { it.id }.filter { it !in removed } + added.map { it.id }
        return AccountPlan(
            removals = removals,
            renames = renamesToWrite,
            additions = added,
            orderChanged = viewIds != expected,
            finalOrder = viewIds,
        )
    }

    /** True when Apply would write something for the account list. */
    fun isModified(saved: List<Profile>): Boolean = !plan(saved).isEmpty

    /**
     * Returns the draft left after Apply wrote [plan] and reported [done]. The removals, the additions and the order
     * that were saved are dropped (a draft id of an added account becomes its real id in [order] when the order was not
     * saved). A rename is dropped only when its value is still the one that was saved, so an edit made while the save
     * ran stays pending. [nextDraftId] is kept, so draft ids stay unique.
     */
    fun afterApply(plan: AccountPlan, done: AccountApplyResult): AccountDraft {
        val plannedNames = plan.renames.toMap()
        val keptRenames = renames.filterKeys { id -> !(id in done.renamed && renames[id] == plannedNames[id]) }
        val keptAdded = added.filter { it.id !in done.added }
        val keptRemoved = removed.filterKeys { it !in done.removed }
        val keptOrder = if (done.orderSaved) null else order?.map { id -> done.added[id] ?: id }
        return copy(renames = keptRenames, added = keptAdded, removed = keptRemoved, order = keptOrder)
    }
}
