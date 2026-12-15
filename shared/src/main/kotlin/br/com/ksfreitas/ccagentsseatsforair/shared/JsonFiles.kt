package br.com.ksfreitas.ccagentsseatsforair.shared

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.charset.CharacterCodingException
import java.nio.charset.StandardCharsets
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFileAttributeView
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock

/** Thrown when a JSON file exists but cannot be parsed and is not quarantined; the file is left in place. */
class CorruptJsonException(val path: Path) : IOException("Unreadable JSON file: $path")

/** Reads and writes JSON object files. Writes are atomic; updates are serialized by lock. */
object JsonFiles {
    /** Pretty-printed JSON used when writing. */
    val pretty: Json = Json { prettyPrint = true }

    /** Default JSON used when parsing. */
    val compact: Json = Json

    /** Number of attempts to move a written temporary file over the target before giving up. */
    private const val MOVE_ATTEMPTS = 5

    /** Pause between move attempts when the target is briefly held by another process. */
    private const val MOVE_RETRY_DELAY_MS = 50L

    /** JVM-wide locks, one per normalized absolute path. */
    private val jvmLocks = ConcurrentHashMap<Path, ReentrantLock>()

    /**
     * Reads the object at [path]. A missing file returns [default]. Unparseable content or a non-object
     * root is renamed to `<name>.corrupt-<epochMillis>` and [default] is returned when [quarantine] is
     * true; the rename runs under the file lock. When [quarantine] is false the file is left untouched
     * and [CorruptJsonException] is thrown.
     */
    fun readObject(path: Path, quarantine: Boolean = true, default: () -> JsonObject): JsonObject {
        if (!Files.exists(path)) return default()
        parseOrNull(path)?.let { return it }
        if (!quarantine) throw CorruptJsonException(path)
        val target = path.toAbsolutePath().normalize()
        return locked(target) { readUnlocked(target, default, quarantine = true) }
    }

    /** Writes [value] to [path] under the lock. Creates parent directories and replaces the file atomically. */
    fun writeObject(path: Path, value: JsonObject) {
        val target = path.toAbsolutePath().normalize()
        locked(target) { writeUnlocked(target, value) }
    }

    /**
     * Reads [path] (or [default]), applies [transform] and writes the result only if it differs
     * from what was read. The whole read-modify-write runs under the lock. Returns the result.
     * Unparseable content is handled as in [readObject]: renamed aside when [quarantine] is true,
     * otherwise [CorruptJsonException] is thrown and nothing is written.
     */
    fun update(
        path: Path,
        default: () -> JsonObject,
        quarantine: Boolean = true,
        transform: (JsonObject) -> JsonObject,
    ): JsonObject {
        val target = path.toAbsolutePath().normalize()
        return locked(target) {
            val current = readUnlocked(target, default, quarantine)
            val next = transform(current)
            if (next != current) writeUnlocked(target, next)
            next
        }
    }

    /**
     * Reads [path] while the caller holds the lock. A missing file returns [default]; a parsed object
     * is returned as is. Corrupt content is renamed aside and [default] returned when [quarantine] is
     * true, otherwise [CorruptJsonException] is thrown.
     */
    private fun readUnlocked(path: Path, default: () -> JsonObject, quarantine: Boolean): JsonObject {
        if (!Files.exists(path)) return default()
        parseOrNull(path)?.let { return it }
        if (!quarantine) throw CorruptJsonException(path)
        quarantine(path)
        return default()
    }

    /**
     * Parses the file at [path] as a JSON object. A leading byte order mark (U+FEFF) is ignored. Returns
     * null when the content is not UTF-8, is not valid JSON, or its root is not an object.
     */
    private fun parseOrNull(path: Path): JsonObject? {
        val root = try {
            val text = Files.readString(path, StandardCharsets.UTF_8).removePrefix(0xFEFF.toChar().toString())
            compact.parseToJsonElement(text)
        } catch (e: SerializationException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: CharacterCodingException) {
            null
        }
        return root as? JsonObject
    }

    /** Renames an unreadable [path] aside so its content is kept. */
    private fun quarantine(path: Path) {
        val target = path.resolveSibling("${path.fileName}.corrupt-${System.currentTimeMillis()}")
        try {
            Files.move(path, target)
        } catch (e: NoSuchFileException) {
            // Another reader already renamed it.
        }
    }

    /** Runs [block] holding the JVM lock for [path], then the OS file lock on `<name>.lock` beside it. */
    private fun <T> locked(path: Path, block: () -> T): T {
        val jvmLock = jvmLocks.computeIfAbsent(path) { ReentrantLock() }
        jvmLock.lock()
        try {
            path.parent?.let { Files.createDirectories(it) }
            val lockPath = path.resolveSibling("${path.fileName}.lock")
            return FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
                channel.lock().use { block() }
            }
        } finally {
            jvmLock.unlock()
        }
    }

    /** Writes [value] through `<name>.tmp` and moves it over [path]. The caller must hold the lock. */
    private fun writeUnlocked(path: Path, value: JsonObject) {
        val tmp = path.resolveSibling("${path.fileName}.tmp")
        val text = pretty.encodeToString(JsonElement.serializer(), value) + "\n"
        Files.writeString(tmp, text, StandardCharsets.UTF_8)
        copyPermissions(path, tmp)
        for (attempt in 1..MOVE_ATTEMPTS) {
            try {
                moveOver(tmp, path)
                return
            } catch (e: AccessDeniedException) {
                // On Windows the target can be briefly held by another process; retry before giving up.
                if (attempt == MOVE_ATTEMPTS) throw e
                Thread.sleep(MOVE_RETRY_DELAY_MS)
            }
        }
    }

    /** Moves [tmp] over [path] atomically, or without the atomic guarantee when the file system lacks it. */
    private fun moveOver(tmp: Path, path: Path) {
        try {
            Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** Gives [tmp] the POSIX permissions of [path] when [path] exists on a POSIX file system. */
    private fun copyPermissions(path: Path, tmp: Path) {
        if (!Files.exists(path)) return
        if (Files.getFileAttributeView(path, PosixFileAttributeView::class.java) == null) return
        try {
            Files.setPosixFilePermissions(tmp, Files.getPosixFilePermissions(path))
        } catch (e: UnsupportedOperationException) {
            // Permissions cannot be copied here; the new file keeps the default permissions.
        } catch (e: IOException) {
            // Permissions cannot be copied here; the new file keeps the default permissions.
        }
    }
}
