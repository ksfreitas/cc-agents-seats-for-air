package br.com.ksfreitas.ccagentsseatsforair.acp

import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import br.com.ksfreitas.ccagentsseatsforair.shared.JsonFiles
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfilesConfig
import br.com.ksfreitas.ccagentsseatsforair.shared.arr
import br.com.ksfreitas.ccagentsseatsforair.shared.jsonOf
import br.com.ksfreitas.ccagentsseatsforair.shared.obj
import br.com.ksfreitas.ccagentsseatsforair.shared.with
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.charset.CharacterCodingException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** One agent server written to `agent_servers` in acp.json. */
data class AcpAgentEntry(
    /** Key in `agent_servers`, shown as the agent name. */
    val key: String,
    val command: String,
    val args: List<String>,
    val useIdeMcp: Boolean,
) {
    /** The fields this plugin owns in an `agent_servers` entry. */
    fun toJson(): JsonObject = jsonOf(
        "command" to command,
        "args" to args,
        "use_idea_mcp" to useIdeMcp,
        "use_custom_mcp" to true,
    )
}

/** Thrown when acp.json cannot be updated safely; the file is left untouched. */
class AcpJsonException(message: String) : Exception(message)

/** Outcome of [AcpJsonSync.sync]: whether acp.json changed and the keys this plugin manages. */
data class SyncResult(val changed: Boolean, val keys: List<String>)

/** Keeps the plugin's agents in `~/.jetbrains/acp.json` in line with the profiles. */
class AcpJsonSync(private val paths: CcAgentsSeatsForAirPaths) {

    /**
     * Writes [entries] into acp.json. Only keys this plugin wrote in the previous sync (state.json
     * `acpKeys`) are removed when no longer wanted; other servers and fields are kept.
     * Order: the plugin's keys take, in [entries] order, the positions their keys already occupy in
     * `agent_servers`; third-party servers keep their exact positions; keys without a slot fill the
     * remaining slots in [entries] order, and what is left goes at the end. A reordering alone counts
     * as a change. Throws [AcpJsonException] and writes nothing when
     * acp.json is not a JSON object, or when `agent_servers` exists but is not an object. Syncs run
     * one at a time within the JVM.
     */
    fun sync(entries: List<AcpAgentEntry>): SyncResult = synchronized(LOCK) {
        val file = paths.acpJsonFile
        val existed = Files.exists(file)
        val root = if (existed) readRoot(file) else JsonObject(emptyMap())
        if (root["agent_servers"].let { it != null && it !is JsonObject }) {
            throw AcpJsonException("agent_servers is not an object")
        }
        val keys = entries.map { it.key }
        val managed = keys.toSet()
        val previous = previousKeys()

        val servers = root.obj("agent_servers") ?: JsonObject(emptyMap())
        val kept = servers.filterKeys { key -> key in managed || key !in previous }
        val values = LinkedHashMap<String, JsonElement>()
        for (entry in entries) {
            // Keep unknown fields of an existing entry (for example "env"); overwrite only our fields.
            val existing = (values[entry.key] ?: kept[entry.key]) as? JsonObject
            values[entry.key] = if (existing != null) JsonObject(existing + entry.toJson()) else entry.toJson()
        }

        // Managed keys fill, in entries order, the slots that managed keys already occupy; third-party
        // keys keep their exact positions; keys without a slot fill the remaining slots in entries
        // order, and what is left is appended at the end.
        val unplaced = values.keys.iterator()
        val merged = LinkedHashMap<String, JsonElement>()
        for ((key, value) in kept) {
            if (key in managed) {
                val next = unplaced.next()
                merged[next] = values.getValue(next)
            } else {
                merged[key] = value
            }
        }
        unplaced.forEach { merged[it] = values.getValue(it) }

        val newRoot = root.with("agent_servers", JsonObject(merged))
        // Equal JsonObjects compare equal regardless of key order, so a reordering needs its own check.
        val changed = newRoot != root || servers.keys.toList() != merged.keys.toList()
        if (changed) {
            if (existed) {
                Files.copy(
                    file,
                    file.resolveSibling("acp.json.bak"),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.COPY_ATTRIBUTES,
                )
            }
            JsonFiles.writeObject(file, newRoot)
        }
        JsonFiles.update(paths.stateFile, { emptyState() }) { old ->
            JsonObject(old + jsonOf("version" to 1, "acpKeys" to keys))
        }
        SyncResult(changed, keys)
    }

    /**
     * The sync used while the catalog mode serves the accounts. A non-null [legacy] list is written like any sync and
     * reports the real `changed`, because Air reads acp.json only at start. A null list removes the plugin's entries and
     * reports `changed = false`: Air picks the accounts up from the catalog without a restart.
     */
    fun syncForCatalogMode(legacy: List<AcpAgentEntry>?): SyncResult =
        if (legacy == null) sync(emptyList()).copy(changed = false) else sync(legacy)

    /** Parses acp.json as a JSON object, skipping one leading byte-order mark. Never renames or repairs the file. */
    private fun readRoot(file: Path): JsonObject {
        val parsed = try {
            val text = Files.readString(file, StandardCharsets.UTF_8)
            val body = if (text.startsWith(BYTE_ORDER_MARK)) text.substring(1) else text
            JsonFiles.compact.parseToJsonElement(body)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: CharacterCodingException) {
            null
        }
        return parsed as? JsonObject ?: throw AcpJsonException("acp.json is not valid JSON")
    }

    /** Keys this plugin wrote in the previous sync, read from state.json. */
    private fun previousKeys(): Set<String> {
        val state = JsonFiles.readObject(paths.stateFile) { emptyState() }
        val keys = state.arr("acpKeys") ?: return emptySet()
        return keys.mapNotNull { (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content }.toSet()
    }

    /** Default state.json content. */
    private fun emptyState(): JsonObject = jsonOf("version" to 1, "acpKeys" to emptyList<String>())

    companion object {
        /** Prefix of every agent name this plugin writes. */
        const val NAME_PREFIX = "Claude Code · "

        /** Serializes [sync] calls, so the read, backup and write of acp.json never interleave. */
        private val LOCK = Any()

        /** UTF-8 byte-order mark (U+FEFF) that some editors and Windows PowerShell 5.1 write at the start of a file. */
        private val BYTE_ORDER_MARK = Char(0xFEFF)

        /**
         * Desired entries: one per profile in config order, keyed "Claude Code · <profile name>". Each
         * entry runs the bridge jar with the profile id, so the agent always uses that profile's account.
         * Agents of profiles removed since the last sync are dropped by [AcpJsonSync.sync] through
         * state.json `acpKeys`, which also clears the entry of the retired automatic agent.
         */
        fun desiredEntries(
            config: ProfilesConfig,
            javaPath: String,
            bridgeJar: String,
            localeTag: String,
        ): List<AcpAgentEntry> = config.profiles.map { profile ->
            AcpAgentEntry(
                key = NAME_PREFIX + profile.name,
                command = javaPath,
                args = bridgeArgs(profile.id, bridgeJar, localeTag),
                useIdeMcp = config.useIdeMcp,
            )
        }

        /**
         * Legacy entries: one per profile, with the same key as [desiredEntries], running the bridge with --legacy.
         * Air derives the agent id of a chat row from the acp.json key ("Claude Code · Personal" becomes
         * acp.claude-code-personal), so the key must stay identical to the one written before catalog mode.
         * These agents let Air delete the rows it kept from that time; they list nothing and keep the transcripts.
         */
        fun legacyEntries(
            config: ProfilesConfig,
            javaPath: String,
            bridgeJar: String,
            localeTag: String,
        ): List<AcpAgentEntry> = config.profiles.map { profile ->
            AcpAgentEntry(
                key = NAME_PREFIX + profile.name,
                command = javaPath,
                args = bridgeArgs(profile.id, bridgeJar, localeTag, legacy = true),
                useIdeMcp = false,
            )
        }

        /**
         * Arguments that run [bridgeJar] for the profile [profileId] with [localeTag]. Shared with the
         * merged catalog, so both launch the bridge the same way. With [legacy] set, `--legacy` is appended
         * at the end (see [legacyEntries]).
         */
        fun bridgeArgs(
            profileId: String,
            bridgeJar: String,
            localeTag: String,
            legacy: Boolean = false,
        ): List<String> {
            val args = listOf(
                "-Dfile.encoding=UTF-8",
                "-jar",
                bridgeJar,
                "--profile",
                profileId,
                "--locale",
                localeTag,
            )
            return if (legacy) args + "--legacy" else args
        }
    }
}
