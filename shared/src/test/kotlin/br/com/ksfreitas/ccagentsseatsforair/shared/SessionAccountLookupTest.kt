package br.com.ksfreitas.ccagentsseatsforair.shared

import org.junit.jupiter.api.Assertions.assertEquals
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
    fun `entry found returns its account as the only item`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """
            {"version":1,"sessions":{
              "s1":{"origin":"acc-a","account":"acc-b","copies":[],"updatedAt":"2026-12-18T10:00:00Z"}
            }}
            """.trimIndent(),
        )

        assertEquals(listOf("acc-b"), SessionAccountLookup(paths).accountsOf("s1"))
    }

    @Test
    fun `session without entry returns an empty list`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """{"version":1,"sessions":{"s1":{"origin":"acc-a","account":"acc-b","copies":[]}}}""",
        )

        assertEquals(emptyList<String>(), SessionAccountLookup(paths).accountsOf("s2"))
    }

    @Test
    fun `missing file returns an empty list`(@TempDir dir: Path) {
        assertEquals(emptyList<String>(), SessionAccountLookup(pathsIn(dir)).accountsOf("s1"))
    }

    @Test
    fun `corrupt file returns an empty list and is left in place`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(paths, "{ not json")

        assertEquals(emptyList<String>(), SessionAccountLookup(paths).accountsOf("s1"))
        assertTrue(Files.exists(paths.sessionAccountsFile))
        assertEquals("{ not json", Files.readString(paths.sessionAccountsFile))
    }

    @Test
    fun `entry without account or with a blank account returns an empty list`(@TempDir dir: Path) {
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
        assertEquals(emptyList<String>(), lookup.accountsOf("no-account"))
        assertEquals(emptyList<String>(), lookup.accountsOf("blank-account"))
        assertEquals(emptyList<String>(), lookup.accountsOf("spaces-account"))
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
        assertEquals(listOf("acc-b"), lookup.accountsOf("s1"))
        assertEquals(listOf("acc-d"), lookup.accountsOf("s2"))
    }

    @Test
    fun `sessions that is an array returns an empty list`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(paths, """{"version":1,"sessions":[]}""")

        assertEquals(emptyList<String>(), SessionAccountLookup(paths).accountsOf("s1"))
    }

    @Test
    fun `session entry that is a string returns an empty list`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(paths, """{"version":1,"sessions":{"s1":"x"}}""")

        assertEquals(emptyList<String>(), SessionAccountLookup(paths).accountsOf("s1"))
    }

    @Test
    fun `account that is a number returns an empty list`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """{"version":1,"sessions":{"s1":{"origin":"acc-a","account":5,"copies":[]}}}""",
        )

        assertEquals(emptyList<String>(), SessionAccountLookup(paths).accountsOf("s1"))
    }

    @Test
    fun `account that is null returns an empty list`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """{"version":1,"sessions":{"s1":{"origin":"acc-a","account":null,"copies":[]}}}""",
        )

        assertEquals(emptyList<String>(), SessionAccountLookup(paths).accountsOf("s1"))
    }

    @Test
    fun `entry without origin returns an empty list`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """{"version":1,"sessions":{"s1":{"account":"acc-b","copies":[]}}}""",
        )

        assertEquals(emptyList<String>(), SessionAccountLookup(paths).accountsOf("s1"))
    }

    @Test
    fun `entry without copies returns an empty list`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """{"version":1,"sessions":{"s1":{"origin":"acc-a","account":"acc-b"}}}""",
        )

        assertEquals(emptyList<String>(), SessionAccountLookup(paths).accountsOf("s1"))
    }

    @Test
    fun `copies that is not an array returns an empty list`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """{"version":1,"sessions":{"s1":{"origin":"acc-a","account":"acc-b","copies":"acc-a"}}}""",
        )

        assertEquals(emptyList<String>(), SessionAccountLookup(paths).accountsOf("s1"))
    }

    @Test
    fun `copies with a non-string item returns an empty list`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """{"version":1,"sessions":{"s1":{"origin":"acc-a","account":"acc-b","copies":[1]}}}""",
        )

        assertEquals(emptyList<String>(), SessionAccountLookup(paths).accountsOf("s1"))
    }

    @Test
    fun `session-accounts path that is a directory returns an empty list`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        Files.createDirectories(paths.sessionAccountsFile)

        assertEquals(emptyList<String>(), SessionAccountLookup(paths).accountsOf("s1"))
    }

    @Test
    fun `valid entry with a pending account lists the pending account before the account`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """
            {"version":1,"sessions":{
              "s1":{"origin":"acc-a","account":"acc-b","copies":[],"pending":"acc-c"}
            }}
            """.trimIndent(),
        )

        assertEquals(listOf("acc-c", "acc-b"), SessionAccountLookup(paths).accountsOf("s1"))
    }

    @Test
    fun `valid entry with a pending account equal to the account lists it once`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """
            {"version":1,"sessions":{
              "s1":{"origin":"acc-a","account":"acc-b","copies":[],"pending":"acc-b"}
            }}
            """.trimIndent(),
        )

        assertEquals(listOf("acc-b"), SessionAccountLookup(paths).accountsOf("s1"))
    }

    @Test
    fun `valid entry with a blank pending account lists only the account`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """
            {"version":1,"sessions":{
              "empty-pending":{"origin":"acc-a","account":"acc-b","copies":[],"pending":""},
              "spaces-pending":{"origin":"acc-a","account":"acc-b","copies":[],"pending":"   "}
            }}
            """.trimIndent(),
        )

        val lookup = SessionAccountLookup(paths)
        assertEquals(listOf("acc-b"), lookup.accountsOf("empty-pending"))
        assertEquals(listOf("acc-b"), lookup.accountsOf("spaces-pending"))
    }

    @Test
    fun `pending that is a number lists only the account`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """
            {"version":1,"sessions":{
              "s1":{"origin":"acc-a","account":"acc-b","copies":[],"pending":5}
            }}
            """.trimIndent(),
        )

        assertEquals(listOf("acc-b"), SessionAccountLookup(paths).accountsOf("s1"))
    }

    @Test
    fun `entry without origin but with a pending account returns an empty list`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        writeSessionAccounts(
            paths,
            """
            {"version":1,"sessions":{
              "s1":{"account":"acc-b","copies":[],"pending":"acc-c"}
            }}
            """.trimIndent(),
        )

        assertEquals(emptyList<String>(), SessionAccountLookup(paths).accountsOf("s1"))
    }
}
