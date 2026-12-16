package br.com.ksfreitas.ccagentsseatsforair.catalog

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The default `master` (the real [JetBrainsMasterKey.ring]) is used, and the signature check is a fake that
 * accepts only the signature bytes "good". No network is used: every download is an injected lambda.
 */
class OfficialCatalogFetcherTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val cache: Path by lazy {
        tmp.root.toPath().resolve("catalog").resolve("official").resolve("registry.zip")
    }

    private val registryJson = """{"version":"1","agents":[{"id":"demo"}]}""".toByteArray(Charsets.UTF_8)
    private val keysGpg = "keys".toByteArray(Charsets.UTF_8)
    private val goodSignature = "good".toByteArray(Charsets.UTF_8)
    private val badSignature = "bad".toByteArray(Charsets.UTF_8)

    private val requestedUrls = mutableListOf<String>()
    private var downloadCalls = 0
    private var verifyCalls = 0

    /** Builds a fetcher whose network is [source]; the fake verifier accepts only [goodSignature]. */
    private fun newFetcher(source: (String) -> ByteArray): OfficialCatalogFetcher = OfficialCatalogFetcher(
        cacheFile = cache,
        download = { url ->
            downloadCalls++
            requestedUrls.add(url)
            source(url)
        },
        verify = { _, signature, _, _ ->
            verifyCalls++
            signature.contentEquals(goodSignature)
        },
    )

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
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

    private fun validZip(
        json: ByteArray = registryJson,
        signature: ByteArray = goodSignature,
    ): ByteArray = zipOf(
        "registry.json" to json,
        "registry.json.asc" to signature,
        "keys.gpg" to keysGpg,
    )

    private fun writeCacheDirectly(bytes: ByteArray) {
        Files.createDirectories(cache.parent)
        Files.write(cache, bytes)
    }

    private fun agentsOf(catalog: JsonObject): Int = (catalog["agents"] as JsonArray).size

    @Test
    fun networkSuccessWritesCacheAndReturnsParsedCatalog() {
        val zip = validZip()
        val fetcher = newFetcher { zip }

        val catalog = checkNotNull(fetcher.latest(forceNetwork = true))

        assertEquals(1, agentsOf(catalog))
        assertEquals(listOf(OfficialCatalogFetcher.URL), requestedUrls)
        assertArrayEquals(zip, Files.readAllBytes(cache))
        assertFalse(Files.exists(cache.resolveSibling("registry.zip.tmp")))
    }

    @Test
    fun invalidSignatureReturnsNullAndDoesNotWriteCache() {
        val fetcher = newFetcher { validZip(signature = badSignature) }

        assertNull(fetcher.latest(forceNetwork = true))
        assertFalse(Files.exists(cache))
    }

    @Test
    fun failingNetworkFallsBackToValidCache() {
        writeCacheDirectly(validZip())
        val fetcher = newFetcher { throw IOException("offline") }

        val catalog = checkNotNull(fetcher.latest(forceNetwork = true))

        assertEquals(1, agentsOf(catalog))
        assertEquals(1, downloadCalls)
    }

    @Test
    fun validCacheIsUsedWithoutNetworkWhenNotForced() {
        writeCacheDirectly(validZip())
        val fetcher = newFetcher { error("the network must not be used") }

        val catalog = checkNotNull(fetcher.latest(forceNetwork = false))

        assertEquals(1, agentsOf(catalog))
        assertEquals(0, downloadCalls)
    }

    @Test
    fun corruptCachedZipIsIgnoredAndNetworkIsUsed() {
        writeCacheDirectly("not a zip".toByteArray(Charsets.UTF_8))
        val zip = validZip()
        val fetcher = newFetcher { zip }

        val catalog = checkNotNull(fetcher.latest(forceNetwork = false))

        assertEquals(1, agentsOf(catalog))
        assertEquals(1, downloadCalls)
        assertArrayEquals(zip, Files.readAllBytes(cache))
    }

    @Test
    fun zipMissingKeysGpgIsInvalid() {
        val zip = zipOf(
            "registry.json" to registryJson,
            "registry.json.asc" to goodSignature,
        )
        val fetcher = newFetcher { zip }

        assertNull(fetcher.latest(forceNetwork = true))
        assertFalse(Files.exists(cache))
    }

    @Test
    fun registryWithoutAgentsArrayIsInvalid() {
        val withoutAgents = validZip(json = """{"version":"1"}""".toByteArray(Charsets.UTF_8))
        val agentsNotArray = validZip(json = """{"agents":{}}""".toByteArray(Charsets.UTF_8))

        assertNull(newFetcher { withoutAgents }.latest(forceNetwork = true))
        assertNull(newFetcher { agentsNotArray }.latest(forceNetwork = true))
        assertFalse(Files.exists(cache))
    }

    @Test
    fun ioExceptionFromDownloadNeverEscapes() {
        val fetcher = newFetcher { throw IOException("offline") }

        assertNull(fetcher.latest(forceNetwork = true))
        assertNull(fetcher.latest(forceNetwork = false))
        assertFalse(Files.exists(cache))
    }

    @Test
    fun invalidNetworkCopyDoesNotReplaceValidCache() {
        val cached = validZip()
        writeCacheDirectly(cached)
        val fetcher = newFetcher { validZip(signature = badSignature) }

        val catalog = checkNotNull(fetcher.latest(forceNetwork = true))

        assertEquals(1, agentsOf(catalog))
        assertArrayEquals(cached, Files.readAllBytes(cache))
    }

    @Test
    fun registryJsonLargerThanTenMegabytesIsInvalid() {
        // Valid JSON, so only the 10 MB cap can reject it.
        val padding = "a".repeat(10 * 1024 * 1024 + 1)
        val oversized = """{"agents":[],"pad":"$padding"}""".toByteArray(Charsets.UTF_8)
        val zip = zipOf(
            "registry.json" to oversized,
            "registry.json.asc" to goodSignature,
            "keys.gpg" to keysGpg,
        )
        val fetcher = newFetcher { zip }

        assertNull(fetcher.latest(forceNetwork = true))
        assertFalse(Files.exists(cache))
    }
}
