package br.com.ksfreitas.ccagentsseatsforair.catalog

import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import javax.xml.parsers.DocumentBuilderFactory

class LocalCatalogServerTest {

    private val client: HttpClient = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(5))
        .build()

    private val zipBytes = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0xFF.toByte(), 0x80.toByte(), 0x7F)
    private val iconBytes = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"16\" height=\"16\" viewBox=\"0 0 16 16\"/>"
        .toByteArray(Charsets.UTF_8)
    private val icons = mapOf(MascotColor.ORANGE to iconBytes)

    private lateinit var server: LocalCatalogServer

    @Before
    fun setUp() {
        server = LocalCatalogServer()
    }

    @After
    fun tearDown() {
        server.stop()
    }

    @Test
    fun servesArchiveAndIconForPublishedVersion() {
        val port = server.start(null)
        server.publish("1.2.3", zipBytes, icons)

        val zip = send(port, "/cc-agents-seats/1.2.3/agent.zip")
        assertEquals(200, zip.statusCode())
        assertEquals("application/zip", zip.headers().firstValue("Content-Type").orElse(null))
        assertArrayEquals(zipBytes, zip.body())

        val icon = send(port, "/cc-agents-seats/1.2.3/icon.svg")
        assertEquals(200, icon.statusCode())
        assertEquals("image/svg+xml", icon.headers().firstValue("Content-Type").orElse(null))
        assertArrayEquals(iconBytes, icon.body())
    }

    @Test
    fun returnsNotFoundBeforeAnythingIsPublished() {
        val port = server.start(null)

        val response = send(port, "/cc-agents-seats/1.2.3/agent.zip")
        assertEquals(404, response.statusCode())
        assertEquals(0, response.body().size)
    }

    @Test
    fun returnsNotFoundForWrongPath() {
        val port = server.start(null)
        server.publish("1.2.3", zipBytes, icons)

        val response = send(port, "/cc-agents-seats/1.2.3/other.zip")
        assertEquals(404, response.statusCode())
        assertEquals(0, response.body().size)
    }

    @Test
    fun returnsNotFoundForArchiveOfAnotherVersion() {
        val port = server.start(null)
        server.publish("1.2.3", zipBytes, icons)

        assertEquals(404, send(port, "/cc-agents-seats/9.9.9/agent.zip").statusCode())
    }

    @Test
    fun servesIconForAnyVersion() {
        val port = server.start(null)
        server.publish("1.2.3", zipBytes, icons)

        for (version in listOf("1.2.2", "0.1.30")) {
            val icon = send(port, "/cc-agents-seats/$version/icon.svg")
            assertEquals(200, icon.statusCode())
            assertEquals("image/svg+xml", icon.headers().firstValue("Content-Type").orElse(null))
            assertArrayEquals(iconBytes, icon.body())
        }
    }

    @Test
    fun returnsNotFoundForIconWithMalformedVersion() {
        val port = server.start(null)
        server.publish("1.2.3", zipBytes, icons)

        val paths = listOf(
            "/cc-agents-seats//icon.svg",
            "/cc-agents-seats/a/b/icon.svg",
            "/cc-agents-seats/.hidden/icon.svg",
            "/cc-agents-seats/1.2.3/icon.svgx",
        )
        for (path in paths) {
            val response = send(port, path)
            assertEquals(path, 404, response.statusCode())
            assertEquals(0, response.body().size)
        }
    }

    @Test
    fun returnsNotFoundForPathWithDotDot() {
        val port = server.start(null)
        server.publish("1.2.3", zipBytes, icons)

        val response = send(port, "/cc-agents-seats/1.2.3/../agent.zip")
        assertEquals(404, response.statusCode())
        assertEquals(0, response.body().size)
    }

    @Test
    fun returnsNotFoundForRoot() {
        val port = server.start(null)
        server.publish("1.2.3", zipBytes, icons)

        val response = send(port, "/")
        assertEquals(404, response.statusCode())
        assertEquals(0, response.body().size)
    }

    @Test
    fun returnsMethodNotAllowedForPost() {
        val port = server.start(null)
        server.publish("1.2.3", zipBytes, icons)

        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/cc-agents-seats/1.2.3/agent.zip"))
            .POST(HttpRequest.BodyPublishers.ofString("payload"))
            .build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofByteArray())

        assertEquals(405, response.statusCode())
        assertEquals("GET", response.headers().firstValue("Allow").orElse(null))
        assertEquals(0, response.body().size)
    }

    @Test
    fun startTwiceReturnsSamePort() {
        val port = server.start(null)

        assertEquals(port, server.start(null))
        assertTrue(server.isRunning)
    }

    @Test
    fun takenPreferredPortFallsBackToAnotherPort() {
        val first = server.start(null)
        val other = LocalCatalogServer()
        try {
            val second = other.start(first)
            assertNotEquals(first, second)
        } finally {
            other.stop()
        }
    }

    @Test
    fun stopClosesThePort() {
        val port = server.start(null)
        server.publish("1.2.3", zipBytes, icons)

        server.stop()
        assertFalse(server.isRunning)

        try {
            send(port, "/cc-agents-seats/1.2.3/agent.zip")
            fail("Expected the connection to be refused after stop()")
        } catch (_: IOException) {
            // Connection refused is the expected outcome.
        }
    }

    @Test
    fun servesEveryPaletteIconInItsOwnColorForAnyVersion() {
        val port = server.start(null)
        server.publish("1.2.3", zipBytes, AgentAssets.icons())

        // A plain version, and a version with the color suffix of the catalog: the `+` must reach the server as it is.
        for (version in listOf("1.2.3", "0.1.42+blue")) {
            for (color in MascotColor.entries) {
                val label = "$version ${color.key}"
                val response = send(port, "/cc-agents-seats/$version/icon-${color.key}.svg")
                assertEquals(label, 200, response.statusCode())
                assertEquals(label, "image/svg+xml", response.headers().firstValue("Content-Type").orElse(null))
                val svg = String(response.body(), Charsets.UTF_8)
                assertTrue(label, svg.contains(color.hex))
                for (other in MascotColor.entries.filterNot { it == color }) {
                    assertFalse(label, svg.contains(other.hex))
                }
                assertWellFormedIcon(response.body())
            }
        }
    }

    @Test
    fun iconSvgStaysOrangeForAnyVersion() {
        val port = server.start(null)
        val palette = AgentAssets.icons()
        server.publish("1.2.3", zipBytes, palette)

        for (version in listOf("1.2.3", "0.1.42+blue")) {
            val response = send(port, "/cc-agents-seats/$version/icon.svg")
            assertEquals(version, 200, response.statusCode())
            assertEquals("image/svg+xml", response.headers().firstValue("Content-Type").orElse(null))
            assertArrayEquals(palette.getValue(MascotColor.ORANGE), response.body())
            assertTrue(String(response.body(), Charsets.UTF_8).contains(MascotColor.ORANGE.hex))
        }
    }

    @Test
    fun returnsNotFoundForUnknownIconKey() {
        val port = server.start(null)
        server.publish("1.2.3", zipBytes, AgentAssets.icons())

        val paths = listOf(
            "/cc-agents-seats/1.2.3/icon-unknown.svg",
            "/cc-agents-seats/0.1.42+blue/icon-BLUE.svg",
            "/cc-agents-seats/1.2.3/icon-.svg",
        )
        for (path in paths) {
            val response = send(port, path)
            assertEquals(path, 404, response.statusCode())
            assertEquals(0, response.body().size)
        }
    }

    @Test
    fun agentAssetsIconIsAWellFormedSvg() {
        assertWellFormedIcon(AgentAssets.icon())
    }

    /** The well-formed checks of an icon served to the IDE. Every palette variant must pass them. */
    private fun assertWellFormedIcon(bytes: ByteArray) {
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

    private fun send(port: Int, path: String): HttpResponse<ByteArray> {
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
            .GET()
            .build()
        return client.send(request, HttpResponse.BodyHandlers.ofByteArray())
    }
}
