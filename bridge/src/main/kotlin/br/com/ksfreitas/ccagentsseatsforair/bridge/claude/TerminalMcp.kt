package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime

private const val CONFIG_FILE_NAME = ".claude.json"

/**
 * Remembers the one `~/.claude.json` that claude rejected, by its path, size and mtime.
 * Thread-safe: every access to the stored rejection goes through the same lock. Only file metadata is read.
 */
class TerminalMcpGate {

    private val lock = Any()
    private var rejected: TerminalMcpFingerprint? = null

    /**
     * False only when a rejection is stored for [path] and the file still has the size and mtime it had then.
     * True in every other case, including when the file cannot be stat'ed.
     */
    fun usable(path: Path): Boolean {
        val stored = synchronized(lock) { rejected } ?: return true
        if (stored.path != path) return true
        val current = fingerprintOf(path) ?: return true
        return current != stored
    }

    /**
     * The size and mtime of [path] now, or null when the file cannot be stat'ed. Take it when the path is chosen for a
     * launch, before claude can read the file, and hand it to [reject] if claude refuses that launch.
     */
    fun fingerprint(path: Path): TerminalMcpFingerprint? = fingerprintOf(path)

    /**
     * Stores [fingerprint], replacing any earlier one. It is the fingerprint the file had when the launch was started,
     * so a file the terminal rewrote since is not marked as rejected. Does nothing when [fingerprint] is null.
     */
    fun reject(fingerprint: TerminalMcpFingerprint?) {
        if (fingerprint == null) return
        synchronized(lock) { rejected = fingerprint }
    }

    /** Drops the stored rejection. */
    fun clear() {
        synchronized(lock) { rejected = null }
    }
}

/**
 * Decides whether claude gets `~/.claude.json` as its `--mcp-config` file, which carries the user's terminal MCP servers.
 *
 * SECURITY: `~/.claude.json` may hold an API key and server secrets. This object only calls `Files.isRegularFile`,
 * `Files.size` and `Files.getLastModifiedTime` on that file. It never opens, reads, parses, copies or logs its content,
 * as the AGENTS.md hard rule "Never read, copy, log or transmit Claude credentials or tokens" requires.
 *
 * The returned path goes on claude's `--mcp-config`. claude rejects a file with no top-level `mcpServers`
 * (exit 1, before any output). That is why [TerminalMcpGate] remembers a rejection until the file's size or mtime changes.
 */
object TerminalMcp {

    /**
     * The absolute `<userHome>/.claude.json` to pass to claude, or null when it must not be passed.
     * Null when [wanted] is false, when [configDir] is null, when the file is not a regular file, or when [gate] rejects it.
     */
    fun configPath(wanted: Boolean, configDir: String?, userHome: Path, gate: TerminalMcpGate): Path? =
        choose(wanted, configDir, userHome, gate)?.path

    /**
     * Like [configPath], and also the fingerprint the file has right now, taken before claude is started. Null when the
     * file must not be passed. The fingerprint is null when the file could not be stat'ed.
     */
    fun choose(wanted: Boolean, configDir: String?, userHome: Path, gate: TerminalMcpGate): TerminalMcpChoice? {
        if (!wanted) return null
        if (configDir == null) return null
        val file = userHome.resolve(CONFIG_FILE_NAME).toAbsolutePath()
        if (!Files.isRegularFile(file)) return null
        if (!gate.usable(file)) return null
        return TerminalMcpChoice(file, gate.fingerprint(file))
    }
}

/** The `~/.claude.json` [path] to pass to claude, and the [fingerprint] it had when it was chosen. */
class TerminalMcpChoice(val path: Path, val fingerprint: TerminalMcpFingerprint?)

/** Path, size and mtime of a file at one moment. Never holds content. */
@ConsistentCopyVisibility
data class TerminalMcpFingerprint internal constructor(val path: Path, val size: Long, val lastModified: FileTime)

/** Fingerprint of [path] from its size and mtime, or null when the file cannot be stat'ed. Content is never read. */
private fun fingerprintOf(path: Path): TerminalMcpFingerprint? =
    try {
        TerminalMcpFingerprint(path, Files.size(path), Files.getLastModifiedTime(path))
    } catch (_: IOException) {
        null
    }
