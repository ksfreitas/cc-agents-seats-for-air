package br.com.ksfreitas.ccagentsseatsforair.acp

import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import br.com.ksfreitas.ccagentsseatsforair.shared.JsonFiles
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfilesConfig
import br.com.ksfreitas.ccagentsseatsforair.shared.arr
import br.com.ksfreitas.ccagentsseatsforair.shared.bool
import br.com.ksfreitas.ccagentsseatsforair.shared.long
import br.com.ksfreitas.ccagentsseatsforair.shared.obj
import br.com.ksfreitas.ccagentsseatsforair.shared.string
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

class AcpJsonSyncTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val paths by lazy { CcAgentsSeatsForAirPaths(userHome = tmp.root.toPath()) }

    private val javaPath = "C:/jdk/bin/java.exe"
    private val bridgeJar = "C:/cc-agents-seats-for-air/bridge/cc-agents-seats-for-air-bridge.jar"
    private val pessoal = "Claude Code · Pessoal"
    private val ksfreitas = "Claude Code · KSFREITAS"
    private val trabalho = "Claude Code · Trabalho"
    private val empresa = "Claude Code · Empresa"
    private val novo = "Claude Code · Novo"
    private val pessoalProfile = Profile("default", "Pessoal", null, "2026-01-01T00:00:00Z")
    private val ksfreitasProfile = Profile("ksfreitas-4f2a", "KSFREITAS", null, "2026-01-01T00:00:00Z")
    private val trabalhoProfile = Profile("trabalho-7c1e", "Trabalho", null, "2026-01-01T00:00:00Z")
    private val empresaProfile = Profile("trabalho-7c1e", "Empresa", null, "2026-01-01T00:00:00Z")
    private val novoProfile = Profile("novo-9b3c", "Novo", null, "2026-01-01T00:00:00Z")

    private fun config(vararg profiles: Profile, useIdeMcp: Boolean = true) = ProfilesConfig(
        claudePath = null,
        useIdeMcp = useIdeMcp,
        profiles = profiles.toList(),
    )

    private fun sampleEntries(): List<AcpAgentEntry> = AcpJsonSync.desiredEntries(
        config(
            Profile("default", "Pessoal", null, "2026-01-01T00:00:00Z"),
            Profile("ksfreitas-4f2a", "KSFREITAS", null, "2026-01-01T00:00:00Z"),
        ),
        javaPath,
        bridgeJar,
        "pt-BR",
    )

    private fun entriesFor(vararg profiles: Profile): List<AcpAgentEntry> =
        AcpJsonSync.desiredEntries(config(*profiles), javaPath, bridgeJar, "pt-BR")

    private fun backup(): Path = paths.acpJsonFile.resolveSibling("acp.json.bak")

    private fun readJson(file: Path): JsonObject =
        JsonFiles.compact.parseToJsonElement(Files.readString(file)) as JsonObject

    private fun stateKeys(): List<String> =
        readJson(paths.stateFile).arr("acpKeys")!!.map { (it as JsonPrimitive).content }

    @Test
    fun desiredEntriesHaveOneEntryPerProfileAndNoAutomaticAgent() {
        val entries = sampleEntries()

        assertEquals(listOf(pessoal, ksfreitas), entries.map { it.key })
        assertEquals(
            listOf("-Dfile.encoding=UTF-8", "-jar", bridgeJar, "--profile", "default", "--locale", "pt-BR"),
            entries[0].args,
        )
        assertEquals(
            listOf("-Dfile.encoding=UTF-8", "-jar", bridgeJar, "--profile", "ksfreitas-4f2a", "--locale", "pt-BR"),
            entries[1].args,
        )
    }

    @Test
    fun syncCreatesFileWhenMissing() {
        val result = AcpJsonSync(paths).sync(sampleEntries())

        assertTrue(result.changed)
        assertEquals(listOf(pessoal, ksfreitas), result.keys)
        val servers = readJson(paths.acpJsonFile).obj("agent_servers")!!
        assertEquals(setOf(pessoal, ksfreitas), servers.keys)
        assertEquals(listOf(pessoal, ksfreitas), stateKeys())
        assertFalse(Files.exists(backup()))
    }

    @Test
    fun syncKeepsForeignServersUnknownFieldsAndEnv() {
        Files.createDirectories(paths.acpJsonFile.parent)
        Files.writeString(
            paths.acpJsonFile,
            """
            {
              "agent_servers": {
                "Other Agent": {"command": "other", "args": []},
                "Claude Code · KSFREITAS": {"command": "old", "args": [], "env": {"EXTRA_FLAG": "keep"}}
              },
              "default_mcp_settings": {"enabled": true}
            }
            """.trimIndent(),
        )

        AcpJsonSync(paths).sync(sampleEntries())

        val root = readJson(paths.acpJsonFile)
        assertTrue(root.containsKey("default_mcp_settings"))
        val servers = root.obj("agent_servers")!!
        assertEquals("other", servers.obj("Other Agent")!!.string("command"))
        val ours = servers.obj(ksfreitas)!!
        assertEquals(javaPath, ours.string("command"))
        assertEquals("keep", ours.obj("env")!!.string("EXTRA_FLAG"))
    }

    @Test
    fun secondSyncWithSameEntriesWritesNothing() {
        val sync = AcpJsonSync(paths)
        sync.sync(sampleEntries())
        val before = Files.readAllBytes(paths.acpJsonFile)

        val second = sync.sync(sampleEntries())

        assertFalse(second.changed)
        assertArrayEquals(before, Files.readAllBytes(paths.acpJsonFile))
        assertFalse(Files.exists(backup()))
    }

    @Test
    fun swappedProfilesReorderAgentServersAndRewriteTheFile() {
        val sync = AcpJsonSync(paths)
        sync.sync(sampleEntries())
        val before = Files.readAllBytes(paths.acpJsonFile)

        val result = sync.sync(sampleEntries().reversed())

        assertTrue(result.changed)
        val servers = readJson(paths.acpJsonFile).obj("agent_servers")!!
        assertEquals(listOf(ksfreitas, pessoal), servers.keys.toList())
        assertArrayEquals(before, Files.readAllBytes(backup()))
    }

    @Test
    fun thirdPartyServerKeepsItsPositionWhenPluginAgentsSwap() {
        Files.createDirectories(paths.acpJsonFile.parent)
        Files.writeString(
            paths.acpJsonFile,
            """
            {
              "agent_servers": {
                "Claude Code · Pessoal": {"command": "old", "args": []},
                "Other Agent": {"command": "other", "args": []},
                "Claude Code · KSFREITAS": {"command": "old", "args": []}
              }
            }
            """.trimIndent(),
        )

        AcpJsonSync(paths).sync(sampleEntries().reversed())

        val servers = readJson(paths.acpJsonFile).obj("agent_servers")!!
        assertEquals(listOf(ksfreitas, "Other Agent", pessoal), servers.keys.toList())
        assertEquals("other", servers.obj("Other Agent")!!.string("command"))
    }

    @Test
    fun syncWithTheSameOrderAfterReorderingWritesNothing() {
        val sync = AcpJsonSync(paths)
        sync.sync(sampleEntries())
        assertTrue(sync.sync(sampleEntries().reversed()).changed)
        val before = Files.readAllBytes(paths.acpJsonFile)

        val second = sync.sync(sampleEntries().reversed())

        assertFalse(second.changed)
        assertArrayEquals(before, Files.readAllBytes(paths.acpJsonFile))
    }

    @Test
    fun unknownFieldOfAnAgentSurvivesReordering() {
        Files.createDirectories(paths.acpJsonFile.parent)
        Files.writeString(
            paths.acpJsonFile,
            """
            {
              "agent_servers": {
                "Claude Code · Pessoal": {"command": "old", "args": [], "env": {"EXTRA_FLAG": "keep"}},
                "Claude Code · KSFREITAS": {"command": "old", "args": []}
              }
            }
            """.trimIndent(),
        )

        val result = AcpJsonSync(paths).sync(sampleEntries().reversed())

        assertTrue(result.changed)
        val servers = readJson(paths.acpJsonFile).obj("agent_servers")!!
        assertEquals(listOf(ksfreitas, pessoal), servers.keys.toList())
        assertEquals(javaPath, servers.obj(pessoal)!!.string("command"))
        assertEquals("keep", servers.obj(pessoal)!!.obj("env")!!.string("EXTRA_FLAG"))
    }

    @Test
    fun removedProfileRemovesOnlyItsKeyAndBacksUp() {
        val sync = AcpJsonSync(paths)
        sync.sync(sampleEntries())
        val before = Files.readAllBytes(paths.acpJsonFile)
        val fewer = sampleEntries().filter { it.key != ksfreitas }

        val result = sync.sync(fewer)

        assertTrue(result.changed)
        assertEquals(setOf(pessoal), readJson(paths.acpJsonFile).obj("agent_servers")!!.keys)
        assertEquals(listOf(pessoal), stateKeys())
        assertArrayEquals(before, Files.readAllBytes(backup()))
    }

    @Test
    fun backupHoldsThePreviousContent() {
        val previous = """{"agent_servers": {"Other Agent": {"command": "other", "args": []}}}"""
        Files.createDirectories(paths.acpJsonFile.parent)
        Files.writeString(paths.acpJsonFile, previous)

        AcpJsonSync(paths).sync(sampleEntries())

        assertEquals(previous, Files.readString(backup()))
    }

    @Test
    fun invalidAcpJsonThrowsAndIsLeftUntouched() {
        Files.createDirectories(paths.acpJsonFile.parent)
        Files.writeString(paths.acpJsonFile, "{not json")

        assertThrows(AcpJsonException::class.java) { AcpJsonSync(paths).sync(sampleEntries()) }

        assertEquals("{not json", Files.readString(paths.acpJsonFile))
        assertFalse(Files.exists(backup()))
        assertFalse(Files.exists(paths.stateFile))
    }

    @Test
    fun agentServersThatIsNotAnObjectIsRefusedAndFileIsUnchanged() {
        val original = """{"agent_servers": ["not", "an", "object"]}"""
        Files.createDirectories(paths.acpJsonFile.parent)
        Files.writeString(paths.acpJsonFile, original)

        val error = assertThrows(AcpJsonException::class.java) { AcpJsonSync(paths).sync(sampleEntries()) }

        assertEquals("agent_servers is not an object", error.message)
        assertEquals(original, Files.readString(paths.acpJsonFile))
        assertFalse(Files.exists(backup()))
        assertFalse(Files.exists(paths.stateFile))
    }

    @Test
    fun useIdeMcpFollowsTheProfilesFlag() {
        val entries = AcpJsonSync.desiredEntries(
            config(Profile("ksfreitas-4f2a", "KSFREITAS", null, "2026-01-01T00:00:00Z"), useIdeMcp = false),
            javaPath,
            bridgeJar,
            "pt-BR",
        )

        AcpJsonSync(paths).sync(entries)

        val servers = readJson(paths.acpJsonFile).obj("agent_servers")!!
        assertEquals(false, servers.obj(ksfreitas)!!.bool("use_idea_mcp"))
    }

    @Test
    fun profileNamedLikeTheFormerAutoLabelKeepsThePlainKey() {
        val formerLabelKey = "Claude Code · Automático"
        val entries = AcpJsonSync.desiredEntries(
            config(Profile("ksfreitas-4f2a", "Automático", null, "2026-01-01T00:00:00Z")),
            javaPath,
            bridgeJar,
            "pt-BR",
        )

        assertEquals(listOf(formerLabelKey), entries.map { it.key })
        assertEquals(listOf("--profile", "ksfreitas-4f2a"), entries[0].args.subList(3, 5))

        AcpJsonSync(paths).sync(entries)

        val servers = readJson(paths.acpJsonFile).obj("agent_servers")!!
        assertEquals(setOf(formerLabelKey), servers.keys)
    }

    @Test
    fun acpJsonWithByteOrderMarkIsRead() {
        val body = """{"default_mcp_settings": {"enabled": true}}"""
        Files.createDirectories(paths.acpJsonFile.parent)
        Files.writeString(paths.acpJsonFile, Char(0xFEFF).toString() + body)

        val result = AcpJsonSync(paths).sync(sampleEntries())

        assertTrue(result.changed)
        val root = readJson(paths.acpJsonFile)
        assertTrue(root.containsKey("default_mcp_settings"))
        assertEquals(setOf(pessoal, ksfreitas), root.obj("agent_servers")!!.keys)
    }

    @Test
    fun newKeyAndReorderInTheSameSyncKeepThirdPartyPosition() {
        Files.createDirectories(paths.acpJsonFile.parent)
        Files.writeString(
            paths.acpJsonFile,
            """
            {
              "agent_servers": {
                "Claude Code · Pessoal": {"command": "old", "args": []},
                "Other Agent": {"command": "other", "args": []},
                "Claude Code · KSFREITAS": {"command": "old", "args": []}
              }
            }
            """.trimIndent(),
        )

        val result = AcpJsonSync(paths).sync(entriesFor(ksfreitasProfile, novoProfile, pessoalProfile))

        assertTrue(result.changed)
        val servers = readJson(paths.acpJsonFile).obj("agent_servers")!!
        // Slot of Pessoal takes KSFREITAS, slot of KSFREITAS takes Novo, and the leftover Pessoal is appended.
        assertEquals(listOf(ksfreitas, "Other Agent", novo, pessoal), servers.keys.toList())
        assertEquals("other", servers.obj("Other Agent")!!.string("command"))
    }

    @Test
    fun removedProfileWithReorderKeepsTheOtherOrder() {
        val sync = AcpJsonSync(paths)
        sync.sync(entriesFor(pessoalProfile, trabalhoProfile, ksfreitasProfile))
        val before = Files.readAllBytes(paths.acpJsonFile)

        val result = sync.sync(entriesFor(ksfreitasProfile, pessoalProfile))

        assertTrue(result.changed)
        val servers = readJson(paths.acpJsonFile).obj("agent_servers")!!
        assertEquals(listOf(ksfreitas, pessoal), servers.keys.toList())
        assertEquals(listOf(ksfreitas, pessoal), stateKeys())
        assertArrayEquals(before, Files.readAllBytes(backup()))
    }

    @Test
    fun rotatedPluginKeysKeepThirdPartyServersAtTheirIndexes() {
        Files.createDirectories(paths.acpJsonFile.parent)
        Files.writeString(
            paths.acpJsonFile,
            """
            {
              "agent_servers": {
                "Claude Code · Pessoal": {"command": "old", "args": []},
                "Other Agent": {"command": "other", "args": []},
                "Claude Code · Trabalho": {"command": "old", "args": []},
                "Another Agent": {"command": "another", "args": []},
                "Claude Code · KSFREITAS": {"command": "old", "args": []}
              }
            }
            """.trimIndent(),
        )

        val result = AcpJsonSync(paths).sync(entriesFor(trabalhoProfile, ksfreitasProfile, pessoalProfile))

        assertTrue(result.changed)
        val servers = readJson(paths.acpJsonFile).obj("agent_servers")!!
        assertEquals(listOf(trabalho, "Other Agent", ksfreitas, "Another Agent", pessoal), servers.keys.toList())
        assertEquals("another", servers.obj("Another Agent")!!.string("command"))
    }

    @Test
    fun renamedProfileTakesTheSlotOfItsOldKeyAroundAThirdPartyServer() {
        val sync = AcpJsonSync(paths)
        sync.sync(entriesFor(pessoalProfile, trabalhoProfile, ksfreitasProfile))
        Files.writeString(
            paths.acpJsonFile,
            """
            {
              "agent_servers": {
                "Claude Code · Pessoal": {"command": "old", "args": []},
                "Claude Code · Trabalho": {"command": "old", "args": []},
                "Other Agent": {"command": "other", "args": []},
                "Claude Code · KSFREITAS": {"command": "old", "args": []}
              }
            }
            """.trimIndent(),
        )

        val result = sync.sync(entriesFor(pessoalProfile, empresaProfile, ksfreitasProfile))

        assertTrue(result.changed)
        val servers = readJson(paths.acpJsonFile).obj("agent_servers")!!
        assertEquals(listOf(pessoal, "Other Agent", empresa, ksfreitas), servers.keys.toList())
    }

    @Test
    fun thirdPartyServerBeforeTheFirstPluginKeyKeepsItsPositionWhenSwapped() {
        Files.createDirectories(paths.acpJsonFile.parent)
        Files.writeString(
            paths.acpJsonFile,
            """
            {
              "agent_servers": {
                "Other Agent": {"command": "other", "args": []},
                "Claude Code · Pessoal": {"command": "old", "args": []},
                "Claude Code · KSFREITAS": {"command": "old", "args": []}
              }
            }
            """.trimIndent(),
        )

        val result = AcpJsonSync(paths).sync(sampleEntries().reversed())

        assertTrue(result.changed)
        val servers = readJson(paths.acpJsonFile).obj("agent_servers")!!
        assertEquals(listOf("Other Agent", ksfreitas, pessoal), servers.keys.toList())
        assertEquals("other", servers.obj("Other Agent")!!.string("command"))
    }

    @Test
    fun legacyEntriesKeepTheKeysOfDesiredEntriesAndAddTheLegacyFlag() {
        val profiles = config(pessoalProfile, ksfreitasProfile)
        val desired = AcpJsonSync.desiredEntries(profiles, javaPath, bridgeJar, "pt-BR")

        val legacy = AcpJsonSync.legacyEntries(profiles, javaPath, bridgeJar, "pt-BR")

        assertEquals(desired.map { it.key }, legacy.map { it.key })
        listOf(pessoalProfile, ksfreitasProfile).zip(legacy).forEach { (profile, entry) ->
            assertEquals(AcpJsonSync.bridgeArgs(profile.id, bridgeJar, "pt-BR", legacy = true), entry.args)
            assertEquals(javaPath, entry.command)
            assertEquals("--legacy", entry.args.last())
            assertFalse(entry.useIdeMcp)
            assertEquals(false, entry.toJson().bool("use_idea_mcp"))
        }
    }

    @Test
    fun syncOfLegacyEntriesThenEmptyRemovesThemAndKeepsForeignServers() {
        Files.createDirectories(paths.acpJsonFile.parent)
        Files.writeString(
            paths.acpJsonFile,
            """
            {
              "agent_servers": {
                "Other Agent": {"command": "other", "args": []}
              }
            }
            """.trimIndent(),
        )
        val sync = AcpJsonSync(paths)
        sync.sync(AcpJsonSync.legacyEntries(config(pessoalProfile, ksfreitasProfile), javaPath, bridgeJar, "pt-BR"))

        sync.sync(emptyList())

        val servers = readJson(paths.acpJsonFile).obj("agent_servers")!!
        assertEquals(setOf("Other Agent"), servers.keys)
        assertEquals("other", servers.obj("Other Agent")!!.string("command"))
        assertEquals(emptyList<String>(), stateKeys())
    }

    @Test
    fun syncOfLegacyEntriesThenDesiredReplacesArgsInPlace() {
        val sync = AcpJsonSync(paths)
        sync.sync(AcpJsonSync.legacyEntries(config(pessoalProfile, ksfreitasProfile), javaPath, bridgeJar, "pt-BR"))

        sync.sync(sampleEntries())

        val servers = readJson(paths.acpJsonFile).obj("agent_servers")!!
        assertEquals(listOf(pessoal, ksfreitas), servers.keys.toList())
        assertEquals(listOf(pessoal, ksfreitas), stateKeys())
        sampleEntries().forEach { entry ->
            val args = servers.obj(entry.key)!!.arr("args")!!.map { (it as JsonPrimitive).content }
            assertEquals(entry.args, args)
            assertFalse(args.contains("--legacy"))
        }
    }

    @Test
    fun syncOfLegacyEntriesTwiceReportsNoChangeTheSecondTime() {
        val sync = AcpJsonSync(paths)
        val legacy = AcpJsonSync.legacyEntries(config(pessoalProfile, ksfreitasProfile), javaPath, bridgeJar, "pt-BR")
        sync.sync(legacy)
        val before = Files.readAllBytes(paths.acpJsonFile)

        val second = sync.sync(legacy)

        assertFalse(second.changed)
        assertArrayEquals(before, Files.readAllBytes(paths.acpJsonFile))
    }

    @Test
    fun syncForCatalogModeWithLegacyEntriesReportsChangeOnceThenNoChange() {
        val legacy = AcpJsonSync.legacyEntries(config(pessoalProfile, ksfreitasProfile), javaPath, bridgeJar, "pt-BR")
        val sync = AcpJsonSync(paths)

        val first = sync.syncForCatalogMode(legacy)
        val second = sync.syncForCatalogMode(legacy)

        assertTrue(first.changed)
        assertFalse(second.changed)
        assertEquals(legacy.map { it.key }, stateKeys())
    }

    @Test
    fun syncForCatalogModeWithNullRemovesPluginEntriesKeepsForeignAndReportsNoChange() {
        Files.createDirectories(paths.acpJsonFile.parent)
        Files.writeString(
            paths.acpJsonFile,
            """
            {
              "agent_servers": {
                "Other Agent": {"command": "other", "args": []}
              }
            }
            """.trimIndent(),
        )
        val sync = AcpJsonSync(paths)
        sync.syncForCatalogMode(AcpJsonSync.legacyEntries(config(pessoalProfile, ksfreitasProfile), javaPath, bridgeJar, "pt-BR"))

        val result = sync.syncForCatalogMode(null)

        assertFalse(result.changed)
        val servers = readJson(paths.acpJsonFile).obj("agent_servers")!!
        assertEquals(setOf("Other Agent"), servers.keys)
        assertEquals("other", servers.obj("Other Agent")!!.string("command"))
        assertEquals(emptyList<String>(), stateKeys())
    }

    @Test
    fun syncForCatalogModeWithNullOnAFileWithoutPluginKeysChangesNothing() {
        Files.createDirectories(paths.acpJsonFile.parent)
        val original = """{"agent_servers": {"Other Agent": {"command": "other", "args": []}}}"""
        Files.writeString(paths.acpJsonFile, original)

        val result = AcpJsonSync(paths).syncForCatalogMode(null)

        assertFalse(result.changed)
        assertEquals(original, Files.readString(paths.acpJsonFile))
        assertFalse(Files.exists(backup()))
    }

    @Test
    fun bridgeArgsWithoutLegacyIsUnchanged() {
        val args = AcpJsonSync.bridgeArgs("default", bridgeJar, "pt-BR")

        assertFalse(args.contains("--legacy"))
        assertEquals(
            listOf("-Dfile.encoding=UTF-8", "-jar", bridgeJar, "--profile", "default", "--locale", "pt-BR"),
            args,
        )
    }

    @Test
    fun syncKeepsTheLegacyAgentsWindowInStateJson() {
        val window = LegacyAgentsPolicy.Window(Instant.parse("2027-01-01T00:00:00Z"), setOf("default"))
        LegacyAgentsPolicy.write(paths, window)
        val sync = AcpJsonSync(paths)

        sync.sync(sampleEntries())

        assertEquals(window, LegacyAgentsPolicy.read(paths))
        assertEquals(listOf(pessoal, ksfreitas), stateKeys())

        sync.syncForCatalogMode(null)

        assertEquals(window, LegacyAgentsPolicy.read(paths))
        assertEquals(emptyList<String>(), stateKeys())
        assertEquals("2027-01-01T00:00:00Z", readJson(paths.stateFile).obj("legacyAgents")!!.string("until"))
    }

    @Test
    fun windowWriteKeepsAcpKeysAndVersion() {
        AcpJsonSync(paths).sync(sampleEntries())
        val window = LegacyAgentsPolicy.Window(Instant.parse("2027-01-01T00:00:00Z"), setOf("default"))

        LegacyAgentsPolicy.write(paths, window)

        assertEquals(listOf(pessoal, ksfreitas), stateKeys())
        assertEquals(1L, readJson(paths.stateFile).long("version"))
        assertEquals(window, LegacyAgentsPolicy.read(paths))
    }

    @Test
    fun windowWriteCreatesStateJsonWithDefaults() {
        val window = LegacyAgentsPolicy.Window(Instant.parse("2027-01-01T00:00:00Z"), setOf("default"))

        LegacyAgentsPolicy.write(paths, window)

        assertEquals(1L, readJson(paths.stateFile).long("version"))
        assertEquals(emptyList<String>(), stateKeys())
        assertEquals(window, LegacyAgentsPolicy.read(paths))
    }
}
