package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import java.nio.file.Files
import java.nio.file.Path
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class SkillCatalogTest {

    @TempDir
    lateinit var tmp: Path

    @Test
    fun userSkillIsFound() {
        val skill = writeSkill(userDir().resolve("skills"), "ks-codereview")
        assertEquals(skill, catalog().skillPath("ks-codereview"))
    }

    @Test
    fun projectSkillWinsOverUserSkill() {
        writeSkill(userDir().resolve("skills"), "ks-codereview")
        val project = writeSkill(projectDir().resolve(".claude").resolve("skills"), "ks-codereview")
        assertEquals(project, catalog().skillPath("ks-codereview"))
    }

    @Test
    fun pluginSkillIsFoundThroughInstalledPlugins() {
        val installPath = tmp.resolve("cache").resolve("codeadvisor-dev").resolve("0.5.0")
        val skill = writeSkill(installPath.resolve("skills"), "implement")
        writeInstalledPlugins("codeadvisor-dev@ksfreitas-codeadvisor-skills", installPath)
        assertEquals(skill, catalog().skillPath("codeadvisor-dev:implement"))
    }

    @Test
    fun unknownNameIsNull() {
        writeSkill(userDir().resolve("skills"), "ks-codereview")
        assertNull(catalog().skillPath("ks-unknown"))
    }

    @Test
    fun parentDirectoryNameIsNull() {
        // The file exists where "../x" would lead, so only the name check can reject the lookup.
        val file = userDir().resolve("x").resolve("SKILL.md")
        Files.createDirectories(file.parent)
        Files.writeString(file, "")
        assertNull(catalog().skillPath("../x"))
    }

    @Test
    fun pluginMissingFromRegistryIsNull() {
        writeInstalledPlugins("other-plugin@ksfreitas-codeadvisor-skills", tmp.resolve("cache").resolve("other"))
        assertNull(catalog().skillPath("codeadvisor-dev:implement"))
    }

    private fun userDir(): Path = tmp.resolve("claude")

    private fun projectDir(): Path = tmp.resolve("project")

    private fun catalog(): SkillCatalog = SkillCatalog(userDir(), projectDir())

    /** Writes `<dir>/<name>/SKILL.md` and returns its absolute, normalized path. */
    private fun writeSkill(dir: Path, name: String): Path {
        val file = dir.resolve(name).resolve("SKILL.md")
        Files.createDirectories(file.parent)
        Files.writeString(file, "---\nname: $name\n---\n")
        return file.toAbsolutePath().normalize()
    }

    /** Writes the plugin registry with one install entry for [key]. */
    private fun writeInstalledPlugins(key: String, installPath: Path) {
        val registry = buildJsonObject {
            put("version", 2)
            put(
                "plugins",
                buildJsonObject {
                    put(
                        key,
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("scope", "user")
                                    put("installPath", installPath.toString())
                                },
                            )
                        },
                    )
                },
            )
        }
        val file = userDir().resolve("plugins").resolve("installed_plugins.json")
        Files.createDirectories(file.parent)
        Files.writeString(file, registry.toString())
    }
}
