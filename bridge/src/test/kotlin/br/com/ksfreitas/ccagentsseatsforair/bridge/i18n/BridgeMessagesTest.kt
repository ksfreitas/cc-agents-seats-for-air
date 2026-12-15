package br.com.ksfreitas.ccagentsseatsforair.bridge.i18n

import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.Properties
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Keeps the English and Portuguese bundles in step and checks locale resolution. */
class BridgeMessagesTest {

    private val english = loadBundle("/i18n/bridge.properties")
    private val portuguese = loadBundle("/i18n/bridge_pt_BR.properties")

    @Test
    fun `both bundles define exactly the same keys`() {
        val onlyInEnglish = english.stringPropertyNames() - portuguese.stringPropertyNames()
        val onlyInPortuguese = portuguese.stringPropertyNames() - english.stringPropertyNames()
        assertEquals(emptySet<String>(), onlyInEnglish, "keys missing from bridge_pt_BR.properties")
        assertEquals(emptySet<String>(), onlyInPortuguese, "keys missing from bridge.properties")
    }

    @Test
    fun `placeholders match in both bundles`() {
        for (key in english.stringPropertyNames()) {
            // A key missing from the Portuguese bundle is reported by the key-set test.
            val pt = portuguese.getProperty(key) ?: continue
            assertEquals(
                placeholders(english.getProperty(key)),
                placeholders(pt),
                "placeholders differ for $key"
            )
        }
    }

    @Test
    fun `no value is empty`() {
        for (bundle in listOf(english, portuguese)) {
            for (key in bundle.stringPropertyNames()) {
                assertTrue(bundle.getProperty(key).isNotBlank(), "empty value for $key")
            }
        }
    }

    @Test
    fun `pt-BR and pt resolve to Portuguese`() {
        assertEquals("Recusar", BridgeMessages("pt-BR").get("perm.reject"))
        assertEquals("Recusar", BridgeMessages("pt").get("perm.reject"))
    }

    @Test
    fun `pt-PT resolves to Portuguese`() {
        assertEquals("Recusar", BridgeMessages("pt-PT").get("perm.reject"))
    }

    @Test
    fun `en and unknown locales resolve to English`() {
        assertEquals("Reject", BridgeMessages("en").get("perm.reject"))
        assertEquals("Reject", BridgeMessages("de-DE").get("perm.reject"))
    }

    @Test
    fun `arguments are substituted and quoted`() {
        val message = BridgeMessages("en").get("profile.notConnected", "Work")
        assertTrue(message.contains("\"Work\""), message)
    }

    @Test
    fun `unknown key returns the key`() {
        assertEquals("no.such.key", BridgeMessages("en").get("no.such.key"))
    }

    private fun loadBundle(resource: String): Properties {
        val stream = checkNotNull(javaClass.getResourceAsStream(resource)) {
            "missing test resource $resource"
        }
        return Properties().apply {
            stream.use { load(InputStreamReader(it, StandardCharsets.UTF_8)) }
        }
    }

    private fun placeholders(value: String): Set<String> =
        PLACEHOLDER.findAll(value).map { it.value }.toSet()

    private companion object {
        val PLACEHOLDER = Regex("""\{\d+\}""")
    }
}
