package br.com.ksfreitas.ccagentsseatsforair.bridge.permission

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A permission question raised by Claude Code through the `approve` MCP tool. */
data class ApprovalRequest(
    val toolName: String,
    val input: JsonObject,
    val toolUseId: String?,
)

/** The user's answer to an [ApprovalRequest]. */
sealed interface ApprovalDecision {
    /** Lets the tool run, with [updatedInput] as its arguments. */
    data class Allow(val updatedInput: JsonObject) : ApprovalDecision

    /** Refuses the tool call; [message] is returned to Claude. */
    data class Deny(val message: String) : ApprovalDecision
}

/** JSON text returned to Claude Code as the tool result. */
fun ApprovalDecision.toToolText(): String = when (this) {
    is ApprovalDecision.Allow -> allowText(updatedInput)
    is ApprovalDecision.Deny -> denyText(message)
}

/**
 * Reads the `approve` tool arguments defensively. Both snake_case and camelCase keys are accepted.
 * Returns null when the tool name is missing or blank.
 */
fun parseApprovalRequest(arguments: JsonObject?): ApprovalRequest? {
    if (arguments == null) return null
    val toolName = arguments["tool_name"].asStringOrNull()
        ?: arguments["toolName"].asStringOrNull()
        ?: return null
    if (toolName.isBlank()) return null
    val input = (arguments["input"] as? JsonObject)
        ?: (arguments["tool_input"] as? JsonObject)
        ?: JsonObject(emptyMap())
    val toolUseId = arguments["tool_use_id"].asStringOrNull()
        ?: arguments["toolUseId"].asStringOrNull()
    return ApprovalRequest(toolName, input, toolUseId)
}

/** The string held by a JSON primitive, or null for any other element. */
internal fun JsonElement?.asStringOrNull(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun allowText(updatedInput: JsonObject): String = buildJsonObject {
    put("behavior", "allow")
    put("updatedInput", updatedInput)
}.toString()

private fun denyText(message: String): String = buildJsonObject {
    put("behavior", "deny")
    put("message", message)
}.toString()
