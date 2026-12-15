package br.com.ksfreitas.ccagentsseatsforair.bridge.acp

import java.io.BufferedReader
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.PrintStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * JSON-RPC 2.0 connection over newline-delimited streams (ACP transport).
 *
 * Reading happens on a dedicated thread. Requests from the peer run on a daemon handler pool;
 * notifications run one at a time, in arrival order, on a separate daemon thread. Every outgoing
 * message is written as one line under a lock.
 */
class AcpConnection(
    private val input: InputStream,
    private val output: OutputStream,
    private val log: (String) -> Unit = {},
) {
    private val json: Json = Json
    private val writeLock = Any()
    private val logLock = Any()
    private val requestHandlers = ConcurrentHashMap<String, (JsonObject?) -> JsonElement>()
    private val notificationHandlers = ConcurrentHashMap<String, (JsonObject?) -> Unit>()
    private val pending = ConcurrentHashMap<Long, CompletableFuture<JsonElement>>()
    private val nextId = AtomicLong(1)
    private val closed = AtomicBoolean(false)
    private val finished = AtomicBoolean(false)
    private val handlerCount = AtomicInteger(1)
    private val pool: ExecutorService = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "acp-handler-${handlerCount.getAndIncrement()}").apply { isDaemon = true }
    }

    /** Runs peer notifications one at a time, in arrival order, so a cancel cannot overtake earlier ones. */
    private val notificationPool: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "acp-notification").apply { isDaemon = true }
    }

    @Volatile
    private var onCloseCallback: () -> Unit = {}

    /** Registers a request handler; its return value becomes "result". */
    fun onRequest(method: String, handler: (JsonObject?) -> JsonElement) {
        requestHandlers[method] = handler
    }

    /** Registers a notification handler. Unknown notifications are only logged. */
    fun onNotification(method: String, handler: (JsonObject?) -> Unit) {
        notificationHandlers[method] = handler
    }

    /** Starts the reader thread. [onClose] runs once when input reaches EOF or fails. */
    fun start(onClose: () -> Unit = {}) {
        onCloseCallback = onClose
        val reader = Thread({ readLoop() }, "acp-reader")
        reader.isDaemon = false
        reader.start()
    }

    /** Sends a notification. Throws [IOException] if the output cannot be written. */
    fun sendNotification(method: String, params: JsonObject) {
        write(
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", method)
                put("params", params)
            },
        )
    }

    /** Sends a request. The future completes with the peer's result, or fails with [AcpError]. */
    fun sendRequest(method: String, params: JsonObject): CompletableFuture<JsonElement> {
        val id = nextId.getAndIncrement()
        val future = CompletableFuture<JsonElement>()
        // Register before checking [closed]: finish() fails everything registered before it runs.
        pending[id] = future
        if (closed.get()) {
            pending.remove(id)
            future.completeExceptionally(closedError())
            return future
        }
        try {
            write(
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", id)
                    put("method", method)
                    put("params", params)
                },
            )
        } catch (e: IOException) {
            pending.remove(id)
            future.completeExceptionally(AcpError(AcpErrorCodes.INTERNAL_ERROR, "write failed: ${e.message}"))
            // Output is unusable, so requests already waiting for a reply cannot be answered either.
            failPending()
        }
        return future
    }

    /** Stops the handler pools, fails pending requests and closes the streams unless they are System.in/out. */
    fun close() {
        closed.set(true)
        pool.shutdownNow()
        notificationPool.shutdownNow()
        failPending()
        if (input !== System.`in`) closeQuietly(input)
        if (output !== System.out) closeQuietly(output)
        finish()
    }

    private fun readLoop() {
        val reader = BufferedReader(InputStreamReader(input, Charsets.UTF_8))
        try {
            while (!closed.get()) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                try {
                    handleLine(line)
                } catch (e: RuntimeException) {
                    logLine("failed to dispatch line: ${e.javaClass.simpleName}")
                }
            }
        } catch (e: IOException) {
            if (!closed.get()) logLine("read failed: ${e.javaClass.simpleName}")
        } finally {
            finish()
        }
    }

    private fun handleLine(line: String) {
        val element = try {
            json.parseToJsonElement(line)
        } catch (e: Exception) {
            logLine("invalid JSON received")
            writeReply(buildErrorMessage(JsonNull, AcpErrorCodes.PARSE_ERROR, "Parse error", null))
            return
        }
        if (element !is JsonObject) {
            writeReply(buildErrorMessage(JsonNull, AcpErrorCodes.INVALID_REQUEST, "Invalid Request", null))
            return
        }
        val method = (element["method"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val id = element["id"]
        val params = element["params"] as? JsonObject
        when {
            method != null && id != null -> pool.execute { handleRequest(id, method, params) }
            method != null -> notificationPool.execute { handleNotification(method, params) }
            id != null && (element.containsKey("result") || element.containsKey("error")) ->
                handleResponse(id, element)
            else -> writeReply(buildErrorMessage(id ?: JsonNull, AcpErrorCodes.INVALID_REQUEST, "Invalid Request", null))
        }
    }

    private fun handleRequest(id: JsonElement, method: String, params: JsonObject?) {
        val handler = requestHandlers[method]
        val reply = try {
            if (handler == null) {
                buildErrorMessage(id, AcpErrorCodes.METHOD_NOT_FOUND, "Method not found: $method", null)
            } else {
                buildResultMessage(id, handler(params))
            }
        } catch (e: AcpError) {
            buildErrorMessage(id, e.code, e.message, e.data)
        } catch (e: Throwable) {
            logLine("handler for $method failed: ${e.javaClass.simpleName}")
            buildErrorMessage(id, AcpErrorCodes.INTERNAL_ERROR, e.message ?: e.toString(), null)
        }
        writeReply(reply)
    }

    private fun handleNotification(method: String, params: JsonObject?) {
        val handler = notificationHandlers[method]
        if (handler == null) {
            logLine("ignored notification: $method")
            return
        }
        try {
            handler(params)
        } catch (e: Throwable) {
            logLine("notification $method failed: ${e.javaClass.simpleName}")
        }
    }

    private fun handleResponse(id: JsonElement, response: JsonObject) {
        val key = (id as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
        val future = key?.let { pending.remove(it) }
        if (future == null) {
            logLine("ignored response with unknown id: $id")
            return
        }
        if (response.containsKey("error")) {
            future.completeExceptionally(toAcpError(response.getValue("error")))
        } else {
            future.complete(response.getValue("result"))
        }
    }

    private fun toAcpError(error: JsonElement): AcpError {
        val obj = error as? JsonObject ?: return AcpError(AcpErrorCodes.INTERNAL_ERROR, error.toString())
        val code = (obj["code"] as? JsonPrimitive)?.intOrNull ?: AcpErrorCodes.INTERNAL_ERROR
        val message = (obj["message"] as? JsonPrimitive)?.contentOrNull ?: "Unknown error"
        val data = obj["data"]?.takeUnless { it is JsonNull }
        return AcpError(code, message, data)
    }

    /** Runs the one-time shutdown: fails pending requests, stops the pool, and notifies [onCloseCallback]. */
    private fun finish() {
        closed.set(true)
        failPending()
        pool.shutdown()
        notificationPool.shutdown()
        if (finished.compareAndSet(false, true)) {
            try {
                onCloseCallback()
            } catch (e: RuntimeException) {
                logLine("onClose failed: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun failPending() {
        for (id in pending.keys.toList()) {
            pending.remove(id)?.completeExceptionally(closedError())
        }
    }

    private fun closedError(): AcpError = AcpError(AcpErrorCodes.INTERNAL_ERROR, "connection closed")

    private fun writeReply(message: JsonObject) {
        try {
            write(message)
        } catch (e: IOException) {
            logLine("reply write failed: ${e.javaClass.simpleName}")
            failPending()
        }
    }

    private fun write(message: JsonObject) {
        val bytes = (json.encodeToString(JsonElement.serializer(), message) + "\n").toByteArray(Charsets.UTF_8)
        synchronized(writeLock) {
            output.write(bytes)
            output.flush()
            // PrintStream never throws IOException; it only records the failure for checkError().
            if (output is PrintStream && output.checkError()) throw IOException("stdout write failed")
        }
    }

    private fun closeQuietly(resource: Closeable) {
        try {
            resource.close()
        } catch (e: IOException) {
            logLine("close failed: ${e.javaClass.simpleName}")
        }
    }

    private fun logLine(message: String) {
        synchronized(logLock) {
            log(message)
        }
    }

    private fun buildResultMessage(id: JsonElement, result: JsonElement): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("result", result)
    }

    private fun buildErrorMessage(id: JsonElement, code: Int, message: String, data: JsonElement?): JsonObject =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put(
                "error",
                buildJsonObject {
                    put("code", code)
                    put("message", message)
                    if (data != null) put("data", data)
                },
            )
        }
}
