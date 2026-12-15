package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import java.nio.file.Files
import java.nio.file.Path
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class CommandProbeTest {

    @TempDir
    lateinit var home: Path

    @Test
    fun parseCommandsReturnsTheCommandsOfTheMatchingResponse() {
        val commands = requireNotNull(CommandProbe.parseCommands(SAMPLE_LINE, "req_1"))
        assertEquals(1, commands.size)
        assertEquals("ks-codereview", commands[0].jsonObject.getValue("name").jsonPrimitive.content)
    }

    @Test
    fun wrongRequestIdReturnsNull() {
        assertNull(CommandProbe.parseCommands(SAMPLE_LINE, "req_2"))
    }

    @Test
    fun nonJsonReturnsNull() {
        assertNull(CommandProbe.parseCommands("not json", "req_1"))
        assertNull(CommandProbe.parseCommands("""{"type":"control_response", broken""", "req_1"))
    }

    @Test
    fun probeArgsAddSharedSettingsForAccountWithConfigDir() {
        Files.createDirectories(home.resolve(".claude"))
        Files.writeString(home.resolve(".claude").resolve("settings.json"), "{}")

        val args = CommandProbe.probeArgs("/p/claude", home)

        assertEquals(
            listOf("-p", "--input-format", "stream-json", "--output-format", "stream-json", "--verbose"),
            args.take(6),
        )
        val index = args.indexOf("--settings")
        assertTrue(index >= 0)
        assertEquals(home.resolve(".claude").resolve("settings.json").toString(), args[index + 1])
    }

    @Test
    fun probeArgsOmitSettingsForDefaultAccount() {
        Files.createDirectories(home.resolve(".claude"))
        Files.writeString(home.resolve(".claude").resolve("settings.json"), "{}")

        assertFalse(CommandProbe.probeArgs(null, home).contains("--settings"))
    }

    @Test
    fun probeArgsOmitSettingsWhenFileMissing() {
        assertFalse(CommandProbe.probeArgs("/p/claude", home).contains("--settings"))
    }

    private companion object {
        /** Initialize response in the shape claude prints it on stdout. */
        const val SAMPLE_LINE =
            """{"type":"control_response","response":{"subtype":"success","request_id":"req_1","response":{"commands":[{"name":"ks-codereview","description":"Review code","argumentHint":"[path]","descriptionEnding":""}],"agents":[]}}}"""
    }
}
