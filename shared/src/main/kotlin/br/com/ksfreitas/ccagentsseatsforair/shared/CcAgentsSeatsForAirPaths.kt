package br.com.ksfreitas.ccagentsseatsforair.shared

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/**
 * Locations of the plugin's files. Everything derives from [userHome] unless [home] is given,
 * so tests can point all paths to a temporary directory.
 */
class CcAgentsSeatsForAirPaths(
    /** User home directory (`user.home` by default). */
    val userHome: Path = Path.of(System.getProperty("user.home")),
    /** Plugin data directory (`~/.cc-agents-seats-for-air` by default, see [resolveHome]). */
    val home: Path = resolveHome(userHome),
) {
    /** Per-profile directories (`profiles/`). */
    val profilesDir: Path = home.resolve("profiles")

    /** Log directory (`logs/`). */
    val logsDir: Path = home.resolve("logs")

    /** Temporary session files, owner-only (`run/`). */
    val runDir: Path = home.resolve("run")

    /** Prompt suggestions the bridge hands to the plugin, one `<sessionId>.json` each (`run/suggestions/`). */
    val suggestionsDir: Path = runDir.resolve("suggestions")

    /** Plan limits and session cost per profile, one `<profileId>.json` each (`usage/`). */
    val usageDir: Path = home.resolve("usage")

    /** Merged ACP catalog, official copy and catalog state (`catalog/`). */
    val catalogDir: Path = home.resolve("catalog")

    /** Profiles and global preferences (`profiles.json`). */
    val profilesFile: Path = home.resolve("profiles.json")

    /** Plugin control state (`state.json`). */
    val stateFile: Path = home.resolve("state.json")

    /** Account of each chat whose account was switched in the chat (`session-accounts.json`). */
    val sessionAccountsFile: Path = home.resolve("session-accounts.json")

    /** JetBrains ACP agent registry (`~/.jetbrains/acp.json`). */
    val acpJsonFile: Path = userHome.resolve(".jetbrains").resolve("acp.json")

    /** Default Claude config directory (`~/.claude`). */
    val defaultClaudeDir: Path = userHome.resolve(".claude")

    /** Claude config directory of the profile [id] (`profiles/<id>/claude`). */
    fun profileConfigDir(id: String): Path = profilesDir.resolve(id).resolve("claude")

    /** Usage file of the profile [profileId] (`usage/<profileId>.json`). The id is not validated here. */
    fun usageFile(profileId: String): Path = usageDir.resolve("$profileId.json")

    companion object {
        /** Absolute, normalized path with `/` separators, for JSON files and command arguments. */
        fun toPortable(path: Path): String =
            path.toAbsolutePath().normalize().toString().replace('\\', '/')

        /** Data directory name under the user home. */
        const val HOME_DIR_NAME = ".cc-agents-seats-for-air"

        /**
         * Data directory names used by earlier versions, in migration order. `.air-claude-accounts` (the
         * name before the rename to CC Agents Seats for Air) is preferred over `.agentseats` (the oldest name).
         */
        val LEGACY_HOME_DIR_NAMES: List<String> = listOf(".air-claude-accounts", ".agentseats")

        /**
         * Data directory under [userHome]. When the current directory does not exist, the first legacy
         * directory from [LEGACY_HOME_DIR_NAMES] that exists is renamed to it, so accounts and their sign-ins
         * carry over. `.agentseats` is used only when `.air-claude-accounts` does not exist, and it is left
         * alone when both exist. If the rename fails (for example, a file in it is open), the current directory
         * is used when another process has created it meanwhile, otherwise the legacy directory is used while it
         * still exists, and the rename is tried again on the next call. File contents are never read.
         */
        fun resolveHome(userHome: Path): Path {
            val current = userHome.resolve(HOME_DIR_NAME)
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                return current
            }
            val legacy = LEGACY_HOME_DIR_NAMES
                .map { userHome.resolve(it) }
                .firstOrNull { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }
                ?: return current
            return try {
                Files.move(legacy, current)
                current
            } catch (_: IOException) {
                when {
                    Files.exists(current, LinkOption.NOFOLLOW_LINKS) -> current
                    Files.isDirectory(legacy, LinkOption.NOFOLLOW_LINKS) -> legacy
                    else -> current
                }
            }
        }
    }
}
