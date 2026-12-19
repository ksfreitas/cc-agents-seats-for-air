package br.com.ksfreitas.ccagentsseatsforair.settings

import br.com.ksfreitas.ccagentsseatsforair.shared.AuthState
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfilesConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountTableRulesTest {
    private val allStates: List<AuthState?> = listOf(AuthState.CONNECTED, AuthState.DISCONNECTED, AuthState.EXPIRED, AuthState.UNKNOWN, null)

    private fun profile(id: String) = Profile(id, "Name $id", null, "")

    private fun row(authState: AuthState?, checked: Boolean) =
        CcAgentsSeatsForAirConfigurable.Row(profile("p"), "x", "y", authState = authState, checked = checked)

    @Test
    fun methodTextIsADashWhenThereIsNoMethod() {
        assertEquals("—", methodText(null))
        assertEquals("—", methodText(""))
        assertEquals("—", methodText("  "))
        assertEquals("—", methodText("none"))
        assertEquals("—", methodText("None"))
    }

    @Test
    fun methodTextKeepsAnyOtherMethod() {
        assertEquals("claude.ai", methodText("claude.ai"))
    }

    @Test
    fun noRowDisablesSignInAndSignOut() {
        assertFalse(signInEnabled(null))
        assertFalse(signOutEnabled(null))
    }

    @Test
    fun uncheckedRowDisablesSignInAndSignOutInEveryState() {
        for (state in allStates) {
            val unchecked = row(state, checked = false)
            assertFalse("sign in for $state", signInEnabled(unchecked))
            assertFalse("sign out for $state", signOutEnabled(unchecked))
        }
    }

    @Test
    fun checkedRowEnablesSignInForEveryStateExceptConnected() {
        assertFalse(signInEnabled(row(AuthState.CONNECTED, checked = true)))
        assertTrue(signInEnabled(row(AuthState.DISCONNECTED, checked = true)))
        assertTrue(signInEnabled(row(AuthState.EXPIRED, checked = true)))
        assertTrue(signInEnabled(row(AuthState.UNKNOWN, checked = true)))
        assertTrue(signInEnabled(row(null, checked = true)))
    }

    @Test
    fun checkedRowEnablesSignOutOnlyWhenConnected() {
        assertTrue(signOutEnabled(row(AuthState.CONNECTED, checked = true)))
        assertFalse(signOutEnabled(row(AuthState.DISCONNECTED, checked = true)))
        assertFalse(signOutEnabled(row(AuthState.EXPIRED, checked = true)))
        assertFalse(signOutEnabled(row(AuthState.UNKNOWN, checked = true)))
        assertFalse(signOutEnabled(row(null, checked = true)))
    }

    @Test
    fun tableOrderReplacesFileOrder() {
        val a = profile("a")
        val b = profile("b")
        val c = profile("c")
        val config = ProfilesConfig(null, listOf(a, b, c))

        val result = withCurrentOrder(config, listOf(c, a, b))

        assertEquals(listOf(c, a, b), result.profiles)
    }

    @Test
    fun accountMissingFromTableGoesLastInFileOrder() {
        val a = profile("a")
        val b = profile("b")
        val c = profile("c")
        val d = profile("d")
        val config = ProfilesConfig(null, listOf(a, b, c, d))

        // b and d are not in the table: they go last, in the order of the file.
        val result = withCurrentOrder(config, listOf(c, a))

        assertEquals(listOf(c, a, b, d), result.profiles)
    }

    @Test
    fun tableIdMissingFromFileIsIgnored() {
        val a = profile("a")
        val b = profile("b")
        val x = profile("x")
        val config = ProfilesConfig(null, listOf(a, b))

        val result = withCurrentOrder(config, listOf(x, b, a))

        assertEquals(listOf(b, a), result.profiles)
    }

    @Test
    fun claudePathIsPreserved() {
        val a = profile("a")
        val b = profile("b")
        val config = ProfilesConfig("/opt/claude", listOf(a, b))

        val result = withCurrentOrder(config, listOf(b, a))

        assertEquals("/opt/claude", result.claudePath)
        assertEquals(listOf(b, a), result.profiles)
    }

    @Test
    fun equalMapsGiveNoTerminalMcpChanges() {
        val saved = mapOf("a" to true, "b" to false)

        assertEquals(emptyMap<String, Boolean>(), terminalMcpChanges(saved, saved))
        assertEquals(emptyMap<String, Boolean>(), terminalMcpChanges(saved, mapOf("a" to true, "b" to false)))
    }

    @Test
    fun oneChangedIdGivesOnlyThatIdWithThePendingValue() {
        val saved = mapOf("a" to true, "b" to false)

        assertEquals(mapOf("b" to true), terminalMcpChanges(saved, mapOf("a" to true, "b" to true)))
        assertEquals(mapOf("a" to false), terminalMcpChanges(saved, mapOf("a" to false, "b" to false)))
    }

    @Test
    fun pendingIdAbsentFromSavedIsIgnored() {
        val saved = mapOf("a" to true)

        assertEquals(emptyMap<String, Boolean>(), terminalMcpChanges(saved, mapOf("x" to false)))
        assertEquals(mapOf("a" to false), terminalMcpChanges(saved, mapOf("a" to false, "x" to true)))
    }

    @Test
    fun idOnlyInSavedIsNotReturned() {
        val saved = mapOf("a" to true, "b" to false)

        assertEquals(emptyMap<String, Boolean>(), terminalMcpChanges(saved, emptyMap()))
        assertEquals(emptyMap<String, Boolean>(), terminalMcpChanges(saved, mapOf("a" to true)))
    }

    @Test
    fun severalChangesAtOnceAreAllReturned() {
        val saved = mapOf("a" to true, "b" to false, "c" to true, "d" to false)
        val pending = mapOf("a" to false, "b" to false, "c" to false, "d" to true, "x" to true)

        assertEquals(mapOf("a" to false, "c" to false, "d" to true), terminalMcpChanges(saved, pending))
    }

    @Test
    fun reconcileWithBindValuesDropsPendingEditsAndRefreshesSaved() {
        val a = profile("a").copy(useTerminalMcp = false)
        val b = profile("b")
        val saved = mapOf("a" to true, "b" to false)
        val pending = mapOf("a" to true)

        val (newSaved, newPending) = reconcileTerminalMcp(saved, pending, listOf(a, b), bindValues = true)

        assertEquals(mapOf("a" to false, "b" to true), newSaved)
        assertEquals(emptyMap<String, Boolean>(), newPending)
    }

    @Test
    fun reconcileWithoutBindValuesKeepsAPendingEditAndRefreshesTheOtherIds() {
        val a = profile("a").copy(useTerminalMcp = false)
        val b = profile("b").copy(useTerminalMcp = false)
        val saved = mapOf("a" to true, "b" to true)
        val pending = mapOf("a" to true)

        val (newSaved, newPending) = reconcileTerminalMcp(saved, pending, listOf(a, b), bindValues = false)

        // a has a pending edit, so its saved value stays; b takes the value of its profile.
        assertEquals(mapOf("a" to true, "b" to false), newSaved)
        assertEquals(mapOf("a" to true), newPending)
    }

    @Test
    fun reconcileDropsIdsThatNoLongerExistFromBothMaps() {
        val a = profile("a")
        val saved = mapOf("a" to true, "gone" to false)
        val pending = mapOf("gone" to true, "a" to false)

        val (newSaved, newPending) = reconcileTerminalMcp(saved, pending, listOf(a), bindValues = false)

        assertEquals(mapOf("a" to true), newSaved)
        assertEquals(mapOf("a" to false), newPending)
    }

    @Test
    fun afterASaveAnEditMadeMeanwhileWithAnotherValueStaysPending() {
        // The user set a to false and Apply saves it; meanwhile the user set a back to true.
        val (newSaved, newPending) = terminalMcpAfterSave(
            saved = mapOf("a" to true),
            pending = mapOf("a" to true),
            changes = mapOf("a" to false),
        )

        assertEquals(mapOf("a" to false), newSaved)
        assertEquals(mapOf("a" to true), newPending)
    }

    @Test
    fun afterASavePendingEqualToTheSavedValueIsRemoved() {
        val (newSaved, newPending) = terminalMcpAfterSave(
            saved = mapOf("a" to true),
            pending = mapOf("a" to false),
            changes = mapOf("a" to false),
        )

        assertEquals(mapOf("a" to false), newSaved)
        assertEquals(emptyMap<String, Boolean>(), newPending)
    }

    @Test
    fun valuePrecedenceIsPendingThenSavedThenProfile() {
        // A pending edit wins over the saved value, even when it is false.
        assertFalse(terminalMcpValue("a", pending = mapOf("a" to false), saved = mapOf("a" to true), fallback = true))
        assertTrue(terminalMcpValue("a", pending = mapOf("a" to true), saved = mapOf("a" to false), fallback = false))
        // Without a pending edit, the saved value wins over the profile's value.
        assertFalse(terminalMcpValue("a", pending = emptyMap(), saved = mapOf("a" to false), fallback = true))
        // Without either, the profile's value is used.
        assertTrue(terminalMcpValue("a", pending = emptyMap(), saved = emptyMap(), fallback = true))
        assertFalse(terminalMcpValue("a", pending = emptyMap(), saved = emptyMap(), fallback = false))
    }
}
