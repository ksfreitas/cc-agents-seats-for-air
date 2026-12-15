package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import java.nio.file.Files
import java.nio.file.Path
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class AvailableCommandsTest {

    @TempDir
    lateinit var tmp: Path

    @Test
    fun skillIsSentAsOneEntryWithSkillMarker() {
        val skill = writeUserSkill()
        val result = build(command("ks-codereview", "Review code"))
        val entry = entries(result).single()
        assertEquals("ks-codereview", entry.str("name"))
        assertEquals("Review code", entry.str("description"))
        val air = air(entry)
        assertEquals("skill", air.str("kind"))
        assertEquals(skill.toString(), air.str("skillPath"))
        assertEquals(setOf("ks-codereview"), result.skillNames)
    }

    @Test
    fun repeatedCommandNameIsSentOnce() {
        val result = build(command("compact", "Compact the conversation"), command("compact", "Compact again"))
        val entry = entries(result).single()
        assertEquals("compact", entry.str("name"))
        assertEquals("Compact the conversation", entry.str("description"))
    }

    @Test
    fun payloadIsAvailableCommandsUpdate() {
        val result = build(command("compact", "Compact the conversation"))
        assertEquals("available_commands_update", result.update.str("sessionUpdate"))
    }

    @Test
    fun plainCommandHasNoMetaAndIsNotASkill() {
        val result = build(command("compact", "Compact the conversation"))
        assertFalse(entries(result).single().containsKey("_meta"))
        assertTrue(result.skillNames.isEmpty())
    }

    @Test
    fun argumentHintBecomesInputHint() {
        val entry = entries(build(command("compact", "Compact", hint = "[instructions]"))).single()
        assertEquals("[instructions]", entry.getValue("input").jsonObject.str("hint"))
    }

    @Test
    fun blankHintIsOmitted() {
        val entry = entries(build(command("compact", "Compact", hint = "   "))).single()
        assertFalse(entry.containsKey("input"))
    }

    @Test
    fun leadingSlashIsStrippedFromName() {
        val entry = entries(build(command("/compact", "Compact"))).single()
        assertEquals("compact", entry.str("name"))
    }

    @Test
    fun entryWithoutNameIsSkipped() {
        val nameless = buildJsonObject { put("description", "no name") }
        val result = build(nameless, command("compact", "Compact"))
        assertEquals(listOf("compact"), entries(result).map { it.str("name") })
    }

    @Test
    fun skillReferenceAtStartIsRewritten() {
        assertEquals(
            "/ks-codereview now",
            AvailableCommands.rewriteSkillReferences($$"$ks-codereview now", setOf("ks-codereview")),
        )
    }

    @Test
    fun skillReferenceAfterSpaceIsRewritten() {
        assertEquals(
            "please /ks-codereview",
            AvailableCommands.rewriteSkillReferences($$"please $ks-codereview", setOf("ks-codereview")),
        )
    }

    @Test
    fun skillReferenceInsideWordIsNotRewritten() {
        assertEquals($$"a$x", AvailableCommands.rewriteSkillReferences($$"a$x", setOf("x")))
    }

    @Test
    fun unknownReferencesAreUntouched() {
        assertEquals(
            $$"$unknown and /ks-codereview",
            AvailableCommands.rewriteSkillReferences($$"$unknown and $ks-codereview", setOf("ks-codereview")),
        )
    }

    private fun catalog(): SkillCatalog = SkillCatalog(tmp.resolve("claude"), tmp.resolve("project"))

    private fun build(vararg commands: JsonObject): CommandList =
        AvailableCommands.build(JsonArray(commands.toList()), catalog())

    private fun entries(result: CommandList): List<JsonObject> =
        result.update.getValue("availableCommands").jsonArray.map { it.jsonObject }

    private fun air(entry: JsonObject): JsonObject =
        entry.getValue("_meta").jsonObject
            .getValue("jetbrains").jsonObject
            .getValue("air").jsonObject

    private fun JsonObject.str(key: String): String = getValue(key).jsonPrimitive.content

    private fun command(name: String, description: String, hint: String? = null): JsonObject = buildJsonObject {
        put("name", name)
        put("description", description)
        if (hint != null) put("argumentHint", hint)
    }

    /** Writes `<claude>/skills/ks-codereview/SKILL.md` and returns its absolute, normalized path. */
    private fun writeUserSkill(): Path {
        val file = tmp.resolve("claude").resolve("skills").resolve("ks-codereview").resolve("SKILL.md")
        Files.createDirectories(file.parent)
        Files.writeString(file, "---\nname: ks-codereview\n---\n")
        return file.toAbsolutePath().normalize()
    }
}
