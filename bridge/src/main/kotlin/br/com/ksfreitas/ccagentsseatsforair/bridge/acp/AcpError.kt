package br.com.ksfreitas.ccagentsseatsforair.bridge.acp

import kotlinx.serialization.json.JsonElement

/** Standard JSON-RPC 2.0 error codes used by the bridge. */
object AcpErrorCodes {
    const val PARSE_ERROR = -32700
    const val INVALID_REQUEST = -32600
    const val METHOD_NOT_FOUND = -32601
    const val INVALID_PARAMS = -32602
    const val INTERNAL_ERROR = -32603
}

/** JSON-RPC error; thrown by handlers to be returned to the peer as an "error" object. */
class AcpError(
    val code: Int,
    override val message: String,
    val data: JsonElement? = null,
) : RuntimeException(message)
