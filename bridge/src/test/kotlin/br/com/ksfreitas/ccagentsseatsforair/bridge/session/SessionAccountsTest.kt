package br.com.ksfreitas.ccagentsseatsforair.bridge.session

import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import br.com.ksfreitas.ccagentsseatsforair.shared.CorruptJsonException
import br.com.ksfreitas.ccagentsseatsforair.shared.JsonFiles
import br.com.ksfreitas.ccagentsseatsforair.shared.long
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class SessionAccountsTest {

    private val sessionId = "3f2b1c4e-5a6d-4e7f-8a9b-0c1d2e3f4a5b"

    @Test
    fun `record then find returns the entry and writes version 1`(@TempDir userHome: Path) {
        val paths = CcAgentsSeatsForAirPaths(userHome = userHome)
        val accounts = SessionAccounts(paths)

        accounts.record(sessionId, origin = "personal", account = "work", copiedTo = "work")

        assertEquals(
            SessionAccounts.Entry(origin = "personal", account = "work", copies = setOf("work")),
            accounts.find(sessionId),
        )
        val root = JsonFiles.readObject(paths.sessionAccountsFile, quarantine = false) { JsonObject(emptyMap()) }
        assertEquals(1L, root.long("version"))
    }

    @Test
    fun `second switch keeps the recorded origin`(@TempDir userHome: Path) {
        val accounts = SessionAccounts(CcAgentsSeatsForAirPaths(userHome = userHome))
        accounts.record(sessionId, origin = "personal", account = "work", copiedTo = "work")

        // The caller passes the account the chat is on now as origin; the stored origin must win.
        accounts.record(sessionId, origin = "work", account = "codebit", copiedTo = "codebit")

        assertEquals(
            SessionAccounts.Entry(origin = "personal", account = "codebit", copies = setOf("work", "codebit")),
            accounts.find(sessionId),
        )
    }

    @Test
    fun `copies accumulate and a switch without a copy keeps them`(@TempDir userHome: Path) {
        val accounts = SessionAccounts(CcAgentsSeatsForAirPaths(userHome = userHome))

        accounts.record(sessionId, origin = "personal", account = "work", copiedTo = "work")
        accounts.record(sessionId, origin = "personal", account = "codebit", copiedTo = "codebit")
        accounts.record(sessionId, origin = "personal", account = "work", copiedTo = null)

        assertEquals(
            SessionAccounts.Entry(origin = "personal", account = "work", copies = setOf("work", "codebit")),
            accounts.find(sessionId),
        )
    }

    @Test
    fun `back to origin without copies removes the entry`(@TempDir userHome: Path) {
        val accounts = SessionAccounts(CcAgentsSeatsForAirPaths(userHome = userHome))
        accounts.record(sessionId, origin = "personal", account = "work", copiedTo = null)

        accounts.record(sessionId, origin = "personal", account = "personal", copiedTo = null)

        assertNull(accounts.find(sessionId))
        assertTrue(accounts.all().isEmpty())
    }

    @Test
    fun `back to origin keeps the entry while another account holds a copy`(@TempDir userHome: Path) {
        val accounts = SessionAccounts(CcAgentsSeatsForAirPaths(userHome = userHome))
        accounts.record(sessionId, origin = "personal", account = "work", copiedTo = "work")

        accounts.record(sessionId, origin = "personal", account = "personal", copiedTo = null)

        assertEquals(
            SessionAccounts.Entry(origin = "personal", account = "personal", copies = setOf("work")),
            accounts.find(sessionId),
        )
    }

    @Test
    fun `corrupt file gives no entry and is left in place`(@TempDir userHome: Path) {
        val paths = CcAgentsSeatsForAirPaths(userHome = userHome)
        val accounts = SessionAccounts(paths)
        Files.createDirectories(paths.home)
        Files.writeString(paths.sessionAccountsFile, "{ not json")

        assertNull(accounts.find(sessionId))
        assertTrue(accounts.all().isEmpty())
        assertEquals("{ not json", Files.readString(paths.sessionAccountsFile))
    }

    @Test
    fun `record on a corrupt file throws and does not overwrite it`(@TempDir userHome: Path) {
        val paths = CcAgentsSeatsForAirPaths(userHome = userHome)
        val accounts = SessionAccounts(paths)
        Files.createDirectories(paths.home)
        Files.writeString(paths.sessionAccountsFile, "{ not json")

        assertThrows(CorruptJsonException::class.java) {
            accounts.record(sessionId, origin = "personal", account = "work", copiedTo = "work")
        }

        assertEquals("{ not json", Files.readString(paths.sessionAccountsFile))
    }

    @Test
    fun `malformed entries are skipped`(@TempDir userHome: Path) {
        val paths = CcAgentsSeatsForAirPaths(userHome = userHome)
        val accounts = SessionAccounts(paths)
        Files.createDirectories(paths.home)
        Files.writeString(
            paths.sessionAccountsFile,
            """
            {"version":1,"sessions":{
              "good":{"origin":"personal","account":"work","copies":["work"],"updatedAt":"2026-12-15T10:00:00Z"},
              "noAccount":{"origin":"personal","copies":[]},
              "badCopies":{"origin":"personal","account":"work","copies":"work"},
              "notAnObject":"personal"
            }}
            """.trimIndent(),
        )

        assertEquals(
            mapOf("good" to SessionAccounts.Entry(origin = "personal", account = "work", copies = setOf("work"))),
            accounts.all(),
        )
        assertNull(accounts.find("noAccount"))
    }

    @Test
    fun `schedule without an entry creates one with the pending account`(@TempDir userHome: Path) {
        val accounts = SessionAccounts(CcAgentsSeatsForAirPaths(userHome = userHome))

        accounts.schedule(sessionId, origin = "personal", account = "personal", pending = "work")

        assertEquals(
            SessionAccounts.Entry(origin = "personal", account = "personal", copies = emptySet(), pending = "work"),
            accounts.find(sessionId),
        )
    }

    @Test
    fun `schedule with no pending account removes the entry that only held the schedule`(@TempDir userHome: Path) {
        val accounts = SessionAccounts(CcAgentsSeatsForAirPaths(userHome = userHome))
        accounts.schedule(sessionId, origin = "personal", account = "personal", pending = "work")

        accounts.schedule(sessionId, origin = "personal", account = "personal", pending = null)

        assertNull(accounts.find(sessionId))
        assertTrue(accounts.all().isEmpty())
    }

    @Test
    fun `schedule keeps origin account and copies of an existing entry and sets the pending account`(
        @TempDir userHome: Path,
    ) {
        val accounts = SessionAccounts(CcAgentsSeatsForAirPaths(userHome = userHome))
        accounts.record(sessionId, origin = "personal", account = "work", copiedTo = "work")

        // The caller passes other values; the stored origin, account and copies must win.
        accounts.schedule(sessionId, origin = "work", account = "codebit", pending = "codebit")

        assertEquals(
            SessionAccounts.Entry(origin = "personal", account = "work", copies = setOf("work"), pending = "codebit"),
            accounts.find(sessionId),
        )
    }

    @Test
    fun `record after schedule clears the pending account`(@TempDir userHome: Path) {
        val accounts = SessionAccounts(CcAgentsSeatsForAirPaths(userHome = userHome))
        accounts.schedule(sessionId, origin = "personal", account = "personal", pending = "work")

        accounts.record(sessionId, origin = "personal", account = "work", copiedTo = "work")

        assertEquals(
            SessionAccounts.Entry(origin = "personal", account = "work", copies = setOf("work")),
            accounts.find(sessionId),
        )
    }

    @Test
    fun `a malformed pending account is read as no pending account and keeps the entry`(@TempDir userHome: Path) {
        val paths = CcAgentsSeatsForAirPaths(userHome = userHome)
        val accounts = SessionAccounts(paths)
        Files.createDirectories(paths.home)
        Files.writeString(
            paths.sessionAccountsFile,
            """
            {"version":1,"sessions":{
              "numeric":{"origin":"personal","account":"work","copies":["work"],
                "pending":5,"updatedAt":"2026-12-15T10:00:00Z"}
            }}
            """.trimIndent(),
        )

        assertEquals(
            mapOf("numeric" to SessionAccounts.Entry(origin = "personal", account = "work", copies = setOf("work"))),
            accounts.all(),
        )
    }

    @Test
    fun `schedule with the account in use as pending stores no pending account`(@TempDir userHome: Path) {
        val accounts = SessionAccounts(CcAgentsSeatsForAirPaths(userHome = userHome))
        accounts.record(sessionId, origin = "personal", account = "work", copiedTo = "work")

        accounts.schedule(sessionId, origin = "personal", account = "work", pending = "work")

        assertEquals(
            SessionAccounts.Entry(origin = "personal", account = "work", copies = setOf("work")),
            accounts.find(sessionId),
        )
        accounts.schedule("other-session", origin = "personal", account = "personal", pending = "personal")
        assertNull(accounts.find("other-session"))
    }

    @Test
    fun `scheduling a second account replaces the first pending account`(@TempDir userHome: Path) {
        val accounts = SessionAccounts(CcAgentsSeatsForAirPaths(userHome = userHome))
        accounts.schedule(sessionId, origin = "personal", account = "personal", pending = "work")

        accounts.schedule(sessionId, origin = "personal", account = "personal", pending = "codebit")

        assertEquals(
            SessionAccounts.Entry(origin = "personal", account = "personal", copies = emptySet(), pending = "codebit"),
            accounts.find(sessionId),
        )
    }

    @Test
    fun `clearing the pending account keeps an entry that holds copies`(@TempDir userHome: Path) {
        val accounts = SessionAccounts(CcAgentsSeatsForAirPaths(userHome = userHome))
        accounts.record(sessionId, origin = "personal", account = "work", copiedTo = "work")
        accounts.schedule(sessionId, origin = "personal", account = "work", pending = "codebit")

        accounts.schedule(sessionId, origin = "personal", account = "work", pending = null)

        assertEquals(
            SessionAccounts.Entry(origin = "personal", account = "work", copies = setOf("work"), pending = null),
            accounts.find(sessionId),
        )
    }
}
