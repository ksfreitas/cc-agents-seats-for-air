package br.com.ksfreitas.ccagentsseatsforair.catalog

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
 * Only `GET` is answered: the archive at one fixed path for the published version, and the icon at
 * `/cc-agents-seats/<version>/icon.svg` for any single version segment, because the icon does not change between
 * versions. The request body, query and headers are never read to decide anything, and no file path is ever built
 * from the URL.
 */
class LocalCatalogServer {

    /** Immutable snapshot of what is published. Replaced as a whole by [publish]. */
    private class Published(val version: String, val zip: ByteArray, val icon: ByteArray)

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
     * Replaces the published content with [zip] and [icon] for [version].
     *
     * The arrays are copied, so later changes made by the caller have no effect.
     */
    fun publish(version: String, zip: ByteArray, icon: ByteArray) {
        published = Published(version, zip.copyOf(), icon.copyOf())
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
        when {
            path == "/cc-agents-seats/${current.version}/agent.zip" -> respond(exchange, "application/zip", current.zip)
            // The icon is the same for every version. Air may still read the catalog of the previous version at
            // start (its icon URL names that version), and it does not fetch an icon again after a 404.
            ICON_PATH.matches(path) -> respond(exchange, "image/svg+xml", current.icon)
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

        // Exactly one path segment for the version, which starts with a letter or digit, so `.`, `..` and empty
        // segments never match. The match is against the raw path only; nothing is read from the file system.
        private val ICON_PATH = Regex("^/cc-agents-seats/[0-9A-Za-z][0-9A-Za-z._+-]*/icon\\.svg$")
    }
}
