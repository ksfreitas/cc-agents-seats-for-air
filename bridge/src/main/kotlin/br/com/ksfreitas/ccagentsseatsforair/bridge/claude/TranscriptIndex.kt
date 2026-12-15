package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.UncheckedIOException
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** One saved claude conversation of a project folder: its session id, a title and the time it last changed. */
data class TranscriptSummary(val sessionId: String, val title: String, val updatedAt: Instant)

/**
 * Lists the saved claude conversations (transcripts) of a working folder under the claude config folder [claudeDir]:
 * `<claudeDir>/projects/<encoded cwd>/<sessionId>.jsonl`. Only files named by a canonical UUID are listed. The title is
 * the last name given with /rename (the `custom-title` record, read from the end of the file, within
 * TranscriptIndex.CUSTOM_TITLE_TAIL_BYTES); without it, the first prompt the user typed, read from the head of the
 * file, or else the first text that starts with '<' and is no system or command tag; a transcript with neither is
 * skipped.
 * Nothing is logged and nothing is written.
 */
class TranscriptIndex(private val claudeDir: Path) {

    /** Saved conversations of [cwd], newest first. A missing or unreadable folder yields an empty list. */
    fun list(cwd: Path): List<TranscriptSummary> {
        val projectDir = projectDirOf(cwd)
        if (!Files.isDirectory(projectDir)) return emptyList()
        return transcriptFiles(projectDir)
            .mapNotNull { summaryOf(it) }
            .sortedWith(compareByDescending<TranscriptSummary> { it.updatedAt }.thenBy { it.sessionId })
    }

    /** The transcript file of [sessionId] for [cwd], or null when it does not exist or the id is not a canonical UUID. */
    fun transcriptOf(cwd: Path, sessionId: String): Path? {
        if (!isCanonicalUuid(sessionId)) return null
        val file = projectDirOf(cwd).resolve("$sessionId$TRANSCRIPT_SUFFIX")
        return if (Files.isRegularFile(file)) file else null
    }

    /**
     * Summary of the saved transcript of [sessionId] in the project folder of [cwd], or null when it has none or
     * no title.
     */
    fun summary(cwd: Path, sessionId: String): TranscriptSummary? = transcriptOf(cwd, sessionId)?.let { summaryOf(it) }

    /**
     * The name given with /rename to the saved transcript of [sessionId] in the project folder of [cwd], with
     * whitespace runs collapsed and cut to TranscriptIndex.MAX_TITLE characters. Null when the transcript has none,
     * when it is missing or unreadable, or when the id is not a canonical UUID.
     */
    fun customTitle(cwd: Path, sessionId: String): String? {
        val file = transcriptOf(cwd, sessionId) ?: return null
        return try {
            customTitleOf(file)
        } catch (_: IOException) {
            null
        } catch (_: UncheckedIOException) {
            null
        }
    }

    /**
     * True when a saved transcript of [sessionId], in any project folder of the claude folder, holds at least one
     * conversation line (type "user" or "assistant"). claude resumes only such a transcript: an id with no file, or a
     * file with only metadata lines, fails with "No conversation found". Unreadable files and ids that are not
     * canonical UUIDs yield false. The content of the lines is never logged or returned.
     */
    fun hasConversation(sessionId: String): Boolean {
        if (!isCanonicalUuid(sessionId)) return false
        val projects = claudeDir.resolve("projects")
        if (!Files.isDirectory(projects)) return false
        return try {
            Files.list(projects).use { entries ->
                entries
                    .filter { Files.isDirectory(it) }
                    .anyMatch { folder ->
                        val file = folder.resolve("$sessionId$TRANSCRIPT_SUFFIX")
                        Files.isRegularFile(file) && holdsConversation(file)
                    }
            }
        } catch (_: IOException) {
            false
        } catch (_: UncheckedIOException) {
            false
        }
    }

    /** The project folder of [cwd] under the projects folder of [claudeDir]. */
    private fun projectDirOf(cwd: Path): Path = claudeDir.resolve("projects").resolve(encodeCwd(cwd))

    companion object {
        /** Title length limit, in characters. */
        const val MAX_TITLE = 80

        /** Lines read at most from the head of a transcript to find its title. */
        const val MAX_TITLE_LINES = 400

        /**
         * Bytes read from the end of a transcript to find its last `custom-title` record, the name given with
         * /rename. claude rewrites that record near the end of the file.
         */
        const val CUSTOM_TITLE_TAIL_BYTES = 64 * 1024

        /** claude's folder name for [cwd]: every character other than A-Z, a-z and 0-9 becomes '-'. */
        fun encodeCwd(cwd: Path): String = cwd.toString().replace(NON_ALPHANUMERIC, "-")
    }
}

/** Every character that claude replaces with '-' in a project folder name. */
private val NON_ALPHANUMERIC = Regex("[^A-Za-z0-9]")

/** Runs of whitespace that a title collapses to one space. */
private val WHITESPACE = Regex("\\s+")

/** The command name of a slash command wrapper, read from its tag; the contents may span lines. */
private val COMMAND_NAME = Regex("<command-name>(.*?)</command-name>", RegexOption.DOT_MATCHES_ALL)

/** The arguments of a slash command wrapper, read from its tag; the contents may span lines. */
private val COMMAND_ARGS = Regex("<command-args>(.*?)</command-args>", RegexOption.DOT_MATCHES_ALL)

/** File name suffix of a transcript. */
private const val TRANSCRIPT_SUFFIX = ".jsonl"

/** The regular transcript files of [projectDir]; the files listed before a read error are kept. */
private fun transcriptFiles(projectDir: Path): List<Path> {
    val files = mutableListOf<Path>()
    try {
        Files.list(projectDir).use { entries ->
            entries.forEach { file ->
                if (isTranscript(file)) files.add(file)
            }
        }
    } catch (_: IOException) {
        // The folder could not be read completely: the files listed so far are kept.
    } catch (_: UncheckedIOException) {
        // The directory stream failed while iterating: the files listed so far are kept.
    }
    return files
}

/** True for a regular file named by a canonical UUID followed by ".jsonl". */
private fun isTranscript(file: Path): Boolean {
    val name = file.fileName?.toString() ?: return false
    if (!name.endsWith(TRANSCRIPT_SUFFIX)) return false
    return isCanonicalUuid(name.removeSuffix(TRANSCRIPT_SUFFIX)) && Files.isRegularFile(file)
}

/**
 * True when the transcript [file] holds at least one conversation line (type "user" or "assistant"). The file is read
 * as UTF-8 leniently: the InputStreamReader replaces malformed bytes instead of failing, so one invalid byte does not
 * hide a real conversation. An IOException or UncheckedIOException of the read gives false for this file only.
 */
private fun holdsConversation(file: Path): Boolean =
    try {
        BufferedReader(InputStreamReader(Files.newInputStream(file), StandardCharsets.UTF_8)).use { reader ->
            reader.lineSequence().any { line ->
                val type = parse(line)?.stringField("type")
                type == "user" || type == "assistant"
            }
        }
    } catch (_: IOException) {
        false
    } catch (_: UncheckedIOException) {
        false
    }

/**
 * True when [text] is a UUID in canonical form. The comparison is made in lower case, so an upper-case id is accepted.
 */
private fun isCanonicalUuid(text: String): Boolean =
    try {
        UUID.fromString(text).toString() == text.lowercase()
    } catch (_: IllegalArgumentException) {
        false
    }

/** The summary of one transcript file; null when it has no title or cannot be read. */
private fun summaryOf(file: Path): TranscriptSummary? {
    return try {
        val title = customTitleOf(file) ?: titleOf(file) ?: return null
        TranscriptSummary(
            sessionId = file.fileName.toString().removeSuffix(TRANSCRIPT_SUFFIX),
            title = title,
            updatedAt = Files.getLastModifiedTime(file).toInstant(),
        )
    } catch (_: IOException) {
        null
    } catch (_: UncheckedIOException) {
        null
    }
}

/**
 * The title of [file]: the first prompt the user typed, searched in at most TranscriptIndex.MAX_TITLE_LINES lines.
 * When no prompt is found there, the first fallback text (see [fallbackText]) is used instead. Whitespace runs are
 * collapsed and the result is cut to TranscriptIndex.MAX_TITLE characters. Null when there is neither.
 */
private fun titleOf(file: Path): String? {
    var fallback: String? = null
    val prompt = Files.newBufferedReader(file, StandardCharsets.UTF_8).use { reader ->
        var found: String? = null
        for (line in reader.lineSequence().take(TranscriptIndex.MAX_TITLE_LINES)) {
            val texts = userTextsOf(line)
            found = texts.firstNotNullOfOrNull { promptText(it) }
            if (found != null) break
            if (fallback == null) fallback = texts.firstNotNullOfOrNull { fallbackText(it) }
        }
        found
    }
    val title = prompt ?: fallback ?: return null
    return cut(WHITESPACE.replace(title, " ").trim())
}

/**
 * The name given with /rename in [file]: the title of its last `custom-title` record, searched in its last
 * TranscriptIndex.CUSTOM_TITLE_TAIL_BYTES bytes. The title is returned with whitespace runs collapsed and cut to
 * TranscriptIndex.MAX_TITLE characters. A blank title does not count. Null when there is none. An IOException of the
 * read propagates to the caller.
 */
private fun customTitleOf(file: Path): String? {
    val (startsInside, tail) = Files.newByteChannel(file).use { channel ->
        val size = channel.size()
        val start = maxOf(0L, size - TranscriptIndex.CUSTOM_TITLE_TAIL_BYTES)
        channel.position(start)
        val buffer = ByteBuffer.allocate((size - start).toInt())
        while (buffer.hasRemaining()) {
            if (channel.read(buffer) == -1) break
        }
        buffer.flip()
        (start > 0) to StandardCharsets.UTF_8.decode(buffer).toString()
    }
    // A tail that starts inside the file begins with a cut line: everything up to its first newline is dropped.
    val text = if (startsInside) tail.substringAfter('\n', "") else tail
    for (line in text.lines().asReversed()) {
        // Cheap filter: only the lines that name the record are parsed.
        if (!line.contains("custom-title")) continue
        val record = parse(line) ?: continue
        if (record.stringField("type") != "custom-title") continue
        val title = record.stringField("customTitle")?.trim()
        if (!title.isNullOrEmpty()) return cut(WHITESPACE.replace(title, " ").trim())
    }
    return null
}

/**
 * The texts that the user typed in a transcript line: the content of a user line that is neither a subagent line nor
 * a meta line. The content is a string or an array; in an array every text block is listed, in order, so blocks such
 * as "<ide_selection>" are listed too and are filtered by [promptText] and [fallbackText]. Empty for any other line.
 */
private fun userTextsOf(line: String): List<String> {
    val root = parse(line) ?: return emptyList()
    if (root.stringField("type") != "user") return emptyList()
    if (root.flagField("isSidechain") || root.flagField("isMeta")) return emptyList()
    val content = (root["message"] as? JsonObject)?.get("content") ?: return emptyList()
    return when (content) {
        is JsonPrimitive -> if (content.isString) listOf(content.content) else emptyList()
        is JsonArray -> content
            .filterIsInstance<JsonObject>()
            .filter { it.stringField("type") == "text" }
            .mapNotNull { it.stringField("text") }
        else -> emptyList()
    }
}

/**
 * The prompt that [text] stands for, or null when it is none: a slash command wrapper gives its command prompt (see
 * [commandPrompt]); any other text is the prompt when it is not blank and does not start with '<' once trimmed.
 */
private fun promptText(text: String): String? {
    commandPrompt(text)?.let { return it }
    val trimmed = text.trim()
    return if (trimmed.isNotEmpty() && !trimmed.startsWith('<')) text else null
}

/** Prefixes of system and command tags; text that starts with one of them is never a fallback title. */
private val SYSTEM_TAG_PREFIXES = listOf("<command-", "<local-command", "<system-reminder", "<ide_")

/**
 * The fallback title that [text] stands for, or null when it is none: a text that starts with '<' once trimmed but
 * is no system or command tag (see [SYSTEM_TAG_PREFIXES]), such as "<div>fix</div>". Used only when no prompt is
 * found (see [titleOf]).
 */
private fun fallbackText(text: String): String? {
    val trimmed = text.trim()
    if (!trimmed.startsWith('<')) return null
    if (SYSTEM_TAG_PREFIXES.any { trimmed.startsWith(it) }) return null
    return text
}

/**
 * The prompt that a slash command wrapper stands for: the command name, with "/" put in front when it has none,
 * followed by a space and the trimmed arguments when there are any. Null when [text] has no command-name tag, or
 * when the tag is blank. Claude saves a prompt that started with a slash command as
 * `<command-name>/NAME</command-name>`, optionally with a `<command-args>` tag.
 */
private fun commandPrompt(text: String): String? {
    val name = COMMAND_NAME.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val command = if (name.startsWith("/")) name else "/$name"
    val args = COMMAND_ARGS.find(text)?.groupValues?.get(1)?.trim().orEmpty()
    return if (args.isEmpty()) command else "$command $args"
}

/** [title] cut to TranscriptIndex.MAX_TITLE characters, the last one of them an ellipsis when it was longer. */
private fun cut(title: String): String =
    if (title.length <= TranscriptIndex.MAX_TITLE) title
    else title.take(TranscriptIndex.MAX_TITLE - 1) + "…"

/** Parses one line as a JSON object; null when it is not valid JSON or not an object. */
private fun parse(line: String): JsonObject? =
    try {
        Json.parseToJsonElement(line) as? JsonObject
    } catch (_: Exception) {
        null
    }

/** String value of [key], or null when it is missing, null or not a string. */
private fun JsonObject.stringField(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

/** True when [key] holds the JSON boolean true. */
private fun JsonObject.flagField(key: String): Boolean =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true
