package br.com.ksfreitas.ccagentsseatsforair.bridge.session

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

private const val OUTBOX_SESSION_ID = "6f1c2d3e-4a5b-4c6d-8e7f-9a0b1c2d3e4f"

class SuggestionOutboxTest {

    @TempDir
    lateinit var dir: Path

    /** Log lines written by the outbox under test. */
    private val logged = mutableListOf<String>()

    private fun outbox(clock: () -> Long = { 1_000L }) = SuggestionOutbox(dir, clock) { logged += it }

    private fun readFile(): JsonObject =
        Json.parseToJsonElement(Files.readString(dir.resolve("$OUTBOX_SESSION_ID.json"))).jsonObject

    @Test
    fun writesSessionIdTextAndCreatedAt() {
        outbox { 42L }.write(OUTBOX_SESSION_ID, "Run the tests")

        val parsed = readFile()
        assertEquals(OUTBOX_SESSION_ID, parsed.getValue("sessionId").jsonPrimitive.content)
        assertEquals("Run the tests", parsed.getValue("text").jsonPrimitive.content)
        assertEquals("42", parsed.getValue("createdAt").jsonPrimitive.content)
        assertEquals(emptyList<String>(), logged)
    }

    @Test
    fun secondWriteReplacesTheFirst() {
        outbox().write(OUTBOX_SESSION_ID, "first")
        outbox().write(OUTBOX_SESSION_ID, "second")

        assertEquals("second", readFile().getValue("text").jsonPrimitive.content)
        assertEquals(emptyList<String>(), logged)
    }

    @Test
    fun invalidSessionIdWritesNothing() {
        outbox().write("../x", "text")
        outbox().write("", "text")

        assertEquals(
            listOf("suggestion skipped: invalid session id", "suggestion skipped: invalid session id"),
            logged,
        )
        assertFalse(Files.exists(dir.resolve("../x.json")))
        assertEquals(emptyList<String>(), dir.toFile().list().orEmpty().toList())
    }

    @Test
    fun writeCreatesAMissingFolder() {
        val folder = dir.resolve("missing").resolve("suggestions")

        SuggestionOutbox(folder, { 1_000L }) { logged += it }.write(OUTBOX_SESSION_ID, "Run the tests")

        val parsed = Json.parseToJsonElement(Files.readString(folder.resolve("$OUTBOX_SESSION_ID.json"))).jsonObject
        assertEquals("Run the tests", parsed.getValue("text").jsonPrimitive.content)
        assertEquals(emptyList<String>(), logged)
    }

    @Test
    fun writeFailureIsOnlyLogged() {
        // The folder is a regular file, so the write cannot create its parent folder.
        val blocker = Files.createFile(dir.resolve("blocker"))

        SuggestionOutbox(blocker, { 1_000L }) { logged += it }.write(OUTBOX_SESSION_ID, "Run the tests")

        assertEquals(1, logged.size, "the log was $logged")
        assertTrue(logged.single().startsWith("suggestion write failed: "), "the log was $logged")
    }

    @Test
    fun removeDeletesTheFileAndIgnoresAMissingOne() {
        outbox().write(OUTBOX_SESSION_ID, "Run the tests")

        outbox().remove(OUTBOX_SESSION_ID)
        assertFalse(Files.exists(dir.resolve("$OUTBOX_SESSION_ID.json")))

        outbox().remove(OUTBOX_SESSION_ID)
        assertEquals(emptyList<String>(), logged)
    }

    @Test
    fun writtenFileIsReadableByTheOwnerOnly() {
        Assumptions.assumeTrue(Files.getFileStore(dir).supportsFileAttributeView("posix"))

        outbox().write(OUTBOX_SESSION_ID, "Run the tests")

        assertEquals(
            PosixFilePermissions.fromString("rw-------"),
            Files.getPosixFilePermissions(dir.resolve("$OUTBOX_SESSION_ID.json")),
        )
    }
}
