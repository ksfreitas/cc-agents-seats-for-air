package br.com.ksfreitas.ccagentsseatsforair.shared

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

class CcAgentsSeatsForAirPathsTest {

    @Test
    fun `profile config dir and acp json derive from the given user home`(@TempDir userHome: Path) {
        val paths = CcAgentsSeatsForAirPaths(userHome = userHome)

        assertTrue(
            CcAgentsSeatsForAirPaths.toPortable(paths.profileConfigDir("abc"))
                .endsWith(".cc-agents-seats-for-air/profiles/abc/claude"),
        )
        assertTrue(CcAgentsSeatsForAirPaths.toPortable(paths.acpJsonFile).endsWith(".jetbrains/acp.json"))
    }

    @Test
    fun `session accounts file lives in the data directory`(@TempDir userHome: Path) {
        val paths = CcAgentsSeatsForAirPaths(userHome = userHome)

        assertEquals(paths.home.resolve("session-accounts.json"), paths.sessionAccountsFile)
    }

    @Test
    fun `catalog dir lives in the data directory`(@TempDir userHome: Path) {
        val paths = CcAgentsSeatsForAirPaths(userHome = userHome)

        assertEquals(paths.home.resolve("catalog"), paths.catalogDir)
    }

    @Test
    fun `suggestionsDir is the suggestions folder under run`(@TempDir userHome: Path) {
        val paths = CcAgentsSeatsForAirPaths(userHome = userHome)

        assertEquals(paths.home.resolve("run").resolve("suggestions"), paths.suggestionsDir)
    }

    @Test
    fun `agentseats data directory is renamed when it is the only legacy one`(@TempDir userHome: Path) {
        val legacy = userHome.resolve(".agentseats")
        val marker = legacy.resolve("profiles/p1/claude/marker.txt")
        Files.createDirectories(marker.parent)
        Files.writeString(marker, "marker")

        val home = CcAgentsSeatsForAirPaths.resolveHome(userHome)

        assertEquals(userHome.resolve(".cc-agents-seats-for-air"), home)
        assertFalse(Files.exists(legacy))
        assertTrue(Files.exists(home.resolve("profiles/p1/claude/marker.txt")))
    }

    @Test
    fun `air-claude-accounts data directory is renamed when it is the only legacy one`(@TempDir userHome: Path) {
        val legacy = userHome.resolve(".air-claude-accounts")
        val marker = legacy.resolve("profiles/p1/claude/marker.txt")
        Files.createDirectories(marker.parent)
        Files.writeString(marker, "marker")

        val home = CcAgentsSeatsForAirPaths.resolveHome(userHome)

        assertEquals(userHome.resolve(".cc-agents-seats-for-air"), home)
        assertFalse(Files.exists(legacy))
        assertTrue(Files.exists(home.resolve("profiles/p1/claude/marker.txt")))
    }

    @Test
    fun `air-claude-accounts is renamed and agentseats is kept when both legacy directories exist`(@TempDir userHome: Path) {
        val preferred = userHome.resolve(".air-claude-accounts")
        val other = userHome.resolve(".agentseats")
        val marker = preferred.resolve("profiles/p1/claude/marker.txt")
        Files.createDirectories(marker.parent)
        Files.writeString(marker, "marker")
        Files.createDirectories(other)

        val home = CcAgentsSeatsForAirPaths.resolveHome(userHome)

        assertEquals(userHome.resolve(".cc-agents-seats-for-air"), home)
        assertFalse(Files.exists(preferred))
        assertTrue(Files.exists(home.resolve("profiles/p1/claude/marker.txt")))
        assertTrue(Files.isDirectory(other))
    }

    @Test
    fun `legacy directory is used and renamed on a later call when its rename fails`(@TempDir userHome: Path) {
        // An open file blocks renaming its directory on Windows only, so the failure is simulated there.
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val legacy = userHome.resolve(".air-claude-accounts")
        val marker = legacy.resolve("profiles/p1/claude/marker.txt")
        Files.createDirectories(marker.parent)
        Files.writeString(marker, "marker")
        val current = userHome.resolve(".cc-agents-seats-for-air")

        val homeWhileOpen = FileChannel.open(marker, StandardOpenOption.READ).use {
            CcAgentsSeatsForAirPaths.resolveHome(userHome)
        }

        assertEquals(legacy, homeWhileOpen)
        assertTrue(Files.isDirectory(legacy))
        assertFalse(Files.exists(current))

        val homeLater = CcAgentsSeatsForAirPaths.resolveHome(userHome)

        assertEquals(current, homeLater)
        assertFalse(Files.exists(legacy))
        assertTrue(Files.exists(current.resolve("profiles/p1/claude/marker.txt")))
    }

    @Test
    fun `current data directory is kept and legacy one is untouched when both exist`(@TempDir userHome: Path) {
        val legacy = userHome.resolve(".agentseats")
        val current = userHome.resolve(".cc-agents-seats-for-air")
        Files.createDirectories(legacy)
        Files.createDirectories(current)

        val home = CcAgentsSeatsForAirPaths.resolveHome(userHome)

        assertEquals(current, home)
        assertTrue(Files.isDirectory(legacy))
    }

    @Test
    fun `current data directory is returned and not created when neither exists`(@TempDir userHome: Path) {
        val home = CcAgentsSeatsForAirPaths.resolveHome(userHome)

        assertEquals(userHome.resolve(".cc-agents-seats-for-air"), home)
        assertFalse(Files.exists(home))
    }

    @Test
    fun `default home migrates the legacy data directory`(@TempDir userHome: Path) {
        val legacy = userHome.resolve(".agentseats")
        Files.createDirectories(legacy)

        val paths = CcAgentsSeatsForAirPaths(userHome = userHome)

        assertEquals(userHome.resolve(".cc-agents-seats-for-air"), paths.home)
        assertFalse(Files.exists(legacy))
    }
}
