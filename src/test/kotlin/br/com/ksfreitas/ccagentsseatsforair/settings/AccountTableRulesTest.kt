package br.com.ksfreitas.ccagentsseatsforair.settings

import br.com.ksfreitas.ccagentsseatsforair.shared.AuthState
import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test
    fun equalColorMapsGiveNoColorChanges() {
        val saved = mapOf("a" to MascotColor.ORANGE, "b" to MascotColor.BLUE)

        assertEquals(emptyMap<String, MascotColor>(), colorChanges(saved, saved))
    }

    @Test
    fun onlyDifferingKnownColorsAreColorChanges() {
        val saved = mapOf("a" to MascotColor.ORANGE, "b" to MascotColor.BLUE)

        assertEquals(mapOf("a" to MascotColor.GREEN), colorChanges(saved, mapOf("a" to MascotColor.GREEN, "b" to MascotColor.BLUE)))
        // A pending color of an id that is not saved is ignored, and so is an id that is only saved.
        assertEquals(emptyMap<String, MascotColor>(), colorChanges(saved, mapOf("x" to MascotColor.ROSE)))
        assertEquals(emptyMap<String, MascotColor>(), colorChanges(saved, emptyMap()))
    }

    @Test
    fun afterASaveAColorEditMadeMeanwhileWithAnotherColorStaysPending() {
        // The user picked blue and Apply saves it; meanwhile the user picked orange again.
        val (newSaved, newPending) = colorsAfterSave(
            saved = mapOf("a" to MascotColor.ORANGE),
            pending = mapOf("a" to MascotColor.ORANGE),
            changes = mapOf("a" to MascotColor.BLUE),
        )

        assertEquals(mapOf("a" to MascotColor.BLUE), newSaved)
        assertEquals(mapOf("a" to MascotColor.ORANGE), newPending)
    }

    @Test
    fun afterASavePendingColorEqualToTheSavedColorIsRemoved() {
        val (newSaved, newPending) = colorsAfterSave(
            saved = mapOf("a" to MascotColor.ORANGE),
            pending = mapOf("a" to MascotColor.BLUE),
            changes = mapOf("a" to MascotColor.BLUE),
        )

        assertEquals(mapOf("a" to MascotColor.BLUE), newSaved)
        assertEquals(emptyMap<String, MascotColor>(), newPending)
    }

    @Test
    fun aPendingColorWithoutAChangeStaysPending() {
        val (newSaved, newPending) = colorsAfterSave(
            saved = mapOf("a" to MascotColor.ORANGE, "b" to MascotColor.GREEN),
            pending = mapOf("b" to MascotColor.ROSE),
            changes = mapOf("a" to MascotColor.BLUE),
        )

        assertEquals(mapOf("a" to MascotColor.BLUE, "b" to MascotColor.GREEN), newSaved)
        assertEquals(mapOf("b" to MascotColor.ROSE), newPending)
    }

    @Test
    fun colorValuePrecedenceIsPendingThenSavedThenFallback() {
        // A pending pick wins over the saved color.
        assertEquals(
            MascotColor.BLUE,
            colorValue("a", pending = mapOf("a" to MascotColor.BLUE), saved = mapOf("a" to MascotColor.ORANGE), fallback = MascotColor.GREEN),
        )
        // Without a pending pick, the saved color wins over the fallback.
        assertEquals(
            MascotColor.ORANGE,
            colorValue("a", pending = emptyMap(), saved = mapOf("a" to MascotColor.ORANGE), fallback = MascotColor.GREEN),
        )
        // Without either, the fallback is used.
        assertEquals(MascotColor.GREEN, colorValue("a", pending = emptyMap(), saved = emptyMap(), fallback = MascotColor.GREEN))
    }

    @Test
    fun draftColorIsTheFirstColorNotUsedBySavedOrEarlierDraftAccounts() {
        assertEquals(MascotColor.ORANGE, draftColor(emptyList(), emptyList()))
        assertEquals(MascotColor.BLUE, draftColor(listOf(MascotColor.ORANGE), emptyList()))
        // Saved orange and blue, and an earlier draft that took green: the next one is purple.
        assertEquals(MascotColor.PURPLE, draftColor(listOf(MascotColor.ORANGE, MascotColor.BLUE), listOf(MascotColor.GREEN)))
        // Every color is used: orange again.
        assertEquals(MascotColor.ORANGE, draftColor(MascotColor.entries, emptyList()))
    }

    // Saved accounts of the AccountDraft tests, in file order.
    private val saved: List<Profile> = listOf(profile("a"), profile("b"), profile("c"))

    @Test
    fun viewShowsRenamedAddedAndMovedAccountsAndHidesRemovedOnes() {
        val draft = AccountDraft()
            .rename("a", "Alpha", saved)
            .add("New")
            .remove("c", deleteData = false)
            .move("b", -1, saved)

        val view = draft.view(saved)

        assertEquals(listOf("b", "a", "new:0"), view.map { it.id })
        assertEquals(listOf("Name b", "Alpha", "New"), view.map { it.name })
    }

    @Test
    fun renamingASavedAccountBackToItsSavedNameLeavesNothingToApply() {
        val draft = AccountDraft()
            .rename("a", "Alpha", saved)
            .rename("a", "  Name a  ", saved)

        assertEquals(emptyMap<String, String>(), draft.renames)
        assertFalse(draft.isModified(saved))
        assertTrue(draft.plan(saved).isEmpty)
    }

    @Test
    fun removingADraftAccountLeavesNothingToApply() {
        val draft = AccountDraft().add("New").remove("new:0", deleteData = true)

        assertEquals(emptyList<Profile>(), draft.added)
        assertFalse(draft.isModified(saved))
        assertTrue(draft.plan(saved).isEmpty)
    }

    @Test
    fun removingARenamedAccountDropsTheRenameAndKeepsTheRemoval() {
        val draft = AccountDraft()
            .rename("b", "Beta", saved)
            .remove("b", deleteData = true)

        assertEquals(emptyMap<String, String>(), draft.renames)
        val plan = draft.plan(saved)
        assertEquals(listOf("b" to true), plan.removals)
        assertTrue(plan.renames.isEmpty())
        assertTrue(plan.additions.isEmpty())
        assertFalse(plan.orderChanged)
    }

    @Test
    fun planListsRemovalsRenamesAndAdditions() {
        val draft = AccountDraft()
            .rename("a", "Alpha", saved)
            .remove("c", deleteData = false)
            .add("  New  ")

        val plan = draft.plan(saved)

        assertEquals(listOf("c" to false), plan.removals)
        assertEquals(listOf("a" to "Alpha"), plan.renames)
        assertEquals(listOf("new:0"), plan.additions.map { it.id })
        assertEquals(listOf("New"), plan.additions.map { it.name })
        assertFalse(plan.orderChanged)
        assertEquals(listOf("a", "b", "new:0"), plan.finalOrder)
        assertFalse(plan.isEmpty)
    }

    @Test
    fun renamesAloneDoNotChangeTheOrder() {
        val draft = AccountDraft()
            .rename("a", "Alpha", saved)
            .rename("c", "Gamma", saved)

        val plan = draft.plan(saved)

        assertEquals(mapOf("a" to "Alpha", "c" to "Gamma"), plan.renames.toMap())
        assertFalse(plan.orderChanged)
    }

    @Test
    fun movingDownAndUndoingTheMoveLeavesTheOrderUnchanged() {
        val draft = AccountDraft()
            .move("a", 1, saved)
            .move("a", -1, saved)

        assertEquals(listOf("a", "b", "c"), draft.view(saved).map { it.id })
        assertFalse(draft.plan(saved).orderChanged)
        assertFalse(draft.isModified(saved))
    }

    @Test
    fun draftIdsNeverMatchASavedIdAndAreRecognised() {
        val draftIds = AccountDraft().add("New").add("Other").added.map { it.id }

        assertEquals(listOf("new:0", "new:1"), draftIds)
        assertTrue(draftIds.all { AccountDraft.isDraftId(it) })
        assertTrue(draftIds.none { id -> saved.any { it.id == id } })
        assertTrue(saved.none { AccountDraft.isDraftId(it.id) })
    }

    @Test
    fun renamingADraftAccountChangesItsNameInPlace() {
        val draft = AccountDraft().add("New").rename("new:0", "  Renamed  ", saved)

        assertEquals(listOf("Renamed"), draft.added.map { it.name })
        assertEquals(emptyMap<String, String>(), draft.renames)
    }

    @Test
    fun afterApplyDropsTheSavedEditsButKeepsARenameChangedDuringTheSave() {
        val draft = AccountDraft()
            .rename("a", "Alpha", saved)
            .rename("b", "Beta", saved)
            .remove("c", deleteData = true)
            .add("New")
        val plan = draft.plan(saved)
        // While the save ran, the user renamed a again, to another name.
        val edited = draft.rename("a", "Alpha 2", saved)

        val after = edited.afterApply(
            plan,
            AccountApplyResult(
                removed = setOf("c"),
                renamed = setOf("a", "b"),
                added = mapOf("new:0" to "real-1"),
            ),
        )

        assertEquals(mapOf("a" to "Alpha 2"), after.renames)
        assertEquals(emptyMap<String, Boolean>(), after.removed)
        assertTrue(after.added.isEmpty())
        assertEquals(1, after.nextDraftId)
    }

    @Test
    fun afterApplyReplacesADraftIdInTheOrderByItsRealIdWhenTheOrderWasNotSaved() {
        val draft = AccountDraft().add("New").move("new:0", -1, saved)
        val plan = draft.plan(saved)
        assertTrue(plan.orderChanged)

        val after = draft.afterApply(plan, AccountApplyResult(added = mapOf("new:0" to "real-1")))

        assertEquals(listOf("a", "b", "real-1", "c"), after.order)
        assertTrue(after.added.isEmpty())
    }

    @Test
    fun afterApplyClearsTheOrderWhenTheOrderWasSaved() {
        val draft = AccountDraft().move("a", 1, saved)
        val plan = draft.plan(saved)

        val after = draft.afterApply(plan, AccountApplyResult(orderSaved = true))

        assertNull(after.order)
    }

    @Test
    fun anEmptyDraftHasAnEmptyPlanAndShowsTheSavedAccounts() {
        val draft = AccountDraft()

        assertTrue(draft.plan(saved).isEmpty)
        assertFalse(draft.isModified(saved))
        assertEquals(saved, draft.view(saved))
    }
}
