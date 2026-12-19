package br.com.ksfreitas.ccagentsseatsforair.icons

import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory

class MascotIconsTest {

    /** The resource text as shipped, read directly so the test does not rely on the code under test. */
    private val resource: String = resourceText()

    @Test
    fun eachVariantHasExactlyOneMascotFillOfItsColor() {
        for (color in MascotColor.entries) {
            val svg = String(MascotIcons.svgFor(color), Charsets.UTF_8)

            assertEquals("fill of ${color.key}", 1, occurrences(svg, "fill=\"${color.hex}\""))
            assertEquals("no legacy fill left in ${color.key}", 0, occurrences(svg, "fill=\"#D97757\""))
            assertEquals("one hex fill in ${color.key}", 1, HEX_FILL.findAll(svg).count())
        }
    }

    @Test
    fun orangeVariantDiffersFromTheResourceOnlyInTheFillValue() {
        val legacyFill = "fill=\"#D97757\""
        assertEquals("resource has one legacy fill", 1, occurrences(resource, legacyFill))

        val expected = resource.replace(legacyFill, "fill=\"${MascotColor.ORANGE.hex}\"")
        assertEquals(expected, String(MascotIcons.svgFor(MascotColor.ORANGE), Charsets.UTF_8))
    }

    @Test
    fun everyVariantIsAWellFormedSvg() {
        for (color in MascotColor.entries) {
            assertWellFormedSvg(MascotIcons.svgFor(color))
        }
    }

    /** The checks of LocalCatalogServerTest.agentAssetsIconIsAWellFormedSvg, copied here on purpose. */
    private fun assertWellFormedSvg(bytes: ByteArray) {
        val svg = String(bytes, Charsets.UTF_8)

        assertTrue(svg.isNotEmpty())
        assertTrue(svg.startsWith("<svg"))
        assertTrue(svg.contains("xmlns=\"http://www.w3.org/2000/svg\""))
        assertTrue(Regex("viewBox=\"[^\"]+\"").containsMatchIn(svg))
        assertFalse(svg.contains("<!--"))

        // The icon is served to the IDE, so it must stay inert: no scripts or event handlers.
        assertFalse(svg.contains("<script"))
        assertFalse(svg.contains("onload"))

        // Well-formed XML with a single root element named "svg"; DOCTYPE declarations are rejected.
        val factory = DocumentBuilderFactory.newInstance()
        // An XML feature name, not a link: it must stay "http", so the HTTP-link inspection does not apply.
        @Suppress("HttpUrlsUsage")
        val disallowDoctype = "http://apache.org/xml/features/disallow-doctype-decl"
        factory.setFeature(disallowDoctype, true)
        val document = factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        assertEquals("svg", document.documentElement.nodeName)
    }

    private fun resourceText(): String {
        val stream = MascotIconsTest::class.java.getResourceAsStream(MascotIcons.RESOURCE)
            ?: throw AssertionError("Missing classpath resource ${MascotIcons.RESOURCE}")
        return stream.use { String(it.readBytes(), Charsets.UTF_8) }
    }

    private fun occurrences(text: String, needle: String): Int = text.split(needle).size - 1

    private companion object {
        val HEX_FILL = Regex("fill=\"#[0-9A-Fa-f]{6}\"")
    }
}
