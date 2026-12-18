package br.com.ksfreitas.ccagentsseatsforair.shared

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException

/**
 * Read-only view of `session-accounts.json` ([CcAgentsSeatsForAirPaths.sessionAccountsFile]) for callers outside the
 * bridge. The bridge writes an entry when a chat is switched to another account; this class only reads the `account`
 * and the optional `pending` of each chat. Format: `{"version": 1, "sessions": {"<sessionId>": {"origin", "account",
 * "copies", "updatedAt", "pending"}}}`, where `pending` is the account the chat's Account selector scheduled for the
 * next prompt.
 *
 * Reads take no lock and write nothing: a missing file gives no entry, and an unparseable file is left in place.
 */
class SessionAccountLookup(private val paths: CcAgentsSeatsForAirPaths) {

    /**
     * The accounts that chat [sessionId] may run on: its non-blank `pending` account first (the account the Account
     * selector scheduled for the next prompt), then its `account` (the account in use after a switch made in the chat).
     * When both are the same account it is listed once, so the result is `[account]` or `[pending, account]`. An empty
     * list when the chat has no entry, the file is missing or unreadable, or the entry is malformed. The validity rule
     * mirrors the bridge's `SessionAccounts.parseEntry`, so this class ignores exactly the entries the bridge ignores:
     * a JSON object with non-blank `origin` and `account` strings and a `copies` array whose items are all strings. A
     * malformed `pending` (not a string, or blank) is ignored and does not make the entry invalid, and an invalid entry
     * gives an empty list even when it has a `pending`. Never throws on file content.
     */
    fun accountsOf(sessionId: String): List<String> = try {
        val root = JsonFiles.readObject(paths.sessionAccountsFile, quarantine = false) { JsonObject(emptyMap()) }
        root.obj("sessions")?.get(sessionId)?.let { accountsOfEntry(it) } ?: emptyList()
    } catch (_: CorruptJsonException) {
        emptyList()
    } catch (_: IOException) {
        emptyList()
    }

    /**
     * The accounts the chat lists for [element] when it is a valid entry, else an empty list. The validity rule does
     * not look at `pending`: a non-blank `pending` string is listed before `account`, and any other `pending` is
     * ignored. The accessors [string], [arr] and [obj] return null for a wrong type instead of throwing, so no further
     * catch is needed.
     */
    private fun accountsOfEntry(element: JsonElement): List<String> {
        val entry = element as? JsonObject ?: return emptyList()
        if (entry.string("origin").isNullOrBlank()) return emptyList()
        val account = entry.string("account")?.takeIf { it.isNotBlank() } ?: return emptyList()
        val copies = entry.arr("copies") ?: return emptyList()
        val copiesAreStrings = copies.all { item -> (item as? JsonPrimitive)?.isString == true }
        if (!copiesAreStrings) return emptyList()
        val pending = entry.string("pending")?.takeIf { it.isNotBlank() }
        return if (pending == null || pending == account) listOf(account) else listOf(pending, account)
    }
}
