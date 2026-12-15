package br.com.ksfreitas.ccagentsseatsforair.shared

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/** String value of [key], or null when absent, JSON null or not a JSON string. */
fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

/** Boolean value of [key], or null when absent, JSON null or not a JSON boolean. */
fun JsonObject.bool(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

/** Integer value of [key], or null when absent, JSON null or not a JSON number (numeric strings are rejected). */
fun JsonObject.long(key: String): Long? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

/** Object value of [key], or null when absent or not a JSON object. */
fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

/** Array value of [key], or null when absent or not a JSON array. */
fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

/** Copy with [key] set to [value] (null becomes JsonNull). Replaces in place if present, appends otherwise. */
fun JsonObject.with(key: String, value: JsonElement?): JsonObject {
    val copy = LinkedHashMap<String, JsonElement>(this)
    copy[key] = value ?: JsonNull
    return JsonObject(copy)
}

/** Copy without [key]. */
fun JsonObject.without(key: String): JsonObject {
    val copy = LinkedHashMap<String, JsonElement>(this)
    copy.remove(key)
    return JsonObject(copy)
}

/**
 * Builds a JSON object from pairs. Accepts String, Number, Boolean, null, JsonElement,
 * List and Map with String keys (recursively). Throws IllegalArgumentException for other types.
 */
fun jsonOf(vararg pairs: Pair<String, Any?>): JsonObject =
    JsonObject(pairs.associate { (key, value) -> key to toJsonElement(value) })

/** Converts a supported Kotlin value to a JsonElement. */
private fun toJsonElement(value: Any?): JsonElement = when (value) {
    null -> JsonNull
    is JsonElement -> value
    is String -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value)
    is Boolean -> JsonPrimitive(value)
    is List<*> -> JsonArray(value.map { toJsonElement(it) })
    is Map<*, *> -> JsonObject(
        value.entries.associate { (key, item) ->
            require(key is String) { "JSON object keys must be strings" }
            key to toJsonElement(item)
        },
    )
    else -> throw IllegalArgumentException("Unsupported JSON value type: ${value::class.qualifiedName}")
}
