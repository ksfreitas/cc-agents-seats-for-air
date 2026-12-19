package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

private const val ONE_HOUR_MILLIS = 3_600_000L

class TerminalMcpTest {

    @TempDir
    lateinit var home: Path

    private val configFile: Path
        get() = home.resolve(".claude.json")

    /** Test fixture only: the code under test never reads this content. */
    private fun writeConfig(content: String = "{}") {
        Files.writeString(configFile, content)
    }

    /** Rejects [path] with the fingerprint it has right now, as a launch that was started this moment would. */
    private fun TerminalMcpGate.rejectNow(path: Path) = reject(fingerprint(path))

    @Test
    fun configPathReturnsAbsoluteConfigFileWhenWanted() {
        writeConfig()

        assertEquals(
            home.resolve(".claude.json").toAbsolutePath(),
            TerminalMcp.configPath(true, "/p/claude", home, TerminalMcpGate()),
        )
    }

    @Test
    fun configPathIsNullWhenNotWanted() {
        writeConfig()

        assertNull(TerminalMcp.configPath(false, "/p/claude", home, TerminalMcpGate()))
    }

    @Test
    fun configPathIsNullWithoutConfigDir() {
        writeConfig()

        assertNull(TerminalMcp.configPath(true, null, home, TerminalMcpGate()))
    }

    @Test
    fun configPathIsNullWhenFileIsMissing() {
        assertNull(TerminalMcp.configPath(true, "/p/claude", home, TerminalMcpGate()))
    }

    @Test
    fun configPathIsNullAfterRejection() {
        writeConfig()
        val gate = TerminalMcpGate()

        gate.rejectNow(configFile.toAbsolutePath())

        assertNull(TerminalMcp.configPath(true, "/p/claude", home, gate))
    }

    @Test
    fun configPathReturnsPathAgainAfterMtimeChanges() {
        writeConfig()
        val gate = TerminalMcpGate()
        val original = Files.getLastModifiedTime(configFile)
        gate.rejectNow(configFile.toAbsolutePath())
        assertNull(TerminalMcp.configPath(true, "/p/claude", home, gate))

        Files.setLastModifiedTime(configFile, FileTime.fromMillis(original.toMillis() - ONE_HOUR_MILLIS))

        assertEquals(
            configFile.toAbsolutePath(),
            TerminalMcp.configPath(true, "/p/claude", home, gate),
        )
    }

    @Test
    fun configPathReturnsPathAgainAfterSizeChangesEvenWithOldMtime() {
        writeConfig("{}")
        val gate = TerminalMcpGate()
        val original = Files.getLastModifiedTime(configFile)
        gate.rejectNow(configFile.toAbsolutePath())
        assertNull(TerminalMcp.configPath(true, "/p/claude", home, gate))

        // New content with a different size, then the old mtime restored: only the size differs.
        writeConfig("{\"projects\":{}}")
        Files.setLastModifiedTime(configFile, original)
        assertEquals(original, Files.getLastModifiedTime(configFile))

        assertEquals(
            configFile.toAbsolutePath(),
            TerminalMcp.configPath(true, "/p/claude", home, gate),
        )
    }

    @Test
    fun configPathReturnsPathAfterClear() {
        writeConfig()
        val gate = TerminalMcpGate()
        gate.rejectNow(configFile.toAbsolutePath())
        assertNull(TerminalMcp.configPath(true, "/p/claude", home, gate))

        gate.clear()

        assertEquals(
            configFile.toAbsolutePath(),
            TerminalMcp.configPath(true, "/p/claude", home, gate),
        )
    }

    @Test
    fun aRejectionWithTheFingerprintOfLaunchTimeDoesNotBlockAFileRewrittenSince() {
        writeConfig("{}")
        val gate = TerminalMcpGate()
        val atLaunch = gate.fingerprint(configFile.toAbsolutePath())
        assertNotNull(atLaunch)

        // The terminal rewrites the file between claude's read and the moment the exit is handled.
        writeConfig("{\"projects\":{}}")
        gate.reject(atLaunch)

        assertTrue(gate.usable(configFile.toAbsolutePath()))
        assertEquals(configFile.toAbsolutePath(), TerminalMcp.configPath(true, "/p/claude", home, gate))
    }

    @Test
    fun aRejectionWithTheFingerprintOfAnUnchangedFileBlocksIt() {
        writeConfig("{}")
        val gate = TerminalMcpGate()
        val atLaunch = gate.fingerprint(configFile.toAbsolutePath())

        gate.reject(atLaunch)

        assertFalse(gate.usable(configFile.toAbsolutePath()))
    }

    @Test
    fun chooseCarriesTheFingerprintTheFileHasWhenChosen() {
        writeConfig("{}")
        val gate = TerminalMcpGate()

        val choice = TerminalMcp.choose(true, "/p/claude", home, gate)

        assertEquals(configFile.toAbsolutePath(), choice?.path)
        assertEquals(gate.fingerprint(configFile.toAbsolutePath()), choice?.fingerprint)
        assertNull(TerminalMcp.choose(false, "/p/claude", home, gate))
    }

    @Test
    fun rejectingAMissingFileStoresNothing() {
        val gate = TerminalMcpGate()
        val missing = configFile.toAbsolutePath()

        assertNull(gate.fingerprint(missing))
        gate.reject(gate.fingerprint(missing))
        writeConfig()

        assertTrue(gate.usable(missing))
        assertEquals(missing, TerminalMcp.configPath(true, "/p/claude", home, gate))
    }

    @Test
    fun aRejectionOfOnePathDoesNotBlockAnotherPath() {
        writeConfig()
        val otherHome = Files.createDirectories(home.resolve("other"))
        val other = Files.writeString(otherHome.resolve(".claude.json"), "{}").toAbsolutePath()
        val gate = TerminalMcpGate()

        gate.rejectNow(configFile.toAbsolutePath())

        assertFalse(gate.usable(configFile.toAbsolutePath()))
        assertTrue(gate.usable(other))
        assertEquals(other, TerminalMcp.configPath(true, "/p/claude", otherHome, gate))
    }

    @Test
    fun aFileDeletedAfterTheRejectionIsUsableAgain() {
        writeConfig()
        val gate = TerminalMcpGate()
        gate.rejectNow(configFile.toAbsolutePath())
        assertFalse(gate.usable(configFile.toAbsolutePath()))

        Files.delete(configFile)

        assertTrue(gate.usable(configFile.toAbsolutePath()), "a file that cannot be stat'ed is usable")
    }

    @Test
    fun configPathIsNullWhenClaudeJsonIsADirectory() {
        Files.createDirectory(configFile)

        assertNull(TerminalMcp.configPath(true, "/p/claude", home, TerminalMcpGate()))
    }
}
