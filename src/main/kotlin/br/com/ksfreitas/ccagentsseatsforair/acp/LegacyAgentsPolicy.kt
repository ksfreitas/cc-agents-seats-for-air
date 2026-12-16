package br.com.ksfreitas.ccagentsseatsforair.acp

import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import br.com.ksfreitas.ccagentsseatsforair.shared.JsonFiles
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfilesConfig
import br.com.ksfreitas.ccagentsseatsforair.shared.arr
import br.com.ksfreitas.ccagentsseatsforair.shared.jsonOf
import br.com.ksfreitas.ccagentsseatsforair.shared.obj
import br.com.ksfreitas.ccagentsseatsforair.shared.string
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.time.Duration
import java.time.Instant

/**
 * Decides which accounts keep a legacy acp.json agent while the catalog mode is on (ADR-015). The window opens once,
 * the first time it is asked: for 14 days when the default profile is older than one hour (the plugin was in use, so
 * Air may hold chat rows under the old agent ids), already expired on a fresh install. Only the accounts that existed
 * when it opened keep a legacy agent. The window is kept in state.json under "legacyAgents".
 */
object LegacyAgentsPolicy {
    /** Days the window stays open after it opens. */
    const val RETENTION_DAYS = 14L

    /** Age the default profile must have to show that the plugin was already in use. */
    val MIN_PROFILE_AGE: Duration = Duration.ofHours(1)

    /** Key of the window in state.json. */
    private const val STATE_KEY = "legacyAgents"

    /** The window: legacy agents are kept until [until], for the accounts in [profileIds]. */
    data class Window(val until: Instant, val profileIds: Set<String>)

    /** The window in force and the accounts that get a legacy agent now. */
    data class Selection(val window: Window, val profiles: List<Profile>)

    /**
     * Pure: opens the window when [stored] is null, then picks the profiles it still covers at [now]. Profiles keep
     * their order in [config]; an account created after the window opened is left out, and a removed one is gone.
     */
    fun select(stored: Window?, config: ProfilesConfig, now: Instant): Selection {
        val window = stored ?: openWindow(config, now)
        val profiles = if (now.isBefore(window.until)) {
            config.profiles.filter { it.id in window.profileIds }
        } else {
            emptyList()
        }
        return Selection(window, profiles)
    }

    /**
     * A new window for [config] at [now]. It runs for [RETENTION_DAYS] when the default profile is older than
     * [MIN_PROFILE_AGE] or its createdAt cannot be read, and is already closed (until = now) otherwise. It covers
     * every profile that exists now.
     */
    private fun openWindow(config: ProfilesConfig, now: Instant): Window {
        val defaultProfile = config.profiles.firstOrNull { it.isDefault }
        val created = defaultProfile?.let { runCatching { Instant.parse(it.createdAt) }.getOrNull() }
        val inUse = defaultProfile == null || created == null || created.isBefore(now.minus(MIN_PROFILE_AGE))
        val until = if (inUse) now.plus(Duration.ofDays(RETENTION_DAYS)) else now
        return Window(until, config.profiles.map { it.id }.toSet())
    }

    /**
     * The window saved in state.json, or null when it is missing or malformed. An unreadable `until` (not a full UTC
     * instant such as 2020-01-01T00:00:00Z) counts as no window and opens a new one.
     */
    fun read(paths: CcAgentsSeatsForAirPaths): Window? =
        parse(JsonFiles.readObject(paths.stateFile) { JsonObject(emptyMap()) })

    /** The window held under [STATE_KEY] in [state], or null when it is missing or unreadable. */
    private fun parse(state: JsonObject): Window? {
        val legacy = state.obj(STATE_KEY) ?: return null
        val text = legacy.string("until") ?: return null
        val until = runCatching { Instant.parse(text) }.getOrNull() ?: return null
        val ids = legacy.arr("profiles") ?: return null
        val profileIds = ids.map { (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content ?: return null }
        return Window(until, profileIds.toSet())
    }

    /**
     * Saves [window] in state.json unless a readable window is already there (two concurrent first calls then
     * agree), keeping every other field; returns the window in force.
     */
    fun write(paths: CcAgentsSeatsForAirPaths, window: Window): Window {
        val windowJson = buildJsonObject {
            put("until", JsonPrimitive(window.until.toString()))
            put("profiles", JsonArray(window.profileIds.map { JsonPrimitive(it) }))
        }
        var winner = window
        JsonFiles.update(paths.stateFile, { jsonOf("version" to 1, "acpKeys" to emptyList<String>()) }) { old ->
            val existing = parse(old)
            if (existing != null) {
                winner = existing
                old
            } else {
                JsonObject(old + (STATE_KEY to windowJson))
            }
        }
        return winner
    }

    /**
     * The legacy entries to write now. Reads the window from state.json; when none is readable, opens one and saves
     * it with [write], which keeps a window another call saved first. Returns [AcpJsonSync.legacyEntries] for the
     * profiles the window in force still covers at [now], or an empty list.
     */
    fun entriesFor(
        paths: CcAgentsSeatsForAirPaths,
        config: ProfilesConfig,
        now: Instant,
        javaPath: String,
        bridgeJar: String,
        localeTag: String,
    ): List<AcpAgentEntry> {
        val stored = read(paths)
        val window = stored ?: write(paths, select(null, config, now).window)
        val selection = select(window, config, now)
        return if (selection.profiles.isEmpty()) {
            emptyList()
        } else {
            AcpJsonSync.legacyEntries(config.copy(profiles = selection.profiles), javaPath, bridgeJar, localeTag)
        }
    }
}
