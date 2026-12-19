package br.com.ksfreitas.ccagentsseatsforair.air

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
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

/** A chat tab whose getAgentSessionId returns a holder with a blank session id. */
class FakeWithBlankSessionId {
    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getAgentSessionId(): Any = FakeSessionIdBox("")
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

// Fakes for the session catalog lookup and for the local session identity of a tab. They are public, like the fakes
// above, so that reflection can see their public methods.

/** A local session identity, compared by value as Air's LocalSessionIdentity data class is. */
data class FakeLocalIdentity(val id: String)

/** The ACP session id holder that a catalog entry returns from getAgentSessionId. */
class FakeAgentSessionId(private val value: String) {
    fun getValue(): String = value
}

/** A session catalog entry: its local session identity, and its ACP session id, which may be missing. */
class FakeSessionSummary(private val identity: Any?, private val agentSessionId: FakeAgentSessionId?) {
    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getLocalSessionIdentity(): Any? = identity

    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getAgentSessionId(): FakeAgentSessionId? = agentSessionId
}

/** A session catalog entry whose getters throw, so that one unreadable entry must not stop the lookup. */
class ThrowingSessionSummary {
    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getLocalSessionIdentity(): Any = throw IllegalStateException("boom")

    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getAgentSessionId(): Any? = null
}

/** A chat tab whose public local session identity getter returns [identity]. */
class FakeTabWithIdentity(private val identity: Any?) {
    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getLocalSessionIdentity(): Any? = identity
}

// Fakes for the catalog chain of sessionIdFromCatalog: the catalog, its snapshot, and snapshots of the wrong shape.

/** A catalog snapshot whose allSessions returns [sessions] as a Sequence, as Air's snapshot does. */
class FakeSnapshot(private val sessions: List<Any>) {
    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun allSessions(): Sequence<Any> = sessions.asSequence()
}

/** A snapshot whose allSessions returns a List instead of a Sequence, which the lookup must refuse. */
class ListSnapshot(private val sessions: List<Any>) {
    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun allSessions(): List<Any> = sessions
}

/**
 * A session catalog whose getSessions returns a StateFlow holding [snapshot]. The snapshot type is open, so that a
 * test can give the lookup a snapshot of the wrong shape; with a FakeSnapshot it is `FakeCatalog<FakeSnapshot>`.
 */
class FakeCatalog<T : Any>(private val snapshot: T) {
    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getSessions(): StateFlow<T> = MutableStateFlow(snapshot)
}

/** Stands in for Air's session catalog class: a public static getInstance returns a catalog with one entry, L1 -> S1. */
class FakeCatalogClass {
    companion object {
        // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
        @Suppress("unused")
        @JvmStatic
        fun getInstance(): Any = FakeCatalog(FakeSnapshot(listOf(FakeSessionSummary(FakeLocalIdentity("L1"), FakeAgentSessionId("S1")))))
    }
}

// Fakes for the reflection rules of publicMethod: the entry, its id holder and its superclass may be non-public, and
// only the public interface or superclass declares the getters.

/** The public interface of a session catalog entry, through which a private entry class is read. */
interface SessionSummaryApi {
    fun getLocalSessionIdentity(): Any?

    fun getAgentSessionId(): Any?
}

/** The public interface of an ACP session id holder, through which a private holder class is read. */
interface IdHolderApi {
    fun getValue(): String
}

/** A catalog entry whose class is private, so that only [SessionSummaryApi] is public. */
private class HiddenSummary(private val identity: Any?, private val agentSessionId: Any?) : SessionSummaryApi {
    override fun getLocalSessionIdentity(): Any? = identity

    override fun getAgentSessionId(): Any? = agentSessionId
}

/** An ACP session id holder whose class is private, so that only [IdHolderApi] is public. */
private class HiddenId(private val v: String) : IdHolderApi {
    override fun getValue(): String = v
}

/** A public superclass with the two catalog getters; a private subclass inherits them. */
open class BaseSummary(private val identity: Any?, private val agentSessionId: Any?) {
    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getLocalSessionIdentity(): Any? = identity

    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getAgentSessionId(): Any? = agentSessionId
}

/** A private subclass of [BaseSummary]: the class is not public, but the getters it inherits are. */
private class DerivedSummary(identity: Any?, agentSessionId: Any?) : BaseSummary(identity, agentSessionId)

// Fakes for the edge cases of agentSessionIdIn.

/** A catalog entry whose getAgentSessionId returns [agentSessionId] of any type, not only a FakeAgentSessionId. */
class FakeSummaryWithAnyId(private val identity: Any?, private val agentSessionId: Any?) {
    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getLocalSessionIdentity(): Any? = identity

    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getAgentSessionId(): Any? = agentSessionId
}

/** An ACP session id holder whose getValue returns a number instead of a String. */
class NonStringId {
    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getValue(): Int = 1
}

/** A catalog entry whose identity is readable but whose agent session id getter throws. */
class ThrowingIdSummary(private val identity: Any?) {
    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getLocalSessionIdentity(): Any? = identity

    // Called only by reflection from AirPromptInput, so the compiler and IntelliJ see no caller.
    @Suppress("unused")
    fun getAgentSessionId(): Any = throw IllegalStateException("unreadable")
}

/** A class loader that fails the test if anything asks it to load a class, which proves the catalog is not read. */
private class ExplodingLoader : ClassLoader() {
    override fun loadClass(name: String): Class<*> = throw AssertionError("the catalog must not be touched")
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
    fun blankSessionIdIsMissing() {
        assertNull(AirPromptInput.sessionIdOf(FakeWithBlankSessionId()))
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

    @Test
    fun agentSessionIdComesFromTheCatalogEntryOfTheSameLocalSession() {
        val sessions = sequenceOf<Any>(
            FakeSessionSummary(FakeLocalIdentity("a"), FakeAgentSessionId("s-a")),
            FakeSessionSummary(FakeLocalIdentity("b"), FakeAgentSessionId("s-b")),
        )

        assertEquals("s-b", AirPromptInput.agentSessionIdIn(sessions, FakeLocalIdentity("b")))
    }

    @Test
    fun catalogEntryWithoutAnAgentSessionIdGivesNull() {
        val sessions = sequenceOf<Any>(FakeSessionSummary(FakeLocalIdentity("a"), null))

        assertNull(AirPromptInput.agentSessionIdIn(sessions, FakeLocalIdentity("a")))
    }

    @Test
    fun noCatalogEntryForTheLocalSessionGivesNull() {
        val sessions = sequenceOf<Any>(FakeSessionSummary(FakeLocalIdentity("a"), FakeAgentSessionId("s-a")))

        assertNull(AirPromptInput.agentSessionIdIn(sessions, FakeLocalIdentity("z")))
    }

    @Test
    fun aThrowingCatalogEntryIsSkipped() {
        val sessions = sequenceOf(
            ThrowingSessionSummary(),
            FakeSessionSummary(FakeLocalIdentity("b"), FakeAgentSessionId("s-b")),
        )

        assertEquals("s-b", AirPromptInput.agentSessionIdIn(sessions, FakeLocalIdentity("b")))
    }

    @Test
    fun sameIdentityWithANullIdFirstGivesTheIdOfTheLaterEntry() {
        val sessions = sequenceOf(
            FakeSessionSummary(FakeLocalIdentity("a"), null),
            FakeSessionSummary(FakeLocalIdentity("a"), FakeAgentSessionId("s-2")),
        )

        assertEquals("s-2", AirPromptInput.agentSessionIdIn(sessions, FakeLocalIdentity("a")))
    }

    @Test
    fun sameIdentityWithABlankIdFirstGivesTheIdOfTheLaterEntry() {
        val sessions = sequenceOf(
            FakeSessionSummary(FakeLocalIdentity("a"), FakeAgentSessionId("")),
            FakeSessionSummary(FakeLocalIdentity("a"), FakeAgentSessionId("s-2")),
        )

        assertEquals("s-2", AirPromptInput.agentSessionIdIn(sessions, FakeLocalIdentity("a")))
    }

    @Test
    fun singleCatalogEntryWithABlankIdGivesNull() {
        val sessions = sequenceOf(FakeSessionSummary(FakeLocalIdentity("a"), FakeAgentSessionId("")))

        assertNull(AirPromptInput.agentSessionIdIn(sessions, FakeLocalIdentity("a")))
    }

    @Test
    fun idHolderWithANonStringValueGivesNull() {
        val sessions = sequenceOf(FakeSummaryWithAnyId(FakeLocalIdentity("a"), NonStringId()))

        assertNull(AirPromptInput.agentSessionIdIn(sessions, FakeLocalIdentity("a")))
    }

    @Test
    fun aCatalogEntryWhoseIdGetterThrowsIsSkipped() {
        val sessions = sequenceOf(
            ThrowingIdSummary(FakeLocalIdentity("b")),
            FakeSessionSummary(FakeLocalIdentity("b"), FakeAgentSessionId("s-b")),
        )

        assertEquals("s-b", AirPromptInput.agentSessionIdIn(sessions, FakeLocalIdentity("b")))
    }

    @Test
    fun sessionIdFromCatalogIsTheIdOfTheMatchingEntry() {
        val catalog = FakeCatalog(
            FakeSnapshot(
                listOf(
                    FakeSessionSummary(FakeLocalIdentity("a"), FakeAgentSessionId("s-a")),
                    FakeSessionSummary(FakeLocalIdentity("b"), FakeAgentSessionId("s-b")),
                ),
            ),
        )

        assertEquals("s-b", AirPromptInput.sessionIdFromCatalog(catalog, FakeLocalIdentity("b")))
    }

    @Test
    fun sessionIdFromCatalogWithoutMatchingEntryIsNull() {
        val catalog = FakeCatalog(
            FakeSnapshot(listOf(FakeSessionSummary(FakeLocalIdentity("a"), FakeAgentSessionId("s-a")))),
        )

        assertNull(AirPromptInput.sessionIdFromCatalog(catalog, FakeLocalIdentity("z")))
    }

    @Test(expected = IllegalStateException::class)
    fun sessionIdFromCatalogWithoutGetSessionsThrows() {
        // A catalog class with no getSessions getter: the first step of the chain is missing.
        AirPromptInput.sessionIdFromCatalog(Any(), FakeLocalIdentity("a"))
    }

    @Test(expected = IllegalStateException::class)
    fun sessionIdFromCatalogWithAListSnapshotThrows() {
        // allSessions must return a Sequence, so a List is the wrong type and the lookup must throw.
        val catalog = FakeCatalog(
            ListSnapshot(listOf(FakeSessionSummary(FakeLocalIdentity("a"), FakeAgentSessionId("s-a")))),
        )

        AirPromptInput.sessionIdFromCatalog(catalog, FakeLocalIdentity("a"))
    }

    @Test(expected = IllegalStateException::class)
    fun sessionIdFromCatalogWithoutAllSessionsThrows() {
        // The snapshot is a plain object with no allSessions getter.
        val catalog = FakeCatalog(Any())

        AirPromptInput.sessionIdFromCatalog(catalog, FakeLocalIdentity("a"))
    }

    @Test
    fun withCatalogSessionIdKeepsTheTabsOwnSessionId() {
        // A tab that already has a session id is returned as it is. Its loader throws if the catalog is read.
        val tab = AirChatTab(
            sessionId = "s1",
            agentId = "agent",
            localSession = FakeLocalIdentity("a"),
            loader = ExplodingLoader(),
        )

        assertEquals(tab, AirPromptInput.withCatalogSessionId(tab))
    }

    @Test
    fun withCatalogSessionIdWithoutLocalSessionIsUnchanged() {
        // Without a local session there is nothing to match, so the catalog must not be read.
        val tab = AirChatTab(sessionId = null, agentId = "agent", localSession = null, loader = ExplodingLoader())

        assertEquals(tab, AirPromptInput.withCatalogSessionId(tab))
    }

    @Test
    fun withCatalogSessionIdWhenTheCatalogClassIsMissingIsUnchanged() {
        // The Air classes are not on the test class path, so the catalog class cannot be loaded here.
        val tab = AirChatTab(
            sessionId = null,
            agentId = "agent",
            localSession = FakeLocalIdentity("a"),
            loader = javaClass.classLoader,
        )

        assertEquals(tab, AirPromptInput.withCatalogSessionId(tab))
    }

    @Test
    fun localSessionOfReadsThePublicGetter() {
        assertEquals(
            FakeLocalIdentity("a"),
            AirPromptInput.localSessionOf(FakeTabWithIdentity(FakeLocalIdentity("a"))),
        )
    }

    @Test
    fun localSessionOfWithoutGetterIsNull() {
        assertNull(AirPromptInput.localSessionOf(Any()))
    }

    @Test
    fun agentSessionIdOfAPrivateEntryWithAPrivateIdHolderIsFound() {
        // Neither the entry nor its id holder is public, so reflection must reach their public interfaces.
        val sessions = sequenceOf(HiddenSummary(FakeLocalIdentity("a"), HiddenId("s-hidden")))

        assertEquals("s-hidden", AirPromptInput.agentSessionIdIn(sessions, FakeLocalIdentity("a")))
    }

    @Test
    fun agentSessionIdInheritedFromAPublicSuperclassIsFound() {
        // The getters come from a public superclass, while the class that is read is private.
        val sessions = sequenceOf(DerivedSummary(FakeLocalIdentity("b"), FakeAgentSessionId("s-b")))

        assertEquals("s-b", AirPromptInput.agentSessionIdIn(sessions, FakeLocalIdentity("b")))
    }

    @Test
    fun localSessionOfAPrivateClassIsFound() {
        assertEquals(
            FakeLocalIdentity("a"),
            AirPromptInput.localSessionOf(HiddenSummary(FakeLocalIdentity("a"), null)),
        )
    }

    @Test
    fun newChatTabWhoseCatalogIdIsTheSuggestionSessionIsMatched() {
        val chats = listOf(AirChatTab(null, "agent", FakeLocalIdentity("L1")))

        val matched = AirPromptInput.catalogMatches(chats, "S1", resolve = { it.copy(sessionId = "S1") }) { it }

        assertEquals(chats, matched)
    }

    @Test
    fun tabWithItsOwnSessionIdIsNeverLookedUpInTheCatalog() {
        val chats = listOf(AirChatTab("other", "agent", FakeLocalIdentity("L1")))
        var calls = 0
        val resolve: (AirChatTab) -> AirChatTab = {
            calls++
            it.copy(sessionId = "S1")
        }

        val matched = AirPromptInput.catalogMatches(chats, "S1", resolve) { it }

        assertEquals(emptyList<AirChatTab>(), matched)
        assertEquals(0, calls)
    }

    @Test
    fun newChatTabWhoseCatalogIdIsAnotherSessionIsNotMatched() {
        val chats = listOf(AirChatTab(null, "agent", FakeLocalIdentity("L1")))

        val matched = AirPromptInput.catalogMatches(chats, "S1", resolve = { it.copy(sessionId = "S2") }) { it }

        assertEquals(emptyList<AirChatTab>(), matched)
    }

    @Test
    fun newChatTabMissingFromTheCatalogIsNotMatched() {
        val chats = listOf(AirChatTab(null, "agent", FakeLocalIdentity("L1")))

        val matched = AirPromptInput.catalogMatches(chats, "S1", resolve = { it }) { it }

        assertEquals(emptyList<AirChatTab>(), matched)
    }

    @Test
    fun suggestionForANewChatTabIsMatchedThroughASimulatedAirCatalog() {
        // Simulates issue #2: a chat born in Air's new-chat screen has a tab with no session id yet.
        val catalog = FakeCatalog(
            FakeSnapshot(
                listOf(
                    FakeSessionSummary(FakeLocalIdentity("L2"), FakeAgentSessionId("other")),
                    FakeSessionSummary(FakeLocalIdentity("L1"), FakeAgentSessionId("S1")),
                ),
            ),
        )
        val tabs = listOf(
            AirChatTab(null, "agent", FakeLocalIdentity("L1")),
            AirChatTab(null, "agent", FakeLocalIdentity("L3")),
        )
        val resolve: (AirChatTab) -> AirChatTab = { tab ->
            AirPromptInput.sessionIdFromCatalog(catalog, tab.localSession!!)?.let { tab.copy(sessionId = it) } ?: tab
        }

        val matched = AirPromptInput.catalogMatches(tabs, "S1", resolve) { it }

        assertEquals(listOf(tabs[0]), matched)
    }

    @Test
    fun draftIsKeptAndAirIsNotCalled() {
        val applied = mutableListOf<String>()
        val plain = mutableListOf<String>()

        val filled = AirPromptInput.applySuggestion(
            current = "x",
            text = "suggestion",
            apply = { applied.add(it); true },
            setPlain = { plain.add(it) },
        )

        assertFalse(filled)
        assertEquals(emptyList<String>(), applied)
        assertEquals(emptyList<String>(), plain)
    }

    @Test
    fun singleSpaceIsADraft() {
        val applied = mutableListOf<String>()
        val plain = mutableListOf<String>()

        val filled = AirPromptInput.applySuggestion(
            current = " ",
            text = "suggestion",
            apply = { applied.add(it); true },
            setPlain = { plain.add(it) },
        )

        assertFalse(filled)
        assertEquals(emptyList<String>(), applied)
        assertEquals(emptyList<String>(), plain)
    }

    @Test
    fun airApiFillsAnEmptyInput() {
        val applied = mutableListOf<String>()
        val plain = mutableListOf<String>()

        val filled = AirPromptInput.applySuggestion(
            current = "",
            text = "suggestion",
            apply = { applied.add(it); true },
            setPlain = { plain.add(it) },
        )

        assertTrue(filled)
        assertEquals(listOf("suggestion"), applied)
        assertEquals(emptyList<String>(), plain)
    }

    @Test
    fun plainFieldIsUsedWhenAirDoesNotApply() {
        val applied = mutableListOf<String>()
        val plain = mutableListOf<String>()

        val filled = AirPromptInput.applySuggestion(
            current = "",
            text = "suggestion",
            apply = { applied.add(it); false },
            setPlain = { plain.add(it) },
        )

        assertTrue(filled)
        assertEquals(listOf("suggestion"), applied)
        assertEquals(listOf("suggestion"), plain)
    }

    @Test
    fun catalogSessionIdIsReadThroughTheCatalogClass() {
        val tab = AirChatTab(null, "agent", FakeLocalIdentity("L1"), FakeCatalogClass::class.java.classLoader)

        assertEquals("S1", AirPromptInput.withCatalogSessionId(tab, FakeCatalogClass::class.java.name).sessionId)
    }

    @Test
    fun newChatTabIsMatchedThroughTheProductionResolver() {
        val loader = FakeCatalogClass::class.java.classLoader
        val tabs = listOf(
            AirChatTab(null, "agent", FakeLocalIdentity("L1"), loader),
            AirChatTab(null, "agent", FakeLocalIdentity("L3"), loader),
        )

        val matched = AirPromptInput.catalogMatches(
            tabs,
            "S1",
            { AirPromptInput.withCatalogSessionId(it, FakeCatalogClass::class.java.name) },
        ) { it }

        assertEquals(listOf(tabs[0]), matched)
    }
}
