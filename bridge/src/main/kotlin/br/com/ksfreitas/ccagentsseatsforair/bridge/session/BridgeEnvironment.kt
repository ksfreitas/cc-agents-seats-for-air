package br.com.ksfreitas.ccagentsseatsforair.bridge.session

import br.com.ksfreitas.ccagentsseatsforair.shared.AuthStatus
import br.com.ksfreitas.ccagentsseatsforair.shared.ClaudeLocator
import java.nio.file.Path
import java.time.Instant

/** External effects, replaceable in tests. */
interface BridgeEnvironment {
    /** Finds the claude executable; [configured] is the claudePath of profiles.json, or null. */
    fun locateClaude(configured: String?): Path?

    /** Version reported by `claude --version`, or null when it cannot be read. */
    fun claudeVersion(claude: Path): String?

    /** Result of `claude auth status` for the config directory of a profile. */
    fun authStatus(claude: Path, configDir: String?): AuthStatus

    /** Current instant, used by the login cache. */
    fun now(): Instant

    /** The value of the environment variable [name] of the bridge process, or null. */
    fun variable(name: String): String?

    /** Production environment: real claude lookup, version probe, login probe and clock. */
    object Default : BridgeEnvironment {
        override fun locateClaude(configured: String?): Path? = ClaudeLocator.locate(configured)

        override fun claudeVersion(claude: Path): String? = ClaudeLocator.version(claude)

        override fun authStatus(claude: Path, configDir: String?): AuthStatus =
            AuthStatus.check(claude, configDir)

        override fun now(): Instant = Instant.now()

        override fun variable(name: String): String? = System.getenv(name)
    }
}
