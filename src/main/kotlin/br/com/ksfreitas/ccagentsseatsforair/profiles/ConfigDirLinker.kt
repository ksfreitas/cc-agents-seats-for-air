package br.com.ksfreitas.ccagentsseatsforair.profiles

import br.com.ksfreitas.ccagentsseatsforair.shared.ClaudeLocator
import java.io.IOException
import java.nio.file.FileVisitOption
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.TimeUnit

/** Result of [ConfigDirLinker.prepare]: names of the items that could not be shared. */
data class LinkResult(val notShared: List<String>)

/**
 * Prepares a profile's Claude config dir so that it shares global instructions, skills,
 * agents, commands and plugins with [sharedSource] (the user's ~/.claude), and deletes
 * profile folders without ever touching anything outside them.
 */
class ConfigDirLinker(
    private val sharedSource: Path,
    private val isWindows: Boolean = System.getProperty("os.name").startsWith("Windows", ignoreCase = true),
) {

    /**
     * Creates [configDir] with a CLAUDE.md import and directory links to the shared dirs.
     * Existing items are never overwritten, and a failing item is reported in
     * [LinkResult.notShared] instead of throwing. Safe to call again.
     */
    fun prepare(configDir: Path): LinkResult {
        val dir = configDir.toAbsolutePath()
        val notShared = mutableListOf<String>()

        // If this fails, the items below fail too and are reported.
        runCatching { Files.createDirectories(dir) }

        val sourceClaudeMd = sharedSource.resolve(CLAUDE_MD)
        val targetClaudeMd = dir.resolve(CLAUDE_MD)
        if (Files.exists(sourceClaudeMd) && !Files.exists(targetClaudeMd, LinkOption.NOFOLLOW_LINKS)) {
            if (!writeImport(targetClaudeMd)) notShared.add(CLAUDE_MD)
        }

        for (name in SHARED_DIRS) {
            val source = sharedSource.resolve(name).toAbsolutePath()
            if (!Files.isDirectory(source)) continue
            val link = dir.resolve(name)
            if (Files.exists(link, LinkOption.NOFOLLOW_LINKS)) continue
            if (!createLink(link, source)) notShared.add(name)
        }
        return LinkResult(notShared)
    }

    /**
     * Deletes [profileDir] recursively. Links inside it are removed without being followed,
     * so nothing outside [profileDir] is deleted. Returns true when [profileDir] no longer exists.
     */
    fun deleteProfileDir(profileDir: Path): Boolean {
        val root = profileDir.toAbsolutePath().normalize()
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return true

        // A link given as the root is unlinked and never entered. The junction check is
        // Windows-only because the real-path comparison can misreport ordinary folders elsewhere.
        if (Files.isSymbolicLink(root) || (isWindows && isLink(root))) {
            unlink(root)
            return !Files.exists(root, LinkOption.NOFOLLOW_LINKS)
        }
        val realRoot = runCatching { root.toRealPath() }.getOrNull() ?: return false

        // Pass 1: unlink every link under the root without entering any of them.
        walk(root, object : TolerantVisitor() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (dir != root && isLink(dir)) {
                    unlink(dir)
                    return FileVisitResult.SKIP_SUBTREE
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (isLink(file)) unlink(file)
                return FileVisitResult.CONTINUE
            }
        })

        // Pass 2: delete the rest bottom-up. Entries that fail the checks are unlinked, never entered.
        walk(root, object : TolerantVisitor() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (dir == root) return FileVisitResult.CONTINUE
                val unsafe = attrs.isSymbolicLink || attrs.isOther || !isInside(dir, realRoot)
                if (unsafe) {
                    unlink(dir)
                    return FileVisitResult.SKIP_SUBTREE
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                unlink(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                unlink(dir)
                return FileVisitResult.CONTINUE
            }
        })
        return !Files.exists(root, LinkOption.NOFOLLOW_LINKS)
    }

    /** Creates CLAUDE.md with the import line only if it does not exist yet. */
    private fun writeImport(target: Path): Boolean = runCatching {
        Files.writeString(target, CLAUDE_MD_CONTENT, StandardOpenOption.CREATE_NEW)
    }.isSuccess

    /**
     * Creates a junction on Windows (no admin rights needed) or a symbolic link elsewhere. The
     * mklink arguments are quoted for cmd.exe; a path containing `"` or `%` is refused, which
     * counts as not shared.
     */
    private fun createLink(link: Path, target: Path): Boolean = runCatching {
        if (isWindows) {
            // The command and its switch stay unquoted: mklink rejects a quoted "/J".
            runProcess(ClaudeLocator.cmdExeCommand(listOf("mklink /J", link.toString(), target.toString()), quoteFirst = false)) == 0
        } else {
            Files.createSymbolicLink(link, target)
            true
        }
    }.getOrDefault(false)

    /** Runs a command, discards its output and returns the exit code, or -1 on timeout. */
    private fun runProcess(command: List<String>): Int {
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        if (!process.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            process.inputStream.close()
            return -1
        }
        // The output is one short line, so the pipe cannot fill while the process runs.
        process.inputStream.use { it.readBytes() }
        return process.exitValue()
    }

    /**
     * Removes one link or empty entry without following it. Files.delete never removes folder
     * contents, and on Windows it removes a junction without touching its target. Returns false
     * when the entry could not be removed.
     */
    private fun unlink(path: Path): Boolean = try {
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) Files.delete(path)
        true
    } catch (e: IOException) {
        false
    }

    /** True when [path] resolves to a location under [realRoot]. */
    private fun isInside(path: Path, realRoot: Path): Boolean =
        runCatching { path.toRealPath().startsWith(realRoot) }.getOrDefault(false)

    private fun walk(root: Path, visitor: SimpleFileVisitor<Path>) {
        // Files.walkFileTree without FOLLOW_LINKS does not enter symbolic links.
        runCatching { Files.walkFileTree(root, emptySet<FileVisitOption>(), Int.MAX_VALUE, visitor) }
    }

    companion object {
        val SHARED_DIRS = listOf("skills", "agents", "commands", "plugins")
        const val CLAUDE_MD_CONTENT = "@~/.claude/CLAUDE.md\n"

        private const val CLAUDE_MD = "CLAUDE.md"
        private const val PROCESS_TIMEOUT_SECONDS = 10L

        /**
         * True when [path] is a symbolic link or a Windows junction / reparse point. Never follows
         * the link itself. A junction on an ancestor does not make [path] a link: the parent is
         * resolved first, so only the entry itself is compared with its real location.
         */
        fun isLink(path: Path): Boolean {
            if (Files.isSymbolicLink(path)) return true
            val attrs = readAttributesNoFollow(path) ?: return false
            if (attrs.isOther) return true
            if (!attrs.isDirectory) return false
            return try {
                val absolute = path.toAbsolutePath().normalize()
                val parent = absolute.parent ?: return false
                absolute.toRealPath() != parent.toRealPath().resolve(absolute.fileName)
            } catch (e: IOException) {
                // An unresolvable target still means a link, e.g. a junction to a missing folder.
                true
            }
        }

        private fun readAttributesNoFollow(path: Path): BasicFileAttributes? = runCatching {
            Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        }.getOrNull()
    }
}

/** Visitor that skips entries it cannot read instead of aborting the walk. */
private open class TolerantVisitor : SimpleFileVisitor<Path>() {
    override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
}
