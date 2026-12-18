package br.com.ksfreitas.ccagentsseatsforair.usage

import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime

class UsageFilesStampTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var paths: CcAgentsSeatsForAirPaths

    @Before
    fun setUp() {
        paths = CcAgentsSeatsForAirPaths(userHome = temporaryFolder.root.toPath())
    }

    @Test
    fun `the same files give the same stamp`() {
        write(paths.sessionAccountsFile, "{}")
        write(paths.usageFile("p1"), "{}")

        assertEquals(UsageFilesStamp.of(paths), UsageFilesStamp.of(paths))
    }

    @Test
    fun `changing the size of session-accounts json changes the stamp`() {
        write(paths.sessionAccountsFile, "{}")
        val before = UsageFilesStamp.of(paths)

        write(paths.sessionAccountsFile, "{\"chat\":\"account\"}")

        assertNotEquals(before, UsageFilesStamp.of(paths))
    }

    @Test
    fun `changing the size of profiles json changes the stamp`() {
        write(paths.profilesFile, "{}")
        val before = UsageFilesStamp.of(paths)

        write(paths.profilesFile, "{\"p1\":{}}")

        assertNotEquals(before, UsageFilesStamp.of(paths))
    }

    @Test
    fun `adding a usage file changes the stamp`() {
        write(paths.usageFile("p1"), "{}")
        val before = UsageFilesStamp.of(paths)

        write(paths.usageFile("p2"), "{}")

        assertNotEquals(before, UsageFilesStamp.of(paths))
    }

    @Test
    fun `a non-json file in the usage folder does not change the stamp`() {
        write(paths.usageFile("p1"), "{}")
        val before = UsageFilesStamp.of(paths)

        write(paths.usageDir.resolve("p1.json.tmp"), "{\"partial\":true}")
        write(paths.usageDir.resolve("notes.txt"), "not a usage file")

        assertEquals(before, UsageFilesStamp.of(paths))
    }

    @Test
    fun `a missing folder and missing files do not throw and give a stable stamp`() {
        val first = UsageFilesStamp.of(paths)

        assertTrue("the missing usage folder marker is in the stamp", first.contains("usage:-"))
        assertEquals(first, UsageFilesStamp.of(paths))
    }

    @Test
    fun `creating the usage folder where it was missing changes the stamp`() {
        val before = UsageFilesStamp.of(paths)

        Files.createDirectories(paths.usageDir)

        assertNotEquals(before, UsageFilesStamp.of(paths))
    }

    @Test
    fun `an older last-modified time on a usage file changes the stamp`() {
        write(paths.usageFile("p1"), "{}")
        val before = UsageFilesStamp.of(paths)

        Files.setLastModifiedTime(paths.usageFile("p1"), FileTime.fromMillis(System.currentTimeMillis() - 60_000L))

        assertNotEquals(before, UsageFilesStamp.of(paths))
    }

    /** Writes [content] to [file], creating its folder first. */
    private fun write(file: Path, content: String) {
        Files.createDirectories(file.parent)
        Files.writeString(file, content)
    }
}
