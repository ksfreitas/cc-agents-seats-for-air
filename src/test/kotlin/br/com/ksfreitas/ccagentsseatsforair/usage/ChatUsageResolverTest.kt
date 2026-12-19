package br.com.ksfreitas.ccagentsseatsforair.usage

import br.com.ksfreitas.ccagentsseatsforair.air.AirChatTab
import br.com.ksfreitas.ccagentsseatsforair.air.AirPromptInput
import br.com.ksfreitas.ccagentsseatsforair.air.FakeAgentSessionId
import br.com.ksfreitas.ccagentsseatsforair.air.FakeCatalog
import br.com.ksfreitas.ccagentsseatsforair.air.FakeLocalIdentity
import br.com.ksfreitas.ccagentsseatsforair.air.FakeSessionSummary
import br.com.ksfreitas.ccagentsseatsforair.air.FakeSnapshot
import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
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

    /** The same two accounts with colors other than the default orange, so a test can tell which color was used. */
    private val coloredProfiles = listOf(
        Profile("default", "Default", null, "", iconColor = MascotColor.GREEN),
        Profile("work", "Work", null, "", iconColor = MascotColor.BLUE),
    )

    /** A session with no switched account. */
    private val noSwitch: (String) -> List<String> = { emptyList() }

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
            ChatUsage.Shown(workUsage, "Work", MascotColor.ORANGE),
            ChatUsageResolver.resolve(tab, profiles, noSwitch, usageOf),
        )
    }

    @Test
    fun `a chat of a profile shows the color of that profile`() {
        val workUsage = snapshot("work")
        val tab = AirChatTab(sessionId = null, agentId = "cc-agents-seats-work")
        val usageOf: (String) -> UsageSnapshot? = { profileId -> if (profileId == "work") workUsage else null }

        assertEquals(
            ChatUsage.Shown(workUsage, "Work", MascotColor.BLUE),
            ChatUsageResolver.resolve(tab, coloredProfiles, noSwitch, usageOf),
        )
    }

    @Test
    fun `a switched chat shows the color of the switched profile, not the color of the agent`() {
        val defaultUsage = snapshot("default")
        // The agent belongs to Work (blue); the chat was switched to Default (green), so green is expected.
        val tab = AirChatTab(sessionId = "s1", agentId = "cc-agents-seats-work")
        val switchedToDefault: (String) -> List<String> = { sessionId ->
            if (sessionId == "s1") listOf("default") else emptyList()
        }
        val usageOf: (String) -> UsageSnapshot? = { profileId -> if (profileId == "default") defaultUsage else null }

        assertEquals(
            ChatUsage.Shown(defaultUsage, "Default", MascotColor.GREEN),
            ChatUsageResolver.resolve(tab, coloredProfiles, switchedToDefault, usageOf),
        )
    }

    @Test
    fun `a switched account wins over the agent`() {
        val defaultUsage = snapshot("default")
        val tab = AirChatTab(sessionId = "s1", agentId = "cc-agents-seats-work")
        val switchedToDefault: (String) -> List<String> = { sessionId ->
            if (sessionId == "s1") listOf("default") else emptyList()
        }
        val usageOf: (String) -> UsageSnapshot? = { profileId -> if (profileId == "default") defaultUsage else null }

        assertEquals(
            ChatUsage.Shown(defaultUsage, "Default", MascotColor.ORANGE),
            ChatUsageResolver.resolve(tab, profiles, switchedToDefault, usageOf),
        )
    }

    @Test
    fun `a switched account that no profile lists falls back to the account of the agent`() {
        val workUsage = snapshot("work")
        val tab = AirChatTab(sessionId = "s1", agentId = "cc-agents-seats-work")
        val switchedToGhost: (String) -> List<String> = { listOf("ghost") }
        val usageOf: (String) -> UsageSnapshot? = { profileId -> if (profileId == "work") workUsage else null }

        assertEquals(
            ChatUsage.Shown(workUsage, "Work", MascotColor.ORANGE),
            ChatUsageResolver.resolve(tab, profiles, switchedToGhost, usageOf),
        )
    }

    @Test
    fun `a new-chat tab whose catalog session id has a switched entry shows the switched account`() {
        // A tab born in the new-chat screen opened with the first profile's agent. Its session id comes from Air's
        // session catalog, and the chat was switched to the second profile.
        val workUsage = snapshot("work")
        val defaultUsage = snapshot("default")
        // The catalog holds one entry: the tab's local session, whose agent session id is "s1".
        val identity = FakeLocalIdentity("tab-1")
        val catalog = FakeCatalog(FakeSnapshot(listOf(FakeSessionSummary(identity, FakeAgentSessionId("s1")))))
        val id = AirPromptInput.sessionIdFromCatalog(catalog, identity)
        val tab = AirChatTab(sessionId = null, agentId = "cc-agents-seats-default", localSession = identity)
            .copy(sessionId = id)
        val switchedToWork: (String) -> List<String> = { sessionId ->
            if (sessionId == "s1") listOf("work") else emptyList()
        }
        val usageOf: (String) -> UsageSnapshot? = { profileId ->
            when (profileId) {
                "work" -> workUsage
                "default" -> defaultUsage
                else -> null
            }
        }

        assertEquals(
            ChatUsage.Shown(workUsage, "Work", MascotColor.ORANGE),
            ChatUsageResolver.resolve(tab, profiles, switchedToWork, usageOf),
        )
    }

    @Test
    fun `a profile without usage yet is shown with no snapshot under its name`() {
        val tab = AirChatTab(sessionId = null, agentId = "cc-agents-seats-work")

        assertEquals(
            ChatUsage.Shown(null, "Work", MascotColor.ORANGE),
            ChatUsageResolver.resolve(tab, profiles, noSwitch, noUsage),
        )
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

    @Test
    fun `a chat of a profile with a dynamic agent id shows the usage and name of that profile`() {
        val workUsage = snapshot("work")
        // `acp.dynamic.` and the hex of `acp.registry.cc-agents-seats-work`
        val dynamicId = "acp.dynamic." +
            "6163702e72656769737472792e63632d6167656e74732d73656174732d776f726b"
        val tab = AirChatTab(sessionId = null, agentId = dynamicId)
        val usageOf: (String) -> UsageSnapshot? = { profileId -> if (profileId == "work") workUsage else null }

        assertEquals(
            ChatUsage.Shown(workUsage, "Work", MascotColor.ORANGE),
            ChatUsageResolver.resolve(tab, profiles, noSwitch, usageOf),
        )
    }
}
