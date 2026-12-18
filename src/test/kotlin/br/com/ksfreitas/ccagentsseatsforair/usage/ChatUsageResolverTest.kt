package br.com.ksfreitas.ccagentsseatsforair.usage

import br.com.ksfreitas.ccagentsseatsforair.air.AirChatTab
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import br.com.ksfreitas.ccagentsseatsforair.shared.UsageSnapshot
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatUsageResolverTest {
    /** The two profiles the tests use. */
    private val profiles = listOf(
        Profile("default", "Default", null, ""),
        Profile("work", "Work", null, ""),
    )

    /** A session with no switched account. */
    private val noSwitch: (String) -> String? = { null }

    /** No usage file yet, for any profile. */
    private val noUsage: (String) -> UsageSnapshot? = { null }

    /** A usage snapshot of [profileId] with no windows. */
    private fun snapshot(profileId: String): UsageSnapshot =
        UsageSnapshot(
            profileId = profileId,
            windows = emptyMap(),
            sessionCostUsd = null,
            updatedAtEpochMillis = 1L,
        )

    @Test
    fun `a null tab hides the widget without a warning`() {
        assertEquals(ChatUsage.Hidden(warn = false), ChatUsageResolver.resolve(null, profiles, noSwitch, noUsage))
    }

    @Test
    fun `a chat of another agent hides the widget without a warning`() {
        val tab = AirChatTab(sessionId = null, agentId = "acp.registry.claude-acp")

        assertEquals(ChatUsage.Hidden(warn = false), ChatUsageResolver.resolve(tab, profiles, noSwitch, noUsage))
    }

    @Test
    fun `a plugin chat whose agent is not in the profile list hides the widget with a warning`() {
        val tab = AirChatTab(sessionId = null, agentId = "cc-agents-seats-ghost")

        assertEquals(ChatUsage.Hidden(warn = true), ChatUsageResolver.resolve(tab, profiles, noSwitch, noUsage))
    }

    @Test
    fun `a chat with neither session nor agent hides the widget with a warning`() {
        val tab = AirChatTab(sessionId = null, agentId = null)

        assertEquals(ChatUsage.Hidden(warn = true), ChatUsageResolver.resolve(tab, profiles, noSwitch, noUsage))
    }

    @Test
    fun `a chat of a profile shows the usage and name of that profile`() {
        val workUsage = snapshot("work")
        val tab = AirChatTab(sessionId = null, agentId = "cc-agents-seats-work")
        val usageOf: (String) -> UsageSnapshot? = { profileId -> if (profileId == "work") workUsage else null }

        assertEquals(
            ChatUsage.Shown(workUsage, "Work"),
            ChatUsageResolver.resolve(tab, profiles, noSwitch, usageOf),
        )
    }

    @Test
    fun `a switched account wins over the agent`() {
        val defaultUsage = snapshot("default")
        val tab = AirChatTab(sessionId = "s1", agentId = "cc-agents-seats-work")
        val switchedToDefault: (String) -> String? = { sessionId -> if (sessionId == "s1") "default" else null }
        val usageOf: (String) -> UsageSnapshot? = { profileId -> if (profileId == "default") defaultUsage else null }

        assertEquals(
            ChatUsage.Shown(defaultUsage, "Default"),
            ChatUsageResolver.resolve(tab, profiles, switchedToDefault, usageOf),
        )
    }

    @Test
    fun `a switched account that no profile lists falls back to the account of the agent`() {
        val workUsage = snapshot("work")
        val tab = AirChatTab(sessionId = "s1", agentId = "cc-agents-seats-work")
        val switchedToGhost: (String) -> String? = { "ghost" }
        val usageOf: (String) -> UsageSnapshot? = { profileId -> if (profileId == "work") workUsage else null }

        assertEquals(
            ChatUsage.Shown(workUsage, "Work"),
            ChatUsageResolver.resolve(tab, profiles, switchedToGhost, usageOf),
        )
    }

    @Test
    fun `a profile without usage yet is shown with no snapshot under its name`() {
        val tab = AirChatTab(sessionId = null, agentId = "cc-agents-seats-work")

        assertEquals(ChatUsage.Shown(null, "Work"), ChatUsageResolver.resolve(tab, profiles, noSwitch, noUsage))
    }

    @Test
    fun `only the usage of the resolved account is read`() {
        val asked = mutableListOf<String>()
        val usageOf: (String) -> UsageSnapshot? = { profileId -> asked.add(profileId); snapshot(profileId) }
        val tab = AirChatTab(sessionId = null, agentId = "cc-agents-seats-work")

        ChatUsageResolver.resolve(tab, profiles, noSwitch, usageOf)

        assertEquals(listOf("work"), asked)
    }

    @Test
    fun `nothing is read for a hidden widget`() {
        val asked = mutableListOf<String>()
        val usageOf: (String) -> UsageSnapshot? = { profileId -> asked.add(profileId); snapshot(profileId) }
        val tab = AirChatTab(sessionId = null, agentId = "acp.registry.claude-acp")

        ChatUsageResolver.resolve(tab, profiles, noSwitch, usageOf)

        assertEquals(emptyList<String>(), asked)
    }
}
