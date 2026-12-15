package br.com.ksfreitas.ccagentsseatsforair.claude

import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirBundle
import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirEnvironment
import br.com.ksfreitas.ccagentsseatsforair.shared.AuthStatus
import br.com.ksfreitas.ccagentsseatsforair.shared.ClaudeLocator
import br.com.ksfreitas.ccagentsseatsforair.shared.CorruptJsonException
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import br.com.ksfreitas.ccagentsseatsforair.shared.ProcessResult
import br.com.ksfreitas.ccagentsseatsforair.shared.ProcessRunner
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfileStore
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.util.SystemInfo
import java.nio.file.Path

/**
 * Wrapper around the official `claude` CLI: locating it, reading its version and auth state,
 * and running `claude auth login` / `claude auth logout` for a profile.
 * Credential files are never read here, and command output is never logged.
 */
object ClaudeCli {
    /**
     * Locates claude using the configured path from profiles.json. When profiles.json is corrupt,
     * the configured path is treated as unset and claude is located by automatic detection.
     */
    fun locate(): Path? {
        val configured = try {
            ProfileStore(CcAgentsSeatsForAirEnvironment.paths)
                .load(CcAgentsSeatsForAirBundle.message("profile.default.name"))
                .claudePath
        } catch (_: CorruptJsonException) {
            // An unreadable profiles.json is reported elsewhere; detection still works without it.
            null
        }
        return ClaudeLocator.locate(configured)
    }

    /** Returns the claude version, or null when it cannot be run. */
    fun version(claude: Path): String? = ClaudeLocator.version(claude)

    /** True when [version] is known and at least the minimum supported version. */
    fun isSupported(version: String?): Boolean = version != null && ClaudeLocator.isSupported(version)

    /** Auth state of the profile, from `claude auth status`. */
    fun status(claude: Path, profile: Profile): AuthStatus = AuthStatus.check(claude, profile.configDir)

    /**
     * `claude auth login` for the profile, with the environment fully specified.
     * The caller starts it with an OSProcessHandler. GeneralCommandLine wraps .cmd and .bat
     * files for cmd.exe and quotes the arguments for it.
     */
    fun loginCommandLine(claude: Path, profile: Profile): GeneralCommandLine =
        GeneralCommandLine(listOf(claude.toString(), "auth", "login"))
            .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE)
            .withEnvironment(ClaudeLocator.environmentFor(profile.configDir))
            .withCharset(Charsets.UTF_8)

    /** Runs `claude auth logout` for the profile, with a 30 s limit. */
    fun logout(claude: Path, profile: Profile): ProcessResult =
        ProcessRunner.run(
            ClaudeLocator.command(claude, "auth", "logout"),
            ClaudeLocator.environmentFor(profile.configDir),
            null,
            30,
        )

    /**
     * Shell command the user can paste to sign in by hand. A profile without a config dir (only an old
     * profiles.json has one) gets a command that unsets CLAUDE_CONFIG_DIR instead of setting it.
     * [isWindows] selects the PowerShell syntax or the POSIX shell syntax.
     */
    fun manualLoginCommand(claude: Path, profile: Profile, isWindows: Boolean = SystemInfo.isWindows): String {
        val dir = profile.configDir
        val exe = claude.toString()
        return if (isWindows) {
            if (dir == null) {
                "Remove-Item Env:CLAUDE_CONFIG_DIR -ErrorAction SilentlyContinue; & \"$exe\" auth login"
            } else {
                $$"$env:CLAUDE_CONFIG_DIR=\"$$dir\"; & \"$$exe\" auth login"
            }
        } else {
            if (dir == null) {
                "env -u CLAUDE_CONFIG_DIR \"$exe\" auth login"
            } else {
                "CLAUDE_CONFIG_DIR=\"$dir\" \"$exe\" auth login"
            }
        }
    }
}
