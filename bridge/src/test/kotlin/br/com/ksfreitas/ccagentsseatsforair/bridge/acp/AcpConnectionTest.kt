package br.com.ksfreitas.ccagentsseatsforair.bridge.acp

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PrintStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private const val TIMEOUT_MS = 5_000L

private val END_MARKER = ByteArray(0)

class AcpConnectionTest {

    private val harnesses = mutableListOf<Harness>()

    @AfterEach
    fun tearDown() {
        harnesses.forEach { it.connection.close() }
    }

    private fun newHarness(): Harness = Harness().also { harnesses += it }

    @Test
    fun initializeRequestGetsHandlerResultWithSameNumericId() {
        val h = newHarness()
        h.connection.onRequest("initialize") {
            buildJsonObject { put("protocolVersion", 1) }
        }
        h.connection.start()
        h.send("""{"jsonrpc":"2.0","id":0,"method":"initialize","params":{"protocolVersion":1}}""")

        val reply = awaitReply(h.output, "0")
        assertEquals("2.0", reply.getValue("jsonrpc").jsonPrimitive.content)
        assertFalse(reply.getValue("id").jsonPrimitive.isString)
        assertEquals("1", reply.getValue("result").jsonObject.getValue("protocolVersion").jsonPrimitive.content)
    }

    @Test
    fun stringIdIsEchoed() {
        val h = newHarness()
        h.connection.onRequest("echo") { buildJsonObject { put("ok", true) } }
        h.connection.start()
        h.send("""{"jsonrpc":"2.0","id":"abc","method":"echo"}""")

        val reply = awaitReply(h.output, "abc")
        assertTrue(reply.getValue("id").jsonPrimitive.isString)
        assertEquals("true", reply.getValue("result").jsonObject.getValue("ok").jsonPrimitive.content)
    }

    @Test
    fun unknownMethodReturnsMethodNotFound() {
        val h = newHarness()
        h.connection.start()
        h.send("""{"jsonrpc":"2.0","id":7,"method":"nope/nothing"}""")

        val reply = awaitReply(h.output, "7")
        assertEquals(-32601, reply.errorCode())
        assertEquals("Method not found: nope/nothing", reply.errorMessage())
    }

    @Test
    fun handlerErrorsAreReturnedAsJsonRpcErrors() {
        val h = newHarness()
        h.connection.onRequest("typed") { throw AcpError(AcpErrorCodes.INVALID_PARAMS, "bad") }
        h.connection.onRequest("crash") { throw IllegalStateException("x") }
        h.connection.start()
        h.send("""{"jsonrpc":"2.0","id":1,"method":"typed"}""")
        h.send("""{"jsonrpc":"2.0","id":2,"method":"crash"}""")

        val typed = awaitReply(h.output, "1")
        assertEquals(-32602, typed.errorCode())
        assertEquals("bad", typed.errorMessage())

        val crashed = awaitReply(h.output, "2")
        assertEquals(-32603, crashed.errorCode())
        assertEquals("x", crashed.errorMessage())
    }

    @Test
    fun notificationHandlerReceivesParams() {
        val h = newHarness()
        val received = AtomicReference<String?>()
        h.connection.onNotification("session/cancel") { params ->
            received.set(params?.getValue("sessionId")?.jsonPrimitive?.content)
        }
        h.connection.start()
        h.send("""{"jsonrpc":"2.0","method":"session/cancel","params":{"sessionId":"s1"}}""")

        assertEquals("s1", awaitValue("notification params") { received.get() })
    }

    @Test
    fun unknownNotificationProducesNoOutput() {
        val h = newHarness()
        h.connection.onRequest("ping") { buildJsonObject {} }
        h.connection.start()
        h.send("""{"jsonrpc":"2.0","method":"unknown/note","params":{}}""")
        h.send("""{"jsonrpc":"2.0","id":99,"method":"ping"}""")

        awaitReply(h.output, "99")
        assertEquals(1, h.output.lines().size)
    }

    @Test
    fun invalidJsonRepliesWithParseErrorAndNullId() {
        val h = newHarness()
        h.connection.start()
        h.send("not json")

        val reply = awaitReply(h.output, "null")
        assertTrue(reply.getValue("id") is JsonNull)
        assertEquals(-32700, reply.errorCode())
    }

    @Test
    fun sendRequestCompletesWithMatchingResponse() {
        val h = newHarness()
        h.connection.start()
        val future = h.connection.sendRequest("session/prompt", buildJsonObject { put("sessionId", "s1") })

        val outgoing = parse(awaitLines(h.output, 1).single())
        assertEquals("session/prompt", outgoing.getValue("method").jsonPrimitive.content)
        assertEquals("1", outgoing.getValue("id").jsonPrimitive.content)

        h.send("""{"jsonrpc":"2.0","id":1,"result":{"ok":true}}""")
        val result = future.get(TIMEOUT_MS, TimeUnit.MILLISECONDS).jsonObject
        assertEquals("true", result.getValue("ok").jsonPrimitive.content)
    }

    @Test
    fun errorResponseCompletesExceptionallyWithCode() {
        val h = newHarness()
        h.connection.start()
        val future = h.connection.sendRequest("session/new", buildJsonObject { put("cwd", "/tmp") })
        awaitLines(h.output, 1)

        h.send("""{"jsonrpc":"2.0","id":1,"error":{"code":-32602,"message":"bad params"}}""")

        val thrown = assertThrows(ExecutionException::class.java) {
            future.get(TIMEOUT_MS, TimeUnit.MILLISECONDS)
        }
        val cause = thrown.cause
        assertTrue(cause is AcpError)
        assertEquals(-32602, (cause as AcpError).code)
    }

    @Test
    fun slowRequestDoesNotBlockOtherRequests() {
        val h = newHarness()
        val release = CountDownLatch(1)
        h.connection.onRequest("slow") {
            release.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            buildJsonObject { put("slow", true) }
        }
        h.connection.onRequest("fast") { buildJsonObject { put("fast", true) } }
        h.connection.start()
        h.send("""{"jsonrpc":"2.0","id":1,"method":"slow"}""")
        h.send("""{"jsonrpc":"2.0","id":2,"method":"fast"}""")

        val fast = awaitReply(h.output, "2")
        assertEquals("true", fast.getValue("result").jsonObject.getValue("fast").jsonPrimitive.content)

        release.countDown()
        val slow = awaitReply(h.output, "1")
        assertEquals("true", slow.getValue("result").jsonObject.getValue("slow").jsonPrimitive.content)
    }

    @Test
    fun concurrentWritesNeverInterleaveLines() {
        val h = newHarness()
        h.connection.start()
        val writers = Executors.newFixedThreadPool(10)
        repeat(10) { threadIndex ->
            writers.execute {
                repeat(50) { seq ->
                    h.connection.sendNotification(
                        "tick",
                        buildJsonObject {
                            put("thread", threadIndex)
                            put("seq", seq)
                        },
                    )
                }
            }
        }
        writers.shutdown()
        assertTrue(writers.awaitTermination(TIMEOUT_MS, TimeUnit.MILLISECONDS))

        val lines = awaitLines(h.output, 500)
        assertEquals(500, lines.size)
        val seen = lines.map { line ->
            val message = parse(line)
            assertEquals("tick", message.getValue("method").jsonPrimitive.content)
            val params = message.getValue("params").jsonObject
            params.getValue("thread").jsonPrimitive.content + ":" + params.getValue("seq").jsonPrimitive.content
        }.toSet()
        assertEquals(500, seen.size)
    }

    @Test
    fun endOfInputCallsOnCloseOnceAndFailsPendingRequests() {
        val h = newHarness()
        val closes = AtomicInteger()
        h.connection.start { closes.incrementAndGet() }
        val future = h.connection.sendRequest("session/new", buildJsonObject { put("cwd", "/tmp") })
        awaitLines(h.output, 1)

        h.input.end()
        awaitValue("onClose") { closes.get().takeIf { it > 0 } }
        assertTrue(future.isCompletedExceptionally)

        h.connection.close()
        assertEquals(1, closes.get())

        val thrown = assertThrows(ExecutionException::class.java) {
            future.get(TIMEOUT_MS, TimeUnit.MILLISECONDS)
        }
        val cause = thrown.cause
        assertTrue(cause is AcpError)
        assertEquals(AcpErrorCodes.INTERNAL_ERROR, (cause as AcpError).code)
    }

    @Test
    fun stdoutWriteErrorFailsRequestInsteadOfHanging() {
        // PrintStream swallows the IOException and only reports it through checkError().
        val connection = AcpConnection(QueueInput(), PrintStream(FailingOutput(), true))
        try {
            connection.start()
            val future = connection.sendRequest("session/new", buildJsonObject { put("cwd", "/tmp") })

            val thrown = assertThrows(ExecutionException::class.java) {
                future.get(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            }
            val cause = thrown.cause
            assertTrue(cause is AcpError)
            assertEquals(AcpErrorCodes.INTERNAL_ERROR, (cause as AcpError).code)
        } finally {
            connection.close()
        }
    }

    @Test
    fun notificationsRunInArrivalOrderWithoutBlockingRequests() {
        val h = newHarness()
        val order = CopyOnWriteArrayList<String>()
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        h.connection.onNotification("step/first") {
            firstStarted.countDown()
            releaseFirst.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            order.add("first")
        }
        h.connection.onNotification("session/cancel") { order.add("cancel") }
        h.connection.onRequest("ping") { buildJsonObject {} }
        h.connection.start()

        h.send("""{"jsonrpc":"2.0","method":"step/first"}""")
        assertTrue(firstStarted.await(TIMEOUT_MS, TimeUnit.MILLISECONDS))
        // The cancel waits behind the running notification; a request sent in between is answered at once.
        h.send("""{"jsonrpc":"2.0","method":"session/cancel","params":{"sessionId":"s1"}}""")
        h.send("""{"jsonrpc":"2.0","id":5,"method":"ping"}""")
        awaitReply(h.output, "5")
        assertTrue(order.isEmpty())

        releaseFirst.countDown()
        awaitValue("both notifications") { order.takeIf { it.size == 2 } }
        assertEquals(listOf("first", "cancel"), order.toList())
    }

    private fun parse(line: String): JsonObject = Json.parseToJsonElement(line).jsonObject

    private fun JsonObject.errorCode(): Int =
        getValue("error").jsonObject.getValue("code").jsonPrimitive.content.toInt()

    private fun JsonObject.errorMessage(): String =
        getValue("error").jsonObject.getValue("message").jsonPrimitive.content

    private fun awaitReply(output: LineCollector, id: String): JsonObject =
        awaitValue("reply with id $id") {
            output.lines().map { parse(it) }.firstOrNull { reply ->
                reply["id"]?.jsonPrimitive?.content == id
            }
        }

    private fun awaitLines(output: LineCollector, count: Int): List<String> =
        awaitValue("$count output lines") { output.lines().takeIf { it.size >= count } }

    /** Polls [probe] every few milliseconds until it returns a non-null value or the timeout expires. */
    private fun <T : Any> awaitValue(what: String, probe: () -> T?): T {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS)
        while (true) {
            val value = probe()
            if (value != null) return value
            if (System.nanoTime() >= deadline) throw AssertionError("timed out waiting for $what")
            Thread.sleep(5)
        }
    }

    /** Input fed by the test. Blocks readers until data arrives; [end] or [close] makes it report EOF. */
    private class QueueInput : InputStream() {
        private val chunks = LinkedBlockingQueue<ByteArray>()
        private var current = ByteArray(0)
        private var position = 0

        @Volatile
        private var ended = false

        fun feed(text: String) {
            chunks.put(text.toByteArray(Charsets.UTF_8))
        }

        fun end() {
            chunks.put(END_MARKER)
        }

        override fun read(): Int {
            val single = ByteArray(1)
            return if (read(single, 0, 1) == -1) -1 else single[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (position >= current.size) {
                if (ended) return -1
                val next = chunks.take()
                if (next === END_MARKER) {
                    ended = true
                    return -1
                }
                current = next
                position = 0
            }
            val count = minOf(len, current.size - position)
            System.arraycopy(current, position, b, off, count)
            position += count
            return count
        }

        override fun close() {
            end()
        }
    }

    /** Thread-safe sink (ByteArrayOutputStream methods are synchronized). Only complete lines are returned. */
    private class LineCollector : ByteArrayOutputStream() {
        fun lines(): List<String> = String(toByteArray(), Charsets.UTF_8).split('\n').dropLast(1)
    }

    /** Output whose writes always fail, like a broken stdout pipe. */
    private class FailingOutput : OutputStream() {
        override fun write(b: Int) {
            throw IOException("broken pipe")
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            throw IOException("broken pipe")
        }
    }

    private class Harness {
        val input = QueueInput()
        val output = LineCollector()
        val connection = AcpConnection(input, output)

        fun send(line: String) {
            input.feed("$line\n")
        }
    }
}
