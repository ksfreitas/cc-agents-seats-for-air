package br.com.ksfreitas.ccagentsseatsforair.catalog

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.time.LocalDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Builds the minimal agent archive served to the catalog. The output is
 * deterministic: one entry, a fixed 1980-01-01 date, DEFLATED compression, and
 * no archive comment or extra fields, so the same text always yields the same
 * bytes and the same sha256.
 */
object AgentArchive {
    private const val ENTRY_NAME = "README.txt"

    /** Returns a zip whose only entry is `README.txt` with the given text in UTF-8. */
    fun build(readme: String): ByteArray {
        val buffer = ByteArrayOutputStream()
        ZipOutputStream(buffer, Charsets.UTF_8).use { zip ->
            val entry = ZipEntry(ENTRY_NAME)
            entry.method = ZipEntry.DEFLATED
            entry.setTimeLocal(LocalDateTime.of(1980, 1, 1, 0, 0))
            zip.putNextEntry(entry)
            zip.write(readme.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return buffer.toByteArray()
    }

    /** Returns the lowercase 64-character hex SHA-256 of the given bytes. */
    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
