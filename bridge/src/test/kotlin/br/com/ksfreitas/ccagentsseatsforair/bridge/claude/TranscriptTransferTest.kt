package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import java.io.IOException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

private const val SESSION_ID = "11111111-1111-1111-1111-111111111111"
private const val OTHER_ID = "22222222-2222-2222-2222-222222222222"
private const val PROJECT = "-home-work-app"
private const val BLOCKED_PROJECT = "-home-work-blocked"
private const val OTHER_PROJECT = "-home-work-other"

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
        } catch (_: IOException) {
            Assumptions.assumeTrue(false, "symbolic links are not available")
        } catch (_: UnsupportedOperationException) {
            Assumptions.assumeTrue(false, "symbolic links are not supported")
        } catch (_: SecurityException) {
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
        } catch (_: IOException) {
            Assumptions.assumeTrue(false, "symbolic links are not available")
        } catch (_: UnsupportedOperationException) {
            Assumptions.assumeTrue(false, "symbolic links are not supported")
        } catch (_: SecurityException) {
            Assumptions.assumeTrue(false, "symbolic links are not permitted")
        }

        assertEquals(0, TranscriptTransfer.copy(source, alias, SESSION_ID))

        assertEquals("transcript", Files.readString(transcriptOf(source)))
        assertFalse(Files.exists(transcriptOf(source).resolveSibling("$SESSION_ID.jsonl.tmp")))
    }

    @Test
    fun copyCountsButDoesNotWriteTheEntriesOfAProjectFolderThatTheTargetShares() {
        write(transcriptOf(source), "main transcript")
        write(agentOf(source), "agent transcript")
        Files.createDirectories(target)
        try {
            Files.createSymbolicLink(target.resolve("projects"), source.resolve("projects"))
        } catch (_: IOException) {
            Assumptions.assumeTrue(false, "symbolic links are not available")
        } catch (_: UnsupportedOperationException) {
            Assumptions.assumeTrue(false, "symbolic links are not supported")
        } catch (_: SecurityException) {
            Assumptions.assumeTrue(false, "symbolic links are not permitted")
        }

        assertEquals(2, TranscriptTransfer.copy(source, target, SESSION_ID))

        assertEquals("main transcript", Files.readString(transcriptOf(source)))
        assertEquals("agent transcript", Files.readString(agentOf(source)))
        assertFalse(Files.exists(transcriptOf(source).resolveSibling("$SESSION_ID.jsonl.tmp")))
    }

    @Test
    fun deleteRemovesTheTranscriptAndTheSubagentFolderInEveryProjectFolder() {
        write(transcriptOf(source), "main transcript")
        write(agentOf(source), "agent transcript")
        val other = source.resolve("projects").resolve(OTHER_PROJECT)
        write(other.resolve("$SESSION_ID.jsonl"), "other project transcript")
        write(other.resolve(SESSION_ID).resolve("subagents").resolve("agent-1.jsonl"), "other project agent")

        assertEquals(4, TranscriptTransfer.delete(source, SESSION_ID).removed)

        assertFalse(Files.exists(transcriptOf(source), LinkOption.NOFOLLOW_LINKS))
        assertFalse(Files.exists(folderOf(source), LinkOption.NOFOLLOW_LINKS))
        assertFalse(Files.exists(other.resolve("$SESSION_ID.jsonl"), LinkOption.NOFOLLOW_LINKS))
        assertFalse(Files.exists(other.resolve(SESSION_ID), LinkOption.NOFOLLOW_LINKS))
    }

    @Test
    fun deleteDoesNotTouchOtherSessions() {
        write(transcriptOf(source), "session transcript")
        write(agentOf(source), "session agent")
        write(projectOf(source).resolve("$OTHER_ID.jsonl"), "other session")
        val otherAgent = projectOf(source).resolve(OTHER_ID).resolve("subagents").resolve("agent-1.jsonl")
        write(otherAgent, "other session agent")
        val otherProject = source.resolve("projects").resolve(OTHER_PROJECT).resolve("$OTHER_ID.jsonl")
        write(otherProject, "other project")

        assertEquals(2, TranscriptTransfer.delete(source, SESSION_ID).removed)

        assertFalse(Files.exists(transcriptOf(source), LinkOption.NOFOLLOW_LINKS))
        assertFalse(Files.exists(folderOf(source), LinkOption.NOFOLLOW_LINKS))
        assertEquals("other session", Files.readString(projectOf(source).resolve("$OTHER_ID.jsonl")))
        assertEquals("other session agent", Files.readString(otherAgent))
        assertEquals("other project", Files.readString(otherProject))
    }

    @Test
    fun deleteDoesNotFollowSymbolicLinks() {
        write(transcriptOf(source), "transcript")
        write(agentOf(source), "agent transcript")
        val secret = write(tmp.resolve("outside").resolve("secret.jsonl"), "outside content")
        val outsideDir = tmp.resolve("outside-dir")
        write(outsideDir.resolve("other.jsonl"), "outside dir content")
        try {
            Files.createSymbolicLink(folderOf(source).resolve("leak.jsonl"), secret)
            Files.createSymbolicLink(folderOf(source).resolve("linked-dir"), outsideDir)
        } catch (_: IOException) {
            Assumptions.assumeTrue(false, "symbolic links are not available")
        } catch (_: UnsupportedOperationException) {
            Assumptions.assumeTrue(false, "symbolic links are not supported")
        } catch (_: SecurityException) {
            Assumptions.assumeTrue(false, "symbolic links are not permitted")
        }

        // The links point outside the session folder: delete must not remove what they point to.
        val result = TranscriptTransfer.delete(source, SESSION_ID)

        assertEquals(2, result.removed)
        assertEquals("outside content", Files.readString(secret))
        assertEquals("outside dir content", Files.readString(outsideDir.resolve("other.jsonl")))
        assertFalse(Files.exists(transcriptOf(source), LinkOption.NOFOLLOW_LINKS))
        assertFalse(Files.exists(folderOf(source), LinkOption.NOFOLLOW_LINKS))
        assertFalse(Files.exists(folderOf(source).resolve("leak.jsonl"), LinkOption.NOFOLLOW_LINKS))
    }

    @Test
    fun deleteOfAMissingProjectsFolderRemovesNothing() {
        Files.createDirectories(source)

        assertEquals(TranscriptTransfer.Deleted(0, 0), TranscriptTransfer.delete(source, SESSION_ID))
        assertFalse(Files.exists(source.resolve("projects")))
    }

    @Test
    fun deleteKeepsAProjectFolderSharedWithTheOtherAccount() {
        write(transcriptOf(source), "main transcript")
        write(agentOf(source), "agent transcript")
        Files.createDirectories(target)
        try {
            Files.createSymbolicLink(target.resolve("projects"), source.resolve("projects"))
        } catch (_: IOException) {
            Assumptions.assumeTrue(false, "symbolic links are not available")
        } catch (_: UnsupportedOperationException) {
            Assumptions.assumeTrue(false, "symbolic links are not supported")
        } catch (_: SecurityException) {
            Assumptions.assumeTrue(false, "symbolic links are not permitted")
        }

        val result = TranscriptTransfer.delete(source, SESSION_ID, keepSharedWith = target)

        assertEquals(TranscriptTransfer.Deleted(0, 0), result)
        assertTrue(Files.exists(transcriptOf(source)))
        assertTrue(Files.exists(folderOf(source)))
    }

    @Test
    fun deleteReportsAFailureWithThePartialCount() {
        // A folder in place of the transcript: deleting it fails because the folder is not empty.
        write(transcriptOf(source).resolve("inside.txt"), "not a transcript")

        val result = TranscriptTransfer.delete(source, SESSION_ID)

        assertNotNull(result.failure)
        assertEquals(0, result.removed)
    }

    @Test
    fun deleteKeepsThePartialCountWhenALaterEntryFails() {
        Assumptions.assumeTrue(
            FileSystems.getDefault().supportedFileAttributeViews().contains("posix"),
            "POSIX file permissions are not available",
        )
        Assumptions.assumeTrue(System.getProperty("user.name") != "root", "root can delete read-only folders")
        write(transcriptOf(source), "main transcript")
        val locked = folderOf(source).resolve("locked")
        write(locked.resolve("stuck.jsonl"), "stuck")
        // The file inside the read-only folder cannot be deleted, so the session folder cannot be deleted either.
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("r-x------"))
        try {
            val result = TranscriptTransfer.delete(source, SESSION_ID)

            assertEquals(1, result.removed)
            assertNotNull(result.failure)
            assertFalse(Files.exists(transcriptOf(source), LinkOption.NOFOLLOW_LINKS))
        } finally {
            Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwx------"))
        }
    }

    @Test
    fun deleteLeavesOnlyTheSharedProjectFolderAlone() {
        write(transcriptOf(source), "main transcript")
        write(agentOf(source), "agent transcript")
        val other = source.resolve("projects").resolve(OTHER_PROJECT)
        write(other.resolve("$SESSION_ID.jsonl"), "other project transcript")
        write(other.resolve(SESSION_ID).resolve("subagents").resolve("agent-1.jsonl"), "other project agent")
        Files.createDirectories(target.resolve("projects"))
        try {
            Files.createSymbolicLink(target.resolve("projects").resolve(PROJECT), projectOf(source))
        } catch (_: IOException) {
            Assumptions.assumeTrue(false, "symbolic links are not available")
        } catch (_: UnsupportedOperationException) {
            Assumptions.assumeTrue(false, "symbolic links are not supported")
        } catch (_: SecurityException) {
            Assumptions.assumeTrue(false, "symbolic links are not permitted")
        }

        val result = TranscriptTransfer.delete(source, SESSION_ID, keepSharedWith = target)

        assertEquals(TranscriptTransfer.Deleted(2, 0), result)
        assertTrue(Files.exists(transcriptOf(source)))
        assertTrue(Files.exists(agentOf(source)))
        assertFalse(Files.exists(other.resolve("$SESSION_ID.jsonl"), LinkOption.NOFOLLOW_LINKS))
        assertFalse(Files.exists(other.resolve(SESSION_ID), LinkOption.NOFOLLOW_LINKS))
    }
}
