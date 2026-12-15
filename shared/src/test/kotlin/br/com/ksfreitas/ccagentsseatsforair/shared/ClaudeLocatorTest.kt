package br.com.ksfreitas.ccagentsseatsforair.shared

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

class ClaudeLocatorTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `parseVersion reads the version from claude output`() {
        assertEquals("2.1.346", ClaudeLocator.parseVersion("2.1.346 (Claude Code)"))
    }

    @Test
    fun `parseVersion returns null for garbage`() {
        assertNull(ClaudeLocator.parseVersion("command not found"))
    }

    @Test
    fun `isSupported compares versions numerically`() {
        assertTrue(ClaudeLocator.isSupported("2.1.318"))
        assertTrue(ClaudeLocator.isSupported("2.1.346"))
        assertTrue(ClaudeLocator.isSupported("2.2"))
        assertTrue(ClaudeLocator.isSupported("2.1.318.1"))
        assertTrue(ClaudeLocator.isSupported("2.10.0", "2.9.0"))
        assertFalse(ClaudeLocator.isSupported("2.1.317"))
        assertFalse(ClaudeLocator.isSupported("2.1"))
        assertFalse(ClaudeLocator.isSupported("unknown"))
    }

    @Test
    fun `locate prefers an existing configured file`() {
        val configured = Files.createFile(tempDir.resolve("my-claude.exe"))
        val found = ClaudeLocator.locate(
            configured.toString(),
            emptyMap(),
            tempDir.resolve("home"),
            isWindows = true,
        )
        assertEquals(configured, found)
    }

    @Test
    fun `locate finds claude exe in PATH when the Windows key is mixed case`() {
        val bin = Files.createDirectories(tempDir.resolve("bin"))
        val exe = Files.createFile(bin.resolve("claude.exe"))
        val missing = tempDir.resolve("missing").resolve("claude.exe").toString()
        val found = ClaudeLocator.locate(
            missing,
            mapOf("Path" to bin.toString()),
            tempDir.resolve("home"),
            isWindows = true,
        )
        assertEquals(exe, found)
    }

    @Test
    fun `locate finds claude in PATH on non Windows`() {
        Assumptions.assumeFalse(ClaudeLocator.isWindowsOs(), "Unix PATH parsing cannot be exercised with Windows drive paths")
        val bin = Files.createDirectories(tempDir.resolve("bin"))
        val claude = Files.createFile(bin.resolve("claude"))
        Files.setPosixFilePermissions(claude, PosixFilePermissions.fromString("rwxr-xr-x"))
        val found = ClaudeLocator.locate(
            null,
            mapOf("PATH" to bin.toString()),
            tempDir.resolve("home"),
            isWindows = false,
        )
        assertEquals(claude, found)
    }

    @Test
    fun `locate skips a PATH file that is not executable on non Windows`() {
        Assumptions.assumeFalse(ClaudeLocator.isWindowsOs(), "POSIX permissions cannot be set on Windows")
        val plainBin = Files.createDirectories(tempDir.resolve("plain"))
        val plain = Files.createFile(plainBin.resolve("claude"))
        Files.setPosixFilePermissions(plain, PosixFilePermissions.fromString("rw-r--r--"))
        val execBin = Files.createDirectories(tempDir.resolve("exec"))
        val exec = Files.createFile(execBin.resolve("claude"))
        Files.setPosixFilePermissions(exec, PosixFilePermissions.fromString("rwxr-xr-x"))
        val found = ClaudeLocator.locate(
            null,
            mapOf("PATH" to "$plainBin:$execBin"),
            tempDir.resolve("home"),
            isWindows = false,
        )
        assertEquals(exec, found)
    }

    @Test
    fun `locate falls back to the user home local bin`() {
        val home = tempDir.resolve("home")
        val localBin = Files.createDirectories(home.resolve(".local").resolve("bin"))
        val claude = Files.createFile(localBin.resolve("claude.exe"))
        val found = ClaudeLocator.locate(null, emptyMap(), home, isWindows = true)
        assertEquals(claude, found)
    }

    @Test
    fun `locate returns null when nothing exists`() {
        assertNull(ClaudeLocator.locate(null, emptyMap(), tempDir.resolve("home"), isWindows = false))
    }

    @Test
    fun `relative PATH entries are ignored`() {
        val found = ClaudeLocator.locate(
            null,
            mapOf("PATH" to "relbin"),
            tempDir.resolve("home"),
            isWindows = false,
        )
        assertNull(found)
    }

    @Test
    fun `cmd command rejects quotes and percent signs`() {
        assertThrows(IllegalArgumentException::class.java) { ClaudeLocator.cmdExeCommand(listOf("a\"b")) }
        assertThrows(IllegalArgumentException::class.java) { ClaudeLocator.cmdExeCommand(listOf("50%")) }
    }

    @Test
    fun `command wraps batch scripts with cmd on Windows`() {
        assumeTrue(ClaudeLocator.isWindowsOs())
        val cmd = Path.of("C:/tools/claude.CMD")
        val bat = Path.of("C:/tools/claude.bat")
        assertEquals(
            ClaudeLocator.command(cmd, "--version"),
            listOf("cmd.exe", "/d", "/s", "/c", "\"\"${cmd}\" \"--version\"\""),
        )
        assertEquals(ClaudeLocator.command(bat), listOf("cmd.exe", "/d", "/s", "/c", "\"\"${bat}\"\""))
    }

    @Test
    fun `cmd file runs with spaces in its path and arguments`() {
        assumeTrue(ClaudeLocator.isWindowsOs())
        val dir = Files.createDirectories(tempDir.resolve("dir with space"))
        val cmd = Files.writeString(dir.resolve("echo arg.cmd"), "@echo %~1\r\n")
        val result = ProcessRunner.run(ClaudeLocator.command(cmd, "arg with space"), System.getenv(), null, 10)
        assertEquals(0, result.exitCode)
        assertEquals("arg with space", result.stdout.trim())
    }

    @Test
    fun `command runs other files directly`() {
        val exe = Path.of("C:/tools/claude.exe")
        val tricky = Path.of("C:/tools/claude.cmd.exe")
        assertEquals(listOf(exe.toString(), "auth", "status"), ClaudeLocator.command(exe, "auth", "status"))
        assertEquals(listOf(tricky.toString()), ClaudeLocator.command(tricky))
    }

    @Test
    fun `environmentFor sets and removes the config dir`() {
        val base = mapOf("PATH" to "/usr/bin", "CLAUDE_CONFIG_DIR" to "/old")

        val set = ClaudeLocator.environmentFor("/profiles/a/claude", base, isWindows = false)
        assertEquals("/profiles/a/claude", set["CLAUDE_CONFIG_DIR"])
        assertEquals("/usr/bin", set["PATH"])

        val removed = ClaudeLocator.environmentFor(null, base, isWindows = false)
        assertFalse(removed.containsKey("CLAUDE_CONFIG_DIR"))
        assertEquals("/usr/bin", removed["PATH"])
    }

    @Test
    fun `environmentFor matches the config dir key case insensitively on Windows`() {
        val base = mapOf("Path" to "C:\\bin", "claude_config_dir" to "C:/old")

        val removed = ClaudeLocator.environmentFor(null, base, isWindows = true)
        assertFalse(removed.keys.any { it.equals("CLAUDE_CONFIG_DIR", ignoreCase = true) })
        assertEquals("C:\\bin", removed["Path"])

        val set = ClaudeLocator.environmentFor("C:/new", base, isWindows = true)
        assertFalse(set.keys.any { it == "claude_config_dir" })
        assertEquals("C:/new", set["CLAUDE_CONFIG_DIR"])
    }
}
