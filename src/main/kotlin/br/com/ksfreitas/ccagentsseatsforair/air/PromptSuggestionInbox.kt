package br.com.ksfreitas.ccagentsseatsforair.air

import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * The folder where the bridge drops prompt suggestion files, one per chat. [take] returns the valid suggestions that
 * are in the folder and deletes their files. It does file IO, so it runs off the EDT: the watcher calls it from its
 * scheduled poll.
 *
 * Each regular `*.json` file is claimed by an atomic rename to `*.taking` before it is read, so two polls never read
 * the same file. Links are never followed: a link is removed, and its target is left untouched. A file larger than
 * [MAX_BYTES] is deleted unread. Stray `*.lock` and `*.taking` files older than 60 s are deleted. Every entry is handled
 * in its own try block, so one failing file never stops the others. The text of a file is never logged.
 */
internal class PromptSuggestionInbox(private val dir: Path) {
    /**
     * Takes the suggestions that are in the folder now, deleting their files. [now] is the current time in epoch ms,
     * used for the age checks. Returns an empty list when the folder does not exist.
     */
    fun take(now: Long): List<PromptSuggestionFile.Suggestion> {
        if (!Files.isDirectory(dir)) return emptyList()
        val entries = try {
            Files.newDirectoryStream(dir).use { stream -> stream.toList() }
        } catch (_: IOException) {
            return emptyList()
        }
        val suggestions = mutableListOf<PromptSuggestionFile.Suggestion>()
        for (entry in entries) {
            try {
                handle(entry, now)?.let { suggestions.add(it) }
            } catch (_: IOException) {
                // This file is skipped; the others are still taken.
            } catch (_: RuntimeException) {
                // Same for any other failure on one file.
            }
        }
        return suggestions
    }

    /** Handles one entry of the folder. Returns the suggestion of a claimed file when it is valid, otherwise null. */
    private fun handle(entry: Path, now: Long): PromptSuggestionFile.Suggestion? {
        val name = entry.fileName.toString()
        if (name.endsWith(LOCK_SUFFIX) || name.endsWith(TAKING_SUFFIX)) {
            if (now - Files.getLastModifiedTime(entry).toMillis() > STRAY_MILLIS) Files.deleteIfExists(entry)
            return null
        }
        if (!name.endsWith(JSON_SUFFIX)) return null
        if (!Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
            // A link is removed without being followed, so its target is never touched.
            if (Files.isSymbolicLink(entry)) Files.deleteIfExists(entry)
            return null
        }
        if (Files.size(entry) > MAX_BYTES) {
            Files.deleteIfExists(entry)
            return null
        }
        val claimed = entry.resolveSibling(name + TAKING_SUFFIX)
        try {
            Files.move(entry, claimed, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: IOException) {
            // Another poll claimed the file first, or it is already gone.
            return null
        }
        val text = try {
            if (Files.isRegularFile(claimed, LinkOption.NOFOLLOW_LINKS)) readCapped(claimed) else null
        } finally {
            deleteQuietly(claimed)
        }
        return text?.let { PromptSuggestionFile.parse(it, now) }
    }

    /** The text of [file] as UTF-8, or null when the file is larger than [MAX_BYTES]. Reads at most one byte past the cap. */
    private fun readCapped(file: Path): String? {
        val bytes = Files.newInputStream(file).use { it.readNBytes((MAX_BYTES + 1).toInt()) }
        return if (bytes.size > MAX_BYTES) null else String(bytes, StandardCharsets.UTF_8)
    }

    /** Deletes [file]. A file that cannot be deleted is left for the sweep of stray files, which removes it later. */
    private fun deleteQuietly(file: Path) {
        try {
            Files.deleteIfExists(file)
        } catch (_: IOException) {
            // Left for the sweep of stray *.taking files.
        }
    }

    private companion object {
        /** Largest suggestion file that is read, in bytes; a bigger file is deleted unread. */
        const val MAX_BYTES = 64L * 1024

        /** Age after which a stray *.lock or *.taking file is deleted. */
        const val STRAY_MILLIS = 60_000L

        const val JSON_SUFFIX = ".json"
        const val LOCK_SUFFIX = ".lock"
        const val TAKING_SUFFIX = ".taking"
    }
}
