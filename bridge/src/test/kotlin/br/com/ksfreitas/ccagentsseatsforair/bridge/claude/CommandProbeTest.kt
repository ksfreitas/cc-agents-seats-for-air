package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class CommandProbeTest {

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

    private companion object {
        /** Initialize response in the shape claude prints it on stdout. */
        const val SAMPLE_LINE =
            """{"type":"control_response","response":{"subtype":"success","request_id":"req_1","response":{"commands":[{"name":"ks-codereview","description":"Review code","argumentHint":"[path]","descriptionEnding":""}],"agents":[]}}}"""
    }
}
