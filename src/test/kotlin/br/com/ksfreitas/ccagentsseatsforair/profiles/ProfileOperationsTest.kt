package br.com.ksfreitas.ccagentsseatsforair.profiles

import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfileStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

class ProfileOperationsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var paths: CcAgentsSeatsForAirPaths
    private val loggedOut = mutableListOf<String>()
    private val notDeleted = mutableListOf<Path>()
    private val fakeClaude: Path = Path.of("fake-claude")

    @Before
    fun setUp() {
        paths = CcAgentsSeatsForAirPaths(userHome = tmp.root.toPath())
        // A file in the shared ~/.claude that no account deletion may ever touch.
        write(sharedSkill(), "shared skill")
    }

    private fun ops(
        deleteDir: (ConfigDirLinker, Path) -> Boolean = { linker, dir -> linker.deleteProfileDir(dir) },
    ) = ProfileOperations(
        paths = { paths },
        defaultName = { "Pessoal" },
        locateClaude = { fakeClaude },
        logout = { _, profile -> loggedOut.add(profile.id) },
        sync = { null },
        onAgentsChanged = {},
        onDataNotDeleted = { notDeleted.add(it) },
        deleteDir = deleteDir,
    )

    @Test
    fun removeWithDeleteDataDeletesOnlyThatProfileFolder() {
        val id = ops().add("KSFREITAS").first.id
        val profileDir = paths.profilesDir.resolve(id)
        assertTrue(Files.isDirectory(profileDir))

        ops().remove(id, deleteData = true)

        assertFalse(Files.exists(profileDir))
        assertEquals(listOf(id), loggedOut)
        assertTrue(notDeleted.isEmpty())
        assertTrue(Files.exists(sharedSkill()))
        assertNull(ProfileStore(paths).load().find(id))
    }

    @Test
    fun removeWithoutDeleteDataKeepsTheFolder() {
        val id = ops().add("KSFREITAS").first.id

        ops().remove(id, deleteData = false)

        assertTrue(Files.isDirectory(paths.profilesDir.resolve(id)))
        assertTrue(loggedOut.isEmpty())
        assertNull(ProfileStore(paths).load().find(id))
    }

    @Test
    fun removingTheDefaultProfileThrowsAndDeletesNothing() {
        val id = ops().add("KSFREITAS").first.id

        assertThrows(IllegalArgumentException::class.java) {
            ops().remove(Profile.DEFAULT_ID, deleteData = true)
        }

        assertTrue(Files.isDirectory(paths.profilesDir.resolve(id)))
        assertTrue(Files.exists(sharedSkill()))
        assertTrue(loggedOut.isEmpty())
    }

    @Test
    fun invalidIdsWrittenByHandAreRefusedAndDeleteNothing() {
        val ids = listOf("..", "", ".", "a/b")
        val profiles = ids.joinToString(",") { id -> profileJson(id) }
        write(
            paths.profilesFile,
            """{"version":1,"defaultProfileId":"default","profiles":[$profiles]}""",
        )
        val before = Files.readAllBytes(paths.profilesFile)
        val sentinel = paths.profilesDir.resolve("a").resolve("b").resolve("claude").resolve("keep.txt")
        write(sentinel, "keep")

        for (id in ids) {
            assertThrows(IllegalArgumentException::class.java) { ops().remove(id, deleteData = true) }
        }

        assertArrayEquals(before, Files.readAllBytes(paths.profilesFile))
        assertTrue(Files.exists(sentinel))
        assertTrue(Files.exists(sharedSkill()))
        assertTrue(loggedOut.isEmpty())
        assertTrue(notDeleted.isEmpty())
    }

    @Test
    fun failedDataDeletionIsReported() {
        val id = ops().add("KSFREITAS").first.id
        val profileDir = paths.profilesDir.resolve(id)

        ops(deleteDir = { _, _ -> false }).remove(id, deleteData = true)

        assertEquals(listOf(profileDir), notDeleted)
        assertNull(ProfileStore(paths).load().find(id))
    }

    @Test
    fun addingTheFormerAutoLabelIsAccepted() {
        val profile = ops().add("  automático ").first

        assertEquals("automático", profile.name)
        assertEquals("automático", ProfileStore(paths).load().find(profile.id)?.name)
    }

    @Test
    fun renamingToTheFormerAutoLabelIsAccepted() {
        val id = ops().add("KSFREITAS").first.id

        val renamed = ops().rename(id, "AUTOMÁTICO")

        assertEquals("AUTOMÁTICO", renamed.name)
        assertEquals("AUTOMÁTICO", ProfileStore(paths).load().find(id)?.name)
    }

    @Test
    fun removeDeletesTheUsageFileOfThatProfileOnly() {
        val id = ops().add("KSFREITAS").first.id
        val otherId = ops().add("OUTRA").first.id
        write(paths.usageFile(id), """{"windows":{}}""")
        write(paths.usageFile(otherId), """{"windows":{}}""")

        ops().remove(id, deleteData = false)

        assertFalse(Files.exists(paths.usageFile(id)))
        assertTrue(Files.exists(paths.usageFile(otherId)))
        assertNull(ProfileStore(paths).load().find(id))
    }

    @Test
    fun aUsageFileThatCannotBeDeletedDoesNotFailTheRemoval() {
        val id = ops().add("KSFREITAS").first.id
        // A non-empty directory where the usage file should be: deleting it fails with an IOException.
        write(paths.usageFile(id).resolve("blocked.json"), "x")

        ops().remove(id, deleteData = false)

        assertTrue(Files.isDirectory(paths.usageFile(id)))
        assertNull(ProfileStore(paths).load().find(id))
    }

    @Test
    fun reorderPersistsTheNewOrder() {
        val first = ops().add("KSFREITAS").first.id
        val second = ops().add("OUTRA").first.id

        ops().reorder(listOf(second, first, Profile.DEFAULT_ID))

        assertEquals(listOf(second, first, Profile.DEFAULT_ID), ops().load().profiles.map { it.id })
    }

    @Test
    fun reorderSyncsTheAirAgents() {
        var syncCalls = 0
        val counting = ProfileOperations(
            paths = { paths },
            defaultName = { "Pessoal" },
            locateClaude = { fakeClaude },
            logout = { _, profile -> loggedOut.add(profile.id) },
            sync = {
                syncCalls++
                null
            },
            onAgentsChanged = {},
            onDataNotDeleted = { notDeleted.add(it) },
        )
        val id = counting.add("KSFREITAS").first.id
        syncCalls = 0

        counting.reorder(listOf(id))

        assertEquals(1, syncCalls)
    }

    @Test
    fun setUseTerminalMcpPersistsTheValueWithoutSyncingTheAirAgents() {
        var syncCalls = 0
        val counting = ProfileOperations(
            paths = { paths },
            defaultName = { "Pessoal" },
            locateClaude = { fakeClaude },
            logout = { _, profile -> loggedOut.add(profile.id) },
            sync = {
                syncCalls++
                null
            },
            onAgentsChanged = {},
            onDataNotDeleted = { notDeleted.add(it) },
        )
        val id = counting.add("KSFREITAS").first.id
        syncCalls = 0

        counting.setUseTerminalMcp(mapOf(id to false))

        assertEquals(false, counting.load().find(id)?.useTerminalMcp)
        assertEquals(0, syncCalls)
    }

    @Test
    fun setIconColorsPersistsTheValuesAndSyncsTheAirAgents() {
        var syncCalls = 0
        val counting = ProfileOperations(
            paths = { paths },
            defaultName = { "Pessoal" },
            locateClaude = { fakeClaude },
            logout = { _, profile -> loggedOut.add(profile.id) },
            sync = {
                syncCalls++
                null
            },
            onAgentsChanged = {},
            onDataNotDeleted = { notDeleted.add(it) },
        )
        val id = counting.add("KSFREITAS").first.id
        syncCalls = 0

        counting.setIconColors(mapOf(id to MascotColor.BLUE))

        assertEquals(MascotColor.BLUE, counting.load().find(id)?.iconColor)
        assertEquals(1, syncCalls)
    }

    @Test
    fun repairSharingPreparesTheDefaultProfileFolderToo() {
        val defaultDir = paths.profileConfigDir(Profile.DEFAULT_ID)
        val configDir = CcAgentsSeatsForAirPaths.toPortable(defaultDir)
        val profile = """{"id":"default","name":"Pessoal","configDir":"$configDir","createdAt":"2026-01-01T00:00:00Z"}"""
        write(paths.profilesFile, """{"version":1,"defaultProfileId":"default","profiles":[$profile]}""")
        assertFalse(Files.exists(defaultDir.resolve("skills")))

        ops().repairSharing()

        assertTrue(Files.exists(defaultDir.resolve("skills")))
    }

    @Test
    fun repairSharingWiresTheDefaultFolderLikeAnyOtherProfile() {
        val defaultDir = paths.profileConfigDir(Profile.DEFAULT_ID)
        val configDir = CcAgentsSeatsForAirPaths.toPortable(defaultDir)
        val profile = """{"id":"default","name":"Pessoal","configDir":"$configDir","createdAt":"2026-01-01T00:00:00Z"}"""
        write(paths.profilesFile, """{"version":1,"defaultProfileId":"default","profiles":[$profile]}""")
        writeSharedGlobals()

        ops().repairSharing()

        assertTrue(Files.readString(defaultDir.resolve("CLAUDE.md")).contains("@~/.claude/CLAUDE.md"))
        for (name in listOf("skills", "agents", "commands", "plugins")) {
            assertTrue(Files.isDirectory(defaultDir.resolve(name)))
        }
    }

    @Test
    fun repairSharingTwiceKeepsTheDefaultFolderAsItWas() {
        val defaultDir = paths.profileConfigDir(Profile.DEFAULT_ID)
        val configDir = CcAgentsSeatsForAirPaths.toPortable(defaultDir)
        val profile = """{"id":"default","name":"Pessoal","configDir":"$configDir","createdAt":"2026-01-01T00:00:00Z"}"""
        write(paths.profilesFile, """{"version":1,"defaultProfileId":"default","profiles":[$profile]}""")
        writeSharedGlobals()
        ops().repairSharing()
        val claudeMdAfterFirstCall = Files.readString(defaultDir.resolve("CLAUDE.md"))

        val second = ops().repairSharing()

        assertEquals(1, second.size)
        assertTrue(second.values.all { it.isEmpty() })
        assertEquals(claudeMdAfterFirstCall, Files.readString(defaultDir.resolve("CLAUDE.md")))
    }

    /** Writes the shared ~/.claude items the default folder links to: CLAUDE.md and one file in each folder. */
    private fun writeSharedGlobals() {
        write(paths.defaultClaudeDir.resolve("CLAUDE.md"), "# Global instructions\n")
        // The skills folder already holds one file, written by setUp.
        for (name in listOf("agents", "commands", "plugins")) {
            write(paths.defaultClaudeDir.resolve(name).resolve("item.md"), "shared $name")
        }
    }

    private fun sharedSkill(): Path = paths.defaultClaudeDir.resolve("skills").resolve("keep.md")

    private fun profileJson(id: String): String =
        """{"id":"$id","name":"Conta","configDir":null,"createdAt":"2026-01-01T00:00:00Z"}"""

    private fun write(file: Path, text: String) {
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }
}
