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
}
