package br.com.ksfreitas.ccagentsseatsforair.catalog

import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Loopback-only HTTP server that serves the agent archive of the published plugin version and the agent icon.
 *
 * Only `GET` is answered: the archive at one fixed path for the published version, and the icons for any single
 * version segment, because the icons do not change between versions: `/cc-agents-seats/<version>/icon.svg` is the
 * orange mascot and `/cc-agents-seats/<version>/icon-<key>.svg` the mascot in the palette color with that key. The
 * request body, query and headers are never read to decide anything, and no file path is ever built from the URL.
 */
class LocalCatalogServer {

    /** Immutable snapshot of what is published. Replaced as a whole by [publish]. */
    private class Published(val version: String, val zip: ByteArray, val icons: Map<MascotColor, ByteArray>)

    @Volatile
    private var published: Published? = null

    @Volatile
    private var server: HttpServer? = null

    private var executor: ExecutorService? = null

    /** True while the server is bound and accepting connections. */
    val isRunning: Boolean
        get() = server != null

    /**
     * Binds to 127.0.0.1 and returns the bound port.
     *
     * Uses [preferredPort] when it is valid and free; otherwise the system chooses a free port.
     * Calling it again while running returns the same port.
     */
    @Synchronized
    fun start(preferredPort: Int?): Int {
        server?.let { return it.address.port }

        val address = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val created = createServer(address, preferredPort)
        val pool = Executors.newFixedThreadPool(THREAD_COUNT) { runnable ->
            Thread(runnable, "cc-agents-seats-catalog-server").apply { isDaemon = true }
        }
        created.createContext("/") { exchange -> handle(exchange) }
        created.executor = pool
        created.start()

        executor = pool
        server = created
        return created.address.port
    }

    /**
     * Replaces the published content with [zip] for [version] and [icons], one SVG per palette color.
     *
     * The arrays are copied, so later changes made by the caller have no effect.
     */
    fun publish(version: String, zip: ByteArray, icons: Map<MascotColor, ByteArray>) {
        published = Published(version, zip.copyOf(), icons.mapValues { (_, bytes) -> bytes.copyOf() })
    }

    /** Stops the server without waiting for in-flight requests. Does nothing if it is not running. */
    @Synchronized
    fun stop() {
        val running = server ?: return
        server = null
        running.stop(0)
        executor?.shutdown()
        executor = null
    }

    private fun createServer(address: InetAddress, preferredPort: Int?): HttpServer {
        if (preferredPort != null && preferredPort in 1..65535) {
            try {
                return HttpServer.create(InetSocketAddress(address, preferredPort), 0)
            } catch (_: IOException) {
                // The preferred port is busy or unavailable: let the system choose another one.
            }
        }
        return HttpServer.create(InetSocketAddress(address, 0), 0)
    }

    private fun handle(exchange: HttpExchange) {
        if (exchange.requestMethod != "GET") {
            exchange.responseHeaders.set("Allow", "GET")
            exchange.sendResponseHeaders(405, -1)
            return
        }

        val current = published
        if (current == null) {
            exchange.sendResponseHeaders(404, -1)
            return
        }

        // A null raw path (opaque URI) is treated as an unknown path, so it gets the 404 below.
        val path = exchange.requestURI.rawPath.orEmpty()
        val iconMatch = ICON_PATH.matchEntire(path)
        when {
            path == "/cc-agents-seats/${current.version}/agent.zip" -> respond(exchange, "application/zip", current.zip)
            // The icons are the same for every version. Air may still read the catalog of the previous version at
            // start (its icon URL names that version), and it does not fetch an icon again after a 404.
            iconMatch != null -> {
                // An empty key is `icon.svg`, the orange mascot; any other key must be a known palette color.
                val key = iconMatch.groupValues[KEY_GROUP]
                val color = if (key.isEmpty()) MascotColor.ORANGE else MascotColor.fromKey(key)
                val icon = color?.let { current.icons[it] }
                if (icon != null) respond(exchange, "image/svg+xml", icon) else exchange.sendResponseHeaders(404, -1)
            }
            else -> exchange.sendResponseHeaders(404, -1)
        }
    }

    private fun respond(exchange: HttpExchange, contentType: String, body: ByteArray) {
        exchange.responseHeaders.set("Content-Type", contentType)
        exchange.sendResponseHeaders(200, body.size.toLong())
        exchange.responseBody.use { it.write(body) }
    }

    private companion object {
        const val THREAD_COUNT = 2

        // Group 1 is the palette key of `icon-<key>.svg`, and is empty for `icon.svg`. Exactly one path segment for
        // the version, which starts with a letter or digit, so `.`, `..` and empty segments never match. The match is
        // against the raw path only, so a `+` in the version stays a plus; nothing is read from the file system.
        private const val KEY_GROUP = 1
        private val ICON_PATH = Regex("^/cc-agents-seats/[0-9A-Za-z][0-9A-Za-z._+-]*/icon(?:-([a-z]+))?\\.svg$")
    }
}
