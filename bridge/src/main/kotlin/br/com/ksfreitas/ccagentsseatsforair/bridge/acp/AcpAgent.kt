package br.com.ksfreitas.ccagentsseatsforair.bridge.acp

import br.com.ksfreitas.ccagentsseatsforair.bridge.BridgeArgs
import br.com.ksfreitas.ccagentsseatsforair.bridge.BridgeLog
import br.com.ksfreitas.ccagentsseatsforair.bridge.BridgeVersion
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.ClaudeProcess
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.ClaudeRunnerFactory
import br.com.ksfreitas.ccagentsseatsforair.bridge.i18n.BridgeMessages
import br.com.ksfreitas.ccagentsseatsforair.bridge.session.AcpClient
import br.com.ksfreitas.ccagentsseatsforair.bridge.session.BridgeEnvironment
import br.com.ksfreitas.ccagentsseatsforair.bridge.session.ModeOptions
import br.com.ksfreitas.ccagentsseatsforair.bridge.session.SessionManager
import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * ACP agent side of the bridge. Answers initialize and authenticate, and routes session/new, session/list,
 * session/load, session/resume, session/delete, session/prompt, session/cancel, session/set_mode,
 * session/set_model and session/set_config_option to a [SessionManager]. With [BridgeArgs.legacy] it answers only
 * initialize, authenticate, an empty session/list and a session/delete that keeps the transcript.
 */
class AcpAgent(
    private val connection: AcpConnection,
    private val args: BridgeArgs,
    private val log: BridgeLog,
    paths: CcAgentsSeatsForAirPaths = args.home?.let { CcAgentsSeatsForAirPaths(home = it) } ?: CcAgentsSeatsForAirPaths(),
    private val messages: BridgeMessages = BridgeMessages(args.locale),
    runnerFactory: ClaudeRunnerFactory = ClaudeProcess.factory { log.info(it) },
    env: BridgeEnvironment = BridgeEnvironment.Default,
) {
    /** Sends session updates and permission requests over the ACP connection. */
    private val client: AcpClient = object : AcpClient {
        override fun sendUpdate(sessionId: String, update: JsonObject) {
            connection.sendNotification(
                "session/update",
                buildJsonObject {
                    put("sessionId", sessionId)
                    put("update", update)
                },
            )
        }

        override fun requestPermission(params: JsonObject): CompletableFuture<JsonElement> =
            connection.sendRequest("session/request_permission", params)

        override fun sendAuthStatus(label: String) {
            connection.sendNotification(
                "_auth/status_update",
                buildJsonObject {
                    putJsonObject("authStatus") {
                        put("kind", "account")
                        put("label", label)
                        put("detail", "Claude Code")
                    }
                },
            )
        }
    }

    private val sessions = SessionManager(client, args, paths, messages, log, runnerFactory, env)

    /** Set by the first [shutdown] call so that later calls do nothing. */
    private val shutdownDone = AtomicBoolean(false)

    /** Registers the ACP handlers on the connection. */
    fun register() {
        if (args.legacy) {
            registerLegacy()
            return
        }
        connection.onRequest("initialize") { params -> initialize(params) }
        connection.onRequest("authenticate") { buildJsonObject {} }
        connection.onRequest("session/new") { params -> newSessionRequest(params) }
        connection.onRequest("session/list") { params -> listSessionsRequest(params) }
        connection.onRequest("session/load") { params -> loadSessionRequest(params, replay = true) }
        connection.onRequest("session/resume") { params -> loadSessionRequest(params, replay = false) }
        connection.onRequest("session/delete") { params -> deleteSessionRequest(params) }
        connection.onRequest("session/prompt") { params -> promptRequest(params) }
        connection.onRequest("session/set_mode") { params -> setModeRequest(params) }
        connection.onRequest("session/set_model") { params -> setModelRequest(params) }
        connection.onRequest("session/set_config_option") { params -> setConfigOptionRequest(params) }
        connection.onRequest("_session/async_task/stop") { params -> stopAsyncTaskRequest(params) }
        connection.onNotification("session/cancel") { params -> cancelNotification(params) }
    }

    /**
     * Handlers of the legacy agent: the acp.json agent that keeps the chat rows Air saved before catalog mode, so
     * Air can delete them. It lists nothing, so it adds no row; session/delete drops only Air's row and keeps the
     * transcript, which the account's catalog agent still lists; opening or starting a chat is refused.
     * Kept only for the acp.json entries written by plugin versions 0.1.27 to 0.1.30, which Air may still start
     * until the IDE restarts after the update; the plugin no longer writes them.
     */
    private fun registerLegacy() {
        connection.onRequest("initialize") { params -> initialize(params) }
        connection.onRequest("authenticate") { buildJsonObject {} }
        connection.onRequest("session/list") { params ->
            cwdParam(params)
            log.info("session/list legacy count=0")
            buildJsonObject { putJsonArray("sessions") {} }
        }
        connection.onRequest("session/delete") { params ->
            val sessionId = sessionIdParam(params)
            log.info("session/delete legacy sessionId=$sessionId transcript kept")
            buildJsonObject {}
        }
        for (method in listOf("session/new", "session/load", "session/resume", "session/prompt")) {
            connection.onRequest(method) {
                throw AcpError(AcpErrorCodes.INVALID_REQUEST, messages.get("legacy.agent.readOnly"))
            }
        }
        connection.onNotification("session/cancel") { }
    }

    /** Stops every session; called when the ACP input closes or the JVM exits. Idempotent. */
    fun shutdown() {
        if (!shutdownDone.compareAndSet(false, true)) return
        sessions.shutdown()
    }

    /** Logs the client's request and always answers with protocol version 1. */
    private fun initialize(params: JsonObject?): JsonElement {
        log.info("initialize params: ${params ?: "null"}")
        return buildJsonObject {
            put("protocolVersion", PROTOCOL_VERSION)
            putJsonObject("agentCapabilities") {
                put("loadSession", true)
                putJsonObject("promptCapabilities") {
                    put("image", false)
                    put("audio", false)
                    put("embeddedContext", true)
                }
                putJsonObject("mcpCapabilities") {
                    put("http", true)
                    put("sse", true)
                }
                // resume is not advertised: Air then reopens chats with session/load, which replays the saved conversation.
                putJsonObject("sessionCapabilities") {
                    putJsonObject("delete") {}
                    putJsonObject("list") {}
                }
            }
            putJsonArray("authMethods") {}
            putJsonObject("agentInfo") {
                put("name", BridgeVersion.NAME)
                put("title", BridgeVersion.TITLE)
                put("version", BridgeVersion.version)
            }
        }
    }

    /** session/new: creates the session and answers its id, its modes and its config options. */
    private fun newSessionRequest(params: JsonObject?): JsonElement {
        val cwd = cwdParam(params)
        val result = sessions.newSession(cwd, params?.get("mcpServers") as? JsonArray)
        log.info("session/new sessionId=${result.sessionId}")
        return buildJsonObject {
            put("sessionId", result.sessionId)
            put("modes", ModeOptions.modeState(result.modeId, messages))
            put("configOptions", sessions.configOptions(result.sessionId))
        }
    }

    /**
     * session/list: the saved claude conversations of the requested cwd, newest first, for this bridge's profile.
     * The cursor is the index of the first entry of the page. Titles are never logged.
     */
    private fun listSessionsRequest(params: JsonObject?): JsonElement {
        val cwd = cwdParam(params)
        val start = ((params?.get("cursor") as? JsonPrimitive)?.contentOrNull)?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val all = sessions.listSessions(cwd)
        val page = all.drop(start).take(LIST_PAGE_SIZE)
        log.info("session/list count=${page.size} total=${all.size}")
        return buildJsonObject {
            putJsonArray("sessions") {
                page.forEach { summary ->
                    add(
                        buildJsonObject {
                            put("sessionId", summary.sessionId)
                            put("cwd", cwd.toString())
                            put("title", summary.title)
                            put("updatedAt", summary.updatedAt.toString())
                        },
                    )
                }
            }
            if (start + page.size < all.size) put("nextCursor", (start + page.size).toString())
        }
    }

    /**
     * session/load replays the saved conversation as session/update notifications before answering; session/resume
     * does not. Both attach the client to the saved session and answer its modes and config options. The next prompt
     * resumes claude with --resume.
     */
    private fun loadSessionRequest(params: JsonObject?, replay: Boolean): JsonElement {
        val sessionId = sessionIdParam(params)
        val cwd = cwdParam(params)
        val result = sessions.loadSession(sessionId, cwd, params?.get("mcpServers") as? JsonArray, replay)
        log.info("session/load sessionId=$sessionId replay=$replay")
        return buildJsonObject {
            put("modes", ModeOptions.modeState(result.modeId, messages))
            put("configOptions", sessions.configOptions(sessionId))
        }
    }

    /**
     * session/delete: closes the session when it is open and deletes its saved claude transcript. Answers an empty
     * object. Air only sends it for idle sessions.
     */
    private fun deleteSessionRequest(params: JsonObject?): JsonElement {
        val sessionId = sessionIdParam(params)
        val removed = sessions.deleteSession(sessionId)
        log.info("session/delete sessionId=$sessionId removed=$removed")
        return buildJsonObject {}
    }

    /**
     * session/prompt: runs one turn and answers its stopReason, with the token usage of the turn when claude
     * reported one. The prompt content is never logged.
     */
    private fun promptRequest(params: JsonObject?): JsonElement {
        val sessionId = sessionIdParam(params)
        val prompt = params?.get("prompt") as? JsonArray
            ?: throw AcpError(AcpErrorCodes.INVALID_PARAMS, "prompt is required")
        log.info("session/prompt sessionId=$sessionId")
        val outcome = sessions.prompt(sessionId, prompt)
        return buildJsonObject {
            put("stopReason", outcome.stopReason)
            outcome.usage?.let { put("usage", it) }
        }
    }

    /** session/set_mode: changes the permission mode; the session then sends current_mode_update. */
    private fun setModeRequest(params: JsonObject?): JsonElement {
        val sessionId = sessionIdParam(params)
        val modeId = stringParam(params, "modeId")
            ?: throw AcpError(AcpErrorCodes.INVALID_PARAMS, "modeId is required")
        log.info("session/set_mode sessionId=$sessionId")
        sessions.setMode(sessionId, modeId)
        return buildJsonObject {}
    }

    /**
     * session/set_config_option: changes one config option of the session ("mode", "model", "effort", "account",
     * "autocompact", "fallbackModel", "chrome", "safeMode" or "maxBudget"). The new value applies on the next
     * claude start. "account" moves the chat to another account: the conversation is copied to that account when the
     * next message is sent, and the message then runs there. The answer carries the config options
     * with their new current values.
     */
    private fun setConfigOptionRequest(params: JsonObject?): JsonElement {
        val sessionId = sessionIdParam(params)
        val configId = stringParam(params, "configId") ?: stringParam(params, "id")
            ?: throw AcpError(AcpErrorCodes.INVALID_PARAMS, "configId is required")
        val value = stringParam(params, "value")
            ?: throw AcpError(AcpErrorCodes.INVALID_PARAMS, "value is required")
        log.info("session/set_config_option sessionId=$sessionId")
        sessions.setOption(sessionId, configId, value)
        return buildJsonObject {
            put("configOptions", sessions.configOptions(sessionId))
        }
    }

    /** session/set_model: changes the Claude model of the session. The new model applies on the next claude start. */
    private fun setModelRequest(params: JsonObject?): JsonElement {
        val sessionId = sessionIdParam(params)
        val modelId = stringParam(params, "modelId")
            ?: throw AcpError(AcpErrorCodes.INVALID_PARAMS, "modelId is required")
        log.info("session/set_model sessionId=$sessionId")
        sessions.setOption(sessionId, ModeOptions.MODEL_CONFIG_ID, modelId)
        return buildJsonObject {}
    }

    /**
     * _session/async_task/stop: asks claude to stop one async task of the session. Answers {"stopped": true} when the
     * request was written to a live claude process, and {"stopped": false} otherwise.
     */
    private fun stopAsyncTaskRequest(params: JsonObject?): JsonElement {
        val sessionId = sessionIdParam(params)
        val asyncTaskId = stringParam(params, "asyncTaskId")
            ?: throw AcpError(AcpErrorCodes.INVALID_PARAMS, "asyncTaskId is required")
        log.info("_session/async_task/stop sessionId=$sessionId")
        val stopped = sessions.stopAsyncTask(sessionId, asyncTaskId)
        return buildJsonObject { put("stopped", stopped) }
    }

    /** session/cancel notification: stops the running turn of the session, if there is one. */
    private fun cancelNotification(params: JsonObject?) {
        val sessionId = stringParam(params, "sessionId") ?: return
        log.info("session/cancel sessionId=$sessionId")
        sessions.cancel(sessionId)
    }

    /** The string value of [key], or null when it is missing or not a JSON string. */
    private fun stringParam(params: JsonObject?, key: String): String? =
        (params?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun sessionIdParam(params: JsonObject?): String =
        stringParam(params, "sessionId") ?: throw AcpError(AcpErrorCodes.INVALID_PARAMS, "sessionId is required")

    /** The cwd of a request as a path. A missing or invalid cwd is an invalid-params error. */
    private fun cwdParam(params: JsonObject?): Path {
        val cwdText = stringParam(params, "cwd") ?: throw AcpError(AcpErrorCodes.INVALID_PARAMS, "cwd is required")
        return try {
            Path.of(cwdText)
        } catch (_: InvalidPathException) {
            throw AcpError(AcpErrorCodes.INVALID_PARAMS, "invalid cwd")
        }
    }

    companion object {
        private const val PROTOCOL_VERSION = 1

        /** Number of saved conversations in one session/list page. */
        private const val LIST_PAGE_SIZE = 100
    }
}
