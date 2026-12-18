package br.com.ksfreitas.ccagentsseatsforair.shared

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class SessionAccountLookupTest {
    /** Paths rooted at [dir]; nothing is created up front. */
    private fun pathsIn(dir: Path): CcAgentsSeatsForAirPaths = CcAgentsSeatsForAirPaths(userHome = dir)

    /** Writes [content] to `session-accounts.json`, creating the plugin home first. */
    private fun writeSessionAccounts(paths: CcAgentsSeatsForAirPaths, content: String) {
        Files.createDirectories(paths.home)
        Files.writeString(paths.sessionAccountsFile, content)
    }

    @Test
    fun `entry found returns its account`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """
            {"version":1,"sessions":{
              "s1":{"origin":"acc-a","account":"acc-b","copies":[],"updatedAt":"2026-12-18T10:00:00Z"}
            }}
            """.trimIndent(),
        )

        assertEquals("acc-b", SessionAccountLookup(paths).accountOf("s1"))
    }

    @Test
    fun `session without entry returns null`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """{"version":1,"sessions":{"s1":{"origin":"acc-a","account":"acc-b","copies":[]}}}""",
        )

        assertNull(SessionAccountLookup(paths).accountOf("s2"))
    }

    @Test
    fun `missing file returns null`(@TempDir dir: Path) {
        assertNull(SessionAccountLookup(pathsIn(dir)).accountOf("s1"))
    }

    @Test
    fun `corrupt file returns null and is left in place`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(paths, "{ not json")

        assertNull(SessionAccountLookup(paths).accountOf("s1"))
        assertTrue(Files.exists(paths.sessionAccountsFile))
        assertEquals("{ not json", Files.readString(paths.sessionAccountsFile))
    }

    @Test
    fun `entry without account or with a blank account returns null`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """
            {"version":1,"sessions":{
              "no-account":{"origin":"acc-a","copies":[]},
              "blank-account":{"origin":"acc-a","account":"","copies":[]},
              "spaces-account":{"origin":"acc-a","account":"   ","copies":[]}
            }}
            """.trimIndent(),
        )

        val lookup = SessionAccountLookup(paths)
        assertNull(lookup.accountOf("no-account"))
        assertNull(lookup.accountOf("blank-account"))
        assertNull(lookup.accountOf("spaces-account"))
    }

    @Test
    fun `two sessions each get their own account`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """
            {"version":1,"sessions":{
              "s1":{"origin":"acc-a","account":"acc-b","copies":[]},
              "s2":{"origin":"acc-c","account":"acc-d","copies":["acc-a"]}
            }}
            """.trimIndent(),
        )

        val lookup = SessionAccountLookup(paths)
        assertEquals("acc-b", lookup.accountOf("s1"))
        assertEquals("acc-d", lookup.accountOf("s2"))
    }

    @Test
    fun `sessions that is an array returns null`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(paths, """{"version":1,"sessions":[]}""")

        assertNull(SessionAccountLookup(paths).accountOf("s1"))
    }

    @Test
    fun `session entry that is a string returns null`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(paths, """{"version":1,"sessions":{"s1":"x"}}""")

        assertNull(SessionAccountLookup(paths).accountOf("s1"))
    }

    @Test
    fun `account that is a number returns null`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """{"version":1,"sessions":{"s1":{"origin":"acc-a","account":5,"copies":[]}}}""",
        )

        assertNull(SessionAccountLookup(paths).accountOf("s1"))
    }

    @Test
    fun `account that is null returns null`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """{"version":1,"sessions":{"s1":{"origin":"acc-a","account":null,"copies":[]}}}""",
        )

        assertNull(SessionAccountLookup(paths).accountOf("s1"))
    }

    @Test
    fun `entry without origin returns null`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """{"version":1,"sessions":{"s1":{"account":"acc-b","copies":[]}}}""",
        )

        assertNull(SessionAccountLookup(paths).accountOf("s1"))
    }

    @Test
    fun `entry without copies returns null`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """{"version":1,"sessions":{"s1":{"origin":"acc-a","account":"acc-b"}}}""",
        )

        assertNull(SessionAccountLookup(paths).accountOf("s1"))
    }

    @Test
    fun `copies that is not an array returns null`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """{"version":1,"sessions":{"s1":{"origin":"acc-a","account":"acc-b","copies":"acc-a"}}}""",
        )

        assertNull(SessionAccountLookup(paths).accountOf("s1"))
    }

    @Test
    fun `copies with a non-string item returns null`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """{"version":1,"sessions":{"s1":{"origin":"acc-a","account":"acc-b","copies":[1]}}}""",
        )

        assertNull(SessionAccountLookup(paths).accountOf("s1"))
    }

    @Test
    fun `session-accounts path that is a directory returns null`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        Files.createDirectories(paths.sessionAccountsFile)

        assertNull(SessionAccountLookup(paths).accountOf("s1"))
    }
}
