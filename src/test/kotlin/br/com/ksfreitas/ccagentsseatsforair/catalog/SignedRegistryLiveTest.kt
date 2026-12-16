package br.com.ksfreitas.ccagentsseatsforair.catalog

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.zip.ZipInputStream

/** Runs against the real JetBrains bundle; enabled only with `-Dcatalog.live=true`. */
class SignedRegistryLiveTest {
    @Test
    fun officialBundleVerifiesAndTamperingIsDetected() {
        Assume.assumeTrue(System.getProperty("catalog.live") == "true")

        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build()
        val request = HttpRequest.newBuilder(URI.create(REGISTRY_ZIP_URL)).timeout(Duration.ofSeconds(60)).GET().build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofByteArray())
        assertTrue("Unexpected HTTP status ${response.statusCode()}", response.statusCode() == 200)

        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(response.body())).use { zip ->
            generateSequence { zip.nextEntry }.forEach { entry ->
                if (entry.name in WANTED) entries[entry.name] = zip.readAllBytes()
            }
        }
        val registryJson = entries["registry.json"]
        val signature = entries["registry.json.asc"]
        val keys = entries["keys.gpg"]
        assertNotNull("registry.json missing from the bundle", registryJson)
        assertNotNull("registry.json.asc missing from the bundle", signature)
        assertNotNull("keys.gpg missing from the bundle", keys)

        val master = JetBrainsMasterKey.ring()
        assertTrue(SignedRegistryVerifier.verify(registryJson!!, signature!!, keys!!, master))

        val tampered = registryJson.copyOf()
        tampered[0] = (tampered[0].toInt() xor 1).toByte()
        assertFalse(SignedRegistryVerifier.verify(tampered, signature, keys, master))
    }

    private companion object {
        const val REGISTRY_ZIP_URL = "https://resources.jetbrains.com/agentclientprotocol/registry.zip"
        val WANTED = setOf("registry.json", "registry.json.asc", "keys.gpg")
    }
}
