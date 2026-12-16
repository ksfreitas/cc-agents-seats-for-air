package br.com.ksfreitas.ccagentsseatsforair.catalog

import com.intellij.ide.util.PropertiesComponent

/**
 * The user preference that keeps, while the catalog mode is on, one legacy acp.json agent per account so Air can
 * delete the chat rows it saved before catalog mode. It is on by default.
 */
object LegacyAgentsSetting {
    /** Application-level key of the preference. */
    const val KEY = "cc-agents-seats-for-air.legacyAgents"

    private const val DEFAULT = true

    /** True when the legacy agents should be written to acp.json in catalog mode. */
    var enabled: Boolean
        get() = PropertiesComponent.getInstance().getBoolean(KEY, DEFAULT)
        set(value) = PropertiesComponent.getInstance().setValue(KEY, value, DEFAULT)

    /**
     * True when acp.json must be rewritten after an apply: the option changed, the catalog mode did not change in the
     * same apply (its start or stop already rewrites acp.json with the new option) and the catalog mode is on.
     */
    fun shouldResync(enabledNow: Boolean, saved: Boolean, catalogModeChanged: Boolean, catalogEnabled: Boolean): Boolean =
        enabledNow != saved && !catalogModeChanged && catalogEnabled
}
