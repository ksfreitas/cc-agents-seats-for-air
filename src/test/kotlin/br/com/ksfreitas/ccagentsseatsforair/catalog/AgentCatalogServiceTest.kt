package br.com.ksfreitas.ccagentsseatsforair.catalog

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path

/** Tests the catalog state machine with fake dependencies, one task at a time on the calling thread. */
class AgentCatalogServiceTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var catalogDir: Path
    private lateinit var deps: FakeDeps
    private lateinit var engine: AgentCatalogEngine

    @Before
    fun setUp() {
        catalogDir = temporaryFolder.newFolder("catalog").toPath()
        deps = FakeDeps(catalogDir, temporaryFolder.newFile("bridge.jar").toPath())
        engine = AgentCatalogEngine(deps, { it.run() })
    }

    @After
    fun tearDown() {
        engine.stop(resetKey = false)
    }

    @Test
    fun `happy path ends Active with the key pointing into the catalog folder`() {
        Files.writeString(catalogDir.resolve("registry-old000000000.json"), "{}")
        Files.writeString(catalogDir.resolve("notes.txt"), "keep")

        engine.start()

        assertEquals(CatalogState.Active, engine.state)
        assertTrue(engine.isActive())
        val pointed = Path.of(deps.registry.values.getValue(AirRegistryKey.PATH_KEY))
        assertEquals(catalogDir.toAbsolutePath().normalize(), pointed.parent)
        assertTrue(pointed.fileName.toString().matches(Regex("registry-[0-9a-f]{12}\\.json")))

        val catalog = Json.parseToJsonElement(Files.readString(pointed)).jsonObject
        val ids = catalog.getValue("agents").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }
        assertEquals(listOf("official-a", "cc-agents-seats-default", "cc-agents-seats-work"), ids)
        assertEquals(1, deps.clearCalls)
        assertEquals(0, deps.restoreCalls)
        assertEquals(1, deps.enabledNotices)
        assertEquals(0, deps.fallbackNotices.size)

        assertFalse(Files.exists(catalogDir.resolve("registry-old000000000.json")))
        assertTrue(Files.exists(catalogDir.resolve("notes.txt")))

        val state = Json.parseToJsonElement(Files.readString(catalogDir.resolve("catalog-state.json"))).jsonObject
        assertEquals(deps.server.boundPort, state.getValue("port").jsonPrimitive.content.toInt())
        assertEquals(pointed.fileName.toString(), state.getValue("catalogFile").jsonPrimitive.content)
        assertEquals("true", state.getValue("firstRunNoticeShown").jsonPrimitive.content)
        assertEquals(1, state.getValue("version").jsonPrimitive.content.toInt())
    }

    @Test
    fun `the first run notice is shown once and the saved port is reused`() {
        engine.start()
        engine.stop(resetKey = true)
        val firstPort = deps.server.boundPort

        engine.start()

        assertEquals(CatalogState.Active, engine.state)
        assertEquals(1, deps.enabledNotices)
        assertEquals(listOf(null, firstPort), deps.server.requestedPorts)
    }

    @Test
    fun `start is idempotent while Active`() {
        engine.start()
        engine.start()

        assertEquals(1, deps.server.startCalls)
        assertEquals(1, deps.registry.setCalls)
    }

    @Test
    fun `preference off makes start do nothing`() {
        deps.enabled = false

        engine.start()

        assertEquals(CatalogState.Off, engine.state)
        assertEquals(0, deps.server.startCalls)
        assertEquals(0, deps.registry.setCalls)
        assertEquals(0, deps.clearCalls)
    }

    @Test
    fun `missing key falls back without touching any key`() {
        deps.registry.values.remove(AirRegistryKey.PATH_KEY)

        engine.start()

        assertFallback(FallbackReason.NO_KEY)
        assertKeyUntouched()
    }

    @Test
    fun `foreign registry falls back without touching any key`() {
        deps.registry.values[AirRegistryKey.URL_KEY] = "https://example.com/registry.json"

        engine.start()

        assertFallback(FallbackReason.FOREIGN_REGISTRY)
        assertKeyUntouched()
        assertEquals("https://example.com/registry.json", deps.registry.values[AirRegistryKey.URL_KEY])
    }

    @Test
    fun `foreign path falls back and is never reset`() {
        deps.registry.values[AirRegistryKey.PATH_KEY] = temporaryFolder.root.toPath().resolve("other.json").toString()

        engine.start()
        engine.stop(resetKey = true)

        assertEquals(CatalogState.Off, engine.state)
        assertTrue(deps.registry.resetKeys.isEmpty())
        assertEquals(1, deps.fallbackNotices.size)
    }

    @Test
    fun `no official catalog falls back`() {
        deps.official = null

        engine.start()

        assertFallback(FallbackReason.NO_OFFICIAL)
        assertKeyUntouched()
    }

    @Test
    fun `unsupported platform falls back`() {
        deps.platform = null

        engine.start()

        assertFallback(FallbackReason.UNSUPPORTED_PLATFORM)
        assertKeyUntouched()
    }

    @Test
    fun `missing bridge falls back`() {
        deps.bridge = null

        engine.start()

        assertFallback(FallbackReason.NO_BRIDGE)
        assertKeyUntouched()
    }

    @Test
    fun `server start failure falls back and stops the server`() {
        deps.server.failStart = true

        engine.start()

        assertFallback(FallbackReason.SERVER)
        assertKeyUntouched()
        assertTrue(deps.server.stopCalls >= 1)
        assertFalse(Files.exists(catalogDir.resolve("catalog-state.json")))
    }

    @Test
    fun `a failure after the key was pointed hands the key back`() {
        deps.failClear = true

        engine.start()

        assertEquals(CatalogState.Fallback(FallbackReason.SERVER), engine.state)
        assertEquals(listOf(FallbackReason.SERVER), deps.fallbackNotices)
        assertEquals(1, deps.restoreCalls)
        assertEquals(listOf(AirRegistryKey.PATH_KEY), deps.registry.resetKeys)
        assertEquals("", deps.registry.values[AirRegistryKey.PATH_KEY])
    }

    @Test
    fun `fallback notifies once per session even after a second attempt`() {
        deps.official = null

        engine.start()
        engine.start()
        engine.refresh(true)

        assertEquals(CatalogState.Fallback(FallbackReason.NO_OFFICIAL), engine.state)
        assertEquals(listOf(FallbackReason.NO_OFFICIAL), deps.fallbackNotices)
        assertEquals(3, deps.restoreCalls)

        deps.platform = null
        engine.start()

        assertEquals(CatalogState.Fallback(FallbackReason.UNSUPPORTED_PLATFORM), engine.state)
        assertEquals(1, deps.fallbackNotices.size)
    }

    @Test
    fun `refresh recovers from a fallback`() {
        deps.official = null
        engine.start()
        assertFallback(FallbackReason.NO_OFFICIAL)

        deps.official = catalogOf("official-a")
        engine.refresh(true)

        assertEquals(CatalogState.Active, engine.state)
        assertEquals(1, deps.clearCalls)
    }

    @Test
    fun `refresh with an unchanged catalog does not move the key`() {
        engine.start()
        val before = deps.registry.values.getValue(AirRegistryKey.PATH_KEY)
        val setCalls = deps.registry.setCalls

        engine.refresh(false)

        assertEquals(setCalls, deps.registry.setCalls)
        assertEquals(before, deps.registry.values[AirRegistryKey.PATH_KEY])
        assertEquals(1, registryFiles().size)
    }

    @Test
    fun `refresh with a changed official catalog writes a new file and deletes the old one`() {
        engine.start()
        val before = deps.registry.values.getValue(AirRegistryKey.PATH_KEY)

        deps.official = catalogOf("official-a", "official-b")
        engine.refresh(true)

        val after = deps.registry.values.getValue(AirRegistryKey.PATH_KEY)
        assertNotEquals(before, after)
        assertEquals(CatalogState.Active, engine.state)
        assertFalse(Files.exists(Path.of(before)))
        assertTrue(Files.exists(Path.of(after)))
        assertEquals(listOf(Path.of(after).fileName.toString()), registryFiles())
        assertEquals(2, deps.registry.setCalls)
        assertEquals(1, deps.clearCalls)
        val state = Json.parseToJsonElement(Files.readString(catalogDir.resolve("catalog-state.json"))).jsonObject
        assertEquals(Path.of(after).fileName.toString(), state.getValue("catalogFile").jsonPrimitive.content)
    }

    @Test
    fun `refresh falls back when the path key became a foreign path after the start`() {
        engine.start()
        val foreign = temporaryFolder.root.toPath().resolve("other.json").toString()
        deps.registry.values[AirRegistryKey.PATH_KEY] = foreign
        val setCalls = deps.registry.setCalls

        deps.official = catalogOf("official-a", "official-b")
        engine.refresh(false)

        assertForeignFallbackAfterStart(setCalls)
        assertEquals(foreign, deps.registry.values[AirRegistryKey.PATH_KEY])
    }

    @Test
    fun `refresh falls back when the url key was set after the start`() {
        engine.start()
        val pointed = deps.registry.values.getValue(AirRegistryKey.PATH_KEY)
        deps.registry.values[AirRegistryKey.URL_KEY] = "https://example.com/registry.json"
        val setCalls = deps.registry.setCalls

        deps.official = catalogOf("official-a", "official-b")
        engine.refresh(false)

        assertForeignFallbackAfterStart(setCalls)
        assertEquals("https://example.com/registry.json", deps.registry.values[AirRegistryKey.URL_KEY])
        assertEquals(pointed, deps.registry.values[AirRegistryKey.PATH_KEY])
    }

    @Test
    fun `refresh with an unchanged catalog and a key that is ours does not fall back`() {
        engine.start()

        engine.refresh(false)

        assertEquals(CatalogState.Active, engine.state)
        assertTrue(deps.fallbackNotices.isEmpty())
        assertEquals(0, deps.restoreCalls)
    }

    @Test
    fun `refresh with a changed catalog and a key that is ours keeps Active`() {
        engine.start()

        deps.official = catalogOf("official-a", "official-b")
        engine.refresh(false)

        assertEquals(CatalogState.Active, engine.state)
        assertTrue(deps.fallbackNotices.isEmpty())
    }

    @Test
    fun `start followed at once by stop ends Off`() {
        val queue = ArrayDeque<Runnable>()
        val queued = AgentCatalogEngine(deps, { queue.addLast(it) })

        queued.start()
        queued.stop(resetKey = false)
        while (queue.isNotEmpty()) queue.removeFirst().run()

        assertEquals(CatalogState.Off, queued.state)
        assertEquals(0, deps.server.startCalls)
        assertEquals(0, deps.registry.setCalls)
        assertTrue(deps.fallbackNotices.isEmpty())
    }

    @Test
    fun `refresh picks up a new account`() {
        engine.start()
        val before = deps.registry.values.getValue(AirRegistryKey.PATH_KEY)

        deps.accounts += CatalogAccount("home", "Home")
        engine.refresh(false)

        val after = deps.registry.values.getValue(AirRegistryKey.PATH_KEY)
        assertNotEquals(before, after)
        assertTrue(Files.readString(Path.of(after)).contains("cc-agents-seats-home"))
    }

    @Test
    fun `refresh keeps Active when the official catalog is gone`() {
        engine.start()
        val before = deps.registry.values.getValue(AirRegistryKey.PATH_KEY)

        deps.official = null
        engine.refresh(true)

        assertEquals(CatalogState.Active, engine.state)
        assertEquals(before, deps.registry.values[AirRegistryKey.PATH_KEY])
    }

    @Test
    fun `stop with resetKey hands back a key that is ours and stops the server`() {
        engine.start()

        engine.stop(resetKey = true)

        assertEquals(CatalogState.Off, engine.state)
        assertEquals(listOf(AirRegistryKey.PATH_KEY), deps.registry.resetKeys)
        assertEquals("", deps.registry.values[AirRegistryKey.PATH_KEY])
        assertTrue(deps.server.stopCalls >= 1)
        assertFalse(deps.server.running)
        assertEquals(0, deps.restoreCalls)
    }

    @Test
    fun `stop without resetKey leaves the key but stops the server`() {
        engine.start()
        val pointed = deps.registry.values.getValue(AirRegistryKey.PATH_KEY)

        engine.stop(resetKey = false)

        assertTrue(deps.registry.resetKeys.isEmpty())
        assertEquals(pointed, deps.registry.values[AirRegistryKey.PATH_KEY])
        assertFalse(deps.server.running)
    }

    @Test
    fun `dispose hands back the key and stops the server`() {
        engine.start()

        engine.dispose()

        assertEquals(CatalogState.Off, engine.state)
        assertEquals("", deps.registry.values[AirRegistryKey.PATH_KEY])
        assertFalse(deps.server.running)
    }

    @Test
    fun `work queued before a stop is dropped`() {
        val queue = ArrayDeque<Runnable>()
        val queued = AgentCatalogEngine(deps, { queue.addLast(it) })

        queued.start()
        queued.stop(resetKey = true)
        queue.removeFirst().run()

        assertEquals(CatalogState.Off, queued.state)
        assertEquals(0, deps.server.startCalls)
        assertEquals(0, deps.registry.setCalls)
    }

    @Test
    fun `isCatalogMode covers Starting and Active only`() {
        val queue = ArrayDeque<Runnable>()
        val queued = AgentCatalogEngine(deps, { queue.addLast(it) })
        assertFalse(queued.isCatalogMode())

        queued.start()
        assertEquals(CatalogState.Starting, queued.state)
        assertTrue(queued.isCatalogMode())
        assertFalse(queued.isActive())

        queue.removeFirst().run()
        assertTrue(queued.isCatalogMode())
        assertTrue(queued.isActive())

        queued.stop(resetKey = true)
        assertFalse(queued.isCatalogMode())
    }

    @Test
    fun `the real loopback server serves the archive the catalog points at`() {
        val real = RealServerDeps(catalogDir, deps.bridge!!)
        val realEngine = AgentCatalogEngine(real, { it.run() })
        try {
            realEngine.start()

            assertEquals(CatalogState.Active, realEngine.state)
            val pointed = Path.of(real.registry.values.getValue(AirRegistryKey.PATH_KEY))
            val agent = Json.parseToJsonElement(Files.readString(pointed)).jsonObject
                .getValue("agents").jsonArray.map { it.jsonObject }
                .first { it.getValue("id").jsonPrimitive.content == "cc-agents-seats-default" }
            val target = agent.getValue("distribution").jsonObject.getValue("binary").jsonObject
                .getValue("windows-x86_64").jsonObject
            val archive = target.getValue("archive").jsonPrimitive.content
            assertTrue(archive.startsWith("http://127.0.0.1:"))

            val response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create(archive)).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray(),
            )
            assertEquals(200, response.statusCode())
            assertEquals(target.getValue("sha256").jsonPrimitive.content, AgentArchive.sha256Hex(response.body()))
        } finally {
            realEngine.stop(resetKey = true)
        }
    }

    private fun assertFallback(reason: FallbackReason) {
        assertEquals(CatalogState.Fallback(reason), engine.state)
        assertFalse(engine.isActive())
        assertEquals(listOf(reason), deps.fallbackNotices)
        assertEquals(1, deps.restoreCalls)
        assertEquals(0, deps.clearCalls)
        assertEquals(0, deps.enabledNotices)
    }

    /** The engine left the catalog mode for FOREIGN_REGISTRY without writing the key, a new file or a reset. */
    private fun assertForeignFallbackAfterStart(setCallsBefore: Int) {
        assertEquals(CatalogState.Fallback(FallbackReason.FOREIGN_REGISTRY), engine.state)
        assertEquals(listOf(FallbackReason.FOREIGN_REGISTRY), deps.fallbackNotices)
        assertEquals(1, deps.restoreCalls)
        assertEquals(setCallsBefore, deps.registry.setCalls)
        assertTrue(deps.registry.resetKeys.isEmpty())
        assertEquals(1, registryFiles().size)
        assertFalse(deps.server.running)
    }

    /** No key was written, and none of the registry values changed. */
    private fun assertKeyUntouched() {
        assertEquals(0, deps.registry.setCalls)
        assertTrue(registryFiles().isEmpty())
    }

    private fun registryFiles(): List<String> =
        Files.newDirectoryStream(catalogDir, "registry-*.json").use { files -> files.map { it.fileName.toString() } }

    /** Fakes for every dependency. */
    private class FakeDeps(override val catalogDir: Path, bridgeJar: Path) : CatalogDeps {
        val registry = FakeRegistryAccess().apply {
            values[AirRegistryKey.PATH_KEY] = ""
            values[AirRegistryKey.URL_KEY] = ""
        }
        override val registryKey = AirRegistryKey(catalogDir, registry)
        override val server = FakeServer()

        var enabled = true
        var official: JsonObject? = catalogOf("official-a")
        var accounts = listOf(CatalogAccount("default", "Personal"), CatalogAccount("work", "Work"))
        var platform: String? = "windows-x86_64"
        var bridge: Path? = bridgeJar
        var failClear = false
        var clearCalls = 0
        var restoreCalls = 0
        var enabledNotices = 0
        val fallbackNotices = mutableListOf<FallbackReason>()

        override fun enabled() = enabled
        override fun officialCatalog(forceNetwork: Boolean) = official
        override fun accounts() = accounts
        override fun platformKey() = platform
        override fun javaPath(): Path = Path.of("java")
        override fun bridgeJar() = bridge
        override fun localeTag() = "en"
        override fun pluginVersion() = "1.2.3"
        override fun description(accountName: String) = "Runs $accountName"

        override fun clearAcpJson() {
            clearCalls++
            if (failClear) throw IOException("acp.json is locked")
        }

        override fun restoreAcpJson() {
            restoreCalls++
        }

        override fun notifyEnabled() {
            enabledNotices++
        }

        override fun notifyFallback(reason: FallbackReason) {
            fallbackNotices += reason
        }
    }

    /** Same fakes, with the real loopback server in place of the fake one. */
    private class RealServerDeps(override val catalogDir: Path, private val bridgeJar: Path) : CatalogDeps {
        val registry = FakeRegistryAccess().apply {
            values[AirRegistryKey.PATH_KEY] = ""
            values[AirRegistryKey.URL_KEY] = ""
        }
        override val registryKey = AirRegistryKey(catalogDir, registry)
        override val server: CatalogServer = LoopbackCatalogServer()

        override fun enabled() = true
        override fun officialCatalog(forceNetwork: Boolean): JsonObject = catalogOf("official-a")
        override fun accounts() = listOf(CatalogAccount("default", "Personal"))
        override fun platformKey() = "windows-x86_64"
        override fun javaPath(): Path = Path.of("java")
        override fun bridgeJar(): Path = bridgeJar
        override fun localeTag() = "en"
        override fun pluginVersion() = "1.2.3"
        override fun description(accountName: String) = "Runs $accountName"
        override fun clearAcpJson() = Unit
        override fun restoreAcpJson() = Unit
        override fun notifyEnabled() = Unit
        override fun notifyFallback(reason: FallbackReason) = Unit
    }

    private class FakeServer : CatalogServer {
        var failStart = false
        var startCalls = 0
        var stopCalls = 0
        var running = false
        var boundPort = 0
        val requestedPorts = mutableListOf<Int?>()
        private var nextPort = 40000

        override fun start(preferredPort: Int?): Int {
            startCalls++
            requestedPorts += preferredPort
            if (failStart) throw IOException("port unavailable")
            running = true
            boundPort = nextPort++
            return boundPort
        }

        override fun publish(version: String, zip: ByteArray, icon: ByteArray) {
            assertTrue(running)
            assertEquals("1.2.3", version)
            assertTrue(zip.isNotEmpty() && icon.isNotEmpty())
        }

        override fun stop() {
            stopCalls++
            running = false
        }
    }

    /** In-memory stand-in for the IDE Registry. */
    private class FakeRegistryAccess : RegistryAccess {
        val values = mutableMapOf<String, String>()
        val resetKeys = mutableListOf<String>()
        var setCalls = 0

        override fun hasKey(key: String) = values.containsKey(key)

        override fun get(key: String) = values[key].orEmpty()

        override fun set(key: String, value: String) {
            setCalls++
            values[key] = value
        }

        override fun reset(key: String) {
            resetKeys += key
            values[key] = ""
        }
    }

    private companion object {
        /** An official catalog with one agent per id, and a field the plugin must keep. */
        fun catalogOf(vararg ids: String): JsonObject = buildJsonObject {
            put("version", JsonPrimitive("1.0.0"))
            put(
                "agents",
                JsonArray(
                    ids.map { id ->
                        buildJsonObject {
                            put("id", JsonPrimitive(id))
                            put("name", JsonPrimitive(id))
                        }
                    },
                ),
            )
        }
    }
}
