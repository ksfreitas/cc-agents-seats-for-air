package br.com.ksfreitas.ccagentsseatsforair.shared

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.nio.file.Path
import java.time.Instant
import java.time.OffsetDateTime

/** Login state of a Claude Code profile. */
enum class AuthState { CONNECTED, DISCONNECTED, EXPIRED, UNKNOWN }

/** Result of `claude auth status`; only the fields the plugin uses are kept. */
data class AuthStatus(
    val state: AuthState,
    val authMethod: String?,
    val loginExpiresAt: String?,
    val configDirectory: String?,
) {
    companion object {
        private const val TIMEOUT_SECONDS = 15L

        /**
         * Maps the exit code and JSON output of `claude auth status` to a status.
         * A non-zero exit is DISCONNECTED, and so is exit 0 with "loggedIn": false. Invalid JSON with exit 0
         * is UNKNOWN. The output is parsed, never logged.
         */
        fun parse(exitCode: Int, stdout: String, now: Instant = Instant.now()): AuthStatus {
            val json = parseObject(stdout)
            if (exitCode != 0) {
                return AuthStatus(
                    state = AuthState.DISCONNECTED,
                    authMethod = json?.stringField("authMethod"),
                    loginExpiresAt = json?.stringField("loginExpiresAt"),
                    configDirectory = json?.stringField("configDirectory"),
                )
            }
            if (json == null) return unknown()
            val authMethod = json.stringField("authMethod")
            val loginExpiresAt = json.stringField("loginExpiresAt")
            val state = when {
                json.bool("loggedIn") == false -> AuthState.DISCONNECTED
                authMethod == "none" -> AuthState.DISCONNECTED
                isExpired(loginExpiresAt, now) -> AuthState.EXPIRED
                else -> AuthState.CONNECTED
            }
            return AuthStatus(state, authMethod, loginExpiresAt, json.stringField("configDirectory"))
        }

        /**
         * Runs `claude auth status` with the environment of [configDir], 15 s limit.
         * A timeout or any failure gives UNKNOWN. Credential files are never read.
         */
        fun check(claude: Path, configDir: String?, baseEnv: Map<String, String> = System.getenv()): AuthStatus =
            try {
                val env = ClaudeLocator.environmentFor(configDir, baseEnv)
                val result = ProcessRunner.run(
                    ClaudeLocator.command(claude, "auth", "status"),
                    env,
                    null,
                    TIMEOUT_SECONDS,
                )
                if (result.timedOut) unknown() else parse(result.exitCode, result.stdout)
            } catch (e: Exception) {
                unknown()
            }

        private fun unknown(): AuthStatus = AuthStatus(AuthState.UNKNOWN, null, null, null)

        private fun parseObject(stdout: String): JsonObject? =
            try {
                Json.parseToJsonElement(stdout) as? JsonObject
            } catch (e: SerializationException) {
                null
            }

        /** True when the value is an ISO-8601 instant, or epoch milliseconds, and it is before [now]. */
        private fun isExpired(value: String?, now: Instant): Boolean {
            val expiresAt = value?.let { toInstant(it) } ?: return false
            return expiresAt.isBefore(now)
        }

        /** Parses epoch milliseconds (numeric text) or an ISO-8601 date-time. Unknown formats give null. */
        private fun toInstant(value: String): Instant? {
            val text = value.trim()
            text.toLongOrNull()?.let { millis ->
                return runCatching { Instant.ofEpochMilli(millis) }.getOrNull()
            }
            return runCatching { Instant.parse(text) }.getOrNull()
                ?: runCatching { OffsetDateTime.parse(text).toInstant() }.getOrNull()
        }
    }
}

/** Text value of a JSON field; null when missing, JSON null, or not a primitive. */
private fun JsonObject.stringField(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
