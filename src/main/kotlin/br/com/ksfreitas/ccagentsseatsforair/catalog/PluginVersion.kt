package br.com.ksfreitas.ccagentsseatsforair.catalog

import java.io.IOException

/**
 * The version of this plugin, read from the `META-INF/plugin.xml` on the class path. The plugin-descriptor
 * APIs of the platform are internal, so they are not used.
 */
object PluginVersion {
    /** Version used when the descriptor cannot be read. */
    const val UNKNOWN = "0.0.0"

    private const val DESCRIPTOR = "META-INF/plugin.xml"

    /** Id of this plugin; other plugin.xml files on the class path are skipped. */
    private const val PLUGIN_ID = "<id>br.com.ksfreitas.ccagentsseatsforair</id>"

    private val VERSION_ELEMENT = Regex("<version>\\s*([^<\\s]+)\\s*</version>")

    /** The plugin version, or [UNKNOWN]. Reads the class path once. */
    val current: String by lazy { read() }

    /** The text of the first `<version>` element of [xml], or [UNKNOWN] when there is none. */
    fun parse(xml: String): String = VERSION_ELEMENT.find(xml)?.groupValues?.get(1) ?: UNKNOWN

    private fun read(): String {
        val loader = PluginVersion::class.java.classLoader
        try {
            // The class path can hold more than one plugin.xml, so take the one of this plugin.
            val own = loader.getResources(DESCRIPTOR).asSequence()
                .map { url -> url.openStream().use { String(it.readBytes(), Charsets.UTF_8) } }
                .firstOrNull { it.contains(PLUGIN_ID) }
            if (own != null) return parse(own)
            return PluginVersion::class.java.getResourceAsStream("/$DESCRIPTOR")
                ?.use { parse(String(it.readBytes(), Charsets.UTF_8)) }
                ?: UNKNOWN
        } catch (_: IOException) {
            return UNKNOWN
        }
    }
}
