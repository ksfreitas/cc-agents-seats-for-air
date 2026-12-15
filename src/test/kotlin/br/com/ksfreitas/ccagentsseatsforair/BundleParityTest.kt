package br.com.ksfreitas.ccagentsseatsforair

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStreamReader
import java.util.Properties

/**
 * Keeps the English and Portuguese (Brazil) message bundles in step:
 * same keys, same placeholders, no blank values and no ASCII apostrophes.
 */
class BundleParityTest {
    private val english = loadBundle(ENGLISH)
    private val portuguese = loadBundle(PORTUGUESE_BRAZIL)

    @Test
    fun sameKeys() {
        val missingInPortuguese = english.keys - portuguese.keys
        val missingInEnglish = portuguese.keys - english.keys
        assertTrue(
            "Keys missing in $PORTUGUESE_BRAZIL: $missingInPortuguese; " +
                "keys missing in $ENGLISH: $missingInEnglish",
            missingInPortuguese.isEmpty() && missingInEnglish.isEmpty(),
        )
    }

    @Test
    fun samePlaceholders() {
        // Keys missing from one side are reported by sameKeys, so only shared keys are compared here.
        val mismatches = english.keys
            .filter { it in portuguese }
            .mapNotNull { key ->
                val inEnglish = placeholders(english.getValue(key))
                val inPortuguese = placeholders(portuguese.getValue(key))
                if (inEnglish == inPortuguese) null else "$key: $inEnglish vs $inPortuguese"
            }
        assertTrue("Placeholders differ:\n" + mismatches.joinToString("\n"), mismatches.isEmpty())
    }

    @Test
    fun noEmptyValues() {
        val emptyEnglish = english.filterValues { it.isBlank() }.keys
        val emptyPortuguese = portuguese.filterValues { it.isBlank() }.keys
        assertTrue("Blank values in $ENGLISH: $emptyEnglish", emptyEnglish.isEmpty())
        assertTrue("Blank values in $PORTUGUESE_BRAZIL: $emptyPortuguese", emptyPortuguese.isEmpty())
    }

    @Test
    fun noAsciiApostrophe() {
        val offendingEnglish = english.filterValues { it.contains(APOSTROPHE) }.keys
        val offendingPortuguese = portuguese.filterValues { it.contains(APOSTROPHE) }.keys
        assertTrue("ASCII apostrophe in $ENGLISH: $offendingEnglish", offendingEnglish.isEmpty())
        assertTrue(
            "ASCII apostrophe in $PORTUGUESE_BRAZIL: $offendingPortuguese",
            offendingPortuguese.isEmpty(),
        )
    }

    private fun placeholders(value: String): Set<String> =
        PLACEHOLDER.findAll(value).map { it.value }.toSet()

    private fun loadBundle(resource: String): Map<String, String> {
        val stream = BundleParityTest::class.java.classLoader.getResourceAsStream(resource)
            ?: throw AssertionError("Bundle not found on the classpath: $resource")
        val properties = Properties()
        stream.use { properties.load(InputStreamReader(it, Charsets.UTF_8)) }
        return properties.stringPropertyNames().associateWith { properties.getProperty(it) }
    }

    private companion object {
        const val ENGLISH = "messages/CcAgentsSeatsForAirBundle.properties"
        const val PORTUGUESE_BRAZIL = "messages/CcAgentsSeatsForAirBundle_pt_BR.properties"
        const val APOSTROPHE = '\''
        val PLACEHOLDER = Regex("""\{\d+\}""")
    }
}
