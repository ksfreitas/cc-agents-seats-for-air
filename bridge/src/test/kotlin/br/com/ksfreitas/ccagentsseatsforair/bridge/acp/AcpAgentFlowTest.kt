package br.com.ksfreitas.ccagentsseatsforair.bridge.acp

import br.com.ksfreitas.ccagentsseatsforair.bridge.BridgeArgs
import br.com.ksfreitas.ccagentsseatsforair.bridge.BridgeLog
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.ClaudeLaunch
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.ClaudeRunner
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.ClaudeRunnerFactory
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.TranscriptIndex
import br.com.ksfreitas.ccagentsseatsforair.bridge.i18n.BridgeMessages
import br.com.ksfreitas.ccagentsseatsforair.bridge.session.BridgeEnvironment
import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import br.com.ksfreitas.ccagentsseatsforair.shared.AuthState
import br.com.ksfreitas.ccagentsseatsforair.shared.AuthStatus
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfileStore
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * End-to-end ACP flow: AcpAgent over a real AcpConnection on piped streams. The client side writes
 * JSON-RPC lines and reads replies and notifications. claude is replaced by a fake runner.
 */
class AcpAgentFlowTest {

    @TempDir
    lateinit var tmp: Path

    private lateinit var messages: BridgeMessages
    private lateinit var factory: FakeFactory
    private lateinit var env: FakeEnv
    private lateinit var cwd: Path
    private val harnesses = mutableListOf<Harness>()

    @BeforeEach
    fun setUp() {
        messages = BridgeMessages("en")
        factory = FakeFactory()
        env = FakeEnv(Files.createFile(tmp.resolve("claude")))
        cwd = Files.createDirectories(tmp.resolve("project"))
    }

    @AfterEach
    fun tearDown() {
        harnesses.forEach { it.close() }
    }

    @Test
    fun `session new answers an id and the six modes with english names`() {
        val h = harness()
        val init = h.call("initialize", buildJsonObject { put("protocolVersion", 1) })
        assertEquals("1", resultOf(init).str("protocolVersion"))

        val result = resultOf(h.call("session/new", newSessionParams()))

        assertTrue(result.str("sessionId")?.isNotBlank() == true, "no sessionId in $result")
        val modes = result.getValue("modes").jsonObject
        assertEquals("default", modes.str("currentModeId"))
        val available = modes.getValue("availableModes").jsonArray.map { it.jsonObject }
        assertEquals(
            listOf("default", "acceptEdits", "auto", "dontAsk", "plan", "bypassPermissions"),
            available.map { it.str("id") },
        )
        available.forEach { mode ->
            val id = mode.str("id")
            assertEquals(messages.get("mode.$id"), mode.str("name"))
            assertEquals(messages.get("mode.$id.desc"), mode.str("description"))
        }
    }

    @Test
    fun `prompt streams the text delta as a chunk and answers end_turn`() {
        factory.script(listOf(MESSAGE_START, textDelta("Hi"), RESULT_SUCCESS))
        val h = harness()
        val sessionId = h.newSession()

        val reply = h.call("session/prompt", promptParams(sessionId, "hi"))

        assertEquals("end_turn", resultOf(reply).str("stopReason"))
        h.awaitUpdate(sessionId) { update ->
            update.str("sessionUpdate") == "agent_message_chunk" &&
                (update["content"] as? JsonObject)?.str("text") == "Hi"
        }
    }

    @Test
    fun `set_mode answers an empty object and sends current_mode_update`() {
        val h = harness()
        val sessionId = h.newSession()

        val reply = h.call("session/set_mode", modeParams(sessionId, "plan"))

        assertEquals(JsonObject(emptyMap()), reply["result"])
        h.awaitUpdate(sessionId) { update ->
            update.str("sessionUpdate") == "current_mode_update" && update.str("currentModeId") == "plan"
        }
    }

    @Test
    fun `set_mode with an unknown mode is invalid params`() {
        val h = harness()
        val sessionId = h.newSession()

        val reply = h.call("session/set_mode", modeParams(sessionId, "unknownMode"))

        assertEquals(AcpErrorCodes.INVALID_PARAMS, errorCodeOf(reply))
    }

    @Test
    fun `prompt with an unknown session is invalid params`() {
        val h = harness()

        val reply = h.call("session/prompt", promptParams(UNKNOWN_SESSION, "hi"))

        assertEquals(AcpErrorCodes.INVALID_PARAMS, errorCodeOf(reply))
    }

    @Test
    fun `session new without cwd is invalid params`() {
        val h = harness()

        val reply = h.call("session/new", buildJsonObject { putJsonArray("mcpServers") {} })

        assertEquals(AcpErrorCodes.INVALID_PARAMS, errorCodeOf(reply))
    }

    @Test
    fun `cancel during a running turn ends the prompt as cancelled`() {
        // The fake claude streams a partial answer and never sends a result.
        factory.script(listOf(MESSAGE_START, textDelta("partial")))
        val h = harness()
        val sessionId = h.newSession()
        val promptId = h.send("session/prompt", promptParams(sessionId, "long"))
        assertTrue(factory.writeSignal.tryAcquire(TIMEOUT_MS, TimeUnit.MILLISECONDS), "turn did not start")

        h.notify("session/cancel", buildJsonObject { put("sessionId", sessionId) })

        assertEquals("cancelled", resultOf(h.awaitReply(promptId)).str("stopReason"))
    }

    @Test
    fun `session new answers nine config options with the mode first`() {
        val h = harness()

        val result = resultOf(h.call("session/new", newSessionParams()))

        val options = result.getValue("configOptions").jsonArray.map { it.jsonObject }
        assertEquals(
            listOf(
                "mode",
                "model",
                "effort",
                "account",
                "autocompact",
                "fallbackModel",
                "chrome",
                "safeMode",
                "maxBudget",
            ),
            options.map { it.str("id") },
        )
        val mode = options[0]
        assertEquals("mode", mode.str("category"))
        assertEquals("select", mode.str("type"))
        assertEquals("default", mode.str("currentValue"))
        assertEquals(
            listOf("default", "acceptEdits", "auto", "dontAsk", "plan", "bypassPermissions"),
            mode.getValue("options").jsonArray.map { it.jsonObject.str("value") },
        )
        assertEquals("model", options[1].str("category"))
        assertEquals("default", options[1].str("currentValue"))
        assertEquals(
            listOf("default", "fable", "opus", "sonnet", "haiku"),
            options[1].getValue("options").jsonArray.map { it.jsonObject.str("value") },
        )
        assertEquals("thought_level", options[2].str("category"))
        assertEquals("default", options[2].str("currentValue"))
        assertEquals(
            listOf("default", "low", "medium", "high", "xhigh", "max"),
            options[2].getValue("options").jsonArray.map { it.jsonObject.str("value") },
        )
        assertFalse(options[3].containsKey("category"))
        assertEquals("default", options[3].str("currentValue"))
        assertEquals(
            listOf("default"),
            options[3].getValue("options").jsonArray.map { it.jsonObject.str("value") },
        )
        assertFalse(options[4].containsKey("category"))
        assertEquals("auto", options[4].str("currentValue"))
        assertEquals(
            listOf("auto", "100000", "200000", "500000", "1000000"),
            options[4].getValue("options").jsonArray.map { it.jsonObject.str("value") },
        )
        assertFalse(options[5].containsKey("category"))
        assertEquals("none", options[5].str("currentValue"))
        assertFalse(options[6].containsKey("category"))
        assertEquals("default", options[6].str("currentValue"))
        assertFalse(options[7].containsKey("category"))
        assertEquals("off", options[7].str("currentValue"))
        assertFalse(options[8].containsKey("category"))
        assertEquals("none", options[8].str("currentValue"))
    }

    @Test
    fun `set_config_option changes the mode and sends both updates`() {
        val h = harness()
        val sessionId = h.newSession()

        val reply = h.call("session/set_config_option", configParams(sessionId, "mode", "plan"))

        val option = resultOf(reply).getValue("configOptions").jsonArray.first().jsonObject
        assertEquals("plan", option.str("currentValue"))
        h.awaitUpdate(sessionId) { update ->
            update.str("sessionUpdate") == "current_mode_update" && update.str("currentModeId") == "plan"
        }
        h.awaitUpdate(sessionId) { update -> update.str("sessionUpdate") == "config_option_update" }
    }

    @Test
    fun `set_config_option with another config id is invalid params`() {
        val h = harness()
        val sessionId = h.newSession()

        val reply = h.call("session/set_config_option", configParams(sessionId, "other", "plan"))

        assertEquals(AcpErrorCodes.INVALID_PARAMS, errorCodeOf(reply))
    }

    @Test
    fun `set_config_option with model changes the model and sends config_option_update only`() {
        val h = harness()
        val sessionId = h.newSession()

        val reply = h.call("session/set_config_option", configParams(sessionId, "model", "opus"))

        val model = resultOf(reply).getValue("configOptions").jsonArray.map { it.jsonObject }
            .first { it.str("id") == "model" }
        assertEquals("opus", model.str("currentValue"))
        h.awaitUpdate(sessionId) { update -> update.str("sessionUpdate") == "config_option_update" }
        assertFalse(h.updates(sessionId).any { it.str("sessionUpdate") == "current_mode_update" })
    }

    @Test
    fun `set_config_option with an unsupported effort is invalid params`() {
        val h = harness()
        val sessionId = h.newSession()

        val reply = h.call("session/set_config_option", configParams(sessionId, "effort", "huge"))

        assertEquals(AcpErrorCodes.INVALID_PARAMS, errorCodeOf(reply))
    }

    @Test
    fun `set_config_option with chrome on changes the chrome option`() {
        val h = harness()
        val sessionId = h.newSession()

        val reply = h.call("session/set_config_option", configParams(sessionId, "chrome", "on"))

        val chrome = resultOf(reply).getValue("configOptions").jsonArray.map { it.jsonObject }
            .first { it.str("id") == "chrome" }
        assertEquals("on", chrome.str("currentValue"))
    }

    @Test
    fun `set_config_option with a spending limit outside the list is invalid params`() {
        val h = harness()
        val sessionId = h.newSession()

        val reply = h.call("session/set_config_option", configParams(sessionId, "maxBudget", "7"))

        assertEquals(AcpErrorCodes.INVALID_PARAMS, errorCodeOf(reply))
    }

    @Test
    fun `set_config_option with another account changes the account and sends config_option_update`() {
        val work = ProfileStore(CcAgentsSeatsForAirPaths(userHome = tmp)).add("Work")
        val h = harness()
        val sessionId = h.newSession()

        val reply = h.call("session/set_config_option", configParams(sessionId, "account", work.id))

        val account = resultOf(reply).getValue("configOptions").jsonArray.map { it.jsonObject }
            .first { it.str("id") == "account" }
        assertEquals(work.id, account.str("currentValue"))
        h.awaitUpdate(sessionId) { update ->
            update.str("sessionUpdate") == "config_option_update" &&
                update.getValue("configOptions").jsonArray.map { it.jsonObject }
                    .first { it.str("id") == "account" }
                    .str("currentValue") == work.id
        }
    }

    @Test
    fun `set_config_option with an unknown account is invalid params`() {
        val h = harness()
        val sessionId = h.newSession()

        val reply = h.call("session/set_config_option", configParams(sessionId, "account", "no-such-account"))

        assertEquals(AcpErrorCodes.INVALID_PARAMS, errorCodeOf(reply))
    }

    @Test
    fun `session set_model answers an empty object and sends config_option_update`() {
        val h = harness()
        val sessionId = h.newSession()

        val reply = h.call("session/set_model", modelParams(sessionId))

        assertEquals(JsonObject(emptyMap()), reply["result"])
        h.awaitUpdate(sessionId) { update -> update.str("sessionUpdate") == "config_option_update" }
    }

    @Test
    fun `session load of a new id answers modes and config options and accepts a prompt`() {
        factory.script(listOf(MESSAGE_START, textDelta("Hi"), RESULT_SUCCESS))
        val h = harness()
        val sessionId = UUID.randomUUID().toString()

        val result = resultOf(h.call("session/load", loadParams(sessionId)))

        assertFalse(result.containsKey("sessionId"))
        assertEquals("default", result.getValue("modes").jsonObject.str("currentModeId"))
        assertEquals(9, result.getValue("configOptions").jsonArray.size)
        val reply = h.call("session/prompt", promptParams(sessionId, "hi"))
        assertEquals("end_turn", resultOf(reply).str("stopReason"))
    }

    @Test
    fun `session load with a sessionId that is not a uuid is invalid params`() {
        val h = harness()

        val reply = h.call("session/load", loadParams("../x"))

        assertEquals(AcpErrorCodes.INVALID_PARAMS, errorCodeOf(reply))
    }

    @Test
    fun `session resume answers like session load and accepts set_mode`() {
        val h = harness()
        val sessionId = UUID.randomUUID().toString()

        val result = resultOf(h.call("session/resume", loadParams(sessionId)))

        assertFalse(result.containsKey("sessionId"))
        assertEquals("default", result.getValue("modes").jsonObject.str("currentModeId"))
        assertEquals(9, result.getValue("configOptions").jsonArray.size)
        assertTrue(h.call("session/set_mode", modeParams(sessionId, "plan")).containsKey("result"))
    }

    @Test
    fun `prompt answers the token usage of its result`() {
        factory.script(listOf(MESSAGE_START, textDelta("Hi"), RESULT_WITH_USAGE))
        val h = harness()
        val sessionId = h.newSession()

        val reply = h.call("session/prompt", promptParams(sessionId, "hi"))

        assertEquals("end_turn", resultOf(reply).str("stopReason"))
        val usage = resultOf(reply).getValue("usage").jsonObject
        assertEquals("12", usage.str("inputTokens"))
        assertEquals("5", usage.str("outputTokens"))
        assertEquals("17", usage.str("totalTokens"))
    }

    @Test
    fun `session info title is sent on the first prompt only`() {
        factory.script(
            listOf(MESSAGE_START, textDelta("Hi"), RESULT_SUCCESS),
            listOf(MESSAGE_START, textDelta("Yo"), RESULT_SUCCESS),
        )
        val h = harness()
        val sessionId = h.newSession()

        h.call("session/prompt", promptParams(sessionId, "Explain the build"))
        h.call("session/prompt", promptParams(sessionId, "and the tests"))

        val titles = h.updates(sessionId)
            .filter { it.str("sessionUpdate") == "session_info_update" }
            .map { it.str("title") }
        assertEquals(listOf("Explain the build"), titles)
    }

    @Test
    fun `session new sends the account label as an auth status notification`() {
        val h = harness()

        h.newSession()

        val expected = ProfileStore(CcAgentsSeatsForAirPaths(userHome = tmp)).load().find(Profile.DEFAULT_ID)!!.name
        val authStatus = h.awaitNotification("_auth/status_update")
            .getValue("params").jsonObject.getValue("authStatus").jsonObject
        assertEquals("account", authStatus.str("kind"))
        assertEquals(expected, authStatus.str("label"))
        assertEquals("Claude Code", authStatus.str("detail"))
    }

    @Test
    fun `legacy initialize advertises the session delete capability`() {
        val h = harness(legacy = true)

        val result = resultOf(h.call("initialize", buildJsonObject { put("protocolVersion", 1) }))

        val sessionCapabilities = result.getValue("agentCapabilities").jsonObject
            .getValue("sessionCapabilities").jsonObject
        assertTrue(sessionCapabilities.containsKey("delete"), "no delete capability in $sessionCapabilities")
        assertTrue(sessionCapabilities.containsKey("list"), "no list capability in $sessionCapabilities")
    }

    @Test
    fun `legacy session list answers no sessions even when a transcript is saved for the cwd`() {
        saveTranscript(UUID.randomUUID().toString())
        val h = harness(legacy = true)

        val result = resultOf(h.call("session/list", buildJsonObject { put("cwd", cwd.toString()) }))

        assertTrue(result.getValue("sessions").jsonArray.isEmpty(), "sessions not empty in $result")
        assertFalse(result.containsKey("nextCursor"))
    }

    @Test
    fun `legacy session delete answers an empty object and keeps the transcript on disk`() {
        val sessionId = UUID.randomUUID().toString()
        val transcript = saveTranscript(sessionId)
        val h = harness(legacy = true)
        // Positive control: the transcript is on disk and a non-legacy agent on the same home lists it,
        // so the file check below cannot pass only because the file was never there.
        assertTrue(Files.exists(transcript), "no transcript at $transcript")
        val normal = harness(legacy = false)
        val listed = resultOf(normal.call("session/list", buildJsonObject { put("cwd", cwd.toString()) }))
            .getValue("sessions").jsonArray.map { it.jsonObject.str("sessionId") }
        assertTrue(sessionId in listed, "non-legacy session/list does not list $sessionId: $listed")
        // The chat was moved to another account, so session-accounts.json holds an entry for it.
        val (accountsFile, seededEntry) = seedSessionAccount(sessionId)

        val reply = h.call("session/delete", buildJsonObject { put("sessionId", sessionId) })

        assertEquals(JsonObject(emptyMap()), reply["result"])
        assertTrue(Files.exists(transcript), "legacy delete removed $transcript")
        val storedEntry = Json.parseToJsonElement(Files.readString(accountsFile)).jsonObject
            .getValue("sessions").jsonObject[sessionId]
        assertEquals(seededEntry, storedEntry, "legacy delete changed the session-accounts entry of $sessionId")
    }

    @Test
    fun `legacy session new answers invalid request with the english read-only message`() {
        val h = harness(legacy = true)

        val reply = h.call("session/new", newSessionParams())

        assertEquals(AcpErrorCodes.INVALID_REQUEST, errorCodeOf(reply))
        assertEquals(LEGACY_READ_ONLY_EN, errorMessageOf(reply))
    }

    @Test
    fun `legacy session new answers the read-only message in pt-BR when the locale is pt-BR`() {
        val h = harness(locale = "pt-BR", legacy = true)

        val reply = h.call("session/new", newSessionParams())

        assertEquals(AcpErrorCodes.INVALID_REQUEST, errorCodeOf(reply))
        val message = errorMessageOf(reply)
        assertTrue(message.startsWith(LEGACY_READ_ONLY_PT_BR_PREFIX), "unexpected message: $message")
    }

    @Test
    fun `legacy session load answers invalid request with the read-only message`() {
        val h = harness(legacy = true)

        val reply = h.call("session/load", loadParams(UUID.randomUUID().toString()))

        assertEquals(AcpErrorCodes.INVALID_REQUEST, errorCodeOf(reply))
        assertEquals(LEGACY_READ_ONLY_EN, errorMessageOf(reply))
    }

    @Test
    fun `legacy session resume answers invalid request with the read-only message`() {
        val h = harness(legacy = true)

        val reply = h.call("session/resume", loadParams(UUID.randomUUID().toString()))

        assertEquals(AcpErrorCodes.INVALID_REQUEST, errorCodeOf(reply))
        assertEquals(LEGACY_READ_ONLY_EN, errorMessageOf(reply))
    }

    @Test
    fun `legacy session prompt answers invalid request and starts no claude process`() {
        val h = harness(legacy = true)

        val reply = h.call(
            "session/prompt",
            buildJsonObject {
                put("sessionId", UUID.randomUUID().toString())
                putJsonArray("prompt") {}
            },
        )

        assertEquals(AcpErrorCodes.INVALID_REQUEST, errorCodeOf(reply))
        assertEquals(LEGACY_READ_ONLY_EN, errorMessageOf(reply))
        assertEquals(0, factory.created.get(), "the legacy agent started a claude process")
    }

    @Test
    fun `legacy authenticate answers an empty object`() {
        val h = harness(legacy = true)

        val reply = h.call("authenticate", buildJsonObject {})

        assertEquals(JsonObject(emptyMap()), reply["result"])
    }

    @Test
    fun `legacy session cancel notification is ignored and the agent keeps answering`() {
        val h = harness(legacy = true)

        h.notify("session/cancel", buildJsonObject { put("sessionId", UNKNOWN_SESSION) })
        val result = resultOf(h.call("session/list", buildJsonObject { put("cwd", cwd.toString()) }))

        assertTrue(result.getValue("sessions").jsonArray.isEmpty(), "sessions not empty in $result")
        assertFalse(result.containsKey("nextCursor"))
    }

    @Test
    fun `legacy session set_mode answers method not found`() {
        val h = harness(legacy = true)

        val reply = h.call("session/set_mode", modeParams(UNKNOWN_SESSION, "plan"))

        assertEquals(AcpErrorCodes.METHOD_NOT_FOUND, errorCodeOf(reply))
    }

    @Test
    fun `legacy session list without cwd answers invalid params`() {
        val h = harness(legacy = true)

        val reply = h.call("session/list", buildJsonObject {})

        assertEquals(AcpErrorCodes.INVALID_PARAMS, errorCodeOf(reply))
    }

    @Test
    fun `legacy session delete without sessionId answers invalid params`() {
        val h = harness(legacy = true)

        val reply = h.call("session/delete", buildJsonObject {})

        assertEquals(AcpErrorCodes.INVALID_PARAMS, errorCodeOf(reply))
    }

    private fun configParams(sessionId: String, configId: String, value: String): JsonObject = buildJsonObject {
        put("sessionId", sessionId)
        put("configId", configId)
        put("value", value)
    }

    private fun loadParams(sessionId: String): JsonObject = buildJsonObject {
        put("sessionId", sessionId)
        put("cwd", cwd.toString())
        putJsonArray("mcpServers") {}
    }

    private fun harness(locale: String = "en", legacy: Boolean = false): Harness =
        Harness(locale, legacy).also { harnesses += it }

    /**
     * Writes `<sessionId>.jsonl` in the project folder of the test cwd under the default profile's claude folder,
     * where claude keeps the transcripts of that cwd, and returns the file.
     */
    private fun saveTranscript(sessionId: String): Path {
        val projectDir = CcAgentsSeatsForAirPaths(userHome = tmp).profileConfigDir(Profile.DEFAULT_ID)
            .resolve("projects")
            .resolve(TranscriptIndex.encodeCwd(cwd))
        Files.createDirectories(projectDir)
        return Files.writeString(projectDir.resolve("$sessionId.jsonl"), TRANSCRIPT_LINE + "\n")
    }

    /**
     * Writes session-accounts.json with one entry for [sessionId]: the chat moved from the default account to another
     * one. Returns the file and the entry as written, so the test can compare the stored entry later.
     */
    private fun seedSessionAccount(sessionId: String): Pair<Path, JsonObject> {
        val work = ProfileStore(CcAgentsSeatsForAirPaths(userHome = tmp)).add("Work")
        val entry = buildJsonObject {
            put("origin", Profile.DEFAULT_ID)
            put("account", work.id)
            putJsonArray("copies") {}
            put("updatedAt", "2026-01-01T00:00:00Z")
        }
        val root = buildJsonObject {
            put("version", 1)
            put("sessions", buildJsonObject { put(sessionId, entry) })
        }
        val file = CcAgentsSeatsForAirPaths(userHome = tmp).sessionAccountsFile
        Files.createDirectories(file.parent)
        Files.writeString(file, Json.encodeToString(JsonElement.serializer(), root))
        return file to entry
    }

    private fun newSessionParams(): JsonObject = buildJsonObject {
        put("cwd", cwd.toString())
        putJsonArray("mcpServers") {}
    }

    private fun promptParams(sessionId: String, text: String): JsonObject = buildJsonObject {
        put("sessionId", sessionId)
        putJsonArray("prompt") {
            add(
                buildJsonObject {
                    put("type", "text")
                    put("text", text)
                },
            )
        }
    }

    private fun modeParams(sessionId: String, modeId: String): JsonObject = buildJsonObject {
        put("sessionId", sessionId)
        put("modeId", modeId)
    }

    private fun modelParams(sessionId: String): JsonObject = buildJsonObject {
        put("sessionId", sessionId)
        put("modelId", "sonnet")
    }

    /** Polls [probe] every few milliseconds until it returns a value or the timeout expires. */
    private fun <T : Any> awaitValue(what: String, probe: () -> T?): T {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS)
        while (true) {
            probe()?.let { return it }
            if (System.nanoTime() >= deadline) throw AssertionError("timed out waiting for $what")
            Thread.sleep(5)
        }
    }

    /** Thread-safe sink (ByteArrayOutputStream methods are synchronized). Only complete lines are returned. */
    private class LineCollector : ByteArrayOutputStream() {
        fun lines(): List<String> = String(toByteArray(), Charsets.UTF_8).split('\n').dropLast(1)
    }

    /** AcpAgent wired to a real AcpConnection over piped streams, with a fake claude. */
    private inner class Harness(locale: String, legacy: Boolean) {
        private val pipeOut = PipedOutputStream()
        private val input = PipedInputStream(pipeOut)
        private val output = LineCollector()
        private val connection = AcpConnection(input, output)
        private val agent = AcpAgent(
            connection = connection,
            args = BridgeArgs("default", locale, tmp, legacy = legacy),
            log = BridgeLog(tmp.resolve("logs").resolve("bridge-test.log")),
            paths = CcAgentsSeatsForAirPaths(userHome = tmp),
            runnerFactory = factory,
            env = env,
        )
        private var nextId = 1

        init {
            agent.register()
            connection.start()
        }

        /** Writes a request and returns its id without waiting for the reply. */
        fun send(method: String, params: JsonObject): Int {
            val id = nextId++
            write(
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", id)
                    put("method", method)
                    put("params", params)
                },
            )
            return id
        }

        /** Writes a notification, which has no id and gets no reply. */
        fun notify(method: String, params: JsonObject) {
            write(
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("method", method)
                    put("params", params)
                },
            )
        }

        /** Sends a request and waits for its reply. */
        fun call(method: String, params: JsonObject): JsonObject = awaitReply(send(method, params))

        /** Waits for the reply with [id]; it carries either "result" or "error". */
        fun awaitReply(id: Int): JsonObject = awaitValue("reply $id") {
            received().firstOrNull { it.str("id") == id.toString() }
        }

        /** Waits for the notification (a message without id) with [method]. */
        fun awaitNotification(method: String): JsonObject = awaitValue("notification $method") {
            received().firstOrNull { it.str("method") == method && !it.containsKey("id") }
        }

        /** Waits for a session/update notification of [sessionId] whose update satisfies [matches]. */
        fun awaitUpdate(sessionId: String, matches: (JsonObject) -> Boolean): JsonObject =
            awaitValue("session/update") {
                received().asSequence()
                    .filter { it.str("method") == "session/update" }
                    .map { it.getValue("params").jsonObject }
                    .filter { it.str("sessionId") == sessionId }
                    .map { it.getValue("update").jsonObject }
                    .firstOrNull(matches)
            }

        /** Every session/update of [sessionId] received so far, in arrival order. */
        fun updates(sessionId: String): List<JsonObject> = received().asSequence()
            .filter { it.str("method") == "session/update" }
            .map { it.getValue("params").jsonObject }
            .filter { it.str("sessionId") == sessionId }
            .map { it.getValue("update").jsonObject }
            .toList()

        /** Creates a session in the test cwd and returns its id. */
        fun newSession(): String =
            checkNotNull(resultOf(call("session/new", newSessionParams())).str("sessionId")) {
                "session/new returned no sessionId"
            }

        fun close() {
            agent.shutdown()
            connection.close()
            pipeOut.close()
        }

        private fun write(message: JsonObject) {
            val bytes = (Json.encodeToString(JsonElement.serializer(), message) + "\n").toByteArray(Charsets.UTF_8)
            pipeOut.write(bytes)
            pipeOut.flush()
        }

        private fun received(): List<JsonObject> = output.lines().map { Json.parseToJsonElement(it).jsonObject }
    }

    /** Hands out fake claude runners. Each written line consumes the next scripted turn. */
    private class FakeFactory : ClaudeRunnerFactory {
        val written = CopyOnWriteArrayList<String>()

        /** Number of runners handed out, one for each claude process the agent starts. */
        val created = AtomicInteger(0)

        /** Released once for every user line written to any fake process. */
        val writeSignal = Semaphore(0)

        private val turns = ConcurrentLinkedQueue<List<String>>()

        /** Each scripted turn is the stdout lines that one written user line produces. */
        fun script(vararg scripted: List<String>) {
            turns.addAll(scripted.toList())
        }

        fun nextTurn(): List<String>? = turns.poll()

        override fun create(launch: ClaudeLaunch): ClaudeRunner {
            created.incrementAndGet()
            return FakeRunner(this)
        }
    }

    /** A claude stand-in. Its scripted stdout is replayed on a separate thread. */
    private class FakeRunner(private val factory: FakeFactory) : ClaudeRunner {
        private val alive = AtomicBoolean(false)

        @Volatile
        private var lineSink: ((String) -> Unit)? = null

        @Volatile
        private var exitSink: ((Int, List<String>) -> Unit)? = null

        override fun start(onLine: (String) -> Unit, onExit: (exitCode: Int, stderrTail: List<String>) -> Unit) {
            lineSink = onLine
            exitSink = onExit
            alive.set(true)
        }

        override fun writeLine(line: String) {
            check(alive.get()) { "fake claude is not running" }
            factory.written.add(line)
            val turn = factory.nextTurn()
            factory.writeSignal.release()
            if (turn == null) return
            Thread { turn.forEach { lineSink?.invoke(it) } }.apply { isDaemon = true }.start()
        }

        override fun stop() {
            finish(emptyList())
        }

        override fun sendLine(line: String): Boolean = alive.get()

        override val isAlive: Boolean
            get() = alive.get()

        /** Reports the exit once, and only while the process is alive. */
        private fun finish(tail: List<String>) {
            if (alive.compareAndSet(true, false)) exitSink?.invoke(143, tail)
        }
    }

    /** Fixed claude path, a supported version and a connected login. */
    private class FakeEnv(private val claudePath: Path) : BridgeEnvironment {
        var variables: Map<String, String> = emptyMap()

        override fun locateClaude(configured: String?): Path = claudePath

        override fun claudeVersion(claude: Path): String = "2.1.400"

        override fun authStatus(claude: Path, configDir: String?): AuthStatus =
            AuthStatus(AuthState.CONNECTED, "claude.ai", null, null)

        override fun now(): Instant = Instant.parse("2026-01-01T00:00:00Z")

        override fun variable(name: String): String? = variables[name]
    }

    private companion object {
        const val TIMEOUT_MS = 5_000L
        const val UNKNOWN_SESSION = "00000000-0000-0000-0000-000000000000"
        const val MESSAGE_START =
            """{"type":"stream_event","event":{"type":"message_start","message":{"id":"msg_1"}}}"""
        const val RESULT_SUCCESS = """{"type":"result","subtype":"success","is_error":false}"""
        const val RESULT_WITH_USAGE =
            """{"type":"result","subtype":"success","is_error":false,"usage":{"input_tokens":12,"output_tokens":5}}"""
        const val TRANSCRIPT_LINE = """{"type":"user","message":{"role":"user","content":"hi"}}"""

        /** The read-only message of a legacy agent in English, as the bundle must say it. */
        const val LEGACY_READ_ONLY_EN =
            "This agent only keeps the chats made before catalog mode, so you can delete them from Air's list. " +
                "To continue a chat or start a new one, use the agent with the same name that has the plugin icon."

        /** Start of the read-only message of a legacy agent in pt-BR. */
        const val LEGACY_READ_ONLY_PT_BR_PREFIX = "Este agente só mantém as conversas criadas antes do modo catálogo"

        fun textDelta(text: String): String =
            """{"type":"stream_event","event":{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"$text"}}}"""
    }
}

private fun resultOf(reply: JsonObject): JsonObject = reply.getValue("result").jsonObject

private fun errorCodeOf(reply: JsonObject): Int =
    reply.getValue("error").jsonObject.getValue("code").jsonPrimitive.content.toInt()

private fun errorMessageOf(reply: JsonObject): String =
    reply.getValue("error").jsonObject.getValue("message").jsonPrimitive.content

/** The string value of [key], or null when it is missing or not a JSON primitive. */
private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
