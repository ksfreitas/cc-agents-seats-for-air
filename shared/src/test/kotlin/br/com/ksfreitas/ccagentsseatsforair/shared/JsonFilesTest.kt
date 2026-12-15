package br.com.ksfreitas.ccagentsseatsforair.shared

import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class JsonFilesTest {

    @Test
    fun `missing file returns default and creates nothing`(@TempDir dir: Path) {
        val path = dir.resolve("profiles.json")

        val result = JsonFiles.readObject(path) { jsonOf("version" to 1) }

        assertEquals(jsonOf("version" to 1), result)
        assertEquals(emptyList<String>(), entries(dir))
    }

    @Test
    fun `corrupt file returns default and is renamed aside`(@TempDir dir: Path) {
        val path = dir.resolve("profiles.json")
        Files.writeString(path, "{ not json")

        val result = JsonFiles.readObject(path) { jsonOf("version" to 1) }

        assertEquals(jsonOf("version" to 1), result)
        assertFalse(Files.exists(path))
        assertEquals(1, entries(dir).count { it.startsWith("profiles.json.corrupt-") })
    }

    @Test
    fun `non-object root is treated as corrupt`(@TempDir dir: Path) {
        val path = dir.resolve("projects.json")
        Files.writeString(path, "[1, 2, 3]")

        val result = JsonFiles.readObject(path) { jsonOf("version" to 1) }

        assertEquals(jsonOf("version" to 1), result)
        assertEquals(1, entries(dir).count { it.startsWith("projects.json.corrupt-") })
    }

    @Test
    fun `writeObject then readObject round-trips and preserves unknown fields`(@TempDir dir: Path) {
        val path = dir.resolve("state.json")
        val original = jsonOf(
            "version" to 1,
            "future" to jsonOf("nested" to listOf("a", 2, null)),
        )

        JsonFiles.writeObject(path, original)
        assertEquals(original, JsonFiles.readObject(path) { jsonOf() })

        JsonFiles.update(path, { jsonOf() }) { it.with("version", JsonPrimitive(2)) }
        val after = JsonFiles.readObject(path) { jsonOf() }
        assertEquals(2L, after.long("version"))
        assertEquals(original.obj("future"), after.obj("future"))
    }

    @Test
    fun `writeObject creates parent directories and leaves no tmp file`(@TempDir dir: Path) {
        val path = dir.resolve("a").resolve("b").resolve("state.json")

        JsonFiles.writeObject(path, jsonOf("version" to 1))

        assertTrue(Files.exists(path))
        assertFalse(Files.exists(path.resolveSibling("state.json.tmp")))
    }

    @Test
    fun `update returns the transformed value and persists it`(@TempDir dir: Path) {
        val path = dir.resolve("projects.json")
        JsonFiles.writeObject(path, jsonOf("count" to 1))

        val result = JsonFiles.update(path, { jsonOf() }) { it.with("count", JsonPrimitive(5)) }

        assertEquals(5L, result.long("count"))
        assertEquals(5L, JsonFiles.readObject(path) { jsonOf() }.long("count"))
    }

    @Test
    fun `update with identity transform does not rewrite the file`(@TempDir dir: Path) {
        val path = dir.resolve("state.json")
        JsonFiles.writeObject(path, jsonOf("version" to 1))
        val before = Files.getLastModifiedTime(path)
        Thread.sleep(20)

        JsonFiles.update(path, { jsonOf() }) { it }

        assertEquals(before, Files.getLastModifiedTime(path))
    }

    @Test
    fun `concurrent updates from 8 threads are serialized and none are lost`(@TempDir dir: Path) {
        val path = dir.resolve("counter.json")
        val pool = Executors.newFixedThreadPool(8)
        try {
            val tasks = List(8) {
                Callable {
                    repeat(25) {
                        JsonFiles.update(path, { jsonOf("count" to 0) }) { obj ->
                            obj.with("count", JsonPrimitive((obj.long("count") ?: 0L) + 1))
                        }
                    }
                }
            }
            pool.invokeAll(tasks).forEach { it.get() }
        } finally {
            pool.shutdown()
        }

        assertEquals(200L, JsonFiles.readObject(path) { jsonOf() }.long("count"))
    }

    @Test
    fun `readObject parses a file that starts with a byte order mark`(@TempDir dir: Path) {
        val path = dir.resolve("profiles.json")
        Files.writeString(path, "${0xFEFF.toChar()}{\"version\":1}")

        val result = JsonFiles.readObject(path) { jsonOf() }

        assertEquals(jsonOf("version" to 1), result)
        assertEquals(0, entries(dir).count { it.contains(".corrupt-") })
    }

    @Test
    fun `readObject without quarantine throws and leaves the file in place`(@TempDir dir: Path) {
        val path = dir.resolve("profiles.json")
        Files.writeString(path, "{bad")

        assertThrows(CorruptJsonException::class.java) { JsonFiles.readObject(path, quarantine = false) { jsonOf() } }

        assertEquals("{bad", Files.readString(path))
        assertEquals(0, entries(dir).count { it.contains(".corrupt-") })
    }

    @Test
    fun `update without quarantine throws and writes nothing`(@TempDir dir: Path) {
        val path = dir.resolve("projects.json")
        Files.writeString(path, "{bad")

        assertThrows(CorruptJsonException::class.java) {
            JsonFiles.update(path, { jsonOf() }, quarantine = false) { it.with("count", JsonPrimitive(1)) }
        }

        assertEquals("{bad", Files.readString(path))
        assertFalse(Files.exists(path.resolveSibling("projects.json.tmp")))
        assertEquals(0, entries(dir).count { it.contains(".corrupt-") })
    }

    /** Sorted file names directly inside [dir]. */
    private fun entries(dir: Path): List<String> =
        Files.newDirectoryStream(dir).use { stream -> stream.map { it.fileName.toString() }.sorted() }
}
