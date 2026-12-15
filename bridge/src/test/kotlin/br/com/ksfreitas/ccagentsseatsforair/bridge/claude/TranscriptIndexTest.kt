package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Instant
import java.util.UUID
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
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

/** A `custom-title` record, written by claude when the user renames the chat with /rename. */
private fun customTitleLine(title: String): String =
    """{"type":"custom-title","customTitle":${JsonPrimitive(title)},"sessionId":"x"}"""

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

    @Test
    fun customTitleOverridesTheFirstPromptAsTitle() {
        writeTranscript("$OLDER_ID.jsonl", listOf(PROMPT_HELLO, customTitleLine("Renamed")))

        assertEquals("Renamed", TranscriptIndex(claudeDir).list(cwd).single().title)
    }

    @Test
    fun theLastCustomTitleWins() {
        writeTranscript("$OLDER_ID.jsonl", listOf(PROMPT_HELLO, customTitleLine("First"), customTitleLine("Second")))

        assertEquals("Second", TranscriptIndex(claudeDir).list(cwd).single().title)
    }

    @Test
    fun customTitleIsFoundAtTheEndOfALargeTranscript() {
        // Far more than MAX_TITLE_LINES lines and CUSTOM_TITLE_TAIL_BYTES bytes separate the prompt from the title.
        val padding = "x".repeat(200)
        val answers = List(600) {
            """{"type":"assistant","message":{"role":"assistant","content":[{"type":"text","text":"$padding"}]}}"""
        }
        writeTranscript(
            "$OLDER_ID.jsonl",
            buildList {
                add(PROMPT_HELLO)
                addAll(answers)
                add(customTitleLine("Renamed late"))
            },
        )

        assertEquals("Renamed late", TranscriptIndex(claudeDir).list(cwd).single().title)
    }

    @Test
    fun customTitleOlderThanTheTailFallsBackToTheFirstPrompt() {
        // More than CUSTOM_TITLE_TAIL_BYTES of lines follow the record, so the record is outside the window read.
        val padding = "x".repeat(200)
        val answers = List(600) {
            """{"type":"assistant","message":{"role":"assistant","content":[{"type":"text","text":"$padding"}]}}"""
        }
        writeTranscript("$OLDER_ID.jsonl", listOf(PROMPT_HELLO, customTitleLine("Renamed early")) + answers)

        assertEquals("hello there", TranscriptIndex(claudeDir).list(cwd).single().title)
    }

    @Test
    fun multibyteCharacterAtTheCutStartDoesNotBreakTheTitle() {
        val title = "Renomeado: café, ação e €uro"
        val euros = "€".repeat(40)
        val titleLine = customTitleLine(title)
        // Each written line ends with the line separator, so a line takes its UTF-8 size plus that separator.
        val separator = System.lineSeparator().length
        fun sizeOf(line: String): Int = line.toByteArray(StandardCharsets.UTF_8).size + separator
        // The window starts one byte into the first '€' of the euro line, which cuts that character in two.
        val fillerSize = TranscriptIndex.CUSTOM_TITLE_TAIL_BYTES + 1 - sizeOf(euros) - sizeOf(titleLine)
        val filler = "x".repeat(fillerSize - separator)
        writeTranscript("$OLDER_ID.jsonl", listOf(PROMPT_HELLO, euros, filler, titleLine))

        assertEquals(title, TranscriptIndex(claudeDir).list(cwd).single().title)
    }

    @Test
    fun blankCustomTitleFallsBackToTheFirstPrompt() {
        writeTranscript("$OLDER_ID.jsonl", listOf(PROMPT_HELLO, customTitleLine("   ")))

        assertEquals("hello there", TranscriptIndex(claudeDir).list(cwd).single().title)
    }

    @Test
    fun blankLastCustomTitleKeepsAnEarlierNonBlankOne() {
        writeTranscript("$OLDER_ID.jsonl", listOf(PROMPT_HELLO, customTitleLine("First"), customTitleLine("   ")))

        assertEquals("First", TranscriptIndex(claudeDir).list(cwd).single().title)
    }

    @Test
    fun userPromptAndMalformedLinesMentioningCustomTitleAreNotTaken() {
        writeTranscript(
            "$OLDER_ID.jsonl",
            listOf(
                PROMPT_HELLO,
                """{"type":"user","message":{"role":"user","content":"the custom-title record"}}""",
                """{"type":"custom-title","customTitle":"Broken",""",
                ANSWER_HI,
            ),
        )
        val index = TranscriptIndex(claudeDir)

        assertEquals("hello there", index.list(cwd).single().title)
        assertNull(index.customTitle(cwd, OLDER_ID))
    }

    @Test
    fun customTitleIsCollapsedAndCutTo80Characters() {
        writeTranscript("$OLDER_ID.jsonl", listOf(customTitleLine("alpha\n  beta\tgamma ${"x".repeat(100)}")))

        val title = TranscriptIndex(claudeDir).list(cwd).single().title
        // "alpha beta gamma " is 17 characters: 62 x's make the 79 kept characters, then the ellipsis.
        assertEquals("alpha beta gamma " + "x".repeat(62) + "…", title)
        assertEquals(TranscriptIndex.MAX_TITLE, title.length)
    }

    @Test
    fun transcriptWithOnlyACustomTitleIsListed() {
        writeTranscript("$OLDER_ID.jsonl", listOf(customTitleLine("Only a rename")))

        assertEquals("Only a rename", TranscriptIndex(claudeDir).list(cwd).single().title)
    }

    @Test
    fun summaryUsesTheCustomTitle() {
        writeTranscript("$OLDER_ID.jsonl", listOf(PROMPT_HELLO, customTitleLine("Renamed")))

        assertEquals("Renamed", TranscriptIndex(claudeDir).summary(cwd, OLDER_ID)?.title)
    }

    @Test
    fun customTitleIsGivenOnlyForATranscriptThatHasOne() {
        writeTranscript("$OLDER_ID.jsonl", listOf(PROMPT_HELLO, customTitleLine("Renamed")))
        writeTranscript("$NEWER_ID.jsonl", listOf(PROMPT_HELLO))
        val index = TranscriptIndex(claudeDir)

        assertEquals("Renamed", index.customTitle(cwd, OLDER_ID))
        assertNull(index.customTitle(cwd, NEWER_ID))
        assertNull(index.customTitle(cwd, META_ID))
        assertNull(index.customTitle(cwd, "../x"))
    }

    @Test
    fun hasConversationIsFalseWhenTheIdHasNoFile() {
        writeTranscript("${UUID.randomUUID()}.jsonl", listOf(PROMPT_HELLO))

        assertFalse(TranscriptIndex(claudeDir).hasConversation(UUID.randomUUID().toString()))
    }

    @Test
    fun hasConversationIsFalseForANonCanonicalId() {
        writeTranscript("not-a-uuid.jsonl", listOf(PROMPT_HELLO))

        assertFalse(TranscriptIndex(claudeDir).hasConversation("not-a-uuid"))
    }

    @Test
    fun hasConversationIsFalseForAnEmptyTranscript() {
        val id = UUID.randomUUID().toString()
        writeTranscript("$id.jsonl", emptyList())

        assertFalse(TranscriptIndex(claudeDir).hasConversation(id))
    }

    @Test
    fun hasConversationIsFalseForATranscriptWithOnlyMetadataLines() {
        val id = UUID.randomUUID().toString()
        writeTranscript("$id.jsonl", listOf("""{"type":"summary","summary":"x"}""", "this is not json"))

        assertFalse(TranscriptIndex(claudeDir).hasConversation(id))
    }

    @Test
    fun hasConversationIsTrueForAUserLine() {
        val id = UUID.randomUUID().toString()
        writeTranscript("$id.jsonl", listOf("""{"type":"user","message":{"role":"user","content":"hi"}}"""))

        assertTrue(TranscriptIndex(claudeDir).hasConversation(id))
    }

    @Test
    fun hasConversationIsTrueForAnAssistantLineInAnyProjectFolder() {
        val id = UUID.randomUUID().toString()
        // A folder name that the encoded cwd of the other tests never gives.
        val folder = claudeDir.resolve("projects").resolve("other-folder")
        Files.createDirectories(folder)
        Files.write(
            folder.resolve("$id.jsonl"),
            listOf("""{"type":"assistant","message":{"role":"assistant","content":[]}}"""),
            StandardCharsets.UTF_8,
        )

        assertTrue(TranscriptIndex(claudeDir).hasConversation(id))
    }

    @Test
    fun hasConversationIgnoresAnInvalidUtf8ByteBeforeAConversationLine() {
        val id = UUID.randomUUID().toString()
        val folder = claudeDir.resolve("projects").resolve("other-folder")
        Files.createDirectories(folder)
        // The 0xE9 byte is a Latin-1 'é' on its own, which is not valid UTF-8.
        val bytes = """{"type":"summary","summary":"caf""".toByteArray(StandardCharsets.UTF_8) +
            byteArrayOf(0xE9.toByte()) +
            """"}""".toByteArray(StandardCharsets.UTF_8) +
            "\n".toByteArray(StandardCharsets.UTF_8) +
            """{"type":"user","message":{"role":"user","content":"hi"}}""".toByteArray(StandardCharsets.UTF_8)
        Files.write(folder.resolve("$id.jsonl"), bytes)

        assertTrue(TranscriptIndex(claudeDir).hasConversation(id))
    }

    @Test
    fun hasConversationFindsTheConversationInAnotherFolderWhenOneFileIsNotReadable() {
        val id = UUID.randomUUID().toString()
        val metadataFolder = claudeDir.resolve("projects").resolve("a-folder")
        val conversationFolder = claudeDir.resolve("projects").resolve("b-folder")
        Files.createDirectories(metadataFolder)
        Files.createDirectories(conversationFolder)
        Files.write(
            metadataFolder.resolve("$id.jsonl"),
            listOf("""{"type":"summary","summary":"x"}"""),
            StandardCharsets.UTF_8,
        )
        Files.write(
            conversationFolder.resolve("$id.jsonl"),
            listOf("""{"type":"user","message":{"role":"user","content":"hi"}}"""),
            StandardCharsets.UTF_8,
        )

        assertTrue(TranscriptIndex(claudeDir).hasConversation(id))
    }
}
