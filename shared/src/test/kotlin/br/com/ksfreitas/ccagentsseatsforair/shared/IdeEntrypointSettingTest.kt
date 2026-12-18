package br.com.ksfreitas.ccagentsseatsforair.shared

import br.com.ksfreitas.ccagentsseatsforair.shared.IdeEntrypointSetting.Outcome
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

class IdeEntrypointSettingTest {

    @Test
    fun `missing file and folder are created with only the env entry`(@TempDir dir: Path) {
        val file = dir.resolve("claude").resolve("settings.json")

        val outcome = IdeEntrypointSetting.ensure(file)

        assertEquals(Outcome.ADDED, outcome)
        assertEquals(jsonOf("env" to jsonOf("CLAUDE_CODE_ENTRYPOINT" to "claude-vscode")), parse(file))
    }

    @Test
    fun `other keys keep their order and env is appended last when missing`(@TempDir dir: Path) {
        val file = dir.resolve("settings.json")
        Files.writeString(
            file,
            """{"model":"opus","permissions":{"defaultMode":"plan"},"enabledPlugins":{"tool@market":true}}""",
        )

        val outcome = IdeEntrypointSetting.ensure(file)

        assertEquals(Outcome.ADDED, outcome)
        val root = parse(file)
        assertEquals(listOf("model", "permissions", "enabledPlugins", "env"), root.keys.toList())
        assertEquals(
            jsonOf(
                "model" to "opus",
                "permissions" to jsonOf("defaultMode" to "plan"),
                "enabledPlugins" to jsonOf("tool@market" to true),
                "env" to jsonOf("CLAUDE_CODE_ENTRYPOINT" to "claude-vscode"),
            ),
            root,
        )
    }

    @Test
    fun `other env variables stay and the new one is appended`(@TempDir dir: Path) {
        val file = dir.resolve("settings.json")
        Files.writeString(file, """{"env":{"FOO":"bar","BAZ":"1"},"model":"opus"}""")

        val outcome = IdeEntrypointSetting.ensure(file)

        assertEquals(Outcome.ADDED, outcome)
        val root = parse(file)
        assertEquals(listOf("env", "model"), root.keys.toList())
        val env = root.obj("env")!!
        assertEquals(listOf("FOO", "BAZ", "CLAUDE_CODE_ENTRYPOINT"), env.keys.toList())
        assertEquals("bar", env.string("FOO"))
        assertEquals("claude-vscode", env.string("CLAUDE_CODE_ENTRYPOINT"))
    }

    @Test
    fun `an existing entry with another value is kept byte for byte`(@TempDir dir: Path) {
        val file = dir.resolve("settings.json")
        Files.writeString(file, """{"env":{"CLAUDE_CODE_ENTRYPOINT":"cli"}}""")
        val before = Files.readAllBytes(file)

        val outcome = IdeEntrypointSetting.ensure(file)

        assertEquals(Outcome.ALREADY_SET, outcome)
        assertArrayEquals(before, Files.readAllBytes(file))
    }

    @Test
    fun `a second call after the first changes nothing`(@TempDir dir: Path) {
        val file = dir.resolve("settings.json")

        assertEquals(Outcome.ADDED, IdeEntrypointSetting.ensure(file))
        val afterFirst = Files.readAllBytes(file)

        assertEquals(Outcome.ALREADY_SET, IdeEntrypointSetting.ensure(file))
        assertArrayEquals(afterFirst, Files.readAllBytes(file))
    }

    @Test
    fun `invalid JSON is left intact and not renamed aside`(@TempDir dir: Path) {
        val file = dir.resolve("settings.json")
        Files.writeString(file, "{ not json")

        val outcome = IdeEntrypointSetting.ensure(file)

        assertEquals(Outcome.SKIPPED_UNREADABLE, outcome)
        assertEquals("{ not json", Files.readString(file))
        assertFalse(entries(dir).any { it.contains(".corrupt-") })
    }

    @Test
    fun `a root that is not an object is left intact and not renamed aside`(@TempDir dir: Path) {
        val file = dir.resolve("settings.json")
        Files.writeString(file, "[]")

        val outcome = IdeEntrypointSetting.ensure(file)

        assertEquals(Outcome.SKIPPED_UNREADABLE, outcome)
        assertEquals("[]", Files.readString(file))
        assertFalse(entries(dir).any { it.contains(".corrupt-") })
    }

    @Test
    fun `an env that is not an object is left intact`(@TempDir dir: Path) {
        val file = dir.resolve("settings.json")
        val original = """{"env":"x","model":"opus"}"""
        Files.writeString(file, original)

        val outcome = IdeEntrypointSetting.ensure(file)

        assertEquals(Outcome.SKIPPED_ENV_NOT_OBJECT, outcome)
        assertEquals(original, Files.readString(file))
    }

    @Test
    fun `a file that starts with a UTF-8 byte order mark is updated`(@TempDir dir: Path) {
        val file = dir.resolve("settings.json")
        Files.writeString(file, "${0xFEFF.toChar()}{\"model\":\"opus\"}")

        val outcome = IdeEntrypointSetting.ensure(file)

        assertEquals(Outcome.ADDED, outcome)
        assertEquals(
            jsonOf("model" to "opus", "env" to jsonOf("CLAUDE_CODE_ENTRYPOINT" to "claude-vscode")),
            parse(file),
        )
    }

    @Test
    fun `a symbolic link is followed and the link stays a link`(@TempDir dir: Path) {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"), "Symbolic links need extra rights on Windows")
        val target = dir.resolve("dotfiles").resolve("settings.json")
        Files.createDirectories(target.parent)
        Files.writeString(target, """{"model":"opus"}""")
        val link = dir.resolve("claude").resolve("settings.json")
        Files.createDirectories(link.parent)
        Files.createSymbolicLink(link, target)

        val outcome = IdeEntrypointSetting.ensure(link)

        assertEquals(Outcome.ADDED, outcome)
        assertTrue(Files.isSymbolicLink(link))
        assertEquals(
            jsonOf("model" to "opus", "env" to jsonOf("CLAUDE_CODE_ENTRYPOINT" to "claude-vscode")),
            parse(target),
        )
    }

    @Test
    fun `a dangling symbolic link is not replaced by a new file`(@TempDir dir: Path) {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"), "Symbolic links need extra rights on Windows")
        val missingTarget = dir.resolve("dotfiles").resolve("settings.json")
        val link = dir.resolve("claude").resolve("settings.json")
        Files.createDirectories(link.parent)
        Files.createSymbolicLink(link, missingTarget)

        val outcome = IdeEntrypointSetting.ensure(link)

        assertEquals(Outcome.SKIPPED_UNREADABLE, outcome)
        assertTrue(Files.isSymbolicLink(link))
        assertFalse(Files.exists(missingTarget))
    }

    @Test
    fun `a rewrite keeps the POSIX permissions of the file`(@TempDir dir: Path) {
        assumeTrue(
            dir.fileSystem.supportedFileAttributeViews().contains("posix"),
            "The file store has no POSIX permissions",
        )
        val file = dir.resolve("settings.json")
        Files.writeString(file, """{"model":"x"}""")
        val ownerOnly = PosixFilePermissions.fromString("rw-------")
        Files.setPosixFilePermissions(file, ownerOnly)

        val outcome = IdeEntrypointSetting.ensure(file)

        assertEquals(Outcome.ADDED, outcome)
        assertEquals(ownerOnly, Files.getPosixFilePermissions(file))
    }

    @Test
    fun `a deeply nested file returns SKIPPED_UNREADABLE and does not throw`(@TempDir dir: Path) {
        val file = dir.resolve("settings.json")
        // Same depth and technique as the bridge test deeplyNestedHigherSourceIsSkipped.
        Files.writeString(file, "[".repeat(100_000))
        val before = Files.readAllBytes(file)

        val outcome = IdeEntrypointSetting.ensure(file)

        assertEquals(Outcome.SKIPPED_UNREADABLE, outcome)
        assertArrayEquals(before, Files.readAllBytes(file))
        assertFalse(entries(dir).any { it.contains(".corrupt-") })
    }

    @Test
    fun `a directory at the settings path returns SKIPPED_UNREADABLE`(@TempDir dir: Path) {
        val file = dir.resolve("settings.json")
        Files.createDirectory(file)

        val outcome = IdeEntrypointSetting.ensure(file)

        assertEquals(Outcome.SKIPPED_UNREADABLE, outcome)
        assertTrue(Files.isDirectory(file))
    }

    @Test
    fun `a file that is not valid UTF-8 is left intact`(@TempDir dir: Path) {
        val file = dir.resolve("settings.json")
        // ISO-8859-1 encodes "é" as the single byte 0xE9, which is not valid UTF-8 here.
        val bytes = "{\"model\":\"caf\u00E9\"}".toByteArray(Charsets.ISO_8859_1)
        Files.write(file, bytes)

        val outcome = IdeEntrypointSetting.ensure(file)

        assertEquals(Outcome.SKIPPED_UNREADABLE, outcome)
        assertArrayEquals(bytes, Files.readAllBytes(file))
    }

    @Test
    fun `an env that is null is left intact`(@TempDir dir: Path) {
        val file = dir.resolve("settings.json")
        Files.writeString(file, """{"env":null}""")
        val before = Files.readAllBytes(file)

        val outcome = IdeEntrypointSetting.ensure(file)

        assertEquals(Outcome.SKIPPED_ENV_NOT_OBJECT, outcome)
        assertArrayEquals(before, Files.readAllBytes(file))
    }

    @Test
    fun `an existing entry with a null value counts as set and is kept byte for byte`(@TempDir dir: Path) {
        val file = dir.resolve("settings.json")
        Files.writeString(file, """{"env":{"CLAUDE_CODE_ENTRYPOINT":null}}""")
        val before = Files.readAllBytes(file)

        val outcome = IdeEntrypointSetting.ensure(file)

        assertEquals(Outcome.ALREADY_SET, outcome)
        assertArrayEquals(before, Files.readAllBytes(file))
    }

    /** Parses the file at [path] as a JSON object. */
    private fun parse(path: Path): JsonObject =
        Json.parseToJsonElement(Files.readString(path)) as JsonObject

    /** Sorted file names directly inside [dir]. */
    private fun entries(dir: Path): List<String> =
        Files.newDirectoryStream(dir).use { stream -> stream.map { it.fileName.toString() }.sorted() }
}
