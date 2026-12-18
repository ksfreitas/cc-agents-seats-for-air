package br.com.ksfreitas.ccagentsseatsforair.usage

import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

/**
 * Cheap change detector for the files the bridge writes: the session accounts file, the profiles file and every
 * `*.json` file of the usage folder. It is not a reader. No file content is read: only the names, the last-modified
 * times and the sizes are taken from the file system, so a poll every few hundred milliseconds costs almost nothing.
 */
internal object UsageFilesStamp {
    /** Marker for a file or folder that is missing or cannot be read. */
    private const val MISSING = "-"

    /** Separates the parts of a stamp. */
    private const val SEPARATOR = ";"

    /**
     * Returns a string that changes when one of the watched files is added, removed, resized or re-timed. Each file
     * contributes its name, last-modified time in millis and size; a missing file or folder contributes a fixed marker
     * instead. The usage files are taken in name order. Any I/O failure becomes the marker, so this never throws.
     */
    fun of(paths: CcAgentsSeatsForAirPaths): String {
        val parts = mutableListOf<String>()
        parts += describe(paths.sessionAccountsFile)
        parts += describe(paths.profilesFile)
        parts += usageParts(paths.usageDir)
        return parts.joinToString(SEPARATOR)
    }

    /** The stamp part of [file]: its name, time and size, or its name and the marker when it cannot be read. */
    private fun describe(file: Path): String {
        val name = file.fileName.toString()
        return try {
            val attributes = Files.readAttributes(file, BasicFileAttributes::class.java)
            "$name:${attributes.lastModifiedTime().toMillis()}:${attributes.size()}"
        } catch (_: IOException) {
            "$name:$MISSING"
        }
    }

    /**
     * The stamp parts of the usage folder: one per `*.json` regular file, in name order. A folder that cannot be listed
     * contributes a single marker, which differs from an empty folder.
     */
    private fun usageParts(dir: Path): List<String> {
        val files = try {
            Files.newDirectoryStream(dir).use { stream ->
                stream
                    .filter { it.fileName.toString().endsWith(".json") && Files.isRegularFile(it) }
                    .sortedBy { it.fileName.toString() }
            }
        } catch (_: IOException) {
            return listOf("${dir.fileName}:$MISSING")
        } catch (_: DirectoryIteratorException) {
            return listOf("${dir.fileName}:$MISSING")
        }
        return files.map { describe(it) }
    }
}
