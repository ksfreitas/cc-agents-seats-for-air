package br.com.ksfreitas.ccagentsseatsforair

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Properties

/**
 * Every message key used in the plugin code or in plugin.xml must exist in both plugin bundles.
 * Keys are found by scanning src/main/kotlin and plugin.xml under the project directory, which
 * Gradle uses as the test working directory.
 */
class BundleKeysInCodeTest {
    private val projectDir = File(System.getProperty("user.dir"))

    @Test
    fun everyKeyUsedInCodeExistsInBothBundles() {
        val used = LinkedHashMap<String, String>()
        for ((key, where) in keysInKotlinSources() + keysInPluginXml()) {
            used.putIfAbsent(key, where)
        }
        assertTrue("No message keys were found under $projectDir", used.isNotEmpty())

        val english = bundleKeys("CcAgentsSeatsForAirBundle.properties")
        val portuguese = bundleKeys("CcAgentsSeatsForAirBundle_pt_BR.properties")
        val problems = mutableListOf<String>()
        for ((key, where) in used.toSortedMap()) {
            if (key !in english) problems.add("$key ($where) is missing in CcAgentsSeatsForAirBundle.properties")
            if (key !in portuguese) problems.add("$key ($where) is missing in CcAgentsSeatsForAirBundle_pt_BR.properties")
        }
        assertTrue("Message keys missing from a bundle:\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    /** Literal keys of CcAgentsSeatsForAirBundle.message / lazyMessage calls, each with its file and line. */
    private fun keysInKotlinSources(): List<Pair<String, String>> {
        val sources = File(projectDir, "src/main/kotlin")
        assertTrue("Source directory not found: $sources", sources.isDirectory)
        val found = mutableListOf<Pair<String, String>>()
        sources.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.path }
            .forEach { file ->
                val text = file.readText(Charsets.UTF_8)
                val matches = QUALIFIED_CALL.findAll(text).toList() +
                    if (text.contains("CcAgentsSeatsForAirBundle")) UNQUALIFIED_CALL.findAll(text).toList() else emptyList()
                for (match in matches) {
                    val location = "${file.relativeTo(projectDir).invariantSeparatorsPath}:${lineOf(text, match.range.first)}"
                    found.add(match.groupValues[1] to location)
                }
            }
        return found
    }

    /** Keys of key="..." attributes in plugin.xml, each with its line. */
    private fun keysInPluginXml(): List<Pair<String, String>> {
        val file = File(projectDir, "src/main/resources/META-INF/plugin.xml")
        assertTrue("plugin.xml not found: $file", file.isFile)
        val text = file.readText(Charsets.UTF_8)
        return PLUGIN_XML_KEY.findAll(text).map { match ->
            match.groupValues[1] to "plugin.xml:${lineOf(text, match.range.first)}"
        }.toList()
    }

    /** Keys of one bundle file under src/main/resources/messages. */
    private fun bundleKeys(name: String): Set<String> {
        val file = File(projectDir, "src/main/resources/messages/$name")
        assertTrue("Bundle not found: $file", file.isFile)
        val properties = Properties()
        file.reader(Charsets.UTF_8).use { properties.load(it) }
        return properties.stringPropertyNames()
    }

    private fun lineOf(text: String, index: Int): Int = text.substring(0, index).count { it == '\n' } + 1

    private companion object {
        /** CcAgentsSeatsForAirBundle.message("key") or CcAgentsSeatsForAirBundle.lazyMessage("key"), possibly split over lines. */
        val QUALIFIED_CALL = Regex("CcAgentsSeatsForAirBundle\\.(?:message|lazyMessage)\\s*\\(\\s*\"([^\"\\\\]+)\"")

        /** Unqualified message("key") or lazyMessage("key") calls; only scanned in files that mention CcAgentsSeatsForAirBundle. */
        val UNQUALIFIED_CALL = Regex("(?<![\\w.])(?:message|lazyMessage)\\s*\\(\\s*\"([^\"\\\\]+)\"")

        /** key="..." attributes in plugin.xml. */
        val PLUGIN_XML_KEY = Regex("\\bkey=\"([^\"]+)\"")
    }
}
