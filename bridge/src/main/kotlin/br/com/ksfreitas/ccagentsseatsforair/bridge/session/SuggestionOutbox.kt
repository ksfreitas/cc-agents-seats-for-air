package br.com.ksfreitas.ccagentsseatsforair.bridge.session

import br.com.ksfreitas.ccagentsseatsforair.shared.JsonFiles
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A session id made of letters, digits and dashes, at most 64 characters, so it can name a file. */
private val SESSION_ID_PATTERN = Regex("^[A-Za-z0-9-]{1,64}$")

/** Hands prompt suggestions to the IDE plugin: one `<sessionId>.json` per chat in [dir], replaced atomically. */
internal class SuggestionOutbox(private val dir: Path, private val clock: () -> Long, private val log: (String) -> Unit) {
    /**
     * Writes {"sessionId","text","createdAt"} for [sessionId] and restricts the file to its owner where POSIX permissions
     * exist. An invalid id is ignored; IO failures are only logged (class name only).
     */
    fun write(sessionId: String, text: String) {
        if (!SESSION_ID_PATTERN.matches(sessionId)) {
            log("suggestion skipped: invalid session id")
            return
        }
        try {
            val file = dir.resolve("$sessionId.json")
            JsonFiles.writeObject(
                file,
                buildJsonObject {
                    put("sessionId", sessionId)
                    put("text", text)
                    put("createdAt", clock())
                },
            )
            restrictToOwner(file)
        } catch (e: IOException) {
            log("suggestion write failed: ${e.javaClass.simpleName}")
        } catch (e: RuntimeException) {
            log("suggestion write failed: ${e.javaClass.simpleName}")
        }
    }

    /**
     * Deletes the suggestion file of [sessionId], so an earlier reply's suggestion is no longer handed to the plugin.
     * A missing file is not an error. An invalid id is ignored; IO failures are only logged (class name only).
     */
    fun remove(sessionId: String) {
        if (!SESSION_ID_PATTERN.matches(sessionId)) {
            log("suggestion remove skipped: invalid session id")
            return
        }
        try {
            Files.deleteIfExists(dir.resolve("$sessionId.json"))
        } catch (e: IOException) {
            log("suggestion remove failed: ${e.javaClass.simpleName}")
        } catch (e: RuntimeException) {
            log("suggestion remove failed: ${e.javaClass.simpleName}")
        }
    }

    /** Owner read and write only. Ignored on file systems without POSIX permissions. */
    private fun restrictToOwner(file: Path) {
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"))
        } catch (_: UnsupportedOperationException) {
            // Not a POSIX file system (Windows): the owner-only bits do not apply.
        }
    }
}
