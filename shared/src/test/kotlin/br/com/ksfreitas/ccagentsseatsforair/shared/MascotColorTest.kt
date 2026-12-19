package br.com.ksfreitas.ccagentsseatsforair.shared

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Checks the mascot palette: keys and order, the automatic assignment, the WCAG contrast against the light and dark
 * backgrounds, and the CIEDE2000 distance between every pair of colors under normal vision and under the Machado 2009
 * protanopia, deuteranopia and tritanopia simulations (severity 1.0, applied to linear RGB).
 */
class MascotColorTest {
    /** The backgrounds the mascot is drawn on: the two light themes first, then the two dark ones. */
    private val backgrounds = listOf("#FFFFFF", "#F7F8FA", "#1E1F22", "#2B2D30")

    /** Machado 2009 severity 1.0 matrices. Each one multiplies a column vector of linear RGB. */
    private val protanopia = arrayOf(
        doubleArrayOf(0.152286, 1.052583, -0.204868),
        doubleArrayOf(0.114503, 0.786281, 0.099216),
        doubleArrayOf(-0.003882, -0.048116, 1.051998),
    )
    private val deuteranopia = arrayOf(
        doubleArrayOf(0.367322, 0.860646, -0.227968),
        doubleArrayOf(0.280085, 0.672501, 0.047413),
        doubleArrayOf(-0.011820, 0.042940, 0.968881),
    )
    private val tritanopia = arrayOf(
        doubleArrayOf(1.255528, -0.076749, -0.178779),
        doubleArrayOf(-0.078411, 0.930809, 0.147602),
        doubleArrayOf(0.004733, 0.691367, 0.303900),
    )

    /** CIE D65 reference white (X, Y, Z) for the Lab conversion. */
    private val d65White = doubleArrayOf(0.95047, 1.0, 1.08883)

    /** 25^7, used by the chroma terms of CIEDE2000. */
    private val pow25To7 = 25.0.pow(7)

    @Test
    fun `keys and order are orange, blue, green, purple, rose, gray`() {
        assertEquals(
            listOf("orange", "blue", "green", "purple", "rose", "gray"),
            MascotColor.entries.map { it.key },
        )
        assertEquals("mascot.color.blue", MascotColor.BLUE.bundleKey)
    }

    @Test
    fun `fromKey returns the color for a known key and null for an unknown key or null`() {
        assertEquals(MascotColor.GREEN, MascotColor.fromKey("green"))
        assertNull(MascotColor.fromKey("pink"))
        assertNull(MascotColor.fromKey("Green"))
        assertNull(MascotColor.fromKey(""))
        assertNull(MascotColor.fromKey(null))
    }

    @Test
    fun `firstUnused returns the first color not in use and orange when all are used`() {
        assertEquals(MascotColor.ORANGE, MascotColor.firstUnused(emptyList()))
        assertEquals(MascotColor.BLUE, MascotColor.firstUnused(listOf(MascotColor.ORANGE)))
        assertEquals(MascotColor.GREEN, MascotColor.firstUnused(listOf(MascotColor.BLUE, MascotColor.ORANGE)))
        assertEquals(MascotColor.ROSE, MascotColor.firstUnused(MascotColor.entries.take(4)))
        assertEquals(MascotColor.ORANGE, MascotColor.firstUnused(MascotColor.entries))
    }

    @Test
    fun `every color has a WCAG contrast of at least 3 against each light and dark background`() {
        for (color in MascotColor.entries) {
            for (background in backgrounds) {
                val ratio = contrastRatio(color.hex, background)
                assertTrue(ratio >= 3.0, "${color.key} on $background has contrast ${"%.2f".format(ratio)}")
            }
        }
    }

    @Test
    fun `every pair of colors is at least 8 apart in CIEDE2000 under normal vision and the three Machado simulations`() {
        val views: List<Pair<String, Array<DoubleArray>?>> = listOf(
            "normal vision" to null,
            "protanopia" to protanopia,
            "deuteranopia" to deuteranopia,
            "tritanopia" to tritanopia,
        )
        val colors = MascotColor.entries
        for ((view, matrix) in views) {
            val labs = colors.map { labUnder(it.hex, matrix) }
            for (i in colors.indices) {
                for (j in i + 1 until colors.size) {
                    val distance = deltaE2000(labs[i], labs[j])
                    assertTrue(
                        distance >= 8.0,
                        "${colors[i].key} and ${colors[j].key} under $view have dE2000 ${"%.2f".format(distance)}",
                    )
                }
            }
        }
    }

    /** WCAG 2.x contrast ratio between two colors given as hex strings, lighter one first. */
    private fun contrastRatio(hexA: String, hexB: String): Double {
        val a = relativeLuminance(hexA)
        val b = relativeLuminance(hexB)
        return (max(a, b) + 0.05) / (min(a, b) + 0.05)
    }

    /** WCAG relative luminance of a hex color. */
    private fun relativeLuminance(hex: String): Double {
        val linear = hexToSrgb(hex).map { srgbToLinear(it) }
        return 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2]
    }

    /** Parses a "#RRGGBB" string into sRGB channels from 0 to 1. */
    private fun hexToSrgb(hex: String): DoubleArray = DoubleArray(3) { i ->
        hex.substring(1 + 2 * i, 3 + 2 * i).toInt(16) / 255.0
    }

    /** sRGB channel (0 to 1) to linear light, IEC 61966-2-1. */
    private fun srgbToLinear(c: Double): Double =
        if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    /** Linear light (0 to 1) to an sRGB channel; the inverse of [srgbToLinear]. */
    private fun linearToSrgb(c: Double): Double =
        if (c <= 0.0031308) 12.92 * c else 1.055 * c.pow(1.0 / 2.4) - 0.055

    /** sRGB (0 to 1) to CIE XYZ with the D65 white point and the sRGB primaries. */
    private fun srgbToXyz(srgb: DoubleArray): DoubleArray {
        val r = srgbToLinear(srgb[0])
        val g = srgbToLinear(srgb[1])
        val b = srgbToLinear(srgb[2])
        return doubleArrayOf(
            0.4124564 * r + 0.3575761 * g + 0.1804375 * b,
            0.2126729 * r + 0.7151522 * g + 0.0721750 * b,
            0.0193339 * r + 0.1191920 * g + 0.9503041 * b,
        )
    }

    /** CIE 1976 L*a*b* from CIE XYZ, relative to the D65 white point. */
    private fun xyzToLab(xyz: DoubleArray): DoubleArray {
        val f = DoubleArray(3) { labF(xyz[it] / d65White[it]) }
        return doubleArrayOf(116 * f[1] - 16, 500 * (f[0] - f[1]), 200 * (f[1] - f[2]))
    }

    /** The nonlinear step of the Lab conversion (CIE 15, with the linear segment near zero). */
    private fun labF(t: Double): Double =
        if (t > 216.0 / 24389.0) t.pow(1.0 / 3.0) else (24389.0 / 27.0 * t + 16) / 116

    /**
     * Lab of a hex color as seen with normal vision (when [matrix] is null) or under a Machado simulation. The
     * simulation runs on linear RGB and is clamped to 0 to 1, then the result is encoded back to sRGB and converted
     * to XYZ and Lab like any other color.
     */
    private fun labUnder(hex: String, matrix: Array<DoubleArray>?): DoubleArray {
        val srgb = hexToSrgb(hex)
        if (matrix == null) return xyzToLab(srgbToXyz(srgb))
        val linear = DoubleArray(3) { srgbToLinear(srgb[it]) }
        val simulated = DoubleArray(3) { row ->
            val value = matrix[row][0] * linear[0] + matrix[row][1] * linear[1] + matrix[row][2] * linear[2]
            value.coerceIn(0.0, 1.0)
        }
        return xyzToLab(srgbToXyz(DoubleArray(3) { linearToSrgb(simulated[it]) }))
    }

    /** Hue angle in degrees, from 0 up to 360, of the chroma pair (a, b). */
    private fun hueDegrees(b: Double, a: Double): Double {
        val degrees = Math.toDegrees(atan2(b, a))
        return if (degrees < 0) degrees + 360 else degrees
    }

    /** CIEDE2000 color difference (Sharma, Wu and Dalal 2005) with the weights kL = kC = kH = 1. */
    private fun deltaE2000(lab1: DoubleArray, lab2: DoubleArray): Double {
        val (l1, a1, b1) = lab1
        val (l2, a2, b2) = lab2

        // Chroma compensation for the a* axis.
        val cBar = (sqrt(a1 * a1 + b1 * b1) + sqrt(a2 * a2 + b2 * b2)) / 2
        val cBar7 = cBar.pow(7)
        val g = 0.5 * (1 - sqrt(cBar7 / (cBar7 + pow25To7)))
        val a1p = (1 + g) * a1
        val a2p = (1 + g) * a2
        val c1p = sqrt(a1p * a1p + b1 * b1)
        val c2p = sqrt(a2p * a2p + b2 * b2)
        val h1p = hueDegrees(b1, a1p)
        val h2p = hueDegrees(b2, a2p)
        val cProduct = c1p * c2p

        // Lightness, chroma and hue differences.
        val dLp = l2 - l1
        val dCp = c2p - c1p
        val dhp = when {
            cProduct == 0.0 -> 0.0
            abs(h2p - h1p) <= 180 -> h2p - h1p
            h2p - h1p > 180 -> h2p - h1p - 360
            else -> h2p - h1p + 360
        }
        val dHp = 2 * sqrt(cProduct) * sin(Math.toRadians(dhp / 2))

        // Means and the weighting functions.
        val lBarP = (l1 + l2) / 2
        val cBarP = (c1p + c2p) / 2
        val hBarP = when {
            cProduct == 0.0 -> h1p + h2p
            abs(h1p - h2p) <= 180 -> (h1p + h2p) / 2
            h1p + h2p < 360 -> (h1p + h2p + 360) / 2
            else -> (h1p + h2p - 360) / 2
        }
        val t = 1 - 0.17 * cos(Math.toRadians(hBarP - 30)) + 0.24 * cos(Math.toRadians(2 * hBarP)) +
            0.32 * cos(Math.toRadians(3 * hBarP + 6)) - 0.20 * cos(Math.toRadians(4 * hBarP - 63))
        val dTheta = 30 * exp(-((hBarP - 275) / 25).pow(2))
        val cBarP7 = cBarP.pow(7)
        val rc = 2 * sqrt(cBarP7 / (cBarP7 + pow25To7))
        val sL = 1 + 0.015 * (lBarP - 50).pow(2) / sqrt(20 + (lBarP - 50).pow(2))
        val sC = 1 + 0.045 * cBarP
        val sH = 1 + 0.015 * cBarP * t
        val rT = -sin(Math.toRadians(2 * dTheta)) * rc

        val termL = dLp / sL
        val termC = dCp / sC
        val termH = dHp / sH
        return sqrt(termL * termL + termC * termC + termH * termH + rT * termC * termH)
    }
}
