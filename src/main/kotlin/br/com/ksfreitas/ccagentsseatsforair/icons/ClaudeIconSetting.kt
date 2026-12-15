package br.com.ksfreitas.ccagentsseatsforair.icons

import com.intellij.ide.util.PropertiesComponent

/** Application-level switch for [ClaudeIconPatch]; on by default; the user can turn it off. */
object ClaudeIconSetting {
    private const val KEY = "cc-agents-seats-for-air.claudeIcon"

    var enabled: Boolean
        get() = PropertiesComponent.getInstance().getBoolean(KEY, true)
        set(value) = PropertiesComponent.getInstance().setValue(KEY, value, true)
}
