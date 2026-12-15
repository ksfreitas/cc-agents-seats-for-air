package br.com.ksfreitas.ccagentsseatsforair.shared

import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path

/** Finds the Claude Code CLI and builds the command and environment used to run it. */
object ClaudeLocator {
    /** Minimum Claude Code version supported by the plugin. */
    const val MIN_VERSION = "2.1.318"

    /** Environment variable that selects the Claude config directory. */
    const val CONFIG_DIR_ENV = "CLAUDE_CONFIG_DIR"

    private val VERSION_PATTERN = Regex("""\d+\.\d+\.\d+""")

    /**
     * Returns the first existing candidate (on non Windows, an executable file), in this order: [configured],
     * the PATH entries, `userHome/.local/bin`, `userHome/.claude/local`. Returns null when none exists.
     * Relative PATH entries are ignored, so only absolute directories are searched.
     * A configured path must be an executable file, or any existing path on Windows.
     */
    fun locate(
        configured: String?,
        env: Map<String, String> = System.getenv(),
        userHome: Path = Path.of(System.getProperty("user.home")),
        isWindows: Boolean = isWindowsOs(),
    ): Path? {
        val configuredPath = configured?.takeIf { it.isNotBlank() }?.let { toPath(it) }
        if (configuredPath != null && isUsableConfigured(configuredPath, isWindows)) {
            return configuredPath
        }
        val pathNames = if (isWindows) listOf("claude.exe", "claude.cmd") else listOf("claude")
        val homeName = if (isWindows) "claude.exe" else "claude"
        val candidates = pathEntries(env, isWindows).flatMap { dir -> pathNames.map { dir.resolve(it) } } +
            listOf(
                userHome.resolve(".local").resolve("bin").resolve(homeName),
                userHome.resolve(".claude").resolve("local").resolve(homeName),
            )
        return candidates.firstOrNull { Files.isRegularFile(it) && (isWindows || Files.isExecutable(it)) }
    }

    /** Extracts the version from `claude --version` output, e.g. "2.1.346 (Claude Code)" gives "2.1.346". */
    fun parseVersion(output: String): String? = VERSION_PATTERN.find(output)?.value

    /** True when [version] is at least [min]. Parts are compared as numbers; missing parts count as 0. */
    fun isSupported(version: String, min: String = MIN_VERSION): Boolean {
        val actual = numericParts(version) ?: return false
        val required = numericParts(min) ?: return false
        for (i in 0 until maxOf(actual.size, required.size)) {
            val a = actual.getOrElse(i) { 0 }
            val b = required.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return true
    }

    /**
     * Command line that runs [claude] with [args]. On Windows, .cmd and .bat files run through cmd.exe
     * (see [cmdExeCommand]); every other file is started directly.
     */
    fun command(claude: Path, vararg args: String): List<String> {
        val path = claude.toString()
        val lower = path.lowercase()
        if (isWindowsOs() && (lower.endsWith(".cmd") || lower.endsWith(".bat"))) {
            return cmdExeCommand(listOf(path) + args)
        }
        return listOf(path) + args
    }

    /**
     * Builds a cmd.exe command line that runs [parts] joined by spaces, for .cmd and .bat files on Windows.
     * Each part is wrapped in double quotes (the first one only when [quoteFirst] is true), and the whole
     * line gets one more pair of double quotes. cmd.exe run with /s strips only that outer pair, so paths
     * and arguments that contain spaces survive. Java leaves an argument that already starts and ends with
     * a double quote as it is, so the line reaches cmd.exe unchanged.
     *
     * Throws IllegalArgumentException when a part contains a double quote or a percent sign, because
     * cmd.exe cannot pass those safely in this form.
     */
    fun cmdExeCommand(parts: List<String>, quoteFirst: Boolean = true): List<String> {
        require(parts.none { '"' in it || '%' in it }) { "Unsupported character in a cmd.exe argument" }
        val quoted = parts.mapIndexed { index, part ->
            if (index == 0 && !quoteFirst) part else "\"$part\""
        }
        val line = "\"" + quoted.joinToString(" ") + "\""
        return listOf("cmd.exe", "/d", "/s", "/c", line)
    }

    /**
     * Copy of [base] with CLAUDE_CONFIG_DIR set to [configDir], or without it when [configDir] is null.
     * On Windows the key is matched case-insensitively.
     */
    fun environmentFor(
        configDir: String?,
        base: Map<String, String> = System.getenv(),
        isWindows: Boolean = isWindowsOs(),
    ): Map<String, String> {
        val result = base.filterKeys { !isConfigDirKey(it, isWindows) }.toMutableMap()
        if (configDir != null) result[CONFIG_DIR_ENV] = configDir
        return result
    }

    /** Runs `claude --version` with a 10 s limit. Returns the parsed version, or null on any failure. */
    fun version(claude: Path, env: Map<String, String> = System.getenv()): String? =
        try {
            val result = ProcessRunner.run(command(claude, "--version"), env, null, 10)
            if (result.timedOut || result.exitCode != 0) null else parseVersion(result.stdout)
        } catch (e: Exception) {
            null
        }

    /** True when the JVM runs on Windows. */
    fun isWindowsOs(): Boolean = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)

    private fun isUsableConfigured(path: Path, isWindows: Boolean): Boolean =
        if (isWindows) Files.exists(path) else Files.isRegularFile(path) && Files.isExecutable(path)

    private fun isConfigDirKey(key: String, isWindows: Boolean): Boolean =
        if (isWindows) key.equals(CONFIG_DIR_ENV, ignoreCase = true) else key == CONFIG_DIR_ENV

    private fun pathEntries(env: Map<String, String>, isWindows: Boolean): List<Path> {
        val value = if (isWindows) {
            env.entries.firstOrNull { it.key.equals("PATH", ignoreCase = true) }?.value
        } else {
            env["PATH"]
        }
        val separator = if (isWindows) ";" else ":"
        return value.orEmpty()
            .split(separator)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { toPath(it) }
            .filter { it.isAbsolute }
    }

    private fun numericParts(version: String): List<Int>? {
        val parts = version.trim().split('.')
        if (parts.any { part -> part.isEmpty() || !part.all { it in '0'..'9' } }) return null
        return parts.map { it.toIntOrNull() ?: return null }
    }

    private fun toPath(value: String): Path? =
        try {
            Path.of(value)
        } catch (e: InvalidPathException) {
            null
        }
}
