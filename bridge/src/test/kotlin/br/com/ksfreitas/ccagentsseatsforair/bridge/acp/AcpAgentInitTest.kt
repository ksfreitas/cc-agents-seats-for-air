package br.com.ksfreitas.ccagentsseatsforair.bridge.acp

import br.com.ksfreitas.ccagentsseatsforair.bridge.BridgeArgs
import br.com.ksfreitas.ccagentsseatsforair.bridge.BridgeLog
import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

private const val TIMEOUT_MS = 5_000L

class AcpAgentInitTest {

    private val harnesses = mutableListOf<Harness>()

    @AfterEach
    fun tearDown() {
        harnesses.forEach { it.close() }
    }

    private fun newHarness(tempDir: Path): Harness = Harness(tempDir).also { harnesses += it }

    @Test
    fun initializeAlwaysAnswersProtocolVersionOneWithCapabilities(@TempDir tempDir: Path) {
        val h = newHarness(tempDir)
        h.connection.start()
        h.send(
            """{"jsonrpc":"2.0","id":0,"method":"initialize",""" +
                """"params":{"protocolVersion":2,"clientCapabilities":{}}}""",
        )

        val result = awaitReply(h.output).getValue("result").jsonObject
        assertEquals("1", result.getValue("protocolVersion").jsonPrimitive.content)

        val capabilities = result.getValue("agentCapabilities").jsonObject
        assertEquals("true", capabilities.getValue("loadSession").jsonPrimitive.content)
        val sessionCapabilities = capabilities.getValue("sessionCapabilities").jsonObject
        assertFalse(sessionCapabilities.containsKey("resume"))
        assertTrue(sessionCapabilities.getValue("delete") is JsonObject)
        assertTrue(sessionCapabilities.getValue("list") is JsonObject)
        val prompt = capabilities.getValue("promptCapabilities").jsonObject
        assertEquals("true", prompt.getValue("embeddedContext").jsonPrimitive.content)

        assertTrue(result.getValue("authMethods").jsonArray.isEmpty())
        val agentInfo = result.getValue("agentInfo").jsonObject
        assertEquals("cc-agents-seats-for-air", agentInfo.getValue("name").jsonPrimitive.content)

        assertTrue(Files.readString(h.logFile).contains("initialize params"))
    }

    @Test
    fun redactHidesBearerTokensHexTokensAndAnthropicKeys() {
        val bearer = BridgeLog.redact("Authorization: Bearer abc123")
        assertTrue(bearer.contains("Bearer ***"))
        assertFalse(bearer.contains("abc123"))

        val hex = "0123456789abcdef".repeat(4)
        val hexRedacted = BridgeLog.redact("token=$hex")
        assertFalse(hexRedacted.contains(hex))
        assertTrue(hexRedacted.contains("***"))

        assertEquals("sk-ant-***", BridgeLog.redact("sk-ant-api03-xyz"))
    }

    private fun parse(line: String): JsonObject = Json.parseToJsonElement(line).jsonObject

    /** Polls every few milliseconds until the reply with id 0 is found or the timeout expires. */
    private fun awaitReply(output: LineCollector): JsonObject {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS)
        while (true) {
            val found = output.lines().map { parse(it) }.firstOrNull { reply ->
                reply["id"]?.jsonPrimitive?.content == "0"
            }
            if (found != null) return found
            if (System.nanoTime() >= deadline) throw AssertionError("timed out waiting for reply with id 0")
            Thread.sleep(5)
        }
    }

    /** Thread-safe sink (ByteArrayOutputStream methods are synchronized). Only complete lines are returned. */
    private class LineCollector : ByteArrayOutputStream() {
        fun lines(): List<String> = String(toByteArray(), Charsets.UTF_8).split('\n').dropLast(1)
    }

    /** Bridge agent on a piped input fed line by line by the test; uses a temp home, never the real one. */
    private class Harness(tempDir: Path) {
        val logFile: Path = tempDir.resolve("logs").resolve("bridge-test.log")
        private val pipeOut = PipedOutputStream()
        private val input = PipedInputStream(pipeOut)
        val output = LineCollector()
        val connection = AcpConnection(input, output)
        private val agent = AcpAgent(
            connection = connection,
            args = BridgeArgs("test", "en", tempDir),
            log = BridgeLog(logFile),
            paths = CcAgentsSeatsForAirPaths(userHome = tempDir),
        )

        init {
            agent.register()
        }

        fun send(line: String) {
            pipeOut.write("$line\n".toByteArray(Charsets.UTF_8))
            pipeOut.flush()
        }

        fun close() {
            agent.shutdown()
            connection.close()
            pipeOut.close()
        }
    }
}
