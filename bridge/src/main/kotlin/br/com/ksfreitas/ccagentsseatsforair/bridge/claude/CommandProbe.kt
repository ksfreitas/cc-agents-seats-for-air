package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import br.com.ksfreitas.ccagentsseatsforair.shared.ClaudeLocator
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val PROBE_TIMEOUT_SECONDS = 20L
private const val STOP_TIMEOUT_SECONDS = 3L

/** Asks claude for its slash commands and skills through the stream-json initialize control request. No model call is made. */
fun interface CommandProbe {
    /**
     * The `commands` array of the initialize response, or null when claude cannot run, fails or times out.
     * [userHome] locates the shared `~/.claude/settings.json` that an account with its own config folder gets, as in a chat session.
     */
    fun commands(claude: Path, configDir: String?, userHome: Path, cwd: Path): JsonArray?

    companion object {
        /** Runs the real claude binary; at most 20 s. */
        val DEFAULT: CommandProbe = CommandProbe { claude, configDir, userHome, cwd -> runProbe(claude, configDir, userHome, cwd) }

        /** Arguments of the probe: the stream-json flags plus the same shared-settings rule as a chat session. */
        fun probeArgs(configDir: String?, userHome: Path): List<String> =
            listOf("-p", "--input-format", "stream-json", "--output-format", "stream-json", "--verbose") +
                ClaudeCommand.userSettingsArgs(configDir, userHome)

        /** Extracts response.response.commands from one stdout line, or null when the line is not the matching control_response. */
        fun parseCommands(line: String, requestId: String): JsonArray? {
            // Cheap check first, so that unrelated stdout lines are not parsed.
            if (!line.contains("control_response")) return null
            val root = parseObject(line) ?: return null
            if (root.string("type") != "control_response") return null
            val response = root["response"] as? JsonObject ?: return null
            if (response.string("subtype") != "success") return null
            if (response.string("request_id") != requestId) return null
            val inner = response["response"] as? JsonObject ?: return null
            return inner["commands"] as? JsonArray
        }
    }
}

/** Starts claude, asks for its commands and stops it again. Returns null on any failure. */
private fun runProbe(claude: Path, configDir: String?, userHome: Path, cwd: Path): JsonArray? {
    val process = startClaude(claude, configDir, userHome, cwd) ?: return null
    try {
        return awaitCommands(process, "probe_" + UUID.randomUUID())
    } finally {
        stopProcess(process)
    }
}

/** Starts claude with the environment and shared settings of a session, in [cwd]; null when it cannot start. */
private fun startClaude(claude: Path, configDir: String?, userHome: Path, cwd: Path): Process? =
    try {
        val command = ClaudeLocator.command(claude, *CommandProbe.probeArgs(configDir, userHome).toTypedArray())
        val builder = ProcessBuilder(command).directory(cwd.toFile())
        builder.environment().clear()
        builder.environment().putAll(ClaudeLocator.environmentFor(configDir, System.getenv()))
        builder.start()
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

/** Sends the initialize request and waits up to 20 s for the matching response. */
private fun awaitCommands(process: Process, requestId: String): JsonArray? {
    try {
        // One short line fits in an empty pipe buffer, so this write does not block.
        process.outputStream.write((initializeLine(requestId) + "\n").toByteArray(Charsets.UTF_8))
        process.outputStream.flush()
    } catch (_: IOException) {
        return null
    }
    val result = CompletableFuture<JsonArray?>()
    startDaemon("claude-probe-stdout") { result.complete(readCommands(process, requestId)) }
    startDaemon("claude-probe-stderr") { drainStderr(process) }
    return try {
        result.get(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    } catch (_: TimeoutException) {
        null
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        null
    }
}

/** The commands of the first matching response on stdout, or null at end of stream. Stdout content is never logged. */
private fun readCommands(process: Process, requestId: String): JsonArray? =
    try {
        process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.firstNotNullOfOrNull { CommandProbe.parseCommands(it, requestId) }
        }
    } catch (_: IOException) {
        null
    }

/** Reads and discards stderr so that claude cannot block on a full pipe. Stderr content is never logged. */
private fun drainStderr(process: Process) {
    try {
        process.errorStream.copyTo(OutputStream.nullOutputStream())
    } catch (_: IOException) {
        // The pipe closed together with the process; there is nothing left to drain.
    }
}

/** Closes stdin, then destroys the process and its descendants: destroy, wait up to 3 s, then destroyForcibly. */
private fun stopProcess(process: Process) {
    runCatching { process.outputStream.close() }
    // Snapshot descendants before the parent exits; afterwards they are re-parented and not found.
    val children = process.toHandle().descendants().toList()
    children.forEach { it.destroy() }
    process.destroy()
    if (!process.waitFor(STOP_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        process.waitFor(STOP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }
    children.filter { it.isAlive }.forEach { it.destroyForcibly() }
}

/** Runs [body] on a daemon thread. */
private fun startDaemon(name: String, body: () -> Unit) {
    Thread({ body() }, name).apply {
        isDaemon = true
        start()
    }
}

/** The stream-json initialize control request, without a newline. */
private fun initializeLine(requestId: String): String =
    buildJsonObject {
        put("type", "control_request")
        put("request_id", requestId)
        put("request", buildJsonObject { put("subtype", "initialize") })
    }.toString()

/** The JSON object in [text], or null when [text] is not valid JSON or not an object. */
private fun parseObject(text: String): JsonObject? =
    try {
        Json.parseToJsonElement(text) as? JsonObject
    } catch (_: SerializationException) {
        null
    }

/** String value of a member, or null when it is missing or not a JSON string. */
private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
