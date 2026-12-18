package br.com.ksfreitas.ccagentsseatsforair.shared

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException

/**
 * Read-only view of `session-accounts.json` ([CcAgentsSeatsForAirPaths.sessionAccountsFile]) for callers outside the
 * bridge. The bridge writes an entry when a chat is switched to another account; this class only reads the `account`
 * of each chat. Format: `{"version": 1, "sessions": {"<sessionId>": {"origin", "account", "copies", "updatedAt"}}}`.
 *
 * Reads take no lock and write nothing: a missing file gives no entry, and an unparseable file is left in place.
 */
class SessionAccountLookup(private val paths: CcAgentsSeatsForAirPaths) {

    /**
     * The account id in use by chat [sessionId] after a switch made in the chat; null when the chat has no entry,
     * the file is missing or unreadable, or the entry is malformed. The validity rule mirrors the bridge's
     * `SessionAccounts.parseEntry`, so this class ignores exactly the entries the bridge ignores: a JSON object with
     * non-blank `origin` and `account` strings and a `copies` array whose items are all strings. Never throws on
     * file content.
     */
    fun accountOf(sessionId: String): String? = try {
        val root = JsonFiles.readObject(paths.sessionAccountsFile, quarantine = false) { JsonObject(emptyMap()) }
        root.obj("sessions")?.get(sessionId)?.let { accountOfEntry(it) }
    } catch (_: CorruptJsonException) {
        null
    } catch (_: IOException) {
        null
    }

    /**
     * The `account` held in [element] when it is a valid entry, else null. The accessors [string], [arr] and [obj]
     * return null for a wrong type instead of throwing, so no further catch is needed.
     */
    private fun accountOfEntry(element: JsonElement): String? {
        val entry = element as? JsonObject ?: return null
        if (entry.string("origin").isNullOrBlank()) return null
        val account = entry.string("account")?.takeIf { it.isNotBlank() } ?: return null
        val copies = entry.arr("copies") ?: return null
        val copiesAreStrings = copies.all { item -> (item as? JsonPrimitive)?.isString == true }
        return account.takeIf { copiesAreStrings }
    }
}
