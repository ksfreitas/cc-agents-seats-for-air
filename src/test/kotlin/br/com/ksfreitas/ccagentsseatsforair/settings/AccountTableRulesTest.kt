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
        val config = ProfilesConfig(null, true, listOf(a, b, c))

        val result = withCurrentOrder(config, listOf(c, a, b))

        assertEquals(listOf(c, a, b), result.profiles)
    }

    @Test
    fun accountMissingFromTableGoesLastInFileOrder() {
        val a = profile("a")
        val b = profile("b")
        val c = profile("c")
        val d = profile("d")
        val config = ProfilesConfig(null, true, listOf(a, b, c, d))

        // b and d are not in the table: they go last, in the order of the file.
        val result = withCurrentOrder(config, listOf(c, a))

        assertEquals(listOf(c, a, b, d), result.profiles)
    }

    @Test
    fun tableIdMissingFromFileIsIgnored() {
        val a = profile("a")
        val b = profile("b")
        val x = profile("x")
        val config = ProfilesConfig(null, true, listOf(a, b))

        val result = withCurrentOrder(config, listOf(x, b, a))

        assertEquals(listOf(b, a), result.profiles)
    }

    @Test
    fun claudePathAndMcpOptionArePreserved() {
        val a = profile("a")
        val b = profile("b")
        val config = ProfilesConfig("/opt/claude", false, listOf(a, b))

        val result = withCurrentOrder(config, listOf(b, a))

        assertEquals("/opt/claude", result.claudePath)
        assertFalse(result.useIdeMcp)
        assertEquals(listOf(b, a), result.profiles)
    }
}
