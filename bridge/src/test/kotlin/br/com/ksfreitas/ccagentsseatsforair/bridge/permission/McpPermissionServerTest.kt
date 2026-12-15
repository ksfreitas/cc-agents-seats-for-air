package br.com.ksfreitas.ccagentsseatsforair.bridge.permission

import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class McpPermissionServerTest {

    private val client: HttpClient = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()
    private val received = CopyOnWriteArrayList<ApprovalRequest>()

    @Volatile
    private var decision: (ApprovalRequest) -> ApprovalDecision = { ApprovalDecision.Allow(it.input) }

    private lateinit var server: McpPermissionServer

    @TempDir
    lateinit var tempDir: Path

    @BeforeEach
    fun setUp() {
        server = McpPermissionServer(decider = { request ->
            received += request
            decision(request)
        })
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.close()
    }

    @Test
    fun rejectsRequestWithoutToken() {
        val response = post(rpcBody("ping"), authorization = null)

        assertEquals(401, response.statusCode())
    }

    @Test
    fun rejectsWrongToken() {
        val response = post(rpcBody("ping"), authorization = "Bearer not-the-token")

        assertEquals(401, response.statusCode())
    }

    @Test
    fun unauthorizedApproveNeverReachesDecider() {
        val call = approveCall(buildJsonObject { put("tool_name", "Bash") })

        val wrongToken = post(call, authorization = "Bearer not-the-token")
        val noHeader = post(call, authorization = null)

        assertEquals(401, wrongToken.statusCode())
        assertEquals(401, noHeader.statusCode())
        assertEquals(0, received.size)
    }

    @Test
    fun oversizedBodyIsRejectedWith413() {
        val uri = URI.create(server.url())
        // One byte over the 16 MiB cap. Headers only, no body: the server answers 413 from
        // Content-Length alone, so nothing is uploaded.
        val declaredLength = 16 * 1024 * 1024 + 1
        val head = "POST /mcp HTTP/1.1\r\n" +
            "Host: 127.0.0.1\r\n" +
            "Authorization: Bearer ${server.token}\r\n" +
            "Content-Type: application/json\r\n" +
            "Content-Length: $declaredLength\r\n" +
            "Connection: close\r\n" +
            "\r\n"

        Socket(uri.host, uri.port).use { socket ->
            socket.soTimeout = 5000
            val out = socket.getOutputStream()
            out.write(head.toByteArray(Charsets.US_ASCII))
            out.flush()

            val reader = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
            val statusLine = requireNotNull(reader.readLine()) { "server closed the connection without a status line" }

            assertTrue(statusLine.startsWith("HTTP/1.1 413"), "unexpected status line: $statusLine")
        }
        assertEquals(0, received.size)
    }

    @Test
    fun approveWithLargeToolInputReachesDecider() {
        // 2 MiB of tool input: above the old 1 MiB cap, below the current 16 MiB cap.
        val content = "x".repeat(2 * 1024 * 1024)

        val response = post(
            approveCall(
                buildJsonObject {
                    put("tool_name", "Write")
                    put("input", buildJsonObject { put("content", content) })
                },
            ),
        )

        assertEquals(200, response.statusCode())
        assertEquals(1, received.size)
        assertEquals(content, received[0].input.str("content"))
    }

    @Test
    fun rejectsGetWithMethodNotAllowed() {
        val request = HttpRequest.newBuilder(URI.create(server.url()))
            .header("Authorization", "Bearer ${server.token}")
            .GET()
            .build()

        val response = client.send(request, HttpResponse.BodyHandlers.ofString())

        assertEquals(405, response.statusCode())
        assertEquals("", response.body())
    }

    @Test
    fun rejectsNonJsonBodyWithBadRequest() {
        val response = post("not json")

        assertEquals(400, response.statusCode())
    }

    @Test
    fun initializeNegotiatesRequestedProtocolVersion() {
        val response = post(rpcBody("initialize", params = buildJsonObject { put("protocolVersion", "2025-06-18") }))

        assertEquals(200, response.statusCode())
        val result = resultOf(response)
        assertEquals("2025-06-18", result.str("protocolVersion"))
        assertEquals("cc-agents-seats-for-air", result["serverInfo"]!!.jsonObject.str("name"))
        assertTrue(result["capabilities"]!!.jsonObject.containsKey("tools"))
    }

    @Test
    fun initializeFallsBackForUnknownProtocolVersion() {
        val response = post(rpcBody("initialize", params = buildJsonObject { put("protocolVersion", "1999-01-01") }))

        assertEquals("2025-06-18", resultOf(response).str("protocolVersion"))
    }

    @Test
    fun notificationIsAcceptedWithoutBody() {
        val response = post("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")

        assertEquals(202, response.statusCode())
        assertEquals("", response.body())
    }

    @Test
    fun pingReturnsEmptyResult() {
        val response = post(rpcBody("ping"))

        assertEquals(0, resultOf(response).size)
    }

    @Test
    fun toolsListAdvertisesApprove() {
        val tools = resultOf(post(rpcBody("tools/list")))["tools"]!!.jsonArray

        assertEquals(1, tools.size)
        val approve = tools[0].jsonObject
        assertEquals("approve", approve.str("name"))
        val required = approve["inputSchema"]!!.jsonObject["required"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("tool_name", "input"), required)
    }

    @Test
    fun approveAllowReturnsUpdatedInputAsToolText() {
        val input = buildJsonObject { put("command", "ls") }

        val response = post(
            approveCall(
                buildJsonObject {
                    put("tool_name", "Bash")
                    put("input", input)
                    put("tool_use_id", "toolu_1")
                },
            ),
        )

        assertEquals(200, response.statusCode())
        val decoded = approvalText(response)
        assertEquals("allow", decoded.str("behavior"))
        assertEquals(input, decoded["updatedInput"])
        assertEquals(1, received.size)
        assertEquals("Bash", received[0].toolName)
        assertEquals("toolu_1", received[0].toolUseId)
    }

    @Test
    fun approveDenyReturnsBehaviorAndMessage() {
        decision = { ApprovalDecision.Deny("denied by test") }

        val response = post(approveCall(buildJsonObject { put("tool_name", "Edit") }))

        val decoded = approvalText(response)
        assertEquals("deny", decoded.str("behavior"))
        assertEquals("denied by test", decoded.str("message"))
    }

    @Test
    fun approveReadsCamelCaseNameAndToolInputKeys() {
        val response = post(
            approveCall(
                buildJsonObject {
                    put("toolName", "Write")
                    put("tool_input", buildJsonObject { put("file_path", "a.txt") })
                    put("toolUseId", "toolu_9")
                },
            ),
        )

        assertEquals(200, response.statusCode())
        assertEquals(1, received.size)
        assertEquals("Write", received[0].toolName)
        assertEquals("a.txt", received[0].input.str("file_path"))
        assertEquals("toolu_9", received[0].toolUseId)
    }

    @Test
    fun unknownMethodReturnsMethodNotFound() {
        val body = parse(post(rpcBody("resources/list", id = 7)))

        assertEquals(-32601, body["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
        assertEquals(7, body["id"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun unknownToolReturnsInvalidParams() {
        val body = parse(
            post(
                rpcBody(
                    "tools/call",
                    params = buildJsonObject {
                        put("name", "other")
                        put("arguments", buildJsonObject {})
                    },
                ),
            ),
        )

        assertEquals(-32602, body["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun blockingDeciderHoldsRequestUntilReleased() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        decision = { request ->
            entered.countDown()
            release.await(10, TimeUnit.SECONDS)
            ApprovalDecision.Allow(request.input)
        }

        val pending = client.sendAsync(
            postRequest(approveCall(buildJsonObject { put("tool_name", "Bash") })),
            HttpResponse.BodyHandlers.ofString(),
        )

        assertTrue(entered.await(5, TimeUnit.SECONDS))
        assertFalse(pending.isDone)
        release.countDown()
        val response = pending.get(5, TimeUnit.SECONDS)
        assertEquals(200, response.statusCode())
        assertEquals("allow", approvalText(response).str("behavior"))
    }

    @Test
    fun portIsUnavailableBeforeStart() {
        val notStarted = McpPermissionServer(decider = { ApprovalDecision.Deny("unused") })

        assertThrows(IllegalStateException::class.java) { notStarted.port }
    }

    @Test
    fun convertAirServersMapsStdioEnvListToObject() {
        val converted = McpPermissionServer.convertAirServers(
            parseArray("""[{"name":"fs","command":"npx","args":["-y","pkg"],"env":[{"name":"K","value":"V"}]}]"""),
        )

        val fs = converted["fs"]!!.jsonObject
        assertEquals("npx", fs.str("command"))
        assertEquals(listOf("-y", "pkg"), fs["args"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("V", fs["env"]!!.jsonObject.str("K"))
    }

    @Test
    fun convertAirServersMapsHttpHeaderListToObject() {
        val converted = McpPermissionServer.convertAirServers(
            parseArray(
                """[{"type":"http","name":"api","url":"https://example.com/mcp","headers":[{"name":"X-Key","value":"1"}]}]""",
            ),
        )

        val api = converted["api"]!!.jsonObject
        assertEquals("http", api.str("type"))
        assertEquals("https://example.com/mcp", api.str("url"))
        assertEquals("1", api["headers"]!!.jsonObject.str("X-Key"))
    }

    @Test
    fun convertAirServersSkipsAgentseatsUnnamedAndUnknownTypes() {
        val converted = McpPermissionServer.convertAirServers(
            parseArray(
                """
                [
                  {"name":"cc-agents-seats-for-air","command":"x","args":[],"env":[]},
                  {"command":"y","args":[],"env":[]},
                  {"type":"websocket","name":"ws","url":"wss://example.com"}
                ]
                """.trimIndent(),
            ),
        )

        assertTrue(converted.isEmpty())
        assertTrue(McpPermissionServer.convertAirServers(null).isEmpty())
    }

    @Test
    fun convertAirServersSkipsEarlierServerName() {
        val converted = McpPermissionServer.convertAirServers(
            parseArray(
                """[{"name":"air-claude-accounts","command":"x","args":[],"env":[]}]""",
            ),
        )

        assertTrue(converted.isEmpty())
    }

    @Test
    fun writeMcpConfigWritesAgentseatsEntryAndConvertedAirServers() {
        val file = tempDir.resolve("run").resolve("session-mcp.json")
        val airServers = parseArray(
            """[{"type":"http","name":"api","url":"https://example.com/mcp","headers":[{"name":"X-Key","value":"1"}]}]""",
        )

        server.writeMcpConfig(file, airServers)

        assertTrue(Files.isRegularFile(file))
        val servers = Json.parseToJsonElement(Files.readString(file)).jsonObject["mcpServers"]!!.jsonObject
        val agentseats = servers["cc-agents-seats-for-air"]!!.jsonObject
        assertEquals("http", agentseats.str("type"))
        assertEquals(server.url(), agentseats.str("url"))
        assertEquals("Bearer ${server.token}", agentseats["headers"]!!.jsonObject.str("Authorization"))
        assertEquals("https://example.com/mcp", servers["api"]!!.jsonObject.str("url"))
    }

    private fun postRequest(body: String, authorization: String? = "Bearer ${server.token}"): HttpRequest {
        val builder = HttpRequest.newBuilder(URI.create(server.url()))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
        if (authorization != null) builder.header("Authorization", authorization)
        return builder.build()
    }

    private fun post(body: String, authorization: String? = "Bearer ${server.token}"): HttpResponse<String> =
        client.send(postRequest(body, authorization), HttpResponse.BodyHandlers.ofString())

    private fun rpcBody(method: String, id: Int? = 1, params: JsonObject? = null): String = buildJsonObject {
        put("jsonrpc", "2.0")
        if (id != null) put("id", id)
        put("method", method)
        if (params != null) put("params", params)
    }.toString()

    private fun approveCall(arguments: JsonObject): String = rpcBody(
        "tools/call",
        params = buildJsonObject {
            put("name", "approve")
            put("arguments", arguments)
        },
    )

    private fun parse(response: HttpResponse<String>): JsonObject =
        Json.parseToJsonElement(response.body()).jsonObject

    private fun resultOf(response: HttpResponse<String>): JsonObject = parse(response)["result"]!!.jsonObject

    /** Parses the JSON text carried inside the `approve` tool result. */
    private fun approvalText(response: HttpResponse<String>): JsonObject {
        val text = resultOf(response)["content"]!!.jsonArray[0].jsonObject.str("text")
        return Json.parseToJsonElement(text).jsonObject
    }

    private fun parseArray(text: String): JsonArray = Json.parseToJsonElement(text).jsonArray

    private fun JsonObject.str(key: String): String = getValue(key).jsonPrimitive.content
}
