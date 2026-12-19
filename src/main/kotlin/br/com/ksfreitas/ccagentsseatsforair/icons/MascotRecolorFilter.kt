package br.com.ksfreitas.ccagentsseatsforair.icons

import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import java.awt.image.RGBImageFilter
import kotlin.math.abs

/**
 * Paints the mascot of an icon in [target]. A pixel whose red, green and blue are each within [TOLERANCE] of the
 * legacy orange or of any [MascotColor] hex becomes the target RGB and keeps its own alpha, so anti-aliased edges
 * stay smooth. Every other pixel, including fully transparent ones and Air's badges, is returned unchanged.
 *
 * The tolerance only absorbs small rounding differences between the resource and the palette; it is not a colour
 * distance.
 */
class MascotRecolorFilter(target: MascotColor) : RGBImageFilter() {

    private val targetRgb: Int = parseRgb(target.hex)

    init {
        // Pixels are filtered one by one in the RGB model only; indexed (palette) images are not supported.
        canFilterIndexColorModel = false
    }

    override fun filterRGB(x: Int, y: Int, rgb: Int): Int {
        if (!isMascotColor(rgb)) return rgb
        return (rgb and ALPHA_MASK) or targetRgb
    }

    private fun isMascotColor(rgb: Int): Boolean {
        val red = (rgb shr 16) and 0xFF
        val green = (rgb shr 8) and 0xFF
        val blue = rgb and 0xFF
        return SOURCES.any { source ->
            abs(red - ((source shr 16) and 0xFF)) <= TOLERANCE &&
                abs(green - ((source shr 8) and 0xFF)) <= TOLERANCE &&
                abs(blue - (source and 0xFF)) <= TOLERANCE
        }
    }

    private companion object {
        /** Per-channel distance, out of 255, within which a pixel counts as the mascot colour. */
        const val TOLERANCE = 6

        /** The mascot colour before the palette was introduced; existing icons still carry it. */
        const val LEGACY_ORANGE = 0xD97757

        /** Keeps the alpha byte of an ARGB pixel. */
        const val ALPHA_MASK: Int = 0xFF shl 24

        /** RGB values (without alpha) that the mascot may carry: the legacy orange and every palette colour. */
        val SOURCES: List<Int> = listOf(LEGACY_ORANGE) + MascotColor.entries.map { parseRgb(it.hex) }

        fun parseRgb(hex: String): Int = hex.removePrefix("#").toInt(16)
    }
}
