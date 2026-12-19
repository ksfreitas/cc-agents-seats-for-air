package br.com.ksfreitas.ccagentsseatsforair.catalog

import br.com.ksfreitas.ccagentsseatsforair.acp.AcpJsonSync
import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * An account that becomes one agent of the merged catalog. [color] is the color of its icon; orange keeps the plugin
 * version and `icon.svg`, any other color gets its own version and icon file.
 */
data class CatalogAccount(val profileId: String, val name: String, val color: MascotColor = MascotColor.ORANGE)

/** Everything [CatalogComposer.compose] needs besides the official catalog and the accounts. */
data class CatalogSetup(
    /** Key of the binary distribution for this platform, for example `windows-x86_64`. */
    val platformKey: String,
    /** Loopback port of the local catalog server. */
    val port: Int,
    /** Plugin version, used in the server URLs and in the entries (a non-orange entry adds a color suffix). */
    val version: String,
    /** Absolute path of the IDE java executable, used as `cmd`. */
    val javaPath: String,
    /** Absolute path of the bridge jar. */
    val bridgeJar: String,
    /** Locale tag passed to the bridge with `--locale`. */
    val localeTag: String,
    /** SHA-256 in hex of the archive served at the archive URL. */
    val archiveSha256: String,
    /** Entry description for an account name, taken from the bundle in the IDE language. */
    val description: (accountName: String) -> String,
    /** When true, the entry is marked bundled (installed without a click, if Air honours the flag). Not set in production today. */
    val bundled: Boolean = false,
)

/**
 * Builds the merged ACP catalog: the official registry with one entry per account, and without the
 * entries of earlier plugin versions. Pure functions only, with no I/O.
 */
object CatalogComposer {
    /** Prefix of every agent id this plugin writes. Official agents with this prefix are dropped. */
    const val ID_PREFIX = "cc-agents-seats-"

    /** Author shown in Air's agent tooltip, copied from the `<vendor>` element of `META-INF/plugin.xml`. */
    private const val AUTHOR = "KSFREITAS Software"

    private const val LICENSE = "proprietary"

    private const val WEBSITE = "https://plugins.jetbrains.com/plugin/37394-cc-agents-seats-for-air"

    /** Id part used when the profile id has no character left after sanitizing. */
    private const val FALLBACK_ID_PART = "account"

    /** Number of SHA-256 bytes in the file name; 6 bytes make the 12 hex digits. */
    private const val FILE_HASH_BYTES = 6

    /** Any character that is not allowed in an id part. */
    private val NOT_SLUG_CHAR = Regex("[^a-z0-9-]")

    /** Two or more dashes in a row. */
    private val REPEATED_DASH = Regex("-{2,}")

    /**
     * Returns [official] with every top-level field kept as it is, and `agents` replaced by the official
     * agents in their original order (minus those whose id starts with [ID_PREFIX]), followed by one
     * entry per account in the given order. A missing or non-array `agents` counts as empty.
     */
    fun compose(official: JsonObject, accounts: List<CatalogAccount>, setup: CatalogSetup): JsonObject {
        val officialAgents: List<JsonElement> =
            (official["agents"] as? JsonArray)?.filterNot { isOwnAgent(it) } ?: emptyList()
        val taken = mutableSetOf<String>()
        val accountAgents: List<JsonElement> = accounts.map { agentEntry(it, taken, setup) }

        // `agents` keeps its position when the official catalog has it, and is appended otherwise.
        val fields = LinkedHashMap<String, JsonElement>(official)
        fields["agents"] = JsonArray(officialAgents + accountAgents)
        return JsonObject(fields)
    }

    /**
     * Agent id for [profileId]: [ID_PREFIX] plus the lowercase profile id, with every character outside
     * `[a-z0-9-]` turned into `-`, repeated `-` collapsed and trimmed at both ends (`account` when nothing
     * is left). If the id is already in [taken], `-2`, `-3` and so on are appended until it is free. The
     * result is added to [taken].
     */
    fun agentId(profileId: String, taken: MutableSet<String>): String {
        val slug = profileId.lowercase()
            .replace(NOT_SLUG_CHAR, "-")
            .replace(REPEATED_DASH, "-")
            .trim('-')
            .ifEmpty { FALLBACK_ID_PART }
        val base = ID_PREFIX + slug
        var id = base
        var suffix = 2
        while (id in taken) {
            id = "$base-$suffix"
            suffix++
        }
        taken.add(id)
        return id
    }

    /**
     * File name for a merged catalog [json]: `registry-` plus the first 12 hex digits of the SHA-256 of
     * its UTF-8 bytes, and `.json`.
     */
    fun fileName(json: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(json.toByteArray(StandardCharsets.UTF_8))
        val hex = digest.take(FILE_HASH_BYTES).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        return "registry-$hex.json"
    }

    /** True when [agent] is an object whose `id` starts with [ID_PREFIX]. */
    private fun isOwnAgent(agent: JsonElement): Boolean {
        val id = (agent as? JsonObject)?.get("id") as? JsonPrimitive ?: return false
        return id.content.startsWith(ID_PREFIX)
    }

    /** The catalog entry of one account, with a binary distribution for [setup]'s platform only. */
    private fun agentEntry(account: CatalogAccount, taken: MutableSet<String>, setup: CatalogSetup): JsonObject {
        val origin = "http://127.0.0.1:${setup.port}/cc-agents-seats/${setup.version}"
        val args = AcpJsonSync.bridgeArgs(account.profileId, setup.bridgeJar, setup.localeTag)
        // Air caches icons by agent id and version, so only a new version makes it fetch a recolored
        // icon. Orange keeps the plugin version and `icon.svg`; any other color gets `<version>+<key>`
        // and `icon-<key>.svg`.
        val orange = account.color == MascotColor.ORANGE
        val version = if (orange) setup.version else "${setup.version}+${account.color.key}"
        val iconFile = if (orange) "icon.svg" else "icon-${account.color.key}.svg"
        val iconOrigin = "http://127.0.0.1:${setup.port}/cc-agents-seats/$version"
        return buildJsonObject {
            put("id", JsonPrimitive(agentId(account.profileId, taken)))
            put("name", JsonPrimitive(AcpJsonSync.NAME_PREFIX + account.name))
            put("version", JsonPrimitive(version))
            put("description", JsonPrimitive(setup.description(account.name)))
            put("authors", buildJsonArray { add(JsonPrimitive(AUTHOR)) })
            put("license", JsonPrimitive(LICENSE))
            put("website", JsonPrimitive(WEBSITE))
            put("icon", JsonPrimitive("$iconOrigin/$iconFile"))
            put(
                "distribution",
                buildJsonObject {
                    put(
                        "binary",
                        buildJsonObject {
                            put(
                                setup.platformKey,
                                buildJsonObject {
                                    put("archive", JsonPrimitive("$origin/agent.zip"))
                                    put("sha256", JsonPrimitive(setup.archiveSha256))
                                    put("cmd", JsonPrimitive(setup.javaPath))
                                    put("args", JsonArray(args.map { JsonPrimitive(it) }))
                                },
                            )
                        },
                    )
                },
            )
            if (setup.bundled) {
                put("bundled", JsonPrimitive(true))
            }
        }
    }
}
