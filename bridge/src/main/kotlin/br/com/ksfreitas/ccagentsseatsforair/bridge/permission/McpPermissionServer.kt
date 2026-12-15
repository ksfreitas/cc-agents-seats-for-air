package br.com.ksfreitas.ccagentsseatsforair.bridge.permission

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Local MCP server (JSON-RPC over HTTP) that exposes the `approve` permission tool to Claude Code.
 *
 * Binds to the loopback interface on an ephemeral port and requires a per-instance bearer token.
 * Each `tools/call` blocks its handler thread until [decider] returns.
 */
class McpPermissionServer(
    private val decider: (ApprovalRequest) -> ApprovalDecision,
    private val log: (String) -> Unit = {},
) : AutoCloseable {

    /** Bearer token for this instance. It goes into the MCP config file and is never logged. */
    val token: String = newToken()

    private val json: Json = Json
    private val threadCount = AtomicInteger(0)

    @Volatile
    private var boundPort: Int = 0

    @Volatile
    private var httpServer: HttpServer? = null

    @Volatile
    private var pool: ExecutorService? = null

    /** Port the server listens on. Throws [IllegalStateException] before [start]. */
    val port: Int
        get() {
            check(boundPort != 0) { "MCP permission server is not started" }
            return boundPort
        }

    /** Binds to the loopback interface on an ephemeral port and serves `/mcp`. */
    @Synchronized
    fun start() {
        check(httpServer == null) { "MCP permission server is already started" }
        val threads = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "mcp-perm-${threadCount.incrementAndGet()}").apply { isDaemon = true }
        }
        val http = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        http.executor = threads
        http.createContext(PATH) { exchange -> handle(exchange) }
        http.start()
        pool = threads
        boundPort = http.address.port
        httpServer = http
    }

    /** Endpoint URL for Claude Code. */
    fun url(): String = "http://127.0.0.1:$port$PATH"

    /**
     * Writes the `--mcp-config` JSON: this server with its bearer token, plus the converted Air servers.
     * Creates parent directories. On POSIX file systems the file is restricted to its owner.
     */
    fun writeMcpConfig(file: Path, airServers: JsonArray?) {
        val config = buildJsonObject {
            putJsonObject("mcpServers") {
                putJsonObject(SERVER_NAME) {
                    put("type", "http")
                    put("url", url())
                    putJsonObject("headers") { put("Authorization", "Bearer $token") }
                }
                for ((name, entry) in convertAirServers(airServers)) {
                    put(name, entry)
                }
            }
        }
        val text = config.toString()
        file.parent?.let { Files.createDirectories(it) }
        // Create the file empty and restrict it before the token is written into it.
        Files.writeString(file, "")
        restrictToOwner(file)
        Files.writeString(file, text)
    }

    @Synchronized
    override fun close() {
        val http = httpServer ?: return
        httpServer = null
        http.stop(0)
        pool?.shutdownNow()
        pool = null
    }

    private fun restrictToOwner(file: Path) {
        try {
            Files.setPosixFilePermissions(
                file,
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
            )
        } catch (e: UnsupportedOperationException) {
            // Not a POSIX file system (Windows): owner-only permission bits do not apply.
        }
    }

    private fun handle(exchange: HttpExchange) {
        if (exchange.requestMethod != "POST") {
            exchange.sendResponseHeaders(405, -1)
            return
        }
        if (!isAuthorized(exchange.requestHeaders.getFirst("Authorization"))) {
            exchange.sendResponseHeaders(401, -1)
            return
        }
        // Reject oversized bodies: first by the declared length, then by a bounded read.
        val declared = exchange.requestHeaders.getFirst("Content-Length")?.toLongOrNull()
        if (declared != null && declared > MAX_BODY_BYTES) {
            exchange.sendResponseHeaders(413, -1)
            return
        }
        val bytes = exchange.requestBody.readNBytes(MAX_BODY_BYTES + 1)
        if (bytes.size > MAX_BODY_BYTES) {
            exchange.sendResponseHeaders(413, -1)
            return
        }
        val text = bytes.toString(Charsets.UTF_8)
        val message = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonObject
        if (message == null) {
            exchange.sendResponseHeaders(400, -1)
            return
        }
        val response = process(message)
        if (response == null) {
            exchange.sendResponseHeaders(202, -1)
        } else {
            respondJson(exchange, response)
        }
    }

    private fun isAuthorized(header: String?): Boolean {
        if (header == null) return false
        val expected = "Bearer $token".toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(header.toByteArray(Charsets.UTF_8), expected)
    }

    /** Handles one JSON-RPC message. Returns null for notifications, which get no body. */
    private fun process(message: JsonObject): JsonObject? {
        val method = message["method"].asStringOrNull()
        log("mcp method=${method ?: "<none>"}")
        val id = message["id"] ?: return null
        val params = message["params"] as? JsonObject
        return try {
            rpcResult(id, dispatch(method, params))
        } catch (e: RpcError) {
            rpcError(id, e.code, e.message)
        } catch (e: Exception) {
            log("mcp handler failed: ${e.javaClass.simpleName}")
            rpcError(id, INTERNAL_ERROR, "Internal error")
        }
    }

    private fun dispatch(method: String?, params: JsonObject?): JsonElement = when (method) {
        "initialize" -> initializeResult(params)
        "ping" -> JsonObject(emptyMap())
        "tools/list" -> TOOLS_LIST
        "tools/call" -> callApprove(params)
        else -> throw RpcError(METHOD_NOT_FOUND, "Method not found")
    }

    private fun initializeResult(params: JsonObject?): JsonObject {
        val requested = params?.get("protocolVersion").asStringOrNull()
        val version = requested?.takeIf { it in SUPPORTED_PROTOCOLS } ?: FALLBACK_PROTOCOL
        return buildJsonObject {
            put("protocolVersion", version)
            putJsonObject("capabilities") { putJsonObject("tools") {} }
            putJsonObject("serverInfo") {
                put("name", SERVER_NAME)
                put("version", SERVER_VERSION)
            }
        }
    }

    /** Runs the decider for an `approve` call. Only the argument keys are logged. */
    private fun callApprove(params: JsonObject?): JsonObject {
        if (params?.get("name").asStringOrNull() != APPROVE_TOOL) {
            throw RpcError(INVALID_PARAMS, "Unknown tool")
        }
        val arguments = params?.get("arguments") as? JsonObject
        val keys = arguments?.keys?.sorted()?.joinToString(",") ?: "none"
        log("mcp tools/call $APPROVE_TOOL argument keys=$keys")
        val request = parseApprovalRequest(arguments)
        val decision = request?.let(decider) ?: ApprovalDecision.Deny("missing tool name")
        log("mcp approve decision=${if (decision is ApprovalDecision.Allow) "allow" else "deny"}")
        return buildJsonObject {
            putJsonArray("content") {
                addJsonObject {
                    put("type", "text")
                    put("text", decision.toToolText())
                }
            }
        }
    }

    private fun rpcResult(id: JsonElement, result: JsonElement): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("result", result)
    }

    private fun rpcError(id: JsonElement, code: Int, message: String): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        putJsonObject("error") {
            put("code", code)
            put("message", message)
        }
    }

    private fun respondJson(exchange: HttpExchange, body: JsonObject) {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.set("Content-Type", "application/json")
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    /** JSON-RPC error raised while handling a request; it becomes the "error" object of the response. */
    private class RpcError(val code: Int, override val message: String) : RuntimeException(message)

    companion object {
        const val SERVER_NAME = "cc-agents-seats-for-air"

        /** Names of this server: the current one and the one used by earlier releases. */
        private val OWN_SERVER_NAMES = setOf(SERVER_NAME, "air-claude-accounts")
        val SUPPORTED_PROTOCOLS = listOf("2025-11-25", "2025-06-18", "2025-03-26")

        private const val SERVER_VERSION = "0.1.0"
        private const val FALLBACK_PROTOCOL = "2025-06-18"
        private const val PATH = "/mcp"
        /**
         * Largest request body accepted: 16 MiB, so large tool inputs still reach the user.
         * Bigger bodies get HTTP 413.
         */
        private const val MAX_BODY_BYTES = 16 * 1024 * 1024
        private const val APPROVE_TOOL = "approve"
        private const val METHOD_NOT_FOUND = -32601
        private const val INVALID_PARAMS = -32602
        private const val INTERNAL_ERROR = -32603

        private val TOOLS_LIST: JsonObject = buildJsonObject {
            putJsonArray("tools") {
                addJsonObject {
                    put("name", APPROVE_TOOL)
                    put("description", "Asks the user in the IDE chat whether a tool call may run.")
                    putJsonObject("inputSchema") {
                        put("type", "object")
                        putJsonObject("properties") {
                            putJsonObject("tool_name") { put("type", "string") }
                            putJsonObject("input") { put("type", "object") }
                            putJsonObject("tool_use_id") { put("type", "string") }
                        }
                        putJsonArray("required") {
                            add(JsonPrimitive("tool_name"))
                            add(JsonPrimitive("input"))
                        }
                    }
                }
            }
        }

        /**
         * Converts ACP `session/new` mcpServers into the `mcpServers` map of Claude's --mcp-config.
         * Entries named after this server (current or earlier name) or without a name are skipped, and so are unknown transport types.
         */
        fun convertAirServers(airServers: JsonArray?): JsonObject {
            val converted = LinkedHashMap<String, JsonElement>()
            airServers?.forEach { element ->
                val server = element as? JsonObject ?: return@forEach
                val name = server["name"].asStringOrNull()
                if (name == null || name.isBlank() || name in OWN_SERVER_NAMES) return@forEach
                val type = server["type"].asStringOrNull() ?: "stdio"
                val entry = when (type) {
                    "stdio" -> stdioEntry(server)
                    "http", "sse" -> remoteEntry(type, server)
                    else -> null
                }
                if (entry != null) converted[name] = entry
            }
            return JsonObject(converted)
        }

        private fun stdioEntry(server: JsonObject): JsonObject? {
            val command = server["command"].asStringOrNull() ?: return null
            return buildJsonObject {
                put("command", command)
                put("args", server["args"] as? JsonArray ?: JsonArray(emptyList()))
                put("env", keyValueObject(server["env"] as? JsonArray))
            }
        }

        private fun remoteEntry(type: String, server: JsonObject): JsonObject? {
            val url = server["url"].asStringOrNull() ?: return null
            return buildJsonObject {
                put("type", type)
                put("url", url)
                put("headers", keyValueObject(server["headers"] as? JsonArray))
            }
        }

        /** Turns a `[{name, value}]` list into a JSON object. Malformed entries are skipped. */
        private fun keyValueObject(entries: JsonArray?): JsonObject = buildJsonObject {
            entries?.forEach { entry ->
                val item = entry as? JsonObject ?: return@forEach
                val key = item["name"].asStringOrNull() ?: return@forEach
                val value = item["value"].asStringOrNull() ?: return@forEach
                put(key, value)
            }
        }

        /** 32 random bytes as lowercase hex. */
        private fun newToken(): String {
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            return java.util.HexFormat.of().formatHex(bytes)
        }
    }
}
