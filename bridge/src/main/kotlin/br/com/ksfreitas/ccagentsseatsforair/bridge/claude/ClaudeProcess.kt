package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock

/** Abstraction over the claude child process so sessions can be tested with fakes. */
interface ClaudeRunner {
    /**
     * Starts the process. [onLine] receives each stdout line (UTF-8) on a reader thread, in order.
     * [onExit] is called once with the exit code and the last 20 stderr lines, after stdout is fully read.
     */
    fun start(onLine: (String) -> Unit, onExit: (exitCode: Int, stderrTail: List<String>) -> Unit)

    /** Writes [line] plus "\n" (UTF-8) to stdin and flushes. Throws [IllegalStateException] if not alive. Thread-safe. */
    fun writeLine(line: String)

    /**
     * Like [writeLine], but reports the outcome: true when the line was written, false when the process is not
     * running or its stdin is closed. Never throws. Thread-safe.
     */
    fun sendLine(line: String): Boolean

    /** Terminates the process and its descendants: destroy, wait up to 3 s, then destroyForcibly. Idempotent. */
    fun stop()

    /** True while the child process is running. */
    val isAlive: Boolean
}

/** Creates a [ClaudeRunner] for a launch description. */
fun interface ClaudeRunnerFactory {
    fun create(launch: ClaudeLaunch): ClaudeRunner
}

/**
 * Runs `claude -p` as a child process speaking stream-json over stdin and stdout.
 * Never logs the environment, command arguments or stderr content.
 */
class ClaudeProcess(
    private val launch: ClaudeLaunch,
    private val log: (String) -> Unit = {},
) : ClaudeRunner {

    @Volatile
    private var process: Process? = null

    // Guards the stdin writer and serializes writeLine calls.
    private val writeLock = ReentrantLock()
    private var stdin: BufferedWriter? = null

    private val stderrCount = AtomicInteger(0)
    private val stderrTail = ConcurrentLinkedDeque<String>()

    override fun start(onLine: (String) -> Unit, onExit: (exitCode: Int, stderrTail: List<String>) -> Unit) {
        check(process == null) { "claude process already started" }
        val builder = ProcessBuilder(launch.command).directory(launch.workDir.toFile())
        builder.environment().clear()
        builder.environment().putAll(launch.env)
        val p = builder.start()

        writeLock.lock()
        try {
            stdin = p.outputStream.bufferedWriter(Charsets.UTF_8)
            process = p
        } finally {
            writeLock.unlock()
        }
        log("claude started pid=${p.pid()}")

        val stderrReader = Thread({ drainStderr(p) }, "claude-stderr")
        val stdoutReader = Thread({ readStdout(p, stderrReader, onLine, onExit) }, "claude-stdout")
        stderrReader.isDaemon = true
        stdoutReader.isDaemon = true
        stderrReader.start()
        stdoutReader.start()
    }

    override fun writeLine(line: String) {
        writeLock.lock()
        try {
            val p = process
            val writer = stdin
            if (p == null || writer == null || !p.isAlive) {
                throw IllegalStateException("claude process is not running")
            }
            try {
                writer.write(line)
                writer.write("\n")
                writer.flush()
            } catch (e: IOException) {
                throw IllegalStateException("claude stdin is closed", e)
            }
        } finally {
            writeLock.unlock()
        }
    }

    override fun sendLine(line: String): Boolean =
        try {
            writeLine(line)
            true
        } catch (e: IllegalStateException) {
            false
        }

    override val isAlive: Boolean
        get() = process?.isAlive == true

    override fun stop() {
        val p = process ?: return
        // Snapshot descendants before the parent exits; afterwards they are re-parented and not found.
        val children = p.toHandle().descendants().toList()
        children.forEach { it.destroy() }
        p.destroy()
        if (!p.waitFor(STOP_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            p.destroyForcibly()
            p.waitFor(STOP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        }
        children.filter { it.isAlive }.forEach { it.destroyForcibly() }
        // Close stdin after the process is gone; taking the write lock waits for any writer in progress.
        writeLock.lock()
        try {
            stdin?.let { writer -> runCatching { writer.close() } }
        } finally {
            writeLock.unlock()
        }
    }

    /** Keeps the last 20 stderr lines and counts all of them. Content is never logged. */
    private fun drainStderr(p: Process) {
        try {
            p.errorStream.bufferedReader(Charsets.UTF_8).forEachLine { line ->
                stderrCount.incrementAndGet()
                stderrTail.addLast(line)
                while (stderrTail.size > STDERR_TAIL_LINES) stderrTail.pollFirst()
            }
        } catch (e: IOException) {
            log("stderr read failed: ${e.javaClass.simpleName}")
        }
    }

    /** Reads stdout until EOF, then waits for the exit code and reports it exactly once. */
    private fun readStdout(
        p: Process,
        stderrReader: Thread,
        onLine: (String) -> Unit,
        onExit: (Int, List<String>) -> Unit,
    ) {
        val reader = p.inputStream.bufferedReader(Charsets.UTF_8)
        while (true) {
            val line = readNextLine(reader) ?: break
            try {
                onLine(line)
            } catch (e: Exception) {
                log("onLine failed: ${e.javaClass.simpleName}")
            }
        }
        val exitCode = p.waitFor()
        // Stderr can still be draining after exit; wait briefly so the tail is complete.
        stderrReader.join(STDERR_DRAIN_MILLIS)
        log("stderr line count=${stderrCount.get()}")
        log("claude exited code=$exitCode")
        try {
            onExit(exitCode, stderrTail.toList())
        } catch (e: Exception) {
            log("onExit failed: ${e.javaClass.simpleName}")
        }
    }

    /** Returns the next stdout line, or null at EOF or on a read failure. */
    private fun readNextLine(reader: BufferedReader): String? =
        try {
            reader.readLine()
        } catch (e: IOException) {
            log("stdout read failed: ${e.javaClass.simpleName}")
            null
        }

    companion object {
        private const val STDERR_TAIL_LINES = 20
        private const val STDERR_DRAIN_MILLIS = 2_000L
        private const val STOP_TIMEOUT_SECONDS = 3L

        /** Factory of real `claude` processes, one per runner, that report through [log]. */
        fun factory(log: (String) -> Unit): ClaudeRunnerFactory = ClaudeRunnerFactory { ClaudeProcess(it, log) }

        /** Factory for tests: real `claude` processes with no logging. */
        val DEFAULT_FACTORY: ClaudeRunnerFactory = factory {}
    }
}
