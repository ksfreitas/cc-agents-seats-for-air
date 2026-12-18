package br.com.ksfreitas.ccagentsseatsforair.usage

import br.com.ksfreitas.ccagentsseatsforair.air.AirChatTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatAccountResolverTest {
    /** Agent ids of the two profiles the tests use, as the catalog publishes them. */
    private val profiles = ChatAccountResolver.agentProfiles(listOf("default", "work"))

    /** A session with no switched account. */
    private val noSwitch: (String) -> List<String> = { emptyList() }

    /** The Air form of the plugin agent of the profile `personal-f1f6`: `acp.dynamic.` and the hex of its id. */
    private val personalDynamicId = "acp.dynamic." + hexOf("acp.registry.cc-agents-seats-personal-f1f6")

    /** The hex of the UTF-8 bytes of [s], as Air writes an agent id after `acp.dynamic.`. */
    private fun hexOf(s: String): String = s.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }

    @Test
    fun `agent ids are the plugin prefix and the profile id`() {
        assertEquals(
            mapOf("cc-agents-seats-default" to "default", "cc-agents-seats-work" to "work"),
            profiles,
        )
    }

    @Test
    fun `profile ids that collapse to the same slug get collision suffixes in order`() {
        val collided = ChatAccountResolver.agentProfiles(listOf("a_b", "a-b"))
        val expected = mapOf("cc-agents-seats-a-b" to "a_b", "cc-agents-seats-a-b-2" to "a-b")

        assertEquals(expected, collided)
    }

    @Test
    fun `a registry prefix is stripped from an agent id`() {
        assertEquals("cc-agents-seats-work", ChatAccountResolver.normalizeAgentId("acp.registry.cc-agents-seats-work"))
    }

    @Test
    fun `an agent id without a registry prefix is kept as it is`() {
        assertEquals("cc-agents-seats-work", ChatAccountResolver.normalizeAgentId("cc-agents-seats-work"))
    }

    @Test
    fun `an unrelated agent id is kept unchanged`() {
        assertEquals("acp.registry.claude-acp", ChatAccountResolver.normalizeAgentId("acp.registry.claude-acp"))
    }

    @Test
    fun `a switched account of the session wins over the agent`() {
        val tab = AirChatTab(sessionId = "s1", agentId = "cc-agents-seats-work")
        val switched: (String) -> List<String> = { sessionId ->
            if (sessionId == "s1") listOf("default") else emptyList()
        }

        assertEquals("default", ChatAccountResolver.profileOf(tab, switched, profiles))
    }

    @Test
    fun `a switched account that no profile lists falls back to the agent`() {
        val tab = AirChatTab(sessionId = "s1", agentId = "cc-agents-seats-work")
        val switchedToGhost: (String) -> List<String> = { listOf("ghost") }

        assertEquals("work", ChatAccountResolver.profileOf(tab, switchedToGhost, profiles))
    }

    @Test
    fun `a pending account of a removed profile falls back to the account of the entry`() {
        val tab = AirChatTab(sessionId = "s1", agentId = "cc-agents-seats-work")
        val pendingGhostThenDefault: (String) -> List<String> = { listOf("ghost", "default") }

        assertEquals("default", ChatAccountResolver.profileOf(tab, pendingGhostThenDefault, profiles))
    }

    @Test
    fun `neither account of the entry is a known profile so the agent decides`() {
        val tab = AirChatTab(sessionId = "s1", agentId = "cc-agents-seats-work")
        val bothGhosts: (String) -> List<String> = { listOf("ghost", "phantom") }

        assertEquals("work", ChatAccountResolver.profileOf(tab, bothGhosts, profiles))
    }

    @Test
    fun `a switched account that no profile lists gives null when the tab has no agent id`() {
        val tab = AirChatTab(sessionId = "s1", agentId = null)
        val switchedToGhost: (String) -> List<String> = { listOf("ghost") }

        assertNull(ChatAccountResolver.profileOf(tab, switchedToGhost, profiles))
    }

    @Test
    fun `without a session entry the agent decides`() {
        val tab = AirChatTab(sessionId = "s2", agentId = "cc-agents-seats-work")

        assertEquals("work", ChatAccountResolver.profileOf(tab, noSwitch, profiles))
    }

    @Test
    fun `a composer tab without a session uses the agent and never asks for a switched account`() {
        val tab = AirChatTab(sessionId = null, agentId = "cc-agents-seats-work")
        val mustNotBeAsked: (String) -> List<String> = { listOf("should-not-be-used") }

        assertEquals("work", ChatAccountResolver.profileOf(tab, mustNotBeAsked, profiles))
    }

    @Test
    fun `an agent id that no profile publishes gives null`() {
        val tab = AirChatTab(sessionId = null, agentId = "cc-agents-seats-ghost")

        assertNull(ChatAccountResolver.profileOf(tab, noSwitch, profiles))
    }

    @Test
    fun `a tab with neither session nor agent gives null`() {
        val tab = AirChatTab(sessionId = null, agentId = null)

        assertNull(ChatAccountResolver.profileOf(tab, noSwitch, profiles))
    }

    @Test
    fun `a tab of another agent gives null`() {
        val tab = AirChatTab(sessionId = null, agentId = "acp.registry.claude-acp")

        assertNull(ChatAccountResolver.profileOf(tab, noSwitch, profiles))
    }

    @Test
    fun `a chat of another agent is not a plugin chat`() {
        val tab = AirChatTab(sessionId = null, agentId = "acp.registry.claude-acp")

        assertFalse(ChatAccountResolver.isPluginChat(tab))
    }

    @Test
    fun `a chat of this plugin is a plugin chat`() {
        val tab = AirChatTab(sessionId = null, agentId = "cc-agents-seats-work")

        assertTrue(ChatAccountResolver.isPluginChat(tab))
    }

    @Test
    fun `a chat of this plugin with the registry prefix is a plugin chat`() {
        val tab = AirChatTab(sessionId = null, agentId = "acp.registry.cc-agents-seats-work")

        assertTrue(ChatAccountResolver.isPluginChat(tab))
    }

    @Test
    fun `a chat without an agent id may be a plugin chat`() {
        val tab = AirChatTab(sessionId = null, agentId = null)

        assertTrue(ChatAccountResolver.isPluginChat(tab))
    }

    @Test
    fun `a dynamic agent id is decoded from its hex bytes`() {
        assertEquals(
            "acp.registry.cc-agents-seats-personal-f1f6",
            ChatAccountResolver.decodeDynamicAgentId(personalDynamicId),
        )
    }

    @Test
    fun `an agent id without the dynamic prefix is decoded unchanged`() {
        assertEquals("acp.registry.claude-acp", ChatAccountResolver.decodeDynamicAgentId("acp.registry.claude-acp"))
    }

    @Test
    fun `a dynamic prefix with odd-length hex is returned unchanged`() {
        val raw = "acp.dynamic.616"

        assertEquals(raw, ChatAccountResolver.decodeDynamicAgentId(raw))
    }

    @Test
    fun `a dynamic prefix with non-hex characters is returned unchanged`() {
        val raw = "acp.dynamic.zz"

        assertEquals(raw, ChatAccountResolver.decodeDynamicAgentId(raw))
    }

    @Test
    fun `a dynamic prefix with an empty rest is returned unchanged`() {
        val raw = "acp.dynamic."

        assertEquals(raw, ChatAccountResolver.decodeDynamicAgentId(raw))
    }

    @Test
    fun `a dynamic agent id is normalized to the plugin agent id`() {
        assertEquals("cc-agents-seats-personal-f1f6", ChatAccountResolver.normalizeAgentId(personalDynamicId))
    }

    @Test
    fun `a dynamic agent id without a session resolves to its profile`() {
        val personalProfiles =
            ChatAccountResolver.agentProfiles(listOf("default", "codebit-extra-a08b", "personal-f1f6"))
        val tab = AirChatTab(sessionId = null, agentId = personalDynamicId)

        assertEquals("personal-f1f6", ChatAccountResolver.profileOf(tab, noSwitch, personalProfiles))
    }

    @Test
    fun `a dynamic agent id of this plugin is a plugin chat`() {
        val tab = AirChatTab(sessionId = null, agentId = personalDynamicId)

        assertTrue(ChatAccountResolver.isPluginChat(tab))
    }

    @Test
    fun `a dynamic agent id of another agent is not a plugin chat`() {
        val tab = AirChatTab(sessionId = null, agentId = "acp.dynamic." + hexOf("acp.registry.claude-acp"))

        assertFalse(ChatAccountResolver.isPluginChat(tab))
    }
}
