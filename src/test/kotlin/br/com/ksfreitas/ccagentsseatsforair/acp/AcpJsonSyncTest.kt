package br.com.ksfreitas.ccagentsseatsforair.acp

import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import br.com.ksfreitas.ccagentsseatsforair.shared.JsonFiles
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfilesConfig
import br.com.ksfreitas.ccagentsseatsforair.shared.arr
import br.com.ksfreitas.ccagentsseatsforair.shared.bool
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

class AcpJsonSyncTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val paths by lazy { CcAgentsSeatsForAirPaths(userHome = tmp.root.toPath()) }

    private val javaPath = "C:/jdk/bin/java.exe"
    private val bridgeJar = "C:/cc-agents-seats-for-air/bridge/cc-agents-seats-for-air-bridge.jar"
    private val pessoal = "Claude Code · Pessoal"
    private val ksfreitas = "Claude Code · KSFREITAS"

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
}
