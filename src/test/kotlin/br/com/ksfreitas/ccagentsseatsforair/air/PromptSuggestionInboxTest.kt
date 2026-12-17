package br.com.ksfreitas.ccagentsseatsforair.air

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Test
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.FileTime

class PromptSuggestionInboxTest {
    private val now = 1_800_000_000_000L

    /** The folder the inbox reads; each test gets its own and removes it afterwards. */
    private val dir: Path = Files.createTempDirectory("prompt-inbox-test")

    /** Other temporary folders created by a test; removed afterwards. */
    private val extraDirs = mutableListOf<Path>()

    @After
    fun tearDown() {
        extraDirs.forEach(::deleteFlat)
        deleteFlat(dir)
    }

    @Test
    fun validFileIsReturnedAndDeleted() {
        write("x.json", suggestionJson())
        val taken = PromptSuggestionInbox(dir).take(now)
        assertEquals(listOf(PromptSuggestionFile.Suggestion(SESSION_ID, "Run the tests")), taken)
        assertEquals(emptyList<String>(), names())
    }

    @Test
    fun invalidJsonIsDeletedAndNothingIsReturned() {
        write("x.json", "{not json")
        assertTrue(PromptSuggestionInbox(dir).take(now).isEmpty())
        assertEquals(emptyList<String>(), names())
    }

    @Test
    fun oversizedFileIsDeleted() {
        write("big.json", "a".repeat(70 * 1024))
        assertTrue(PromptSuggestionInbox(dir).take(now).isEmpty())
        assertEquals(emptyList<String>(), names())
    }

    @Test
    fun symbolicLinkIsNotFollowed() {
        val outside = newExtraDir()
        val target = outside.resolve("target.json")
        Files.writeString(target, suggestionJson())
        try {
            Files.createSymbolicLink(dir.resolve("x.json"), target)
        } catch (e: Exception) {
            assumeNoException(e)
        }
        // The link is either left or removed by the inbox; in both cases its target must be untouched.
        assertTrue(PromptSuggestionInbox(dir).take(now).isEmpty())
        assertEquals(suggestionJson(), Files.readString(target))
        assertTrue(Files.exists(target, LinkOption.NOFOLLOW_LINKS))
    }

    @Test
    fun oldLockFileIsDeleted() {
        val lock = write("x.json.lock", "partial")
        Files.setLastModifiedTime(lock, FileTime.fromMillis(now - 120_000))
        assertTrue(PromptSuggestionInbox(dir).take(now).isEmpty())
        assertEquals(emptyList<String>(), names())
    }

    @Test
    fun freshLockFileIsKept() {
        val lock = write("x.json.lock", "partial")
        Files.setLastModifiedTime(lock, FileTime.fromMillis(now - 1_000))
        assertTrue(PromptSuggestionInbox(dir).take(now).isEmpty())
        assertEquals(listOf("x.json.lock"), names())
    }

    @Test
    fun missingFolderGivesAnEmptyResult() {
        val missing = dir.resolve("missing")
        assertTrue(PromptSuggestionInbox(missing).take(now).isEmpty())
    }

    /** The suggestion file of the test session, as the bridge writes it, built through the JSON tree API. */
    private fun suggestionJson(): String = buildJsonObject {
        put("sessionId", SESSION_ID)
        put("text", "Run the tests")
        put("createdAt", now)
    }.toString()

    /** Writes [content] to [name] in the test folder and returns the path. */
    private fun write(name: String, content: String): Path =
        dir.resolve(name).also { Files.writeString(it, content) }

    /** The names of the entries left in the test folder, sorted. */
    private fun names(): List<String> =
        Files.newDirectoryStream(dir).use { stream -> stream.map { it.fileName.toString() }.sorted() }

    /** A new temporary folder that the test removes in [tearDown]. */
    private fun newExtraDir(): Path = Files.createTempDirectory("prompt-inbox-target").also { extraDirs.add(it) }

    /** Removes the entries of [folder] without following links, then the folder itself, when they still exist. */
    private fun deleteFlat(folder: Path) {
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) return
        Files.newDirectoryStream(folder).use { stream -> stream.forEach { Files.deleteIfExists(it) } }
        Files.deleteIfExists(folder)
    }

    private companion object {
        const val SESSION_ID = "3f2504e0-4f89-41d3-9a0c-0305e82c3301"
    }
}
