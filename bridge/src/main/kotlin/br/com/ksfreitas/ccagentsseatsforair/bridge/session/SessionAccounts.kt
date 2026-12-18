package br.com.ksfreitas.ccagentsseatsforair.bridge.session

import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import br.com.ksfreitas.ccagentsseatsforair.shared.CorruptJsonException
import br.com.ksfreitas.ccagentsseatsforair.shared.JsonFiles
import br.com.ksfreitas.ccagentsseatsforair.shared.arr
import br.com.ksfreitas.ccagentsseatsforair.shared.obj
import br.com.ksfreitas.ccagentsseatsforair.shared.string
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant

/**
 * The account each chat uses after a switch made in the chat, kept in `session-accounts.json`
 * ([CcAgentsSeatsForAirPaths.sessionAccountsFile]). Format: `{"version": 1, "sessions": {"<sessionId>":
 * {"origin", "account", "copies", "updatedAt", "pending" (optional)}}}`.
 *
 * Reads of [find] and [all] never throw on file content: an unparseable file gives no entries and is left in place,
 * and malformed entries are skipped. [allOrThrow] reports the unparseable file instead. Writes go through [JsonFiles]
 * (atomic, locked); on an unparseable file they throw instead of overwriting it, so stored associations are never
 * discarded silently.
 */
internal class SessionAccounts(private val paths: CcAgentsSeatsForAirPaths) {

    /**
     * The accounts of one session: [origin] is the account of the agent that opened it, [account] is the one in
     * use now, and [copies] are the accounts that received a copy of its transcript. [pending] is the account that
     * a scheduled switch moves the chat to at its next prompt, or null when none is scheduled.
     */
    data class Entry(val origin: String, val account: String, val copies: Set<String>, val pending: String? = null)

    /** The entry of [sessionId], or null when there is none or the file cannot be parsed. */
    fun find(sessionId: String): Entry? = all()[sessionId]

    /** Every valid entry by session id. Malformed entries are skipped; an unparseable file gives an empty map. */
    fun all(): Map<String, Entry> = try {
        allOrThrow()
    } catch (_: CorruptJsonException) {
        emptyMap()
    }

    /**
     * Like [all], but an unparseable file throws [CorruptJsonException]. A caller that acts on the entries, such as a
     * delete, uses it to tell an unreadable file from a file without entries. The file is left in place.
     */
    fun allOrThrow(): Map<String, Entry> {
        val root = JsonFiles.readObject(paths.sessionAccountsFile, quarantine = false) { JsonObject(emptyMap()) }
        val sessions = root.obj("sessions") ?: return emptyMap()
        return sessions.entries.mapNotNull { (id, element) -> parseEntry(element)?.let { id to it } }.toMap()
    }

    /**
     * Records that [sessionId] is now on [account]. An existing origin is kept and [origin] is used only for a new
     * entry. When [copiedTo] is not null, that account is added to the copies. The switch is applied, so the scheduled
     * account is cleared: the written entry has no pending account. The entry is removed when the session is back on
     * its origin and no account holds a copy. Throws `IOException` when the file cannot be read or written; nothing is
     * written in that case.
     */
    fun record(sessionId: String, origin: String, account: String, copiedTo: String?) {
        JsonFiles.update(paths.sessionAccountsFile, { JsonObject(emptyMap()) }, quarantine = false) { root ->
            val sessions = LinkedHashMap<String, JsonElement>(root.obj("sessions").orEmpty())
            val existing = sessions[sessionId]?.let { parseEntry(it) }
            val keptOrigin = existing?.origin ?: origin
            val copies = existing?.copies.orEmpty() + listOfNotNull(copiedTo)
            if (keptOrigin == account && copies.isEmpty()) {
                sessions.remove(sessionId)
            } else {
                sessions[sessionId] = entryJson(keptOrigin, account, copies, pending = null)
            }
            withSessions(root, sessions)
        }
    }

    /**
     * Stores [pending] as the account that [sessionId] moves to at its next prompt, or clears it when [pending] is
     * null. An existing entry keeps its origin, account and copies. [origin] and [account] are used only for a new
     * entry, which is created only when [pending] is set and differs from [account]. A [pending] equal to the account
     * in use is stored as null. After the change, the entry is removed when the session is on its origin, holds no
     * copy and has no pending account. Throws `IOException` when the file cannot be read or written; nothing is written
     * in that case.
     */
    fun schedule(sessionId: String, origin: String, account: String, pending: String?) {
        JsonFiles.update(paths.sessionAccountsFile, { JsonObject(emptyMap()) }, quarantine = false) { root ->
            val sessions = LinkedHashMap<String, JsonElement>(root.obj("sessions").orEmpty())
            val existing = sessions[sessionId]?.let { parseEntry(it) }
            val keptOrigin = existing?.origin ?: origin
            val keptAccount = existing?.account ?: account
            val copies = existing?.copies.orEmpty()
            val stored = pending?.takeIf { it != keptAccount }
            if (keptOrigin == keptAccount && copies.isEmpty() && stored == null) {
                sessions.remove(sessionId)
            } else if (existing != null || stored != null) {
                sessions[sessionId] = entryJson(keptOrigin, keptAccount, copies, stored)
            }
            withSessions(root, sessions)
        }
    }

    /** Removes the entry of [sessionId], if any. Throws `IOException` when the file cannot be read or written. */
    fun remove(sessionId: String) {
        JsonFiles.update(paths.sessionAccountsFile, { JsonObject(emptyMap()) }, quarantine = false) { root ->
            val sessions = root.obj("sessions").orEmpty()
            if (sessionId in sessions) withSessions(root, sessions - sessionId) else root
        }
    }

    /**
     * The entry held in [element], or null when it is malformed (origin, account and copies are required). A malformed
     * or blank "pending" is read as no pending account and does not make the entry malformed.
     */
    private fun parseEntry(element: JsonElement): Entry? {
        val json = element as? JsonObject ?: return null
        val origin = json.string("origin")?.takeIf { it.isNotBlank() } ?: return null
        val account = json.string("account")?.takeIf { it.isNotBlank() } ?: return null
        val copies = json.arr("copies") ?: return null
        val ids = copies.map { item -> (item as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null }
        val pending = json.string("pending")?.takeIf { it.isNotBlank() }
        return Entry(origin, account, ids.toSet(), pending)
    }

    /** Copy of [root] with the "sessions" object replaced and the version set to 1. */
    private fun withSessions(root: JsonObject, sessions: Map<String, JsonElement>): JsonObject = JsonObject(
        root + mapOf("version" to JsonPrimitive(1), "sessions" to JsonObject(sessions)),
    )

    /**
     * The stored form of one entry, with `updatedAt` set to the current time. The "pending" field is written only when
     * [pending] is not null.
     */
    private fun entryJson(origin: String, account: String, copies: Set<String>, pending: String?): JsonObject {
        val fields: Map<String, JsonElement> = mapOf(
            "origin" to JsonPrimitive(origin),
            "account" to JsonPrimitive(account),
            "copies" to JsonArray(copies.map { JsonPrimitive(it) }),
            "updatedAt" to JsonPrimitive(Instant.now().toString()),
        )
        return JsonObject(if (pending == null) fields else fields + ("pending" to JsonPrimitive(pending)))
    }
}
