package br.com.ksfreitas.ccagentsseatsforair.bridge.permission

import br.com.ksfreitas.ccagentsseatsforair.bridge.i18n.BridgeMessages
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Sends session/request_permission to the ACP client. */
fun interface PermissionClient {
    fun requestPermission(params: JsonObject): CompletableFuture<JsonElement>
}

/**
 * Turns `approve` tool calls into ACP `session/request_permission` round trips.
 *
 * [decide] blocks the calling thread until the client answers. A tool the user allowed
 * "always" stays allowed for the rest of the session. [cancelPending] denies every
 * request still waiting, and is used on session/cancel.
 */
class PermissionBroker(
    private val sessionId: String,
    private val client: PermissionClient,
    /**
     * Builds the ACP toolCall object (toolCallId, title, kind, status, content?, locations?,
     * rawInput) for a request.
     */
    private val toolCallFor: (ApprovalRequest) -> JsonObject,
    private val messages: BridgeMessages,
    private val log: (String) -> Unit = {},
) {
    /** Tool names the user allowed with "allow always" in this session. */
    private val alwaysAllowed: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Requests sent to the client and not answered yet. */
    private val pending: MutableSet<CompletableFuture<JsonElement>> = ConcurrentHashMap.newKeySet()

    /** Incremented by [cancelPending]; lets [decide] notice a cancel that raced with its request. */
    private val cancelEpoch = AtomicLong()

    /** Blocks until the user answers. Tools allowed "always" in this session are allowed without asking. */
    fun decide(request: ApprovalRequest): ApprovalDecision {
        if (isAlwaysAllowed(request.toolName)) {
            log("auto-allowed ${request.toolName}")
            return ApprovalDecision.Allow(request.input)
        }
        val toolCall = toolCallFor(request)
        val title = stringOf(toolCall["title"])?.takeIf { it.isNotBlank() }
        val params = buildJsonObject {
            put("sessionId", sessionId)
            put("toolCall", toolCall)
            put(
                "options",
                JsonArray(
                    listOf(
                        option("allow_once", messages.get("perm.allowOnce")),
                        option("allow_always", messages.get("perm.allowAlways")),
                        option("reject_once", messages.get("perm.reject")),
                    ),
                ),
            )
            putJsonObject("_meta") {
                putJsonObject("jetbrains") {
                    putJsonObject("air") {
                        putJsonObject("permission") {
                            put("version", 1)
                            if (title != null) put("title", title)
                        }
                    }
                }
            }
        }
        val epoch = cancelEpoch.get()
        val future = client.requestPermission(params)
        pending.add(future)
        if (cancelEpoch.get() != epoch) {
            future.complete(CANCELLED_RESULT)
        }
        val kind = try {
            outcomeKind(future.get())
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            "interrupted"
        } catch (_: ExecutionException) {
            "error"
        } catch (_: CancellationException) {
            "cancelled"
        } finally {
            pending.remove(future)
        }
        log("permission ${request.toolName}: $kind")
        return when (kind) {
            "allow_once" -> ApprovalDecision.Allow(request.input)
            "allow_always" -> {
                alwaysAllowed.add(request.toolName)
                ApprovalDecision.Allow(request.input)
            }
            else -> ApprovalDecision.Deny(messages.get("perm.denied"))
        }
    }

    /** Answers every pending request as cancelled (→ Deny). Used on session/cancel. */
    fun cancelPending() {
        cancelEpoch.incrementAndGet()
        val iterator = pending.iterator()
        while (iterator.hasNext()) {
            val future = iterator.next()
            iterator.remove()
            future.complete(CANCELLED_RESULT)
        }
    }

    /** True when the user chose "allow always" for [toolName] earlier in this session. */
    fun isAlwaysAllowed(toolName: String): Boolean = toolName in alwaysAllowed

    /** One ACP permission option; its kind equals its optionId. */
    private fun option(optionId: String, name: String): JsonObject = buildJsonObject {
        put("optionId", optionId)
        put("name", name)
        put("kind", optionId)
    }

    /** Maps an ACP permission result to an option id, "cancelled" or "unknown". */
    private fun outcomeKind(result: JsonElement): String {
        val outcome = (result as? JsonObject)?.get("outcome") as? JsonObject ?: return UNKNOWN
        return when (stringOf(outcome["outcome"])) {
            "cancelled" -> "cancelled"
            "selected" -> optionKind(stringOf(outcome["optionId"]))
            else -> UNKNOWN
        }
    }

    private fun optionKind(optionId: String?): String =
        optionId?.takeIf { it in OPTION_IDS } ?: UNKNOWN

    private fun stringOf(element: JsonElement?): String? =
        (element as? JsonPrimitive)?.takeIf { it.isString }?.content

    private companion object {
        const val UNKNOWN = "unknown"
        val OPTION_IDS = setOf("allow_once", "allow_always", "reject_once")

        /** Result used by [cancelPending]. */
        val CANCELLED_RESULT: JsonElement = buildJsonObject {
            putJsonObject("outcome") { put("outcome", "cancelled") }
        }
    }
}
