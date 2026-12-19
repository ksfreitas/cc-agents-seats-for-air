package br.com.ksfreitas.ccagentsseatsforair.icons

import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import javax.swing.Icon
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

/**
 * [base] with its mascot pixels painted in [color]. Each paint renders the base at the device resolution of the
 * graphics, recolors its pixels with [MascotRecolorFilter] and draws the result back. Nothing is cached, so a base
 * icon that changes between paints (for example Air's activity badge) is shown as it is at that moment.
 *
 * If the recoloring fails, the base icon is painted unchanged.
 */
class RecoloredIcon(private val base: Icon, color: MascotColor) : Icon {

    private val filter = MascotRecolorFilter(color)

    override fun getIconWidth(): Int = base.iconWidth

    override fun getIconHeight(): Int = base.iconHeight

    override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
        val width = iconWidth
        val height = iconHeight
        if (width <= 0 || height <= 0) return
        var copy: Graphics2D? = null
        try {
            copy = g.create() as Graphics2D
            paintRecolored(c, copy, x, y, width, height)
        } catch (_: Exception) {
            base.paintIcon(c, g, x, y)
        } finally {
            copy?.dispose()
        }
    }

    /** Renders the recolored base at the device resolution of [g2], then draws it at ([x], [y]) in user units. */
    private fun paintRecolored(c: Component?, g2: Graphics2D, x: Int, y: Int, width: Int, height: Int) {
        // Device pixels per user unit of the current transform; it already includes HiDPI scaling.
        val scale = hypot(g2.transform.scaleX, g2.transform.shearY).coerceAtLeast(1.0)
        val pixelWidth = ceil(width * scale).toInt()
        val pixelHeight = ceil(height * scale).toInt()

        val image = BufferedImage(pixelWidth, pixelHeight, BufferedImage.TYPE_INT_ARGB)
        val ig = image.createGraphics()
        try {
            ig.scale(scale, scale)
            base.paintIcon(c, ig, 0, 0)
        } finally {
            ig.dispose()
        }
        for (py in 0 until pixelHeight) {
            for (px in 0 until pixelWidth) {
                image.setRGB(px, py, filter.filterRGB(px, py, image.getRGB(px, py)))
            }
        }

        if (scale != floor(scale)) {
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        }
        // The transform of g2 maps these user units onto the same device pixels the image was rendered at.
        g2.drawImage(image, x, y, width, height, null)
    }
}
