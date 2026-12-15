package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

private const val OLDER_ID = "11111111-1111-1111-1111-111111111111"
private const val NEWER_ID = "22222222-2222-2222-2222-222222222222"
private const val META_ID = "33333333-3333-3333-3333-333333333333"

/** A top-level prompt of the user, as claude writes it into a transcript. */
private const val PROMPT_HELLO =
    """{"type":"user","isSidechain":false,"message":{"role":"user","content":"hello there"},"sessionId":"s"}"""

/** A top-level answer of claude. */
private const val ANSWER_HI =
    """{"type":"assistant","message":{"id":"m1","role":"assistant","content":[{"type":"text","text":"Hi"}]}}"""

/** A prompt of a subagent: it must never become a title. */
private const val SIDECHAIN_PROMPT =
    """{"type":"user","isSidechain":true,"message":{"role":"user","content":"subagent prompt"}}"""

/** A meta line of the user: it must never become a title. */
private const val META_PROMPT =
    """{"type":"user","isMeta":true,"message":{"role":"user","content":"meta text"}}"""

/** A text of the user that starts with '<' but is no slash command: it must never become a title. */
private const val TAG_PROMPT =
    """{"type":"user","message":{"role":"user","content":"<ide_selection>x</ide_selection>"}}"""

/** A slash command written as a user line: its title is the command name and its arguments. */
private const val SLASH_COMMAND_PROMPT =
    """{"type":"user","message":{"role":"user","content":"<command-message>ks-codereview is running…</command-message>\n<command-name>/ks-codereview</command-name>\n<command-args>SGM 123 --target x</command-args>"}}"""

/** A slash command written as a user line without arguments. */
private const val SLASH_COMMAND_NO_ARGS_PROMPT =
    """{"type":"user","message":{"role":"user","content":"<command-message>ks-codereview is running…</command-message>\n<command-name>/ks-codereview</command-name>"}}"""

/** A second top-level prompt of the user. */
private const val SECOND_PROMPT =
    """{"type":"user","message":{"role":"user","content":"second chat"}}"""

class TranscriptIndexTest {

    @TempDir
    lateinit var tmp: Path

    /** The claude config folder of the test. */
    private val claudeDir: Path get() = tmp.resolve("claude")

    /** The working folder of the test; it need not exist. */
    private val cwd: Path get() = tmp.resolve("work")

    /** The project folder of [cwd] under [claudeDir]. */
    private val projectDir: Path get() = claudeDir.resolve("projects").resolve(TranscriptIndex.encodeCwd(cwd))

    /** Writes a transcript named [name] with [lines] into the project folder, last modified at [modified]. */
    private fun writeTranscript(
        name: String,
        lines: List<String>,
        modified: Instant = Instant.parse("2026-12-10T10:00:00Z"),
    ): Path {
        Files.createDirectories(projectDir)
        val file = projectDir.resolve(name)
        Files.write(file, lines, StandardCharsets.UTF_8)
        Files.setLastModifiedTime(file, FileTime.from(modified))
        return file
    }

    @Test
    fun encodeCwdTurnsEveryNonAlphanumericCharacterIntoADash() {
        val path = tmp.resolve("my proj").resolve("a_b")
        val expected = path.toString()
            .map { if (it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9') it else '-' }
            .joinToString("")

        assertEquals(expected, TranscriptIndex.encodeCwd(path))
        // Both separators become '-', and so do the dot and the underscore.
        assertEquals("-a-b-c-d-e", TranscriptIndex.encodeCwd(Path.of("/a b/c_d.e")))
    }

    @Test
    fun listReturnsNewestFirstWithTheFirstTypedPromptAsTitle() {
        writeTranscript(
            "$OLDER_ID.jsonl",
            listOf(SIDECHAIN_PROMPT, PROMPT_HELLO, ANSWER_HI),
            modified = Instant.parse("2026-12-08T10:00:00Z"),
        )
        writeTranscript(
            "$NEWER_ID.jsonl",
            listOf(SECOND_PROMPT),
            modified = Instant.parse("2026-12-10T10:00:00Z"),
        )

        assertEquals(
            listOf(
                TranscriptSummary(NEWER_ID, "second chat", Instant.parse("2026-12-10T10:00:00Z")),
                TranscriptSummary(OLDER_ID, "hello there", Instant.parse("2026-12-08T10:00:00Z")),
            ),
            TranscriptIndex(claudeDir).list(cwd),
        )
    }

    @Test
    fun listSkipsNonUuidNamesAndTranscriptsWithoutAPrompt() {
        writeTranscript("notes.jsonl", listOf(PROMPT_HELLO))
        writeTranscript("$META_ID.jsonl", listOf(META_PROMPT, TAG_PROMPT, ANSWER_HI))
        writeTranscript("$OLDER_ID.jsonl", listOf(PROMPT_HELLO))

        assertEquals(listOf(OLDER_ID), TranscriptIndex(claudeDir).list(cwd).map { it.sessionId })
    }

    @Test
    fun titleComesFromTheFirstTextBlockOfAnArrayContent() {
        writeTranscript(
            "$OLDER_ID.jsonl",
            listOf(
                """{"type":"user","message":{"role":"user","content":[{"type":"image","source":{"type":"base64","data":"AAAA"}},{"type":"text","text":"from array"}]}}""",
            ),
        )

        assertEquals("from array", TranscriptIndex(claudeDir).list(cwd).single().title)
    }

    @Test
    fun titleSkipsSystemTextBlocksOfAnArrayContentAndUsesALaterTextBlock() {
        writeTranscript(
            "$OLDER_ID.jsonl",
            listOf(
                """{"type":"user","message":{"role":"user","content":[{"type":"text","text":"<ide_selection>x</ide_selection>"},{"type":"text","text":"Remova o Automatic"}]}}""",
            ),
        )

        assertEquals("Remova o Automatic", TranscriptIndex(claudeDir).list(cwd).single().title)
    }

    @Test
    fun titleCollapsesWhitespaceAndIsCutTo80CharactersWithAnEllipsis() {
        writeTranscript(
            "$OLDER_ID.jsonl",
            listOf(
                """{"type":"user","message":{"role":"user","content":"  alpha   beta\n\tgamma ${"x".repeat(100)}"}}""",
            ),
        )

        val title = TranscriptIndex(claudeDir).list(cwd).single().title
        // "alpha beta gamma " is 17 characters: 62 x's make the 79 kept characters, then the ellipsis.
        assertEquals("alpha beta gamma " + "x".repeat(62) + "…", title)
        assertEquals(TranscriptIndex.MAX_TITLE, title.length)
    }

    @Test
    fun slashCommandWithArgsIsTitledByItsCommandNameAndArgs() {
        writeTranscript("$OLDER_ID.jsonl", listOf(SLASH_COMMAND_PROMPT))

        assertEquals("/ks-codereview SGM 123 --target x", TranscriptIndex(claudeDir).list(cwd).single().title)
    }

    @Test
    fun slashCommandWithoutArgsIsTitledByItsCommandName() {
        writeTranscript("$OLDER_ID.jsonl", listOf(SLASH_COMMAND_NO_ARGS_PROMPT))

        assertEquals("/ks-codereview", TranscriptIndex(claudeDir).list(cwd).single().title)
    }

    @Test
    fun tagLikeTextIsUsedAsTitleWhenNoPromptIsFound() {
        writeTranscript(
            "$OLDER_ID.jsonl",
            listOf("""{"type":"user","message":{"role":"user","content":"<div>fix</div>"}}"""),
        )

        assertEquals("<div>fix</div>", TranscriptIndex(claudeDir).list(cwd).single().title)
    }

    @Test
    fun tagLikeTextIsNotUsedWhenAPromptExists() {
        writeTranscript(
            "$OLDER_ID.jsonl",
            listOf(
                """{"type":"user","message":{"role":"user","content":"<div>fix</div>"}}""",
                SECOND_PROMPT,
            ),
        )

        assertEquals("second chat", TranscriptIndex(claudeDir).list(cwd).single().title)
    }

    @Test
    fun systemTagTextIsNeverUsedAsFallbackTitle() {
        writeTranscript(
            "$OLDER_ID.jsonl",
            listOf("""{"type":"user","message":{"role":"user","content":"<system-reminder>x</system-reminder>"}}"""),
        )

        assertEquals(emptyList<TranscriptSummary>(), TranscriptIndex(claudeDir).list(cwd))
    }

    @Test
    fun missingProjectFolderGivesAnEmptyList() {
        assertEquals(emptyList<TranscriptSummary>(), TranscriptIndex(claudeDir).list(cwd))
    }

    @Test
    fun transcriptOfReturnsTheFileOfAnExistingUuidOnly() {
        val file = writeTranscript("$OLDER_ID.jsonl", listOf(PROMPT_HELLO))
        val index = TranscriptIndex(claudeDir)

        assertEquals(file, index.transcriptOf(cwd, OLDER_ID))
        assertNull(index.transcriptOf(cwd, META_ID))
        assertNull(index.transcriptOf(cwd, "../x"))
    }
}
