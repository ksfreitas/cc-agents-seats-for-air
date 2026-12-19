package br.com.ksfreitas.ccagentsseatsforair.icons

import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import org.junit.Assert.assertEquals
import org.junit.Test
import java.awt.AlphaComposite
import java.awt.Color
import java.awt.Component
import java.awt.Composite
import java.awt.Graphics
import java.awt.image.BufferedImage
import javax.swing.Icon

class RecoloredIconTest {

    private val blue = MascotColor.BLUE
    private val blueOpaque = argb(0xFF, parse(blue.hex))

    @Test
    fun opaqueLegacyOrangeIsPaintedInTheTargetColor() {
        assertEveryPixel(blueOpaque, paint(FillIcon(argb(0xFF, 0xD97757))))
    }

    @Test
    fun nonPaletteColorIsUnchanged() {
        assertEveryPixel(argb(0xFF, 0x112233), paint(FillIcon(argb(0xFF, 0x112233))))
    }

    @Test
    fun fullyTransparentAreaStaysTransparent() {
        val image = paint(FillIcon(argb(0x00, 0xD97757)))
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                assertEquals("alpha of pixel ($x, $y)", 0, image.getRGB(x, y) ushr 24)
            }
        }
    }

    @Test
    fun halfTransparentPaletteColorKeepsItsAlphaAndTakesTheTargetRgb() {
        // Src copies the recolored pixels unchanged; SrcOver onto a transparent pixel can round the RGB by one step.
        val image = paint(
            FillIcon(argb(0x80, parse(MascotColor.ORANGE.hex))),
            composite = AlphaComposite.Src,
        )
        assertEveryPixel(argb(0x80, parse(blue.hex)), image)
    }

    @Test
    fun paintsTheTargetColorOnEveryDevicePixelOfAScaledGraphics() {
        // A 16x16 icon on a 2x graphics covers the whole 32x32 image in device pixels.
        val image = paint(FillIcon(argb(0xFF, 0xD97757)), size = 32, scale = 2.0)
        assertEveryPixel(blueOpaque, image)
    }

    @Test
    fun reportsTheSizeOfTheBaseIcon() {
        val recolored = RecoloredIcon(FillIcon(argb(0xFF, 0x000000), width = 12, height = 20), blue)
        assertEquals(12, recolored.iconWidth)
        assertEquals(20, recolored.iconHeight)
    }

    @Test
    fun zeroSizedIconPaintsNothingAndDoesNotThrow() {
        val icons = listOf(
            FillIcon(argb(0xFF, 0xD97757), width = 0),
            FillIcon(argb(0xFF, 0xD97757), height = 0),
        )
        for (icon in icons) {
            assertEveryPixel(0, paint(icon))
        }
    }

    /** Paints the recolored [icon] onto a fresh [size] x [size] image through a graphics scaled by [scale]. */
    private fun paint(
        icon: Icon,
        size: Int = 16,
        scale: Double = 1.0,
        composite: Composite = AlphaComposite.SrcOver,
    ): BufferedImage {
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        try {
            g.composite = composite
            g.scale(scale, scale)
            RecoloredIcon(icon, blue).paintIcon(null, g, 0, 0)
        } finally {
            g.dispose()
        }
        return image
    }

    private fun assertEveryPixel(expected: Int, image: BufferedImage) {
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                assertEquals("pixel ($x, $y)", expected, image.getRGB(x, y))
            }
        }
    }

    private fun argb(alpha: Int, rgb: Int): Int = (alpha shl 24) or rgb

    private fun parse(hex: String): Int = hex.removePrefix("#").toInt(16)

    /** A plain test icon that fills its box with [fill] (ARGB, alpha in the top byte). Paints nothing when empty. */
    private class FillIcon(
        private val fill: Int,
        private val width: Int = 16,
        private val height: Int = 16,
    ) : Icon {

        override fun getIconWidth(): Int = width

        override fun getIconHeight(): Int = height

        override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
            g.color = Color(fill, true)
            g.fillRect(x, y, width, height)
        }
    }
}
