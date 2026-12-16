package br.com.ksfreitas.ccagentsseatsforair.catalog

import com.intellij.ide.util.PropertiesComponent

/** The user preference that turns the catalog mode on or off. It is on by default. */
object CatalogSetting {
    /** Application-level key of the preference. */
    const val KEY = "cc-agents-seats-for-air.catalogMode"

    private const val DEFAULT = true

    /** True when the accounts should be shown as connectors of the local catalog. */
    var enabled: Boolean
        get() = PropertiesComponent.getInstance().getBoolean(KEY, DEFAULT)
        set(value) = PropertiesComponent.getInstance().setValue(KEY, value, DEFAULT)
}
