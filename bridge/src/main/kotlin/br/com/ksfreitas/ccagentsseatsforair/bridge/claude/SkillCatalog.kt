package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val SKILL_FILE = "SKILL.md"
private const val REGISTRY_FILE = "installed_plugins.json"

/** Finds the SKILL.md behind a claude command name. [claudeDir] is the profile's config dir (or ~/.claude), [cwd] the project. */
class SkillCatalog(private val claudeDir: Path, private val cwd: Path) {

    /** Absolute path of the SKILL.md for [name], or null when it is not a skill on disk. */
    fun skillPath(name: String): Path? {
        if (!isSafeName(name)) return null
        return try {
            val colon = name.indexOf(':')
            if (colon >= 0) {
                pluginSkill(name.substring(0, colon), name.substring(colon + 1))
            } else {
                projectOrUserSkill(name)
            }
        } catch (_: InvalidPathException) {
            null
        }
    }

    /** Project skill first, then the profile's user skill. Only the file's existence is checked. */
    private fun projectOrUserSkill(name: String): Path? =
        listOf(
            cwd.resolve(".claude").resolve("skills").resolve(name).resolve(SKILL_FILE),
            claudeDir.resolve("skills").resolve(name).resolve(SKILL_FILE),
        ).map { it.toAbsolutePath().normalize() }
            .firstOrNull { Files.isRegularFile(it) }

    /** SKILL.md of [skill] in the first installed copy of [plugin] that has one. */
    private fun pluginSkill(plugin: String, skill: String): Path? {
        if (plugin.isBlank() || skill.isBlank()) return null
        val plugins = readRegistry()?.get("plugins") as? JsonObject ?: return null
        for ((key, installs) in plugins) {
            if (key.substringBefore('@') != plugin) continue
            for (install in installs as? JsonArray ?: continue) {
                val installPath = (install as? JsonObject)?.string("installPath") ?: continue
                val file = Path.of(installPath).resolve("skills").resolve(skill).resolve(SKILL_FILE)
                    .toAbsolutePath()
                    .normalize()
                if (Files.isRegularFile(file)) return file
            }
        }
        return null
    }

    /** Parsed installed_plugins.json, or null when it is missing, unreadable or not a JSON object. */
    private fun readRegistry(): JsonObject? {
        val registry = claudeDir.resolve("plugins").resolve(REGISTRY_FILE)
        if (!Files.isRegularFile(registry)) return null
        return try {
            Json.parseToJsonElement(Files.readString(registry)) as? JsonObject
        } catch (_: IOException) {
            null
        } catch (_: SerializationException) {
            null
        }
    }

    /** Rejects blank names and names that could leave the skill directories. */
    private fun isSafeName(name: String): Boolean =
        name.isNotBlank() && '/' !in name && '\\' !in name && ".." !in name

    /** String value of a member, or null when it is missing or not a JSON string. */
    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
}
