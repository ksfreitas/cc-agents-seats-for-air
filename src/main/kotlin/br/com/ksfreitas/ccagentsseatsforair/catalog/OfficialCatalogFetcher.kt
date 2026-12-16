package br.com.ksfreitas.ccagentsseatsforair.catalog

import com.intellij.openapi.diagnostic.logger
import com.intellij.util.io.HttpRequests
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.bouncycastle.openpgp.PGPPublicKeyRing
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.zip.ZipInputStream

/**
 * Keeps the official, signed agent registry from JetBrains available on disk.
 *
 * A copy is valid only when its zip holds `registry.json`, `registry.json.asc` and `keys.gpg` (each entry at most
 * 10 MB), the signature verifies, and `registry.json` is a JSON object with an `agents` array.
 * Invalid copies are never used and never written to [cacheFile].
 *
 * [latest] does blocking network and disk I/O: never call it on the EDT.
 */
class OfficialCatalogFetcher(
    private val cacheFile: Path,                       // <catalog>/official/registry.zip
    private val download: (String) -> ByteArray = ::downloadWithIde,
    private val master: () -> PGPPublicKeyRing = JetBrainsMasterKey::ring,
    private val verify: (ByteArray, ByteArray, ByteArray, PGPPublicKeyRing) -> Boolean = SignedRegistryVerifier::verify,
) {
    private val log = logger<OfficialCatalogFetcher>()

    /**
     * Returns the official `registry.json` as a JSON object, or null when no valid copy exists. Never throws.
     *
     * With [forceNetwork] true, the network is tried first and the cached copy is the fallback.
     * With false, a valid cached copy is used, and the network is tried only when there is none.
     * Blocking: never call this on the EDT.
     */
    fun latest(forceNetwork: Boolean): JsonObject? =
        if (forceNetwork) {
            guarded { fromNetwork() } ?: guarded { fromCache() }
        } else {
            guarded { fromCache() } ?: guarded { fromNetwork() }
        }

    companion object {
        const val URL = "https://resources.jetbrains.com/agentclientprotocol/registry.zip"

        private const val REGISTRY_JSON = "registry.json"
        private const val REGISTRY_JSON_ASC = "registry.json.asc"
        private const val KEYS_GPG = "keys.gpg"
        private const val TMP_FILE = "registry.zip.tmp"
        private const val MAX_ENTRY_BYTES = 10L * 1024 * 1024
        private const val BUFFER_BYTES = 8192
        private val REQUIRED_ENTRIES = setOf(REGISTRY_JSON, REGISTRY_JSON_ASC, KEYS_GPG)
    }

    /**
     * Runs [source]. Any exception or LinkageError is logged by class name only and treated as "no valid copy".
     * A LinkageError comes from a BouncyCastle class missing or clashing at runtime, typically from master().
     */
    private fun guarded(source: () -> JsonObject?): JsonObject? =
        try {
            source()
        } catch (e: Exception) {
            logUnavailable(e)
            null
        } catch (e: LinkageError) {
            logUnavailable(e)
            null
        }

    /** Logs why a copy is unavailable, by class name only. */
    private fun logUnavailable(e: Throwable) {
        log.warn("Official catalog unavailable: ${e.javaClass.name}")
    }

    /** Downloads and validates the zip. A valid copy is cached; an invalid one is dropped without writing. */
    private fun fromNetwork(): JsonObject? {
        val zip = try {
            download(URL)
        } catch (e: IOException) {
            log.info("Official catalog download failed: ${e.javaClass.name}")
            return null
        }
        val catalog = validate(zip) ?: return null
        writeCache(zip)
        return catalog
    }

    /** Re-validates the cached copy on every read. */
    private fun fromCache(): JsonObject? {
        if (!Files.isRegularFile(cacheFile)) return null
        return validate(Files.readAllBytes(cacheFile))
    }

    /** Returns the parsed `registry.json` when [zip] is a valid copy, or null otherwise. */
    private fun validate(zip: ByteArray): JsonObject? {
        val entries = readRequiredEntries(zip)
        if (entries == null) {
            log.warn("Official catalog copy rejected: a required entry is missing, repeated or too large")
            return null
        }
        val registryBytes = entries.getValue(REGISTRY_JSON)
        val signature = entries.getValue(REGISTRY_JSON_ASC)
        val keys = entries.getValue(KEYS_GPG)
        if (!verify(registryBytes, signature, keys, master())) {
            log.warn("Official catalog copy rejected: signature check failed")
            return null
        }
        val root = Json.parseToJsonElement(String(registryBytes, Charsets.UTF_8)) as? JsonObject
        if (root == null || root["agents"] !is JsonArray) {
            log.warn("Official catalog copy rejected: registry.json has no agents array")
            return null
        }
        return root
    }

    /**
     * Reads the three required entries by exact name. Returns null when one is missing, appears twice,
     * or is larger than [MAX_ENTRY_BYTES].
     */
    private fun readRequiredEntries(zip: ByteArray): Map<String, ByteArray>? {
        val found = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zip)).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                if (entry.name !in REQUIRED_ENTRIES) continue
                if (found.containsKey(entry.name)) return null
                found[entry.name] = readCapped(input) ?: return null
            }
        }
        return if (found.keys == REQUIRED_ENTRIES) found else null
    }

    /** Reads the current zip entry, or returns null when it is larger than [MAX_ENTRY_BYTES]. */
    private fun readCapped(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        var read = input.read(buffer)
        while (read >= 0) {
            total += read
            if (total > MAX_ENTRY_BYTES) return null
            out.write(buffer, 0, read)
            read = input.read(buffer)
        }
        return out.toByteArray()
    }

    /**
     * Writes [zip] to [cacheFile] atomically, through a temporary file beside it.
     * A failure is logged and does not change the catalog that was already validated.
     */
    private fun writeCache(zip: ByteArray) {
        try {
            val target = cacheFile.toAbsolutePath()
            val dir = checkNotNull(target.parent) { "cache file has no parent folder" }
            Files.createDirectories(dir)
            val tmp = dir.resolve(TMP_FILE)
            Files.write(tmp, zip)
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            log.warn("Official catalog copy not cached: ${e.javaClass.name}")
        }
    }
}

/**
 * Downloads [url] with the platform's HttpRequests API, with 30 s connect and read timeouts.
 * Throws IOException on failure. This is blocking network I/O: never call it on the EDT.
 */
internal fun downloadWithIde(url: String): ByteArray =
    HttpRequests.request(url).connectTimeout(30_000).readTimeout(30_000).readBytes(null)
