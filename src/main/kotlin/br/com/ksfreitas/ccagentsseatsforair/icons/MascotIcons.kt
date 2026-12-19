package br.com.ksfreitas.ccagentsseatsforair.icons

import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import com.intellij.openapi.util.IconLoader
import java.util.concurrent.ConcurrentHashMap
import javax.swing.Icon

/**
 * The plugin's mascot in each palette colour. The resource at [RESOURCE] is the orange original; [svgFor] gives the SVG
 * bytes served to Air's catalog, while [of] and [recolor] give Swing icons for the plugin's own surfaces.
 */
object MascotIcons {

    /** Classpath resource of the mascot SVG, shared by the agent archive, the catalog server and the usage widget. */
    const val RESOURCE = "/agentIcon/cc-agents-seats.svg"

    /**
     * The mascot's fill: a `fill` attribute holding a hex colour, preceded by whitespace. The root element's
     * `fill="none"` does not match.
     */
    private val mascotFill = Regex("(?<=\\s)fill=\"#[0-9A-Fa-f]{6}\"")

    /** Recolored icons, one per colour, built on first use. */
    private val icons = ConcurrentHashMap<MascotColor, Icon>()

    /**
     * Returns the mascot SVG with its single fill replaced by the hex of [color], as UTF-8 bytes. Everything else in
     * the resource is kept as it is.
     *
     * @throws IllegalStateException if the resource is missing or does not hold exactly one mascot fill.
     */
    fun svgFor(color: MascotColor): ByteArray {
        val svg = loadResource()
        val fills = mascotFill.findAll(svg).count()
        check(fills == 1) { "Expected one mascot fill in $RESOURCE, found $fills" }
        return mascotFill.replace(svg, "fill=\"${color.hex}\"").toByteArray(Charsets.UTF_8)
    }

    /** The base mascot icon in [color], cached per colour. */
    fun of(color: MascotColor): Icon = icons.getOrPut(color) {
        recolor(IconLoader.getIcon(RESOURCE, MascotIcons::class.java), color)
    }

    /** [icon] with its mascot pixels painted in [color]. Not cached. */
    fun recolor(icon: Icon, color: MascotColor): Icon = RecoloredIcon(icon, color)

    private fun loadResource(): String {
        val stream = MascotIcons::class.java.getResourceAsStream(RESOURCE)
            ?: throw IllegalStateException("Missing classpath resource $RESOURCE")
        return stream.use { String(it.readBytes(), Charsets.UTF_8) }
    }
}
