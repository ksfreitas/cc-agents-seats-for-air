package br.com.ksfreitas.ccagentsseatsforair.bridge.permission

import br.com.ksfreitas.ccagentsseatsforair.bridge.i18n.BridgeMessages
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PermissionBrokerTest {

    private val sessionId = "session-1"
    private val messages = BridgeMessages("en")
    private val deniedText = messages.get("perm.denied")

    /** Fake ACP client that records every params object and answers with the future from [answer]. */
    private class FakeClient(
        private val answer: () -> CompletableFuture<JsonElement> = { CompletableFuture() },
    ) : PermissionClient {
        val calls = CopyOnWriteArrayList<JsonObject>()
        val firstCall = CountDownLatch(1)

        override fun requestPermission(params: JsonObject): CompletableFuture<JsonElement> {
            calls.add(params)
            firstCall.countDown()
            return answer()
        }
    }

    @Test
    fun allowOnceReturnsAllowWithSameInputAndSendsOptions() {
        val client = FakeClient { CompletableFuture.completedFuture(selected("allow_once")) }
        val broker = newBroker(client)
        val request = bashRequest()

        assertEquals(ApprovalDecision.Allow(request.input), broker.decide(request))

        val params = client.calls.single()
        assertEquals(sessionId, params.getValue("sessionId").jsonPrimitive.content)
        assertEquals(expectedToolCall(request), params["toolCall"])
        assertEquals(
            listOf(
                Triple("allow_once", messages.get("perm.allowOnce"), "allow_once"),
                Triple("allow_always", messages.get("perm.allowAlways"), "allow_always"),
                Triple("reject_once", messages.get("perm.reject"), "reject_once"),
            ),
            optionsOf(params),
        )
        assertFalse(broker.isAlwaysAllowed("Bash"))
    }

    @Test
    fun allowAlwaysIsRememberedForTheSession() {
        val client = FakeClient { CompletableFuture.completedFuture(selected("allow_always")) }
        val broker = newBroker(client)
        val first = bashRequest()

        assertEquals(ApprovalDecision.Allow(first.input), broker.decide(first))
        assertTrue(broker.isAlwaysAllowed("Bash"))

        val second = bashRequest(
            input = buildJsonObject { put("command", "pwd") },
            toolUseId = "tu-2",
        )
        assertEquals(ApprovalDecision.Allow(second.input), broker.decide(second))
        assertEquals(1, client.calls.size)
    }

    @Test
    fun rejectOnceDeniesWithLocalizedMessage() {
        val client = FakeClient { CompletableFuture.completedFuture(selected("reject_once")) }
        val broker = newBroker(client)

        assertEquals(ApprovalDecision.Deny(deniedText), broker.decide(bashRequest()))
        assertFalse(broker.isAlwaysAllowed("Bash"))
    }

    @Test
    fun cancelledOutcomeDenies() {
        val client = FakeClient { CompletableFuture.completedFuture(outcomeOnly("cancelled")) }

        assertEquals(ApprovalDecision.Deny(deniedText), newBroker(client).decide(bashRequest()))
    }

    @Test
    fun failedFutureDenies() {
        val client = FakeClient {
            CompletableFuture<JsonElement>().apply {
                completeExceptionally(IllegalStateException("client failed"))
            }
        }

        assertEquals(ApprovalDecision.Deny(deniedText), newBroker(client).decide(bashRequest()))
    }

    @Test
    fun unknownOptionIdDenies() {
        val client = FakeClient { CompletableFuture.completedFuture(selected("allow_forever")) }

        assertEquals(ApprovalDecision.Deny(deniedText), newBroker(client).decide(bashRequest()))
    }

    @Test
    fun selectedWithoutOptionIdDenies() {
        val client = FakeClient { CompletableFuture.completedFuture(outcomeOnly("selected")) }

        assertEquals(ApprovalDecision.Deny(deniedText), newBroker(client).decide(bashRequest()))
    }

    @Test
    fun cancelPendingDeniesBlockedDecision() {
        val client = FakeClient()
        val broker = newBroker(client)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val decision = CompletableFuture.supplyAsync({ broker.decide(bashRequest()) }, executor)
            assertTrue(client.firstCall.await(2, TimeUnit.SECONDS))

            // decide() registers its future right after the client call returns, so keep
            // cancelling until the blocked decision is answered (bounded by the 2 s deadline).
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (!decision.isDone && System.nanoTime() < deadline) {
                broker.cancelPending()
                Thread.sleep(10)
            }

            assertEquals(ApprovalDecision.Deny(deniedText), decision.get(2, TimeUnit.SECONDS))
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun requestParamsCarryJetBrainsAirPermissionMeta() {
        val client = FakeClient { CompletableFuture.completedFuture(selected("allow_once")) }
        val broker = newBroker(client)
        val request = bashRequest()

        assertEquals(ApprovalDecision.Allow(request.input), broker.decide(request))

        val params = client.calls.single()
        val toolCall = params.getValue("toolCall") as JsonObject
        val meta = params.getValue("_meta") as JsonObject
        val jetbrains = meta.getValue("jetbrains") as JsonObject
        val air = jetbrains.getValue("air") as JsonObject
        val permission = air.getValue("permission") as JsonObject
        assertEquals("1", permission.getValue("version").jsonPrimitive.content)
        assertEquals(
            toolCall.getValue("title").jsonPrimitive.content,
            permission.getValue("title").jsonPrimitive.content,
        )
    }

    private fun newBroker(client: PermissionClient): PermissionBroker = PermissionBroker(
        sessionId = sessionId,
        client = client,
        toolCallFor = { request -> expectedToolCall(request) },
        messages = messages,
    )

    private fun bashRequest(
        input: JsonObject = buildJsonObject { put("command", "ls -la") },
        toolUseId: String? = "tu-1",
    ): ApprovalRequest = ApprovalRequest(toolName = "Bash", input = input, toolUseId = toolUseId)

    private fun expectedToolCall(request: ApprovalRequest): JsonObject = buildJsonObject {
        put("toolCallId", request.toolUseId ?: "perm-1")
        put("title", request.toolName)
        put("kind", "execute")
        put("status", "pending")
        put("rawInput", request.input)
    }

    private fun selected(optionId: String): JsonElement = buildJsonObject {
        putJsonObject("outcome") {
            put("outcome", "selected")
            put("optionId", optionId)
        }
    }

    private fun outcomeOnly(kind: String): JsonElement = buildJsonObject {
        putJsonObject("outcome") { put("outcome", kind) }
    }

    /** (optionId, name, kind) of each option in the params sent to the client. */
    private fun optionsOf(params: JsonObject): List<Triple<String, String, String>> =
        (params.getValue("options") as JsonArray).map { element ->
            val option = element as JsonObject
            Triple(
                option.getValue("optionId").jsonPrimitive.content,
                option.getValue("name").jsonPrimitive.content,
                option.getValue("kind").jsonPrimitive.content,
            )
        }
}
