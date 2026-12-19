package br.com.ksfreitas.ccagentsseatsforair.icons

import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import br.com.ksfreitas.ccagentsseatsforair.usage.ChatAccountResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure tests of [AccountColorIndex.Snapshot]: the color of a chat, from its profiles, its agent and its session accounts. */
class AccountColorIndexTest {

    /** The colors of the three profiles the tests use. */
    private val profileColors = mapOf(
        "default" to MascotColor.ORANGE,
        "work" to MascotColor.BLUE,
        "personal" to MascotColor.GREEN,
    )

    /** Agent ids of the profiles, as the catalog publishes them. */
    private val agentProfiles = ChatAccountResolver.agentProfiles(listOf("default", "work", "personal"))

    private fun snapshot(
        switched: Map<String, List<String>> = emptyMap(),
        colors: Map<String, MascotColor> = profileColors,
    ) = AccountColorIndex.Snapshot(colors, agentProfiles, switched)

    /** The Air form of an agent id: `acp.dynamic.` and the UTF-8 bytes of the id in hex. */
    private fun dynamicForm(): String =
        "acp.dynamic." + "acp.registry.$WORK_AGENT".toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }

    @Test
    fun `a pending account beats the account in use and the agent's own profile`() {
        // The session lists [pending, account]: pending is personal, account is work, the agent is default.
        val index = snapshot(switched = mapOf("s1" to listOf("personal", "work")))

        assertEquals(MascotColor.GREEN, index.colorOf(DEFAULT_AGENT, "s1"))
    }

    @Test
    fun `the account in use beats the agent's own profile`() {
        val index = snapshot(switched = mapOf("s1" to listOf("work")))

        assertEquals(MascotColor.BLUE, index.colorOf(PERSONAL_AGENT, "s1"))
    }

    @Test
    fun `an unknown pending profile is skipped, so the account in use wins`() {
        val index = snapshot(switched = mapOf("s1" to listOf("removed", "work")))

        assertEquals(MascotColor.BLUE, index.colorOf(PERSONAL_AGENT, "s1"))
    }

    @Test
    fun `when every switched profile is unknown the agent's own profile decides`() {
        val index = snapshot(switched = mapOf("s1" to listOf("removed")))

        assertEquals(MascotColor.BLUE, index.colorOf(WORK_AGENT, "s1"))
    }

    @Test
    fun `a session without an entry uses the agent's own profile`() {
        assertEquals(MascotColor.GREEN, snapshot().colorOf(PERSONAL_AGENT, "unknown-session"))
    }

    @Test
    fun `an unknown agent without a session has no color`() {
        assertNull(snapshot().colorOf("acp.registry.claude-acp", null))
        assertNull(snapshot().colorOf(null, null))
    }

    @Test
    fun `a switched session of a removed profile has no color`() {
        val index = snapshot(switched = mapOf("s1" to listOf("removed")))

        assertNull(index.colorOf(null, "s1"))
    }

    @Test
    fun `a profile without a color has no color`() {
        assertNull(snapshot(colors = emptyMap()).colorOf(WORK_AGENT, null))
    }

    @Test
    fun `the registry and the dynamic forms of an agent id resolve to their profile`() {
        val index = snapshot()

        assertEquals(MascotColor.BLUE, index.colorOf("acp.registry.$WORK_AGENT", null))
        assertEquals(MascotColor.BLUE, index.colorOf(dynamicForm(), null))
        assertEquals(MascotColor.BLUE, index.colorOf(WORK_AGENT, null))
    }

    @Test
    fun `a file without a cached color has no cached color`() {
        assertNull(AccountColorIndex.cachedColor(null, WORK_AGENT))
    }

    @Test
    fun `a cached color counts for the agent it was computed for`() {
        val cached = FileColor(WORK_AGENT, MascotColor.BLUE)

        assertEquals(MascotColor.BLUE, AccountColorIndex.cachedColor(cached, WORK_AGENT))
    }

    @Test
    fun `a cached color of another agent is stale and does not count`() {
        // The composer switched the tab from the default agent to the personal one, so the old color must not win.
        val cached = FileColor(DEFAULT_AGENT, MascotColor.ORANGE)

        assertNull(AccountColorIndex.cachedColor(cached, PERSONAL_AGENT))
    }

    @Test
    fun `a cached color without an agent counts only for a tab without an agent`() {
        val cached = FileColor(null, MascotColor.GREEN)

        assertEquals(MascotColor.GREEN, AccountColorIndex.cachedColor(cached, null))
        assertNull(AccountColorIndex.cachedColor(cached, WORK_AGENT))
    }

    private companion object {
        /** Agent ids of the profiles `default`, `work` and `personal`, as [ChatAccountResolver.agentProfiles] makes them. */
        const val DEFAULT_AGENT = "cc-agents-seats-default"
        const val WORK_AGENT = "cc-agents-seats-work"
        const val PERSONAL_AGENT = "cc-agents-seats-personal"
    }
}
