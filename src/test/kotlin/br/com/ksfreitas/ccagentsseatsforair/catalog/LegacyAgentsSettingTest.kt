package br.com.ksfreitas.ccagentsseatsforair.catalog

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyAgentsSettingTest {
    @Test
    fun shouldResyncIsFalseWhenTheOptionDidNotChange() {
        assertFalse(LegacyAgentsSetting.shouldResync(enabledNow = true, saved = true, catalogModeChanged = false, catalogEnabled = true))
        assertFalse(LegacyAgentsSetting.shouldResync(enabledNow = false, saved = false, catalogModeChanged = false, catalogEnabled = true))
    }

    @Test
    fun shouldResyncIsTrueWhenTheOptionChangedWithTheCatalogOnAndUnchanged() {
        assertTrue(LegacyAgentsSetting.shouldResync(enabledNow = true, saved = false, catalogModeChanged = false, catalogEnabled = true))
        assertTrue(LegacyAgentsSetting.shouldResync(enabledNow = false, saved = true, catalogModeChanged = false, catalogEnabled = true))
    }

    @Test
    fun shouldResyncIsFalseWhenTheCatalogModeChangedInTheSameApply() {
        assertFalse(LegacyAgentsSetting.shouldResync(enabledNow = true, saved = false, catalogModeChanged = true, catalogEnabled = true))
        assertFalse(LegacyAgentsSetting.shouldResync(enabledNow = false, saved = true, catalogModeChanged = true, catalogEnabled = false))
    }

    @Test
    fun shouldResyncIsFalseWhenTheCatalogIsOff() {
        assertFalse(LegacyAgentsSetting.shouldResync(enabledNow = true, saved = false, catalogModeChanged = false, catalogEnabled = false))
        assertFalse(LegacyAgentsSetting.shouldResync(enabledNow = false, saved = true, catalogModeChanged = false, catalogEnabled = false))
    }
}
