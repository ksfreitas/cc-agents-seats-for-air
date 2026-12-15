package br.com.ksfreitas.ccagentsseatsforair.claude

import br.com.ksfreitas.ccagentsseatsforair.shared.ClaudeLocator
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import com.intellij.execution.configurations.GeneralCommandLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.nio.file.Path

class ClaudeCliTest {

    /** Paths with a space, so the quoting of the manual command is exercised. */
    private val claude: Path = Path.of("tools", "My Claude", "claude")
    private val configDir: String = Path.of("profiles", "work dir").toString()

    @Test
    fun loginCommandSetsConfigDirAndNoParentEnvironmentForProfileWithConfigDir() {
        val commandLine = ClaudeCli.loginCommandLine(claude, profile(configDir = configDir))

        assertEquals(configDir, commandLine.environment[ClaudeLocator.CONFIG_DIR_ENV])
        assertEquals(GeneralCommandLine.ParentEnvironmentType.NONE, commandLine.parentEnvironmentType)
    }

    @Test
    fun loginCommandHasNoConfigDirForDefaultProfile() {
        val commandLine = ClaudeCli.loginCommandLine(claude, profile(id = Profile.DEFAULT_ID, configDir = null))

        assertFalse(commandLine.environment.containsKey(ClaudeLocator.CONFIG_DIR_ENV))
        assertEquals(GeneralCommandLine.ParentEnvironmentType.NONE, commandLine.parentEnvironmentType)
    }

    @Test
    fun loginCommandRunsClaudeAuthLogin() {
        val commandLine = ClaudeCli.loginCommandLine(claude, profile(configDir = configDir))

        assertEquals(claude.toString(), commandLine.exePath)
        assertEquals(listOf("auth", "login"), commandLine.parametersList.list)
    }

    @Test
    fun manualLoginCommandQuotesPathsWithSpacesOnWindows() {
        val command = ClaudeCli.manualLoginCommand(claude, profile(configDir = configDir), isWindows = true)

        assertEquals($$"$env:CLAUDE_CONFIG_DIR=\"$$configDir\"; & \"$$claude\" auth login", command)
    }

    @Test
    fun manualLoginCommandQuotesPathsWithSpacesOnPosix() {
        val command = ClaudeCli.manualLoginCommand(claude, profile(configDir = configDir), isWindows = false)

        assertEquals("CLAUDE_CONFIG_DIR=\"$configDir\" \"$claude\" auth login", command)
    }

    private fun profile(id: String = "work", configDir: String?) = Profile(
        id = id,
        name = "Work",
        configDir = configDir,
        createdAt = "2026-01-01T00:00:00Z",
    )
}
