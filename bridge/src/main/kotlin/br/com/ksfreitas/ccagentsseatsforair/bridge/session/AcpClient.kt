package br.com.ksfreitas.ccagentsseatsforair.bridge.session

import br.com.ksfreitas.ccagentsseatsforair.bridge.permission.PermissionClient
import kotlinx.serialization.json.JsonObject

/** What sessions need from the ACP connection (implemented by AcpAgent over AcpConnection). */
interface AcpClient : PermissionClient {
    /** Sends session/update {"sessionId":..,"update":update}. */
    fun sendUpdate(sessionId: String, update: JsonObject)

    /** Sends the _auth/status_update notification that names the account of the chat: label and "Claude Code" as detail. */
    fun sendAuthStatus(label: String)
}
