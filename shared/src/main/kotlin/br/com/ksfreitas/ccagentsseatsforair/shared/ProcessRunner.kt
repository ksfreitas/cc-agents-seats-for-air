package br.com.ksfreitas.ccagentsseatsforair.shared

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** Outcome of [ProcessRunner.run]. */
data class ProcessResult(val exitCode: Int, val stdout: String, val stderr: String, val timedOut: Boolean)

/** Runs external commands with an explicit environment and a time limit. Output is never logged. */
object ProcessRunner {
    private const val READ_WAIT_MILLIS = 5_000L

    /**
     * Runs [command] with exactly [env] as its environment and waits up to [timeoutSeconds].
     * Returns the captured UTF-8 output. On timeout the process and its descendants are destroyed forcibly and the
     * result has timedOut=true and exitCode=-1. stdout and stderr are read on separate threads.
     */
    fun run(
        command: List<String>,
        env: Map<String, String>,
        workDir: Path? = null,
        timeoutSeconds: Long,
    ): ProcessResult {
        val builder = ProcessBuilder(command)
        builder.environment().clear()
        builder.environment().putAll(env)
        if (workDir != null) builder.directory(workDir.toFile())
        val process = builder.start()
        // Stdin is closed right away; the command never waits for input.
        process.outputStream.close()
        val stdout = StreamReader(process.inputStream)
        val stderr = StreamReader(process.errorStream)
        val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!finished) {
            // Take the children before killing the parent, because they are no longer
            // reachable from the parent once it is gone. Otherwise they keep the pipes open.
            val children = process.descendants().toList()
            children.forEach { it.destroyForcibly() }
            process.destroyForcibly()
            process.waitFor(5, TimeUnit.SECONDS)
            return ProcessResult(-1, stdout.text(), stderr.text(), timedOut = true)
        }
        return ProcessResult(process.exitValue(), stdout.text(), stderr.text(), timedOut = false)
    }

    /** Drains one stream on its own thread so a full pipe cannot block the process. */
    private class StreamReader(stream: InputStream) {
        private val buffer = ByteArrayOutputStream()
        private val thread = Thread {
            stream.use { input -> input.copyTo(buffer) }
        }

        init {
            thread.isDaemon = true
            thread.start()
        }

        fun text(): String {
            thread.join(READ_WAIT_MILLIS)
            return buffer.toString(StandardCharsets.UTF_8)
        }
    }
}
