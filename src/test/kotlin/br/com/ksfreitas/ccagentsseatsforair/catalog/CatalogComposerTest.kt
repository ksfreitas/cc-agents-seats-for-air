package br.com.ksfreitas.ccagentsseatsforair.catalog

import br.com.ksfreitas.ccagentsseatsforair.acp.AcpJsonSync
import br.com.ksfreitas.ccagentsseatsforair.shared.JsonFiles
import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogComposerTest {
    private val javaPath = "C:/jdk/bin/java.exe"
    private val bridgeJar = "C:/cc-agents-seats-for-air/bridge/cc-agents-seats-for-air-bridge.jar"
    private val archiveSha = "ab".repeat(32)

    private val setup = CatalogSetup(
        platformKey = "windows-x86_64",
        port = 51234,
        version = "0.2.0",
        javaPath = javaPath,
        bridgeJar = bridgeJar,
        localeTag = "pt-BR",
        archiveSha256 = archiveSha,
        description = { name -> "Runs the Claude Code CLI with the account \"$name\". Not affiliated with Anthropic." },
    )

    /** Official catalog without any agents. */
    private val empty = parse("""{"version": "1.0.0"}""")

    /** Official catalog with extra top-level fields and an old plugin entry that must be dropped. */
    private val official = parse(
        """
        {
          "version": "1.0.0",
          "environments": {"TERM": "xterm-256color"},
          "x-future-field": {"kept": true},
          "agents": [
            {"id": "acme-one", "name": "Acme One", "version": "1.0.0", "description": "First", "distribution": {"npx": {"package": "acme-one"}}},
            {"id": "cc-agents-seats-old", "name": "Old plugin", "version": "0.1.0", "description": "Old", "distribution": {"npx": {"package": "old"}}},
            {"id": "beta-two", "name": "Beta Two", "version": "2.0.0", "description": "Second", "distribution": {"binary": {"linux-x86_64": {"archive": "https://example.com/beta.zip", "cmd": "./beta"}}}},
            {"id": "gamma-three", "name": "Gamma Three", "version": "3.0.0", "description": "Third", "distribution": {"npx": {"package": "gamma"}}}
          ]
        }
        """.trimIndent(),
    )

    @Test
    fun officialFieldsAndAgentsArePreservedInOrder() {
        val result = CatalogComposer.compose(official, emptyList(), setup)

        assertEquals(official.keys.toList(), result.keys.toList())
        assertEquals(official["version"], result["version"])
        assertEquals(official["environments"], result["environments"])
        assertEquals(official["x-future-field"], result["x-future-field"])
        val expected = official.agents().filterNot { it.str("id") == "cc-agents-seats-old" }
        assertEquals(expected, result.agents())
    }

    @Test
    fun accountEntriesComeAfterTheOfficialAgents() {
        val result = CatalogComposer.compose(official, listOf(CatalogAccount("work", "Trabalho")), setup)

        assertEquals(listOf("acme-one", "beta-two", "gamma-three", "cc-agents-seats-work"), result.agentIds())
    }

    @Test
    fun oldPluginEntriesAreRemovedFromTheOfficialAgents() {
        val previous = parse(
            """
            {"version": "1.0.0", "agents": [
              {"id": "cc-agents-seats-old", "name": "Claude Code · Old"},
              {"id": "other-agent", "name": "Other"},
              {"id": "cc-agents-seats-work", "name": "Stale"}
            ]}
            """.trimIndent(),
        )

        val result = CatalogComposer.compose(previous, listOf(CatalogAccount("work", "Work")), setup)

        assertEquals(listOf("other-agent", "cc-agents-seats-work"), result.agentIds())
        assertEquals("Claude Code · Work", result.agents().last().str("name"))
    }

    @Test
    fun missingOrNonArrayAgentsCountAsEmpty() {
        val missing = CatalogComposer.compose(empty, listOf(CatalogAccount("work", "Work")), setup)
        assertEquals(listOf("cc-agents-seats-work"), missing.agentIds())
        assertEquals(listOf("version", "agents"), missing.keys.toList())

        val notArray = parse("""{"version": "1.0.0", "agents": {"not": "a list"}}""")
        val withAccount = CatalogComposer.compose(notArray, listOf(CatalogAccount("work", "Work")), setup)
        assertEquals(listOf("cc-agents-seats-work"), withAccount.agentIds())
        assertTrue(CatalogComposer.compose(notArray, emptyList(), setup).arr("agents").isEmpty())
    }

    @Test
    fun agentIdSanitizesTheProfileId() {
        assertEquals("cc-agents-seats-work-account", CatalogComposer.agentId("Work Account!", mutableSetOf()))
        assertEquals("cc-agents-seats-default", CatalogComposer.agentId("default", mutableSetOf()))
        assertEquals("cc-agents-seats-account", CatalogComposer.agentId("***", mutableSetOf()))
        assertEquals("cc-agents-seats-account", CatalogComposer.agentId("", mutableSetOf()))
        assertEquals("cc-agents-seats-a-b", CatalogComposer.agentId("--A__b--", mutableSetOf()))
    }

    @Test
    fun agentIdRecordsTheIdAsTaken() {
        val taken = mutableSetOf<String>()

        CatalogComposer.agentId("work", taken)

        assertEquals(setOf("cc-agents-seats-work"), taken)
    }

    @Test
    fun collidingIdsGetNumericSuffixesInAccountOrder() {
        val result = CatalogComposer.compose(
            empty,
            listOf(
                CatalogAccount("Work", "Work A"),
                CatalogAccount("work", "Work B"),
                CatalogAccount("WORK!", "Work C"),
            ),
            setup,
        )

        assertEquals(
            listOf("cc-agents-seats-work", "cc-agents-seats-work-2", "cc-agents-seats-work-3"),
            result.agentIds(),
        )
    }

    @Test
    fun suffixSkipsIdsAlreadyTaken() {
        val taken = mutableSetOf("cc-agents-seats-work", "cc-agents-seats-work-2")

        assertEquals("cc-agents-seats-work-3", CatalogComposer.agentId("work", taken))
        assertTrue("cc-agents-seats-work-3" in taken)
    }

    @Test
    fun nameUsesTheAgentNamePrefix() {
        val entry = entryFor(CatalogAccount("trabalho-7c1e", "Trabalho"))

        assertEquals("Claude Code · Trabalho", entry.str("name"))
        assertEquals(AcpJsonSync.NAME_PREFIX + "Trabalho", entry.str("name"))
    }

    @Test
    fun distributionHasExactlyOnePlatformKey() {
        val distribution = entryFor(CatalogAccount("work", "Work")).obj("distribution")

        assertEquals(setOf("binary"), distribution.keys)
        val binary = distribution.obj("binary")
        assertEquals(setOf("windows-x86_64"), binary.keys)
        val target = binary.obj("windows-x86_64")
        assertEquals(setOf("archive", "sha256", "cmd", "args"), target.keys)
        assertEquals("http://127.0.0.1:51234/cc-agents-seats/0.2.0/agent.zip", target.str("archive"))
        assertEquals(archiveSha, target.str("sha256"))
        assertEquals(javaPath, target.str("cmd"))
    }

    @Test
    fun argsAreTheBridgeArgsOfTheProfile() {
        val args = argsOf(entryFor(CatalogAccount("work", "Work")))

        assertEquals(AcpJsonSync.bridgeArgs("work", bridgeJar, "pt-BR"), args)
        assertEquals(
            listOf("-Dfile.encoding=UTF-8", "-jar", bridgeJar, "--profile", "work", "--locale", "pt-BR"),
            args,
        )
    }

    @Test
    fun argsMatchTheBridgeArgs() {
        assertEquals(
            AcpJsonSync.bridgeArgs("work", bridgeJar, "pt-BR"),
            argsOf(entryFor(CatalogAccount("work", "Work"))),
        )
    }

    @Test
    fun entryHasTheContractFieldsInOrder() {
        val entry = entryFor(CatalogAccount("work", "Work"))

        assertEquals(
            listOf("id", "name", "version", "description", "authors", "license", "website", "icon", "distribution"),
            entry.keys.toList(),
        )
        assertEquals("cc-agents-seats-work", entry.str("id"))
        assertEquals("0.2.0", entry.str("version"))
        assertEquals(
            "Runs the Claude Code CLI with the account \"Work\". Not affiliated with Anthropic.",
            entry.str("description"),
        )
        assertEquals(listOf("KSFREITAS Software"), entry.arr("authors").map { it.asText() })
        assertEquals("proprietary", entry.str("license"))
        assertEquals("https://plugins.jetbrains.com/plugin/37394-cc-agents-seats-for-air", entry.str("website"))
        assertEquals("http://127.0.0.1:51234/cc-agents-seats/0.2.0/icon.svg", entry.str("icon"))
    }

    @Test
    fun orangeAccountKeepsThePluginVersionAndTheIconSvg() {
        val entry = entryFor(CatalogAccount("work", "Work", MascotColor.ORANGE))

        assertEquals("0.2.0", entry.str("version"))
        assertEquals("http://127.0.0.1:51234/cc-agents-seats/0.2.0/icon.svg", entry.str("icon"))
    }

    @Test
    fun blueAccountGetsItsOwnVersionAndIconFile() {
        val entry = entryFor(CatalogAccount("work", "Work", MascotColor.BLUE))

        assertEquals("0.2.0+blue", entry.str("version"))
        assertEquals("http://127.0.0.1:51234/cc-agents-seats/0.2.0+blue/icon-blue.svg", entry.str("icon"))
    }

    @Test
    fun everyNonOrangeColorGetsItsOwnVersionAndIconFile() {
        for (color in MascotColor.entries.filterNot { it == MascotColor.ORANGE }) {
            val entry = entryFor(CatalogAccount("work", "Work", color))

            assertEquals(color.key, "0.2.0+${color.key}", entry.str("version"))
            assertEquals(
                color.key,
                "http://127.0.0.1:51234/cc-agents-seats/0.2.0+${color.key}/icon-${color.key}.svg",
                entry.str("icon"),
            )
        }
    }

    @Test
    fun colorChangesOnlyTheVersionAndIconOfTheEntry() {
        val orange = entryFor(CatalogAccount("work", "Work", MascotColor.ORANGE))
        val blue = entryFor(CatalogAccount("work", "Work", MascotColor.BLUE))

        assertEquals(orange.keys.toList(), blue.keys.toList())
        val rest = { entry: JsonObject -> entry.filterKeys { it != "version" && it != "icon" } }
        assertEquals(rest(orange), rest(blue))
    }

    @Test
    fun archiveUrlKeepsThePluginVersionForEveryColor() {
        for (color in MascotColor.entries) {
            val target = entryFor(CatalogAccount("work", "Work", color))
                .obj("distribution").obj("binary").obj("windows-x86_64")

            assertEquals(
                color.key,
                "http://127.0.0.1:51234/cc-agents-seats/0.2.0/agent.zip",
                target.str("archive"),
            )
        }
    }

    @Test
    fun allOrangeAccountsComposeToTheSameTextAsTheDefaultColor() {
        val defaults = listOf(CatalogAccount("work", "Work"), CatalogAccount("personal", "Personal"))
        val explicit = defaults.map { it.copy(color = MascotColor.ORANGE) }

        val expected = CatalogComposer.compose(official, defaults, setup).toString()
        val actual = CatalogComposer.compose(official, explicit, setup).toString()

        assertEquals(expected, actual)
        assertEquals(CatalogComposer.fileName(expected), CatalogComposer.fileName(actual))
    }

    @Test
    fun bundledIsAbsentByDefault() {
        assertFalse(entryFor(CatalogAccount("work", "Work")).containsKey("bundled"))
    }

    @Test
    fun bundledIsTrueWhenRequested() {
        val entry = CatalogComposer.compose(
            empty,
            listOf(CatalogAccount("work", "Work")),
            setup.copy(bundled = true),
        ).agents().single()

        assertEquals(JsonPrimitive(true), entry["bundled"])
    }

    @Test
    fun fileNameIsRegistryTwelveHexDigitsAndJson() {
        assertTrue(Regex("registry-[0-9a-f]{12}\\.json").matches(CatalogComposer.fileName("{}")))
    }

    @Test
    fun fileNameOfEmptyContentIsTheSha256Prefix() {
        // SHA-256 of the empty string starts with e3b0c44298fc.
        assertEquals("registry-e3b0c44298fc.json", CatalogComposer.fileName(""))
    }

    @Test
    fun fileNameIsStableForEqualContentAndDiffersForOtherContent() {
        val first = CatalogComposer.compose(official, listOf(CatalogAccount("work", "Work")), setup).toString()
        val same = CatalogComposer.compose(official, listOf(CatalogAccount("work", "Work")), setup).toString()
        val other = CatalogComposer.compose(official, listOf(CatalogAccount("personal", "Personal")), setup).toString()

        assertEquals(CatalogComposer.fileName(first), CatalogComposer.fileName(same))
        assertNotEquals(CatalogComposer.fileName(first), CatalogComposer.fileName(other))
    }

    private fun parse(text: String): JsonObject = JsonFiles.compact.parseToJsonElement(text) as JsonObject

    private fun entryFor(account: CatalogAccount): JsonObject =
        CatalogComposer.compose(empty, listOf(account), setup).agents().single()

    private fun argsOf(entry: JsonObject): List<String> =
        entry.obj("distribution").obj("binary").obj("windows-x86_64").arr("args").map { it.asText() }

    private fun JsonObject.agents(): List<JsonObject> = arr("agents").map { it as JsonObject }

    private fun JsonObject.agentIds(): List<String> = agents().map { it.str("id") }

    private fun JsonObject.obj(key: String): JsonObject = getValue(key) as JsonObject

    private fun JsonObject.arr(key: String): JsonArray = getValue(key) as JsonArray

    private fun JsonObject.str(key: String): String = getValue(key).asText()

    private fun JsonElement.asText(): String = (this as JsonPrimitive).content
}
