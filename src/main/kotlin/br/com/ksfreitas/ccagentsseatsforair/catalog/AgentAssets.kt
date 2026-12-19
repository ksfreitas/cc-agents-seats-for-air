package br.com.ksfreitas.ccagentsseatsforair.catalog

import br.com.ksfreitas.ccagentsseatsforair.icons.MascotIcons
import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor

/**
 * Static assets of the agent catalog: the agent icon and the README stored in the agent archive.
 */
object AgentAssets {

    private const val README_TEXT =
        "CC Agents Seats for Air runs the Claude Code CLI installed on your computer with one account per agent. " +
            "This archive only marks the agent as installed; the agent itself is the bridge shipped with the plugin. " +
            "Not affiliated with Anthropic or JetBrains."

    /**
     * Returns the bytes of the agent icon, read from the classpath resource [MascotIcons.RESOURCE].
     *
     * @throws IllegalStateException if the resource is missing from the plugin.
     */
    fun icon(): ByteArray {
        val stream = AgentAssets::class.java.getResourceAsStream(MascotIcons.RESOURCE)
            ?: throw IllegalStateException("Missing classpath resource ${MascotIcons.RESOURCE}")
        return stream.use { it.readBytes() }
    }

    /**
     * Returns the agent icon in every palette color, keyed by color, for the catalog server. The orange one is the
     * icon served at `icon.svg`; each other color is served at `icon-<key>.svg`.
     */
    fun icons(): Map<MascotColor, ByteArray> = MascotColor.entries.associateWith { MascotIcons.svgFor(it) }

    /**
     * Returns the text of the README.txt stored in the agent archive.
     */
    fun readme(): String = README_TEXT
}
