package br.com.ksfreitas.ccagentsseatsforair.air

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Fake chat tabs for AirPromptInput.agentIdOf and AirPromptInput.sessionIdOf. They are public classes, not private
// ones, so that reflection can see their public methods. Each one imitates one shape that Air might expose.

/** A chat tab with a plain public agent id getter. */
class FakeAgentIdPlain {
    fun getAgentId(): String = "cc-agents-seats-work"
}

/** A chat tab whose agent id getter carries a value class suffix, as Kotlin names it. */
class FakeAgentIdMangled {
    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    @JvmName("getAgentId-abc123")
    fun agentIdMangled(): String = "cc-agents-seats-work"
}

/** A chat tab with only a getter whose name merely starts like the agent id getter. */
class FakeAgentIdentityOnly {
    fun getAgentIdentity(): String = "x"
}

/** A chat tab whose agent id getter returns a number instead of a String. */
class FakeAgentIdInt {
    fun getAgentId(): Int = 42
}

/** A chat tab whose agent id getter throws. */
class FakeAgentIdThrows {
    fun getAgentId(): String = throw IllegalStateException("unreadable")
}

/** A chat tab with no identity getter at all. */
class FakeChatWithoutIds {
    fun title(): String = "chat"
}

/** The session id holder that Air returns from getAgentSessionId. */
class FakeSessionIdBox(private val v: String) {
    fun getValue(): String = v
}

/** A chat tab whose getAgentSessionId returns a holder that carries the session id. */
class FakeWithSessionId {
    fun getAgentSessionId(): Any = FakeSessionIdBox("s-1")
}

/** A chat tab whose getAgentSessionId returns null, as a new-chat composer may. */
class FakeNullSessionId {
    fun getAgentSessionId(): Any? = null
}

// Fake chat tabs for the cold-restore fallback: the agent id comes from the tab path when the getter gives nothing.

/** A cold-restored chat tab: its agent id getter returns null, and its path still names the agent. */
class FakeAgentIdNullWithPath {
    fun getAgentId(): String? = null

    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getPath(): String = "4/acp.registry.cc-agents-seats-personal-f1f6/single/tab-1"
}

/** A chat tab whose agent id getter returns a real id, while its path names another agent. */
class FakeAgentIdWithOtherPath {
    fun getAgentId(): String = "cc-agents-seats-work"

    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getPath(): String = "4/acp.registry.other-agent/single/tab-1"
}

/** A chat tab whose agent id getter returns an empty string, while its path names the agent. */
class FakeAgentIdEmptyWithPath {
    fun getAgentId(): String = ""

    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getPath(): String = "4/acp.registry.cc-agents-seats-personal-f1f6/single/tab-1"
}

/** A chat tab with no agent id getter, only a path that names the agent. */
class FakePathOnly {
    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getPath(): String = "4/acp.registry.cc-agents-seats-personal-f1f6/single/tab-1"
}

/** A chat tab whose path has a blank agent segment. */
class FakeBlankAgentPath {
    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getPath(): String = "4//single/tab-1"
}

/** A chat tab whose path has fewer than four segments. */
class FakeShortPath {
    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getPath(): String = "4/agent-a/tab"
}

/** A chat tab whose path getter throws. */
class FakePathThrows {
    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getPath(): String = throw IllegalStateException("unreadable")
}

class AirPromptInputTest {
    @Test
    fun agentIdComesFromThePlainGetter() {
        assertEquals("cc-agents-seats-work", AirPromptInput.agentIdOf(FakeAgentIdPlain()))
    }

    @Test
    fun agentIdComesFromAMangledGetter() {
        assertEquals("cc-agents-seats-work", AirPromptInput.agentIdOf(FakeAgentIdMangled()))
    }

    @Test
    fun getAgentIdentityIsNotAnAgentId() {
        assertNull(AirPromptInput.agentIdOf(FakeAgentIdentityOnly()))
    }

    @Test
    fun nonStringAgentIdIsNull() {
        assertNull(AirPromptInput.agentIdOf(FakeAgentIdInt()))
    }

    @Test
    fun throwingAgentIdGetterIsNull() {
        assertNull(AirPromptInput.agentIdOf(FakeAgentIdThrows()))
    }

    @Test
    fun chatWithoutAgentIdGetterIsNull() {
        assertNull(AirPromptInput.agentIdOf(FakeChatWithoutIds()))
    }

    @Test
    fun sessionIdComesFromTheValueOfTheSessionIdHolder() {
        assertEquals("s-1", AirPromptInput.sessionIdOf(FakeWithSessionId()))
    }

    @Test
    fun chatWithoutSessionIdGetterIsNull() {
        assertNull(AirPromptInput.sessionIdOf(FakeChatWithoutIds()))
    }

    @Test
    fun nullSessionIdIsNull() {
        assertNull(AirPromptInput.sessionIdOf(FakeNullSessionId()))
    }

    @Test
    fun coldRestoredTabTakesItsAgentIdFromThePath() {
        assertEquals(
            "acp.registry.cc-agents-seats-personal-f1f6",
            AirPromptInput.agentIdOf(FakeAgentIdNullWithPath()),
        )
    }

    @Test
    fun nonBlankGetterWinsOverThePath() {
        assertEquals("cc-agents-seats-work", AirPromptInput.agentIdOf(FakeAgentIdWithOtherPath()))
    }

    @Test
    fun emptyGetterFallsBackToThePath() {
        assertEquals(
            "acp.registry.cc-agents-seats-personal-f1f6",
            AirPromptInput.agentIdOf(FakeAgentIdEmptyWithPath()),
        )
    }

    @Test
    fun pathIsUsedWhenThereIsNoAgentIdGetter() {
        assertEquals(
            "acp.registry.cc-agents-seats-personal-f1f6",
            AirPromptInput.agentIdOf(FakePathOnly()),
        )
    }

    @Test
    fun blankAgentSegmentOfThePathIsNull() {
        assertNull(AirPromptInput.agentIdOf(FakeBlankAgentPath()))
    }

    @Test
    fun shortPathIsNull() {
        assertNull(AirPromptInput.agentIdOf(FakeShortPath()))
    }

    @Test
    fun noGetterAndNoPathIsNull() {
        assertNull(AirPromptInput.agentIdOf(FakeChatWithoutIds()))
    }

    @Test
    fun throwingPathGetterIsNull() {
        assertNull(AirPromptInput.agentIdOf(FakePathThrows()))
    }

    @Test
    fun agentIdFromNullPathIsNull() {
        assertNull(AirPromptInput.agentIdFromPath(null))
    }

    @Test
    fun agentIdFromPathIsTheSecondSegment() {
        assertEquals("agent-a", AirPromptInput.agentIdFromPath("4/agent-a/hash/tab"))
    }

    @Test
    fun agentIdFromPathWithTooFewSegmentsIsNull() {
        assertNull(AirPromptInput.agentIdFromPath("x"))
    }
}
