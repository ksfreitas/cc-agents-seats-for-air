package br.com.ksfreitas.ccagentsseatsforair.catalog

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A BouncyCastle class that is missing or clashing at runtime fails with a LinkageError, not an Exception.
 * The fetcher must treat it as "no valid copy", and the engine must end in Fallback instead of staying in Starting.
 */
class LinkageFailureTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val cache: Path by lazy {
        tmp.root.toPath().resolve("catalog").resolve("official").resolve("registry.zip")
    }

    private val registryJson = """{"version":"1","agents":[{"id":"demo"}]}""".toByteArray(Charsets.UTF_8)

    @Test
    fun masterLinkageErrorMeansNoValidCopyAndNeverEscapes() {
        val zip = validZip()
        val fetcher = OfficialCatalogFetcher(
            cacheFile = cache,
            download = { zip },
            master = { throw NoClassDefFoundError("org/bouncycastle/Fake") },
            verify = { _, _, _, _ -> true },
        )

        assertNull(fetcher.latest(forceNetwork = true))
        assertNull(fetcher.latest(forceNetwork = false))
        assertFalse(Files.exists(cache))
    }

    @Test
    fun masterLinkageErrorRejectsTheCachedCopyToo() {
        writeCacheDirectly(validZip())
        val zip = validZip()
        val fetcher = OfficialCatalogFetcher(
            cacheFile = cache,
            download = { zip },
            master = { throw NoClassDefFoundError("org/bouncycastle/Fake") },
            verify = { _, _, _, _ -> true },
        )

        assertNull(fetcher.latest(forceNetwork = false))
        assertNull(fetcher.latest(forceNetwork = true))
    }

    @Test
    fun officialCatalogLinkageErrorEndsInNoOfficialFallbackAndNotifiesOnce() {
        val deps = FakeDeps(
            catalogDir = tmp.newFolder("engine-catalog").toPath(),
            bridge = tmp.newFile("bridge.jar").toPath(),
            official = { throw NoClassDefFoundError("org/bouncycastle/Fake") },
        )
        val engine = AgentCatalogEngine(deps, { it.run() })

        engine.start()

        assertEquals(CatalogState.Fallback(FallbackReason.NO_OFFICIAL), engine.state)
        assertEquals(listOf(FallbackReason.NO_OFFICIAL), deps.fallbackNotices)
        assertEquals(1, deps.restoreCalls)

        // A second attempt fails the same way, and the session still notifies only once.
        engine.start()

        assertEquals(CatalogState.Fallback(FallbackReason.NO_OFFICIAL), engine.state)
        assertEquals(listOf(FallbackReason.NO_OFFICIAL), deps.fallbackNotices)
    }

    /** A valid copy of the zip: the three required entries, with the signature bytes "good". */
    private fun validZip(): ByteArray {
        val entries = listOf(
            "registry.json" to registryJson,
            "registry.json.asc" to "good".toByteArray(Charsets.UTF_8),
            "keys.gpg" to "keys".toByteArray(Charsets.UTF_8),
        )
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    private fun writeCacheDirectly(bytes: ByteArray) {
        Files.createDirectories(cache.parent)
        Files.write(cache, bytes)
    }

    /** In-memory stand-in for the IDE Registry, with both catalog keys present and empty (free). */
    private class FakeRegistryAccess : RegistryAccess {
        private val values = mutableMapOf(AirRegistryKey.PATH_KEY to "", AirRegistryKey.URL_KEY to "")

        override fun hasKey(key: String) = values.containsKey(key)

        override fun get(key: String) = values[key].orEmpty()

        override fun set(key: String, value: String) {
            values[key] = value
        }

        override fun reset(key: String) {
            values[key] = ""
        }
    }

    /** A server that always starts; the engine never reaches it in these tests. */
    private class NoopServer : CatalogServer {
        override fun start(preferredPort: Int?): Int = 40000

        override fun publish(version: String, zip: ByteArray, icon: ByteArray) = Unit

        override fun stop() = Unit
    }

    /** Fakes for the dependencies; only the official catalog step is under test. */
    private class FakeDeps(
        override val catalogDir: Path,
        private val bridge: Path,
        private val official: (Boolean) -> JsonObject?,
    ) : CatalogDeps {
        override val registryKey = AirRegistryKey(catalogDir, FakeRegistryAccess())
        override val server: CatalogServer = NoopServer()
        var restoreCalls = 0
        val fallbackNotices = mutableListOf<FallbackReason>()

        override fun enabled() = true
        override fun officialCatalog(forceNetwork: Boolean): JsonObject? = official(forceNetwork)
        override fun accounts() = listOf(CatalogAccount("default", "Personal"))
        override fun platformKey() = "windows-x86_64"
        override fun javaPath(): Path = Path.of("java")
        override fun bridgeJar(): Path = bridge
        override fun localeTag() = "en"
        override fun pluginVersion() = "1.2.3"
        override fun description(accountName: String) = "Runs $accountName"
        override fun clearAcpJson() = Unit

        override fun restoreAcpJson() {
            restoreCalls++
        }

        override fun notifyEnabled() = Unit

        override fun notifyFallback(reason: FallbackReason) {
            fallbackNotices += reason
        }
    }
}
