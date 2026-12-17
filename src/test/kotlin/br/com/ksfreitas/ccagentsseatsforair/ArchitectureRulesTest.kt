package br.com.ksfreitas.ccagentsseatsforair

import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.stream.Collectors

/**
 * Architecture rule: the plugin, shared and bridge sources must not use private or internal APIs.
 * The forbidden patterns are assembled at runtime, so this file never contains them as literals.
 * The test scans only the main source sets, so it never reads its own source.
 */
class ArchitectureRulesTest {
    @Test
    fun sourcesUseNoPrivateOrInternalApis() {
        val root = findProjectRoot()
        val files = SOURCE_DIRS.flatMap { relativeDir ->
            val dir = root.resolve(relativeDir)
            assertTrue("Required source directory does not exist: $relativeDir", Files.isDirectory(dir))
            val kotlinFiles = kotlinFilesUnder(dir)
            assertTrue("Required source directory has no .kt files: $relativeDir", kotlinFiles.isNotEmpty())
            kotlinFiles
        }

        val hits = mutableListOf<String>()
        for (file in files) {
            val relativePath = root.relativize(file).toString().replace('\\', '/')
            val lines = Files.readAllLines(file, Charsets.UTF_8)
            lines.forEachIndexed { index, line ->
                // Every forbidden pattern is checked against each line; hits are reported as path:line: pattern.
                for ((label, regex) in FORBIDDEN_PATTERNS) {
                    if (regex.containsMatchIn(line)) hits.add("$relativePath:${index + 1}: $label")
                }
            }
        }
        assertTrue("Forbidden API usages found:\n" + hits.joinToString("\n"), hits.isEmpty())
    }

    /** Only the owner file may name the Air Registry keys; hits are reported as path:line, like the rule above. */
    @Test
    fun registryKeysAppearOnlyInTheOwnerFile() {
        val root = findProjectRoot()
        val files = SOURCE_DIRS.flatMap { relativeDir -> kotlinFilesUnder(root.resolve(relativeDir)) }

        val hits = mutableListOf<String>()
        for (file in files) {
            val relativePath = root.relativize(file).toString().replace('\\', '/')
            if (relativePath == REGISTRY_KEY_OWNER) continue
            val lines = Files.readAllLines(file, Charsets.UTF_8)
            lines.forEachIndexed { index, line ->
                if (line.contains(REGISTRY_KEY_PREFIX)) hits.add("$relativePath:${index + 1}: $REGISTRY_KEY_PREFIX")
            }
        }
        assertTrue("Air Registry keys used outside $REGISTRY_KEY_OWNER:\n" + hits.joinToString("\n"), hits.isEmpty())
    }

    /** Only the prompt input owner may name Air's internal packages; hits are reported as path:line, like the registry rule. */
    @Test
    fun airPackageAppearsOnlyInThePromptInputOwnerFile() {
        val root = findProjectRoot()
        val files = SOURCE_DIRS.flatMap { relativeDir -> kotlinFilesUnder(root.resolve(relativeDir)) }

        val hits = mutableListOf<String>()
        for (file in files) {
            val relativePath = root.relativize(file).toString().replace('\\', '/')
            if (relativePath == AIR_PROMPT_OWNER) continue
            val lines = Files.readAllLines(file, Charsets.UTF_8)
            lines.forEachIndexed { index, line ->
                if (line.contains(AIR_PACKAGE_PREFIX)) hits.add("$relativePath:${index + 1}: $AIR_PACKAGE_PREFIX")
            }
        }
        assertTrue("Air internals used outside $AIR_PROMPT_OWNER:\n" + hits.joinToString("\n"), hits.isEmpty())
    }

    /** Walks up from the working directory until the directory that holds src/main/kotlin is found. */
    private fun findProjectRoot(): Path {
        val start = Paths.get("").toAbsolutePath()
        var dir: Path? = start
        while (dir != null) {
            if (Files.isDirectory(dir.resolve("src/main/kotlin"))) return dir
            dir = dir.parent
        }
        throw AssertionError("src/main/kotlin not found from $start or any of its parent directories")
    }

    /** All *.kt files under [dir], sorted by path. */
    private fun kotlinFilesUnder(dir: Path): List<Path> {
        val all: List<Path> = Files.walk(dir).use { stream ->
            stream
                .filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".kt") }
                .collect(Collectors.toList())
        }
        return all.sortedBy { it.toString() }
    }

    private companion object {
        val SOURCE_DIRS = listOf("src/main/kotlin", "shared/src/main/kotlin", "bridge/src/main/kotlin")

        // The accessible-flag check is a regex, so whitespace around the equals sign is tolerated.
        // Assembled from pieces so that no forbidden fragment appears as a plain literal in this file.
        const val ACCESSIBLE_FLAG_SOURCE = "isAccessible" + "\\s*=\\s*" + "true"

        // Built from pieces at runtime so that no forbidden fragment appears as a plain literal in this file.
        // Each entry pairs the text reported on a hit with the regex that detects it.
        val FORBIDDEN_PATTERNS: List<Pair<String, Regex>> = listOf(
            literal("sun.misc." + "Unsafe"),
            literal("set" + "Accessible"),
            literal("try" + "SetAccessible"),
            literal("PluginManager" + "Core.getPlugin"),
            literal("PluginManager." + "getPluginByClass"),
            literal("getDeclared" + "Method"),
            literal("getDeclared" + "Field"),
            literal("getDeclared" + "Constructor"),
            ACCESSIBLE_FLAG_SOURCE to Regex(ACCESSIBLE_FLAG_SOURCE),
        )

        // The only main-source file allowed to name the Air Registry keys, as a project-relative path with forward slashes.
        const val REGISTRY_KEY_OWNER = "src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/catalog/AirRegistryKey.kt"

        // Assembled from pieces at runtime so that the key prefix never appears as a plain literal in this file.
        const val REGISTRY_KEY_PREFIX = "air.acp." + "registry"

        // The only main-source file allowed to name Air's internal packages, as a project-relative path with forward slashes.
        const val AIR_PROMPT_OWNER = "src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/air/AirPromptInput.kt"

        // Assembled from pieces at runtime so that the package prefix never appears as a plain literal in this file.
        const val AIR_PACKAGE_PREFIX = "com.intellij" + ".air."

        /** A plain-text fragment, matched literally. */
        fun literal(text: String): Pair<String, Regex> = text to Regex(Regex.escape(text))
    }
}
