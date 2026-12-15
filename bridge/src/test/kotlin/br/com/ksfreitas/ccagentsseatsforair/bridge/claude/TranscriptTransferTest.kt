package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

private const val SESSION_ID = "11111111-1111-1111-1111-111111111111"
private const val OTHER_ID = "22222222-2222-2222-2222-222222222222"
private const val PROJECT = "-home-work-app"
private const val BLOCKED_PROJECT = "-home-work-blocked"

class TranscriptTransferTest {

    @TempDir
    lateinit var tmp: Path

    /** The claude config folder the transcript is copied from. */
    private val source: Path get() = tmp.resolve("source")

    /** The claude config folder the transcript is copied to. */
    private val target: Path get() = tmp.resolve("target")

    /** Writes [text] into [file], creating the folders above it. */
    private fun write(file: Path, text: String): Path {
        Files.createDirectories(file.parent)
        return Files.writeString(file, text)
    }

    /** The project folder [PROJECT] under the projects folder of [root]. */
    private fun projectOf(root: Path): Path = root.resolve("projects").resolve(PROJECT)

    /** The transcript file of [SESSION_ID] under [root]. */
    private fun transcriptOf(root: Path): Path = projectOf(root).resolve("$SESSION_ID.jsonl")

    /** The folder of [SESSION_ID] under [root]. */
    private fun folderOf(root: Path): Path = projectOf(root).resolve(SESSION_ID)

    /** The subagent transcript of [SESSION_ID] under [root]. */
    private fun agentOf(root: Path): Path = folderOf(root).resolve("subagents").resolve("agent-1.jsonl")

    @Test
    fun copiesTheTranscriptAndTheSubagentFolderToTheSameProjectFolderAndKeepsTheSource() {
        write(transcriptOf(source), "main transcript")
        write(agentOf(source), "agent transcript")

        assertEquals(2, TranscriptTransfer.copy(source, target, SESSION_ID))

        assertEquals("main transcript", Files.readString(transcriptOf(target)))
        assertEquals("agent transcript", Files.readString(agentOf(target)))
        assertFalse(Files.exists(transcriptOf(target).resolveSibling("$SESSION_ID.jsonl.tmp")))
        assertEquals("main transcript", Files.readString(transcriptOf(source)))
        assertEquals("agent transcript", Files.readString(agentOf(source)))
    }

    @Test
    fun replacesAnOldCopyOfTheTranscriptInTheTarget() {
        write(transcriptOf(source), "new transcript")
        write(transcriptOf(target), "old transcript")

        assertEquals(1, TranscriptTransfer.copy(source, target, SESSION_ID))

        assertEquals("new transcript", Files.readString(transcriptOf(target)))
    }

    @Test
    fun replacesAnOldSubagentFolderInTheTargetIncludingFilesNoLongerInTheSource() {
        write(transcriptOf(source), "new transcript")
        write(agentOf(source), "new agent")
        write(folderOf(target).resolve("subagents").resolve("agent-old.jsonl"), "old agent")
        write(folderOf(target).resolve("stale.txt"), "stale")

        assertEquals(2, TranscriptTransfer.copy(source, target, SESSION_ID))

        assertEquals("new agent", Files.readString(agentOf(target)))
        assertFalse(Files.exists(folderOf(target).resolve("subagents").resolve("agent-old.jsonl")))
        assertFalse(Files.exists(folderOf(target).resolve("stale.txt")))
    }

    @Test
    fun doesNotTouchOtherSessionsOrCredentialsOrClaudeJson() {
        write(transcriptOf(source), "session transcript")
        write(projectOf(source).resolve("$OTHER_ID.jsonl"), "source other session")
        write(projectOf(target).resolve("$OTHER_ID.jsonl"), "target other session")
        write(source.resolve("projects").resolve("-other-project").resolve("$OTHER_ID.jsonl"), "other project")
        write(source.resolve(".credentials.json"), "dummy source credentials")
        write(source.resolve(".claude.json"), "dummy source claude json")
        write(target.resolve(".credentials.json"), "dummy target credentials")

        assertEquals(1, TranscriptTransfer.copy(source, target, SESSION_ID))

        assertEquals("session transcript", Files.readString(transcriptOf(target)))
        assertEquals("target other session", Files.readString(projectOf(target).resolve("$OTHER_ID.jsonl")))
        assertFalse(Files.exists(target.resolve("projects").resolve("-other-project")))
        assertEquals("source other session", Files.readString(projectOf(source).resolve("$OTHER_ID.jsonl")))
        assertEquals("dummy source credentials", Files.readString(source.resolve(".credentials.json")))
        assertEquals("dummy source claude json", Files.readString(source.resolve(".claude.json")))
        assertEquals("dummy target credentials", Files.readString(target.resolve(".credentials.json")))
        assertFalse(Files.exists(target.resolve(".claude.json")))
    }

    @Test
    fun sourceWithoutProjectsFolderGivesZero() {
        Files.createDirectories(source)

        assertEquals(0, TranscriptTransfer.copy(source, target, SESSION_ID))
        assertFalse(Files.exists(target))
    }

    @Test
    fun sameSourceAndTargetGivesZeroAndChangesNothing() {
        write(transcriptOf(source), "transcript")

        // The target is the same folder written with a detour, so only normalization makes the two equal.
        assertEquals(0, TranscriptTransfer.copy(source, source.resolve("detour").resolve(".."), SESSION_ID))

        assertEquals("transcript", Files.readString(transcriptOf(source)))
        assertFalse(Files.exists(transcriptOf(source).resolveSibling("$SESSION_ID.jsonl.tmp")))
    }

    @Test
    fun nonCanonicalSessionIdIsRejectedBeforeAnyCopy() {
        write(transcriptOf(source), "transcript")

        assertThrows(IllegalArgumentException::class.java) {
            TranscriptTransfer.copy(source, target, "../x")
        }
        assertThrows(IllegalArgumentException::class.java) {
            TranscriptTransfer.copy(source, target, "11111111111111111111111111111111")
        }
        assertFalse(Files.exists(target))
    }

    @Test
    fun symbolicLinksInsideTheSessionFolderAreNotCopied() {
        write(transcriptOf(source), "transcript")
        write(agentOf(source), "agent transcript")
        val secret = write(tmp.resolve("outside").resolve("secret.jsonl"), "outside content")
        val outsideDir = tmp.resolve("outside-dir")
        write(outsideDir.resolve("other.jsonl"), "outside dir content")
        try {
            Files.createSymbolicLink(folderOf(source).resolve("leak.jsonl"), secret)
            Files.createSymbolicLink(folderOf(source).resolve("linked-dir"), outsideDir)
        } catch (e: IOException) {
            Assumptions.assumeTrue(false, "symbolic links are not available")
        } catch (e: UnsupportedOperationException) {
            Assumptions.assumeTrue(false, "symbolic links are not supported")
        } catch (e: SecurityException) {
            Assumptions.assumeTrue(false, "symbolic links are not permitted")
        }

        assertEquals(2, TranscriptTransfer.copy(source, target, SESSION_ID))

        assertEquals("agent transcript", Files.readString(agentOf(target)))
        assertFalse(Files.exists(folderOf(target).resolve("leak.jsonl"), LinkOption.NOFOLLOW_LINKS))
        assertFalse(Files.exists(folderOf(target).resolve("linked-dir"), LinkOption.NOFOLLOW_LINKS))
        assertTrue(Files.exists(agentOf(source), LinkOption.NOFOLLOW_LINKS))
    }

    @Test
    fun failureMidwayDeletesWhatTheCallWroteAndLeavesNoTemporaryFile() {
        write(transcriptOf(source), "main transcript")
        write(agentOf(source), "agent transcript")
        write(source.resolve("projects").resolve(BLOCKED_PROJECT).resolve("$SESSION_ID.jsonl"), "blocked transcript")
        Files.createDirectories(target.resolve("projects"))
        // A regular file where the project folder must be created makes the copy of that project fail.
        Files.writeString(target.resolve("projects").resolve(BLOCKED_PROJECT), "not a folder")

        assertThrows(IOException::class.java) { TranscriptTransfer.copy(source, target, SESSION_ID) }

        assertFalse(Files.exists(transcriptOf(target), LinkOption.NOFOLLOW_LINKS))
        assertFalse(Files.exists(folderOf(target), LinkOption.NOFOLLOW_LINKS))
        val temporary = transcriptOf(target).resolveSibling("$SESSION_ID.jsonl.tmp")
        assertFalse(Files.exists(temporary, LinkOption.NOFOLLOW_LINKS))
        assertEquals("main transcript", Files.readString(transcriptOf(source)))
    }

    @Test
    fun targetThatIsASymbolicLinkToTheSourceIsTheSameFolderAndCopiesNothing() {
        write(transcriptOf(source), "transcript")
        val alias = tmp.resolve("alias")
        try {
            Files.createSymbolicLink(alias, source)
        } catch (e: IOException) {
            Assumptions.assumeTrue(false, "symbolic links are not available")
        } catch (e: UnsupportedOperationException) {
            Assumptions.assumeTrue(false, "symbolic links are not supported")
        } catch (e: SecurityException) {
            Assumptions.assumeTrue(false, "symbolic links are not permitted")
        }

        assertEquals(0, TranscriptTransfer.copy(source, alias, SESSION_ID))

        assertEquals("transcript", Files.readString(transcriptOf(source)))
        assertFalse(Files.exists(transcriptOf(source).resolveSibling("$SESSION_ID.jsonl.tmp")))
    }
}
