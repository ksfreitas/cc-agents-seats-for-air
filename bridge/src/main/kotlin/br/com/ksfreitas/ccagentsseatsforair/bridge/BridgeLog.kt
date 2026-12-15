package br.com.ksfreitas.ccagentsseatsforair.bridge

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.Instant

/**
 * Appends diagnostics to [file] and to stderr. stdout is never used: it carries ACP.
 * Secrets are redacted before writing, and logging never throws.
 */
class BridgeLog(private val file: Path) {
    private val lock = Any()

    /** Logs an informational message. */
    fun info(message: String) {
        write(redact(message))
    }

    /** Logs [message] and, when given, the exception type and the first 10 stack frames of [t]. */
    fun error(message: String, t: Throwable? = null) {
        val text = buildString {
            append(message)
            if (t != null) {
                append('\n').append(t.toString())
                t.stackTrace.take(MAX_FRAMES).forEach { append("\n\tat ").append(it) }
            }
        }
        write(redact(text))
    }

    private fun write(text: String) {
        val bytes = "${Instant.now()} [${Thread.currentThread().name}] $text\n".toByteArray(Charsets.UTF_8)
        synchronized(lock) {
            try {
                rotateIfNeeded()
                file.toAbsolutePath().parent?.let { Files.createDirectories(it) }
                Files.write(file, bytes, StandardOpenOption.CREATE, StandardOpenOption.APPEND)
            } catch (_: Exception) {
                // Logging must not break the bridge; the stderr copy below is still written.
            }
            try {
                System.err.write(bytes, 0, bytes.size)
                System.err.flush()
            } catch (_: Exception) {
                // Ignored for the same reason.
            }
        }
    }

    /** Moves the file to "<name>.1" (replacing it) once it grows past [MAX_BYTES]. */
    private fun rotateIfNeeded() {
        if (Files.exists(file) && Files.size(file) > MAX_BYTES) {
            val backup = file.resolveSibling("${file.fileName}.1")
            Files.move(file, backup, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        private const val MAX_BYTES = 5L * 1024 * 1024
        private const val MAX_FRAMES = 10
        private val BEARER = Regex("""(?i)(\bBearer\s+)[^\s"',;]+""")
        private val ANTHROPIC_KEY = Regex("""sk-ant-[A-Za-z0-9_-]+""")
        private val HEX_TOKEN = Regex("""(?<![0-9a-fA-F])[0-9a-fA-F]{64}(?![0-9a-fA-F])""")

        /** Replaces bearer tokens, 64-character hex tokens and Anthropic keys with "***" placeholders. */
        fun redact(text: String): String =
            text.replace(BEARER, $$"$1***")
                .replace(ANTHROPIC_KEY, "sk-ant-***")
                .replace(HEX_TOKEN, "***")
    }
}
