package br.com.ksfreitas.ccagentsseatsforair.shared

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.io.IOException
import java.nio.file.Files

/**
 * One plan-limit window of a profile, as claude reports it in `rate_limit_event` messages.
 * [type] names the window (`five_hour`, `seven_day`, `seven_day_opus`, `seven_day_sonnet`); [status] is
 * `allowed`, `allowed_warning` or `rejected`, kept as a free string. [utilizationPercent] is 0..100, or null
 * when claude did not report it.
 */
data class RateLimitWindow(
    val type: String,
    val status: String,
    val utilizationPercent: Double?,
    val resetsAtEpochSeconds: Long?,
    val updatedAtEpochMillis: Long,
)

/** The stored usage of one profile: its plan-limit windows and the cost of its last session. */
data class UsageSnapshot(
    val profileId: String,
    val windows: Map<String, RateLimitWindow>,
    val sessionCostUsd: Double?,
    val updatedAtEpochMillis: Long,
)

/**
 * Per-profile usage cache in `usage/<profileId>.json`. The bridge writes it and the IDE status bar reads it.
 *
 * It stores only plan-limit percentages, reset times and the cost of the last session. It never stores
 * tokens, credentials or message content.
 *
 * Reads never throw on file content: a missing or corrupt file gives null. Writes go through [JsonFiles]
 * (atomic replace, file lock) and are also serialized by a JVM-wide lock. A corrupt file is renamed aside
 * by [JsonFiles] before it is rewritten. A profile id must match [PROFILE_ID_PATTERN], because it becomes a
 * file name; any other id throws [IllegalArgumentException].
 */
class UsageStore(private val paths: CcAgentsSeatsForAirPaths) {
    /** Usage of [profileId], or null when its file is missing, unreadable or has an unexpected shape. */
    fun load(profileId: String): UsageSnapshot? {
        val file = paths.usageFile(requireProfileId(profileId))
        if (!Files.exists(file)) return null
        return try {
            parse(profileId, JsonFiles.readObject(file, quarantine = false) { JsonObject(emptyMap()) })
        } catch (e: IOException) {
            null
        }
    }

    /** Usage of every profile that has a usage file, sorted by profile id. Unreadable files are skipped. */
    fun loadAll(): List<UsageSnapshot> {
        val dir = paths.usageDir
        if (!Files.isDirectory(dir)) return emptyList()
        val fileNames = try {
            Files.newDirectoryStream(dir, "*.json").use { entries -> entries.map { it.fileName.toString() } }
        } catch (e: IOException) {
            return emptyList()
        }
        return fileNames
            .filter { it.endsWith(".json") }
            .map { it.removeSuffix(".json") }
            .sorted()
            .mapNotNull { id ->
                // A file whose name is not a valid profile id is skipped, not fatal.
                try {
                    load(id)
                } catch (e: IllegalArgumentException) {
                    null
                }
            }
    }

    /**
     * Stores [window] for [profileId], replacing the window of the same type and keeping the others.
     * The snapshot's update time becomes the later of the stored one and the window's update time.
     */
    fun recordWindow(profileId: String, window: RateLimitWindow) {
        val file = paths.usageFile(requireProfileId(profileId))
        synchronized(LOCK) {
            JsonFiles.update(file, { JsonObject(emptyMap()) }) { old ->
                val windows = LinkedHashMap(windowsOf(old))
                windows[window.type] = windowJson(window)
                usageJson(
                    profileId = profileId,
                    windows = windows,
                    costUsd = old.double("sessionCostUsd"),
                    updatedAt = maxOf(old.long("updatedAt") ?: 0L, window.updatedAtEpochMillis),
                )
            }
        }
    }

    /** Stores [costUsd] as the cost of the last session of [profileId], replacing the previous value. */
    fun recordCost(profileId: String, costUsd: Double) {
        require(costUsd.isFinite()) { "The session cost must be a finite number" }
        val file = paths.usageFile(requireProfileId(profileId))
        synchronized(LOCK) {
            JsonFiles.update(file, { JsonObject(emptyMap()) }) { old ->
                usageJson(
                    profileId = profileId,
                    windows = windowsOf(old),
                    costUsd = costUsd,
                    updatedAt = System.currentTimeMillis(),
                )
            }
        }
    }

    private fun requireProfileId(profileId: String): String {
        require(PROFILE_ID_PATTERN.matches(profileId)) { "Invalid profile id for usage: $profileId" }
        return profileId
    }

    private fun parse(profileId: String, root: JsonObject): UsageSnapshot? {
        val updatedAt = root.long("updatedAt") ?: return null
        val windows = LinkedHashMap<String, RateLimitWindow>()
        for ((type, element) in windowsOf(root)) {
            parseWindow(type, element)?.let { windows[type] = it }
        }
        return UsageSnapshot(
            profileId = profileId,
            windows = windows,
            sessionCostUsd = root.double("sessionCostUsd"),
            updatedAtEpochMillis = updatedAt,
        )
    }

    private fun parseWindow(type: String, element: JsonElement): RateLimitWindow? {
        val window = element as? JsonObject ?: return null
        return RateLimitWindow(
            type = type,
            status = window.string("status") ?: return null,
            utilizationPercent = window.double("utilization")?.takeIf { it.isFinite() },
            resetsAtEpochSeconds = window.long("resetsAt"),
            updatedAtEpochMillis = window.long("updatedAt") ?: return null,
        )
    }

    companion object {
        /** Profile ids accepted by the store. Each id becomes a file name, so no separators are allowed. */
        private val PROFILE_ID_PATTERN = Regex("^[A-Za-z0-9._-]+$")

        /** JVM-wide lock for the read-modify-write of the usage files. */
        private val LOCK = Any()

        /**
         * Converts a utilization to a percentage in 0..100. claude may report a fraction (0.42) or a
         * percentage (42): values up to 1.0 are read as fractions. Null and NaN give null.
         */
        fun normalizeUtilization(raw: Double?): Double? {
            if (raw == null || raw.isNaN()) return null
            val percent = if (raw <= 1.0) raw * 100.0 else raw
            return percent.coerceIn(0.0, 100.0)
        }
    }
}

/** Double value of [key], or null when absent, JSON null or not a JSON number. */
private fun JsonObject.double(key: String): Double? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

/** The "windows" object of a usage file, or an empty map when it is absent or not an object. */
private fun windowsOf(root: JsonObject): Map<String, JsonElement> = root.obj("windows") ?: emptyMap()

/** A JSON number, or JSON null for a missing value. */
private fun numberJson(value: Number?): JsonElement = if (value == null) JsonNull else JsonPrimitive(value)

private fun windowJson(window: RateLimitWindow): JsonObject = JsonObject(
    mapOf<String, JsonElement>(
        "status" to JsonPrimitive(window.status),
        "utilization" to numberJson(window.utilizationPercent?.takeIf { it.isFinite() }),
        "resetsAt" to numberJson(window.resetsAtEpochSeconds),
        "updatedAt" to JsonPrimitive(window.updatedAtEpochMillis),
    ),
)

private fun usageJson(
    profileId: String,
    windows: Map<String, JsonElement>,
    costUsd: Double?,
    updatedAt: Long,
): JsonObject = JsonObject(
    mapOf<String, JsonElement>(
        "profileId" to JsonPrimitive(profileId),
        "updatedAt" to JsonPrimitive(updatedAt),
        "sessionCostUsd" to numberJson(costUsd),
        "windows" to JsonObject(windows),
    ),
)
