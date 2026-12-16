package br.com.ksfreitas.ccagentsseatsforair.bridge.session

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

private const val FULL_SETTINGS = """{"model":"opus","effortLevel":"high","permissions":{"defaultMode":"acceptEdits"}}"""

private val FULL_RESULT = SettingsDefaults(mode = "acceptEdits", model = "opus", effort = "high")

class ClaudeSettingsDefaultsTest {

    @TempDir
    lateinit var tmp: Path

    @Test
    fun emptyEverythingGivesNoDefaults() {
        assertEquals(SettingsDefaults(null, null, null), resolve())
    }

    @Test
    fun userHomeSettingsAreReadWhenConfigDirIsSet() {
        write(homeSettings(), FULL_SETTINGS)
        assertEquals(FULL_RESULT, resolve(configDir = account()))
    }

    @Test
    fun userHomeSettingsAreReadAsAccountFolderWhenConfigDirIsNull() {
        write(homeSettings(), FULL_SETTINGS)
        assertEquals(FULL_RESULT, resolve(configDir = null))
    }

    @Test
    fun userHomeSettingsOutrankProjectOnlyWhenConfigDirIsSet() {
        write(homeSettings(), """{"model":"sonnet"}""")
        write(local(), """{"model":"haiku"}""")
        assertEquals("sonnet", resolve(configDir = account()).model)
        assertEquals("haiku", resolve(configDir = null).model)
    }

    @Test
    fun projectLocalBeatsProjectShared() {
        write(local(), """{"model":"haiku"}""")
        write(shared(), """{"model":"sonnet"}""")
        assertEquals("haiku", resolve(configDir = account()).model)
    }

    @Test
    fun projectSharedBeatsAccountSettings() {
        write(shared(), """{"model":"sonnet"}""")
        write(accountSettings(), """{"model":"opus"}""")
        assertEquals("sonnet", resolve(configDir = account()).model)
    }

    @Test
    fun environmentBeatsAllFiles() {
        write(homeSettings(), FULL_SETTINGS)
        write(local(), """{"model":"sonnet","effortLevel":"medium"}""")
        write(shared(), """{"model":"sonnet","effortLevel":"medium"}""")
        write(accountSettings(), """{"model":"sonnet","effortLevel":"medium"}""")
        val result = resolve(
            configDir = account(),
            vars = mapOf("ANTHROPIC_MODEL" to "haiku", "CLAUDE_CODE_EFFORT_LEVEL" to "low"),
        )
        assertEquals(SettingsDefaults(mode = "acceptEdits", model = "haiku", effort = "low"), result)
    }

    @Test
    fun corruptHigherSourceIsIgnoredAndNotRenamed() {
        write(local(), "{not json")
        write(shared(), """{"model":"sonnet"}""")
        assertEquals("sonnet", resolve().model)
        assertEquals("{not json", Files.readString(local()))
    }

    @Test
    fun invalidValuesAreSkippedForTheNextSource() {
        write(local(), """{"model":"a b","effortLevel":"turbo","permissions":{"defaultMode":"weird"}}""")
        write(shared(), """{"model":"sonnet","effortLevel":"low","permissions":{"defaultMode":"plan"}}""")
        assertEquals(SettingsDefaults(mode = "plan", model = "sonnet", effort = "low"), resolve())
    }

    @Test
    fun nonStringModelIsSkippedForTheNextSource() {
        write(local(), """{"model":3}""")
        write(shared(), """{"model":"haiku"}""")
        assertEquals("haiku", resolve().model)
    }

    @Test
    fun manualDefaultModeMapsToDefault() {
        write(shared(), """{"permissions":{"defaultMode":"manual"}}""")
        assertEquals(SettingsDefaults(mode = "default"), resolve())
    }

    @Test
    fun fullModelIdIsKept() {
        write(shared(), """{"model":"claude-opus-5-5"}""")
        assertEquals("claude-opus-5-5", resolve().model)
    }

    @Test
    fun modelAliasIsLowercased() {
        write(shared(), """{"model":"OPUS"}""")
        assertEquals("opus", resolve().model)
    }

    @Test
    fun defaultModelMeansNotSet() {
        write(shared(), """{"model":"default"}""")
        assertNull(resolve().model)
    }

    @Test
    fun projectFileCannotStartInBypassPermissions() {
        write(shared(), """{"permissions":{"defaultMode":"bypassPermissions"}}""")
        assertNull(resolve().mode)
    }

    @Test
    fun projectFileCannotStartInAuto() {
        write(shared(), """{"permissions":{"defaultMode":"auto"}}""")
        assertNull(resolve().mode)
    }

    @Test
    fun projectBypassIsSkippedForLowerSources() {
        write(local(), """{"permissions":{"defaultMode":"bypassPermissions"}}""")
        write(accountSettings(), """{"permissions":{"defaultMode":"plan"}}""")
        assertEquals("plan", resolve(configDir = account()).mode)
    }

    @Test
    fun projectAcceptEditsIsKept() {
        write(shared(), """{"permissions":{"defaultMode":"acceptEdits"}}""")
        assertEquals("acceptEdits", resolve().mode)
    }

    @Test
    fun userHomeBypassIsKeptWhenConfigDirIsSet() {
        write(homeSettings(), """{"permissions":{"defaultMode":"bypassPermissions"}}""")
        assertEquals("bypassPermissions", resolve(configDir = account()).mode)
    }

    @Test
    fun accountBypassIsKept() {
        write(accountSettings(), """{"permissions":{"defaultMode":"bypassPermissions"}}""")
        assertEquals("bypassPermissions", resolve(configDir = account()).mode)
    }

    @Test
    fun projectSymbolicLinkIsNotFollowed() {
        val target = tmp.resolve("outside.json")
        Files.writeString(target, """{"model":"haiku"}""")
        Files.createDirectories(shared().parent)
        val linked = try {
            Files.createSymbolicLink(shared(), target)
            true
        } catch (_: IOException) {
            false
        } catch (_: UnsupportedOperationException) {
            false
        }
        assumeTrue(linked)
        assertNull(resolve().model)
    }

    @Test
    fun oversizedHigherSourceIsSkipped() {
        write(local(), """{"model":"haiku","pad":"${"x".repeat(2_000_000)}"}""")
        write(shared(), """{"model":"sonnet"}""")
        assertEquals("sonnet", resolve().model)
    }

    @Test
    fun deeplyNestedHigherSourceIsSkipped() {
        write(local(), "[".repeat(100_000))
        write(shared(), """{"model":"sonnet"}""")
        assertEquals("sonnet", resolve().model)
    }

    @Test
    fun byteOrderMarkIsIgnored() {
        write(shared(), "﻿" + """{"model":"opus"}""")
        assertEquals("opus", resolve().model)
    }

    @Test
    fun invalidEnvironmentValuesFallThroughToFiles() {
        write(shared(), """{"model":"sonnet","effortLevel":"low"}""")
        val result = resolve(vars = mapOf("ANTHROPIC_MODEL" to "a b", "CLAUDE_CODE_EFFORT_LEVEL" to "turbo"))
        assertEquals(SettingsDefaults(model = "sonnet", effort = "low"), result)
    }

    @Test
    fun defaultEnvironmentValuesFallThroughToFiles() {
        write(shared(), """{"model":"sonnet","effortLevel":"low"}""")
        val result = resolve(vars = mapOf("ANTHROPIC_MODEL" to "default", "CLAUDE_CODE_EFFORT_LEVEL" to "default"))
        assertEquals(SettingsDefaults(model = "sonnet", effort = "low"), result)
    }

    @Test
    fun settingsFileWithNonObjectRootIsSkipped() {
        write(local(), """[{"model":"haiku"}]""")
        write(shared(), """{"model":"sonnet"}""")
        assertEquals("sonnet", resolve().model)
        write(local(), "42")
        assertEquals("sonnet", resolve().model)
    }

    @Test
    fun permissionsThatIsNotAnObjectIsIgnored() {
        write(shared(), """{"permissions":"plan"}""")
        assertNull(resolve().mode)
    }

    @Test
    fun invalidUtf8HigherSourceFallsThrough() {
        Files.createDirectories(local().parent)
        Files.write(local(), byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
        write(shared(), """{"model":"sonnet"}""")
        assertEquals("sonnet", resolve().model)
    }

    @Test
    fun effortIsTrimmedAndLowercased() {
        write(shared(), """{"effortLevel":"  HIGH "}""")
        assertEquals("high", resolve().effort)
    }

    private fun resolve(
        configDir: Path? = null,
        vars: Map<String, String> = emptyMap(),
    ): SettingsDefaults = ClaudeSettingsDefaults.resolve(
        cwd = cwd(),
        configDir = configDir,
        userHome = home(),
        env = { key -> vars[key] },
    )

    private fun home(): Path = tmp.resolve("home")

    private fun homeSettings(): Path = home().resolve(".claude").resolve("settings.json")

    private fun cwd(): Path = tmp.resolve("project")

    private fun local(): Path = cwd().resolve(".claude").resolve("settings.local.json")

    private fun shared(): Path = cwd().resolve(".claude").resolve("settings.json")

    private fun account(): Path = tmp.resolve("account")

    private fun accountSettings(): Path = account().resolve("settings.json")

    private fun write(path: Path, json: String) {
        Files.createDirectories(path.parent)
        Files.writeString(path, json)
    }
}
