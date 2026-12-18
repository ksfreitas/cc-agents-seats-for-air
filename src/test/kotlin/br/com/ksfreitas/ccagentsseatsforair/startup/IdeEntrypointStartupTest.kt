package br.com.ksfreitas.ccagentsseatsforair.startup

import br.com.ksfreitas.ccagentsseatsforair.shared.IdeEntrypointSetting
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

class IdeEntrypointStartupTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun missingFileGetsTheEntrypointEntry() {
        val settingsFile: Path = tmp.root.toPath().resolve("settings.json")

        val outcome = ensureIdeEntrypoint(settingsFile)

        assertEquals(IdeEntrypointSetting.Outcome.ADDED, outcome)
        val root = Json.parseToJsonElement(Files.readString(settingsFile)).jsonObject
        val env = root.getValue("env").jsonObject
        assertEquals(
            IdeEntrypointSetting.VALUE,
            env.getValue(IdeEntrypointSetting.KEY).jsonPrimitive.content,
        )
    }

    @Test
    fun existingUserValueLeavesTheFileByteForByteUnchanged() {
        val settingsFile: Path = tmp.root.toPath().resolve("settings.json")
        val original = """{"env":{"CLAUDE_CODE_ENTRYPOINT":"cli"}}""".toByteArray(Charsets.UTF_8)
        Files.write(settingsFile, original)

        val outcome = ensureIdeEntrypoint(settingsFile)

        assertEquals(IdeEntrypointSetting.Outcome.ALREADY_SET, outcome)
        assertArrayEquals(original, Files.readAllBytes(settingsFile))
    }
}
