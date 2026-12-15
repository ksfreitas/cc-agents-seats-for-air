package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import java.io.IOException
import java.io.UncheckedIOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Copies the saved transcript of one session from a claude config folder to another, or deletes it from one. Only the
 * entries named by the session id are copied; no other file of the config folder is read, copied, changed or deleted,
 * and nothing is logged.
 */
internal object TranscriptTransfer {

    /** Name of the projects folder under a claude config folder. */
    private const val PROJECTS = "projects"

    /** File name suffix of a transcript. */
    private const val TRANSCRIPT_SUFFIX = ".jsonl"

    /**
     * Copies the saved transcript of [sessionId] from the claude config folder [source] to [target]: for every project
     * folder `<source>/projects/<name>` that holds `<sessionId>.jsonl` or the folder `<sessionId>/`, the same entries are
     * copied to `<target>/projects/<name>`, replacing what is there. Bytes are copied without being read or logged, and
     * nothing outside these entries is touched. Symbolic links are neither followed nor copied. Returns the number of
     * entries copied (0 when there is nothing to copy, or when [source] and [target] are the same folder, also when one
     * is a symbolic link or junction to the other). Entries of a project folder that the target shares with the source
     * count as copied without being written.
     * Throws [IOException] when a copy fails or a folder cannot be resolved. Before that, the entries this call wrote
     * into the target are deleted again, with the temporary files it left, so no half-copied entry of this call remains.
     */
    fun copy(source: Path, target: Path, sessionId: String): Int {
        require(isCanonicalUuid(sessionId)) { "sessionId is not a canonical UUID" }
        val from = source.toAbsolutePath().normalize()
        val to = target.toAbsolutePath().normalize()
        if (from == to || isSameFolder(from, to)) return 0
        val sourceProjects = from.resolve(PROJECTS)
        if (!Files.isDirectory(sourceProjects, LinkOption.NOFOLLOW_LINKS)) return 0
        val written = Written()
        try {
            return copyProjects(sourceProjects, to.resolve(PROJECTS), sessionId, written)
        } catch (e: UncheckedIOException) {
            val failure = IOException(e.message, e)
            undo(written, failure)
            throw failure
        } catch (e: IOException) {
            undo(written, e)
            throw e
        }
    }

    /**
     * Result of [delete]: the entries deleted, the `<sessionId>` folders skipped because their real location is outside
     * the projects folder, and the failure that stopped the deletion, if any.
     */
    data class Deleted(val removed: Int, val outsideSkipped: Int, val failure: Exception? = null)

    /**
     * Deletes `<sessionId>.jsonl` and the `<sessionId>` folder in every project folder under `[configDir]/projects`.
     * Nothing is read, and symbolic links are not followed. A `<sessionId>` folder whose real location is not under
     * the projects folder (a junction) is skipped and counted. A missing projects folder deletes nothing. When
     * [keepSharedWith] is given, a project folder that is the same folder as `<keepSharedWith>/projects/<name>` (one is
     * a symbolic link or junction to the other) is left alone, because its entries are also that config folder's copy.
     * An I/O failure stops the deletion and is returned in [Deleted.failure]; the entries deleted so far stay deleted.
     */
    fun delete(configDir: Path, sessionId: String, keepSharedWith: Path? = null): Deleted {
        require(isCanonicalUuid(sessionId)) { "sessionId is not a canonical UUID" }
        val projects = configDir.resolve(PROJECTS)
        if (!Files.isDirectory(projects, LinkOption.NOFOLLOW_LINKS)) return Deleted(0, 0)
        val sharedProjects = keepSharedWith?.resolve(PROJECTS)
        var removed = 0
        var outside = 0
        try {
            val projectsReal = projects.toRealPath()
            Files.list(projects).use { stream ->
                stream.filter { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }.forEach { project ->
                    if (sharedProjects != null && isSameProject(project, sharedProjects.resolve(project.fileName))) {
                        return@forEach
                    }
                    if (Files.deleteIfExists(project.resolve("$sessionId$TRANSCRIPT_SUFFIX"))) removed++
                    val folder = project.resolve(sessionId)
                    if (Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
                        val inside = runCatching { folder.toRealPath().startsWith(projectsReal) }.getOrDefault(false)
                        if (inside) {
                            deleteTree(folder)
                            removed++
                        } else {
                            outside++
                        }
                    }
                }
            }
        } catch (e: IOException) {
            return Deleted(removed, outside, e)
        } catch (e: UncheckedIOException) {
            return Deleted(removed, outside, e)
        }
        return Deleted(removed, outside)
    }

    /**
     * True when [other] exists and is the same folder as [project], as when one is a symbolic link or junction to the
     * other.
     */
    private fun isSameProject(project: Path, other: Path): Boolean =
        Files.exists(other) && Files.isSameFile(project, other)

    /** True when both folders exist and have the same real path, as when one is a symbolic link or junction to the other. */
    private fun isSameFolder(from: Path, to: Path): Boolean =
        Files.exists(from) && Files.exists(to) && from.toRealPath() == to.toRealPath()

    /** Copies the entries of [sessionId] from each project folder of [sourceProjects] into [targetProjects]. */
    private fun copyProjects(sourceProjects: Path, targetProjects: Path, sessionId: String, written: Written): Int {
        var copied = 0
        Files.list(sourceProjects).use { projects ->
            projects.filter { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }.forEach { project ->
                val file = project.resolve("$sessionId$TRANSCRIPT_SUFFIX")
                val folder = project.resolve(sessionId)
                val hasFile = Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                val hasFolder = Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)
                if (!hasFile && !hasFolder) return@forEach

                val targetProject = targetProjects.resolve(project.fileName)
                // A project folder that the target shares with the source through a link already holds these entries.
                // They count as copied so the chat is resumed, but nothing is written, because copying a folder onto
                // itself would delete it.
                if (isSameProject(project, targetProject)) {
                    copied += (if (hasFile) 1 else 0) + (if (hasFolder) 1 else 0)
                    return@forEach
                }
                checkDestination(targetProjects, targetProject)
                Files.createDirectories(targetProject)
                if (hasFile) {
                    copyFile(file, targetProject.resolve("$sessionId$TRANSCRIPT_SUFFIX"), targetProjects, written)
                    copied++
                }
                if (hasFolder) {
                    copyFolder(folder, targetProject.resolve(sessionId), targetProjects, written)
                    copied++
                }
            }
        }
        return copied
    }

    /** Copies the regular file [source] over [dest] through a temporary file, so a reader sees the old or the new copy. */
    private fun copyFile(source: Path, dest: Path, targetProjects: Path, written: Written) {
        val tmp = dest.resolveSibling("${dest.fileName}.tmp")
        checkDestination(targetProjects, dest)
        checkDestination(targetProjects, tmp)
        written.temporaries.add(tmp)
        Files.copy(source, tmp, StandardCopyOption.REPLACE_EXISTING, LinkOption.NOFOLLOW_LINKS)
        moveOver(tmp, dest)
        written.entries.add(dest)
    }

    /** Moves [tmp] over [dest] atomically, or without the atomic guarantee when the file system lacks it. */
    private fun moveOver(tmp: Path, dest: Path) {
        try {
            Files.move(tmp, dest, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /**
     * Replaces [dest] with a copy of the folder [source]: the old [dest] is deleted, then [source] is walked without
     * following links; directories are recreated, regular files are copied and symbolic links are skipped.
     */
    private fun copyFolder(source: Path, dest: Path, targetProjects: Path, written: Written) {
        checkDestination(targetProjects, dest)
        // From here on the old folder is being replaced, so whatever is left of it or of the copy is undone on failure.
        written.entries.add(dest)
        deleteTree(dest)
        Files.walk(source).use { entries ->
            entries.forEach { entry ->
                if (Files.isSymbolicLink(entry)) {
                    // Links are neither followed nor copied.
                } else if (Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) {
                    val out = dest.resolve(source.relativize(entry))
                    checkDestination(targetProjects, out)
                    Files.createDirectories(out)
                } else if (Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                    val out = dest.resolve(source.relativize(entry))
                    checkDestination(targetProjects, out)
                    Files.copy(entry, out, StandardCopyOption.REPLACE_EXISTING, LinkOption.NOFOLLOW_LINKS)
                }
            }
        }
    }

    /** Deletes [root] and everything under it, children first, without following symbolic links. Nothing when absent. */
    private fun deleteTree(root: Path) {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return
        Files.walk(root).use { stream ->
            stream.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    /**
     * Deletes what a failed call wrote: the entries, last written first, then the temporary files. A failure while
     * deleting is added to [failure] as suppressed, so the error of the copy is the one that is thrown.
     */
    private fun undo(written: Written, failure: IOException) {
        written.entries.asReversed().forEach { entry -> cleanup(failure) { deleteTree(entry) } }
        written.temporaries.forEach { tmp -> cleanup(failure) { Files.deleteIfExists(tmp) } }
    }

    /** Runs [action]; an I/O failure of it is added to [failure] as suppressed instead of being thrown. */
    private inline fun cleanup(failure: IOException, action: () -> Unit) {
        try {
            action()
        } catch (e: IOException) {
            failure.addSuppressed(e)
        } catch (e: UncheckedIOException) {
            failure.addSuppressed(e)
        }
    }

    /** Throws [IOException] unless [dest], normalized, lies under [targetProjects]. */
    private fun checkDestination(targetProjects: Path, dest: Path) {
        if (!dest.normalize().startsWith(targetProjects)) {
            throw IOException("destination outside the projects folder")
        }
    }

    /** True when [text] is a UUID in canonical form. The comparison is made in lower case, as in TranscriptIndex. */
    private fun isCanonicalUuid(text: String): Boolean =
        try {
            UUID.fromString(text).toString() == text.lowercase()
        } catch (_: IllegalArgumentException) {
            false
        }

    /**
     * The entries that one [copy] call has written into the target: the transcripts moved over and the folders
     * replaced, and the temporary files the transcripts were copied to first. A failed call undoes them.
     */
    private class Written {
        val entries = mutableListOf<Path>()
        val temporaries = mutableListOf<Path>()
    }
}
