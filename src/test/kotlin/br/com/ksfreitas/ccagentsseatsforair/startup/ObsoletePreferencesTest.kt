package br.com.ksfreitas.ccagentsseatsforair.startup

import com.intellij.ide.util.PropertiesComponent
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class ObsoletePreferencesTest : BasePlatformTestCase() {
    fun testClearsTheDroppedOptions() {
        val properties = PropertiesComponent.getInstance()
        val keys = listOf(
            "cc-agents-seats-for-air.claudeIcon",
            "cc-agents-seats-for-air.legacyAgents",
            "cc-agents-seats-for-air.catalogMode",
        )
        keys.forEach { properties.setValue(it, "false") }

        clearObsoletePreferences(properties)

        keys.forEach { assertFalse(it, properties.isValueSet(it)) }
    }
}
