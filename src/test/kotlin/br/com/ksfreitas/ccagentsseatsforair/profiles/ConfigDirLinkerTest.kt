package br.com.ksfreitas.ccagentsseatsforair.profiles

import br.com.ksfreitas.ccagentsseatsforair.shared.ClaudeLocator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.concurrent.TimeUnit

class ConfigDirLinkerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val isWindows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)

    private lateinit var claudeHome: Path
    private lateinit var profileDir: Path
    private lateinit var configDir: Path
    private lateinit var linker: ConfigDirLinker

    @Before
    fun setUp() {
        claudeHome = tmp.newFolder(".claude").toPath()
        profileDir = tmp.root.toPath().resolve("profile")
        configDir = profileDir.resolve("claude")
        linker = ConfigDirLinker(claudeHome)
    }

    @Test
    fun prepareWritesClaudeMdImportWhenSourceExists() {
        Files.writeString(claudeHome.resolve("CLAUDE.md"), "global instructions")

        val result = linker.prepare(configDir)

        assertEquals("@~/.claude/CLAUDE.md\n", Files.readString(configDir.resolve("CLAUDE.md")))
        assertTrue(result.notShared.isEmpty())
    }

    @Test
    fun prepareDoesNotOverwriteExistingClaudeMd() {
        Files.writeString(claudeHome.resolve("CLAUDE.md"), "global instructions")
        Files.createDirectories(configDir)
        Files.writeString(configDir.resolve("CLAUDE.md"), "profile instructions")

        linker.prepare(configDir)

        assertEquals("profile instructions", Files.readString(configDir.resolve("CLAUDE.md")))
    }

    @Test
    fun prepareSkipsClaudeMdWhenSourceHasNone() {
        val result = linker.prepare(configDir)

        assertFalse(Files.exists(configDir.resolve("CLAUDE.md"), LinkOption.NOFOLLOW_LINKS))
        assertTrue(result.notShared.isEmpty())
    }

    @Test
    fun prepareLinksExistingSharedDirsAndSkipsMissingOnes() {
        Files.createDirectories(claudeHome.resolve("skills"))
        Files.createDirectories(claudeHome.resolve("plugins"))

        val result = linker.prepare(configDir)

        assertTrue(ConfigDirLinker.isLink(configDir.resolve("skills")))
        assertTrue(ConfigDirLinker.isLink(configDir.resolve("plugins")))
        assertFalse(Files.exists(configDir.resolve("agents"), LinkOption.NOFOLLOW_LINKS))
        assertFalse(Files.exists(configDir.resolve("commands"), LinkOption.NOFOLLOW_LINKS))
        assertTrue(result.notShared.isEmpty())
    }

    @Test
    fun fileInSharedSkillsIsVisibleThroughLink() {
        Files.createDirectories(claudeHome.resolve("skills"))
        linker.prepare(configDir)

        Files.writeString(claudeHome.resolve("skills").resolve("my-skill.md"), "skill")

        assertEquals("skill", Files.readString(configDir.resolve("skills").resolve("my-skill.md")))
    }

    @Test
    fun prepareIsIdempotent() {
        Files.writeString(claudeHome.resolve("CLAUDE.md"), "global instructions")
        Files.createDirectories(claudeHome.resolve("skills"))

        val first = linker.prepare(configDir)
        val second = linker.prepare(configDir)

        assertEquals(first, second)
        assertTrue(second.notShared.isEmpty())
        assertTrue(ConfigDirLinker.isLink(configDir.resolve("skills")))
    }

    @Test
    fun prepareKeepsAnEditedClaudeMd() {
        Files.writeString(claudeHome.resolve("CLAUDE.md"), "global instructions")
        linker.prepare(configDir)
        Files.writeString(configDir.resolve("CLAUDE.md"), "edited by the user")

        linker.prepare(configDir)

        assertEquals("edited by the user", Files.readString(configDir.resolve("CLAUDE.md")))
    }

    @Test
    fun prepareKeepsAnExistingRealSkillsDirectory() {
        Files.createDirectories(claudeHome.resolve("skills"))
        Files.createDirectories(configDir.resolve("skills"))
        Files.writeString(configDir.resolve("skills").resolve("own-skill.md"), "own skill")

        val result = linker.prepare(configDir)

        assertFalse(ConfigDirLinker.isLink(configDir.resolve("skills")))
        assertTrue(Files.isDirectory(configDir.resolve("skills")))
        assertEquals("own skill", Files.readString(configDir.resolve("skills").resolve("own-skill.md")))
        assertTrue(result.notShared.isEmpty())
    }

    @Test
    fun windowsLinkIsJunctionCreatedWithoutAdmin() {
        Assume.assumeTrue(isWindows)
        Files.createDirectories(claudeHome.resolve("skills"))

        val result = linker.prepare(configDir)

        val link = configDir.resolve("skills")
        assertTrue(result.notShared.isEmpty())
        assertTrue(ConfigDirLinker.isLink(link))
        assertFalse(Files.isSymbolicLink(link))
    }

    @Test
    fun posixLinkIsSymbolicLink() {
        Assume.assumeTrue(!isWindows)
        Files.createDirectories(claudeHome.resolve("skills"))

        linker.prepare(configDir)

        assertTrue(Files.isSymbolicLink(configDir.resolve("skills")))
    }

    @Test
    fun deleteProfileDirAfterPrepareKeepsSharedContent() {
        val skillFile = claudeHome.resolve("skills").resolve("keep-skill.md")
        val pluginFile = claudeHome.resolve("plugins").resolve("keep-plugin.json")
        Files.createDirectories(skillFile.parent)
        Files.createDirectories(pluginFile.parent)
        Files.writeString(skillFile, "skill content")
        Files.writeString(pluginFile, "plugin content")
        linker.prepare(configDir)

        val deleted = linker.deleteProfileDir(profileDir)

        assertTrue(deleted)
        assertFalse(Files.exists(profileDir, LinkOption.NOFOLLOW_LINKS))
        assertTrue(Files.exists(skillFile))
        assertEquals("skill content", Files.readString(skillFile))
        assertTrue(Files.exists(pluginFile))
        assertEquals("plugin content", Files.readString(pluginFile))
    }

    @Test
    fun deleteProfileDirRemovesNestedRegularTree() {
        Files.createDirectories(profileDir.resolve("a").resolve("b"))
        Files.writeString(profileDir.resolve("a").resolve("b").resolve("file.txt"), "x")
        Files.writeString(profileDir.resolve("top.txt"), "y")

        assertTrue(linker.deleteProfileDir(profileDir))
        assertFalse(Files.exists(profileDir, LinkOption.NOFOLLOW_LINKS))
    }

    @Test
    fun deleteMissingProfileDirReturnsTrue() {
        assertFalse(Files.exists(profileDir, LinkOption.NOFOLLOW_LINKS))

        assertTrue(linker.deleteProfileDir(profileDir))
    }

    @Test
    fun deleteProfileDirWhenRootIsALinkKeepsTheSharedTarget() {
        val target = tmp.newFolder("shared-target").toPath()
        Files.writeString(target.resolve("keep.txt"), "shared content")
        createDirectoryLink(profileDir, target)

        val deleted = linker.deleteProfileDir(profileDir)

        assertTrue(deleted)
        assertFalse(Files.exists(profileDir, LinkOption.NOFOLLOW_LINKS))
        assertEquals("shared content", Files.readString(target.resolve("keep.txt")))
    }

    @Test
    fun plainFolderUnderJunctionAncestorIsNotALink() {
        Assume.assumeTrue(isWindows)
        Files.createDirectories(claudeHome.resolve("skills"))
        linker.prepare(configDir)
        Files.createDirectories(configDir.resolve("skills").resolve("plain"))

        assertTrue(ConfigDirLinker.isLink(configDir.resolve("skills")))
        assertTrue(Files.isDirectory(claudeHome.resolve("skills").resolve("plain")))
        assertFalse(ConfigDirLinker.isLink(configDir.resolve("skills").resolve("plain")))
    }

    /** Makes [link] a directory link to [target]: a junction on Windows (no admin rights), a symbolic link elsewhere. */
    private fun createDirectoryLink(link: Path, target: Path) {
        // mklink and createSymbolicLink refuse an existing path, so clear a leftover empty folder first.
        if (Files.isDirectory(link, LinkOption.NOFOLLOW_LINKS) && !ConfigDirLinker.isLink(link) &&
            Files.newDirectoryStream(link).use { !it.iterator().hasNext() }
        ) {
            Files.delete(link)
        }
        if (!isWindows) {
            Files.createSymbolicLink(link, target)
            return
        }
        val command = ClaudeLocator.cmdExeCommand(listOf("mklink /J", link.toString(), target.toString()), quoteFirst = false)
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        process.inputStream.use { it.readBytes() }
        assertTrue(process.waitFor(30, TimeUnit.SECONDS))
        assertEquals(0, process.exitValue())
    }
}
