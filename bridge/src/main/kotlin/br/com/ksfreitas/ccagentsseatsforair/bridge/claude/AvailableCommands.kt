package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Result of [AvailableCommands.build]: the session/update payload and the names marked as skills. */
data class CommandList(val update: JsonObject, val skillNames: Set<String>)

/** Turns claude's commands into the ACP available_commands_update that JetBrains Air shows, and rewrites skill references. */
object AvailableCommands {
    /** A "$name" token at the start of the text or after whitespace. Names use the characters of skill names. */
    private val SKILL_REFERENCE = Regex("""(^|\s)\$([A-Za-z0-9][A-Za-z0-9._:-]*)""")

    /**
     * Builds the available_commands_update payload from claude's commands; entries without a name and repeated names
     * are skipped. A command that is a skill on disk gets the skill marker in _meta, which makes Air show it as a skill
     * (also under "/"). [CommandList.skillNames] lists the skill names, whose "$name" references are rewritten to "/name".
     */
    fun build(commands: JsonArray, catalog: SkillCatalog): CommandList {
        val entries = mutableListOf<JsonObject>()
        val skillNames = mutableSetOf<String>()
        val seen = mutableSetOf<String>()
        for (element in commands) {
            val command = element as? JsonObject ?: continue
            val name = command.string("name")?.trim()?.removePrefix("/")?.trim()
            if (name.isNullOrBlank()) continue
            if (!seen.add(name)) continue
            val description = command.string("description") ?: ""
            val hint = command.string("argumentHint")?.takeIf { it.isNotBlank() }
            val skillPath = catalog.skillPath(name)
            if (skillPath != null) skillNames += name
            entries += commandEntry(name, description, hint, skillPath?.toString())
        }
        val update = buildJsonObject {
            put("sessionUpdate", "available_commands_update")
            put("availableCommands", JsonArray(entries))
        }
        return CommandList(update, skillNames)
    }

    /** Rewrites each "$name" token (at the start of the text or after whitespace) whose name is in [skillNames] to "/name". Other text is unchanged. */
    fun rewriteSkillReferences(text: String, skillNames: Set<String>): String =
        SKILL_REFERENCE.replace(text) { match ->
            val name = match.groupValues[2]
            if (name in skillNames) "${match.groupValues[1]}/$name" else match.value
        }

    /** One ACP entry. A non-null [skillPath] marks it as a skill for Air; a non-null [hint] becomes input.hint. */
    private fun commandEntry(name: String, description: String, hint: String?, skillPath: String?): JsonObject =
        buildJsonObject {
            put("name", name)
            put("description", description)
            if (hint != null) {
                put("input", buildJsonObject { put("hint", hint) })
            }
            if (skillPath != null) {
                put(
                    "_meta",
                    buildJsonObject {
                        put(
                            "jetbrains",
                            buildJsonObject {
                                put(
                                    "air",
                                    buildJsonObject {
                                        put("kind", "skill")
                                        put("skillPath", skillPath)
                                    },
                                )
                            },
                        )
                    },
                )
            }
        }

    /** String value of a member, or null when it is missing or not a JSON string. */
    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
}
