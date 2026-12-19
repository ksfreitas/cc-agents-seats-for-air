package br.com.ksfreitas.ccagentsseatsforair.icons

import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import org.junit.Assert.assertEquals
import org.junit.Test

class MascotRecolorFilterTest {

    private val legacyOrange = 0xD97757
    private val blue = MascotColor.BLUE
    private val blueFilter = MascotRecolorFilter(blue)

    @Test
    fun opaqueLegacyOrangeBecomesTargetWithFullAlpha() {
        assertEquals(
            argb(0xFF, parse(blue.hex)),
            blueFilter.filterRGB(0, 0, argb(0xFF, legacyOrange)),
        )
    }

    @Test
    fun opaquePaletteOrangeBecomesTargetWithFullAlpha() {
        assertEquals(
            argb(0xFF, parse(blue.hex)),
            blueFilter.filterRGB(0, 0, argb(0xFF, parse(MascotColor.ORANGE.hex))),
        )
    }

    @Test
    fun halfTransparentPaletteColorKeepsItsAlpha() {
        assertEquals(
            argb(0x80, parse(blue.hex)),
            blueFilter.filterRGB(0, 0, argb(0x80, parse(MascotColor.ORANGE.hex))),
        )
    }

    @Test
    fun nonPaletteColorIsUnchanged() {
        val pixel = argb(0xFF, 0x112233)
        assertEquals(pixel, blueFilter.filterRGB(0, 0, pixel))
    }

    @Test
    fun fullyTransparentPixelIsUnchanged() {
        assertEquals(0x00000000, blueFilter.filterRGB(0, 0, 0x00000000))
    }

    @Test
    fun everyPaletteColorMapsToEveryTarget() {
        for (target in MascotColor.entries) {
            val filter = MascotRecolorFilter(target)
            for (source in MascotColor.entries) {
                assertEquals(
                    "source ${source.key} to target ${target.key}",
                    argb(0xFF, parse(target.hex)),
                    filter.filterRGB(0, 0, argb(0xFF, parse(source.hex))),
                )
            }
        }
    }

    @Test
    fun channelsWithinTheToleranceAreMappedAndOneStepMoreIsNot() {
        val orange = parse(MascotColor.ORANGE.hex)
        // Red raised by 6 is still inside the per-channel tolerance; by 7 it is outside.
        val withinTolerance = orange + (6 shl 16)
        val outsideTolerance = orange + (7 shl 16)

        assertEquals(
            argb(0xFF, parse(blue.hex)),
            blueFilter.filterRGB(0, 0, argb(0xFF, withinTolerance)),
        )
        assertEquals(
            argb(0xFF, outsideTolerance),
            blueFilter.filterRGB(0, 0, argb(0xFF, outsideTolerance)),
        )
    }

    private fun argb(alpha: Int, rgb: Int): Int = (alpha shl 24) or rgb

    private fun parse(hex: String): Int = hex.removePrefix("#").toInt(16)
}
