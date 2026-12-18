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
}
