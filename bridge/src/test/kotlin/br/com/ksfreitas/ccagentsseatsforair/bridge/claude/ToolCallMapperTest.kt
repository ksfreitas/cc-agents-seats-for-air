package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import br.com.ksfreitas.ccagentsseatsforair.bridge.i18n.BridgeMessages
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

private const val TOOL_USE_ID = "toolu_01"

class ToolCallMapperTest {

    @TempDir
    lateinit var cwd: Path

    private val messages = BridgeMessages("en")

    private fun mapper() = ToolCallMapper(cwd, messages)

    private fun toolCall(name: String, input: JsonObject): JsonObject =
        requireNotNull(mapper().map(TOOL_USE_ID, name, input).toolCall) { "no tool_call for $name" }

    private fun JsonObject.str(key: String): String = getValue(key).jsonPrimitive.content

    private fun JsonObject.paths(): List<String> =
        getValue("locations").jsonArray.map { it.jsonObject.str("path") }

    private fun JsonObject.blocks(): List<JsonObject> =
        getValue("content").jsonArray.map { it.jsonObject }

    @Test
    fun readMapsToReadKindWithLocation() {
        val file = cwd.resolve("src/Main.kt").toString()
        val input = buildJsonObject { put("file_path", file) }

        val tc = toolCall("Read", input)

        assertEquals("tool_call", tc.str("sessionUpdate"))
        assertEquals(TOOL_USE_ID, tc.str("toolCallId"))
        assertEquals("pending", tc.str("status"))
        assertEquals("read", tc.str("kind"))
        assertEquals("Read src/Main.kt", tc.str("title"))
        assertEquals(listOf(file), tc.paths())
        assertFalse(tc.containsKey("content"))
        assertEquals(input, tc.getValue("rawInput"))
    }

    @Test
    fun editMapsToSingleDiffAndLocation() {
        val file = cwd.resolve("a.txt").toString()

        val tc = toolCall("Edit", buildJsonObject {
            put("file_path", file)
            put("old_string", "old")
            put("new_string", "new")
        })

        assertEquals("edit", tc.str("kind"))
        assertEquals("Edit a.txt", tc.str("title"))
        val diff = tc.blocks().single()
        assertEquals("diff", diff.str("type"))
        assertEquals(file, diff.str("path"))
        assertEquals("old", diff.str("oldText"))
        assertEquals("new", diff.str("newText"))
        assertEquals(listOf(file), tc.paths())
    }

    @Test
    fun multiEditMapsOneDiffPerEdit() {
        val file = cwd.resolve("b.txt").toString()

        val tc = toolCall("MultiEdit", buildJsonObject {
            put("file_path", file)
            put("edits", buildJsonArray {
                add(buildJsonObject {
                    put("old_string", "a")
                    put("new_string", "b")
                })
                add(buildJsonObject {
                    put("old_string", "c")
                    put("new_string", "d")
                })
            })
        })

        assertEquals("edit", tc.str("kind"))
        assertEquals("Edit b.txt", tc.str("title"))
        val diffs = tc.blocks()
        assertEquals(2, diffs.size)
        assertEquals(listOf("a", "c"), diffs.map { it.str("oldText") })
        assertEquals(listOf("b", "d"), diffs.map { it.str("newText") })
        assertTrue(diffs.all { it.str("path") == file })
        assertEquals(listOf(file), tc.paths())
    }

    @Test
    fun writeToExistingFileUsesCurrentContentAsOldText() {
        val file = cwd.resolve("notes.txt")
        Files.writeString(file, "before")

        val tc = toolCall("Write", buildJsonObject {
            put("file_path", file.toString())
            put("content", "after")
        })

        assertEquals("edit", tc.str("kind"))
        assertEquals("Write notes.txt", tc.str("title"))
        val diff = tc.blocks().single()
        assertEquals("before", diff.str("oldText"))
        assertEquals("after", diff.str("newText"))
    }

    @Test
    fun writeToNewFileHasNullOldText() {
        val file = cwd.resolve("new.txt")

        val tc = toolCall("Write", buildJsonObject {
            put("file_path", file.toString())
            put("content", "hello")
        })

        assertEquals("Write new.txt", tc.str("title"))
        val diff = tc.blocks().single()
        assertEquals(JsonNull, diff.getValue("oldText"))
        assertEquals("hello", diff.str("newText"))
    }

    @Test
    fun writeToFileOfOneMegabyteOrMoreHasNullOldText() {
        val file = cwd.resolve("big.txt")
        Files.writeString(file, "a".repeat(1_000_000))

        val tc = toolCall("Write", buildJsonObject {
            put("file_path", file.toString())
            put("content", "small")
        })

        val diff = tc.blocks().single()
        assertEquals(JsonNull, diff.getValue("oldText"))
        assertEquals("small", diff.str("newText"))
    }

    @Test
    fun writeToCredentialsFileNeverReadsOldContent() {
        val file = cwd.resolve(".credentials.json")
        Files.writeString(file, "secret")

        val tc = toolCall("Write", buildJsonObject {
            put("file_path", file.toString())
            put("content", "new")
        })

        val diff = tc.blocks().single()
        assertEquals(JsonNull, diff.getValue("oldText"))
        assertFalse(tc.toString().contains("secret"))
    }

    @Test
    fun writeToClaudeStateFileNeverReadsOldContent() {
        val file = cwd.resolve(".claude.json")
        Files.writeString(file, "state-secret")

        val tc = toolCall("Write", buildJsonObject {
            put("file_path", file.toString())
            put("content", "new")
        })

        val diff = tc.blocks().single()
        assertEquals(JsonNull, diff.getValue("oldText"))
        assertFalse(tc.toString().contains("state-secret"))
    }

    @Test
    fun writeToSymlinkPointingAtClaudeStateFileInsideCwdNeverReadsIt() {
        Files.writeString(cwd.resolve(".claude.json"), "state-secret")
        try {
            Files.createSymbolicLink(cwd.resolve("notes.txt"), cwd.resolve(".claude.json"))
        } catch (_: IOException) {
            Assumptions.assumeTrue(false, "symbolic links are not available")
        } catch (_: UnsupportedOperationException) {
            Assumptions.assumeTrue(false, "symbolic links are not supported")
        } catch (_: SecurityException) {
            Assumptions.assumeTrue(false, "symbolic links are not permitted")
        }

        val tc = toolCall("Write", buildJsonObject {
            put("file_path", "notes.txt")
            put("content", "new")
        })

        val diff = tc.blocks().single()
        assertEquals(JsonNull, diff.getValue("oldText"))
        assertFalse(tc.toString().contains("state-secret"))
    }

    @Test
    fun writeToSymlinkPointingAtCredentialsNeverReadsIt(@TempDir otherDir: Path) {
        val credentials = otherDir.resolve(".credentials.json")
        Files.writeString(credentials, "secret")
        try {
            Files.createSymbolicLink(cwd.resolve("notes.txt"), credentials)
        } catch (_: IOException) {
            Assumptions.assumeTrue(false, "symbolic links are not available")
        } catch (_: UnsupportedOperationException) {
            Assumptions.assumeTrue(false, "symbolic links are not supported")
        } catch (_: SecurityException) {
            Assumptions.assumeTrue(false, "symbolic links are not permitted")
        }

        val tc = toolCall("Write", buildJsonObject {
            put("file_path", "notes.txt")
            put("content", "new")
        })

        val diff = tc.blocks().single()
        assertEquals(JsonNull, diff.getValue("oldText"))
        assertFalse(tc.toString().contains("secret"))
    }

    @Test
    fun writeToFileOutsideCwdNeverReadsOldContent(@TempDir otherDir: Path) {
        val outside = otherDir.resolve("outside.txt")
        Files.writeString(outside, "outside secret")

        val tc = toolCall("Write", buildJsonObject {
            put("file_path", outside.toString())
            put("content", "new")
        })

        val diff = tc.blocks().single()
        assertEquals(JsonNull, diff.getValue("oldText"))
        assertFalse(tc.toString().contains("outside secret"))
    }

    @Test
    fun uncAndDevicePathsGiveNullOldText() {
        val paths = listOf("\\\\server\\share\\a.txt", "//server/share/a.txt", "\\\\?\\C:\\a.txt", "\\\\.\\pipe\\a")
        for (path in paths) {
            val tc = toolCall("Write", buildJsonObject {
                put("file_path", path)
                put("content", "new")
            })
            assertEquals(JsonNull, tc.blocks().single().getValue("oldText"), path)
        }
    }

    @Test
    fun windowsDeviceFileNamesGiveNullOldText() {
        val names = listOf("NUL", "con.txt", "sub/Aux.log", "COM1", "lpt9.txt", "prn.")
        for (name in names) {
            val tc = toolCall("Write", buildJsonObject {
                put("file_path", name)
                put("content", "new")
            })
            assertEquals(JsonNull, tc.blocks().single().getValue("oldText"), name)
        }
    }

    @Test
    fun driveRelativePathGivesNullOldText() {
        val tc = toolCall("Write", buildJsonObject {
            put("file_path", "C:notes.txt")
            put("content", "new")
        })

        assertEquals(JsonNull, tc.blocks().single().getValue("oldText"))
    }

    @Test
    fun toolTitlesComeFromThePortugueseBundleForPtBr() {
        val portuguese = ToolCallMapper(cwd, BridgeMessages("pt-BR"))

        val tc = requireNotNull(
            portuguese.map(TOOL_USE_ID, "Read", buildJsonObject { put("file_path", "a.txt") }).toolCall,
        )

        assertEquals("Ler a.txt", tc.str("title"))
    }

    @Test
    fun notebookEditMapsToEditWithLocationOnly() {
        val notebook = cwd.resolve("nb/analysis.ipynb").toString()

        val tc = toolCall("NotebookEdit", buildJsonObject { put("notebook_path", notebook) })

        assertEquals("edit", tc.str("kind"))
        assertEquals("Edit nb/analysis.ipynb", tc.str("title"))
        assertEquals(listOf(notebook), tc.paths())
        assertFalse(tc.containsKey("content"))
    }

    @Test
    fun bashUsesDescriptionAsTitleAndCommandAsTextContent() {
        val tc = toolCall("Bash", buildJsonObject {
            put("command", "ls -la")
            put("description", "List files")
        })

        assertEquals("execute", tc.str("kind"))
        assertEquals("List files", tc.str("title"))
        val block = tc.blocks().single()
        assertEquals("content", block.str("type"))
        val text = block.getValue("content").jsonObject
        assertEquals("text", text.str("type"))
        assertEquals("```\nls -la\n```", text.str("text"))
    }

    @Test
    fun bashFallsBackToCommandWhenDescriptionIsBlank() {
        val tc = toolCall("Bash", buildJsonObject {
            put("command", "pwd")
            put("description", "   ")
        })

        assertEquals("pwd", tc.str("title"))
    }

    @Test
    fun bashTitleOfTwoHundredCharsIsTruncatedTo120WithEllipsis() {
        val command = "echo " + "x".repeat(195)

        val tc = toolCall("Bash", buildJsonObject { put("command", command) })

        val title = tc.str("title")
        assertEquals(120, title.length)
        assertEquals(command.take(119) + "…", title)
    }

    @Test
    fun globMapsToSearchTitle() {
        val tc = toolCall("Glob", buildJsonObject { put("pattern", "**/*.kt") })

        assertEquals("search", tc.str("kind"))
        assertEquals("Glob: **/*.kt", tc.str("title"))
    }

    @Test
    fun grepMapsToSearchTitle() {
        val tc = toolCall("Grep", buildJsonObject { put("pattern", "TODO") })

        assertEquals("search", tc.str("kind"))
        assertEquals("Grep: TODO", tc.str("title"))
    }

    @Test
    fun webFetchMapsToFetchTitle() {
        val tc = toolCall("WebFetch", buildJsonObject { put("url", "https://example.com/docs") })

        assertEquals("fetch", tc.str("kind"))
        assertEquals("Fetch https://example.com/docs", tc.str("title"))
    }

    @Test
    fun webSearchMapsToFetchTitle() {
        val tc = toolCall("WebSearch", buildJsonObject { put("query", "kotlinx serialization") })

        assertEquals("fetch", tc.str("kind"))
        assertEquals("Search: kotlinx serialization", tc.str("title"))
    }

    @Test
    fun taskUsesDescriptionAsTitle() {
        val tc = toolCall("Task", buildJsonObject { put("description", "Investigate bug") })

        assertEquals("think", tc.str("kind"))
        assertEquals("Investigate bug", tc.str("title"))
    }

    @Test
    fun agentWithoutDescriptionUsesItsName() {
        val tc = toolCall("Agent", buildJsonObject { put("prompt", "do it") })

        assertEquals("think", tc.str("kind"))
        assertEquals("Agent", tc.str("title"))
    }

    @Test
    fun todoWriteMapsToPlanWithMappedStatuses() {
        val todos = buildJsonArray {
            add(buildJsonObject {
                put("content", "Write tests")
                put("status", "completed")
            })
            add(buildJsonObject {
                put("content", "Implement")
                put("status", "in_progress")
            })
            add(buildJsonObject {
                put("content", "Review")
                put("status", "pending")
            })
            add(buildJsonObject {
                put("content", "Ship")
                put("status", "weird")
            })
        }

        val result = mapper().map(TOOL_USE_ID, "TodoWrite", buildJsonObject { put("todos", todos) })

        assertNull(result.toolCall)
        val plan = requireNotNull(result.plan)
        assertEquals("plan", plan.str("sessionUpdate"))
        val entries = plan.getValue("entries").jsonArray.map { it.jsonObject }
        assertEquals(listOf("Write tests", "Implement", "Review", "Ship"), entries.map { it.str("content") })
        assertEquals(
            listOf("completed", "in_progress", "pending", "pending"),
            entries.map { it.str("status") },
        )
        assertTrue(entries.all { it.str("priority") == "medium" })
    }

    @Test
    fun exitPlanModeMapsToSwitchModeWithPlanText() {
        val tc = toolCall("ExitPlanMode", buildJsonObject { put("plan", "1. Read the code") })

        assertEquals("switch_mode", tc.str("kind"))
        assertFalse(tc.str("title").isBlank())
        val text = tc.blocks().single().getValue("content").jsonObject
        assertEquals("text", text.str("type"))
        assertEquals("1. Read the code", text.str("text"))
    }

    @Test
    fun mcpToolMapsToServerAndToolTitle() {
        val tc = toolCall("mcp__ide__getDiagnostics", buildJsonObject {})

        assertEquals("other", tc.str("kind"))
        assertEquals("ide: getDiagnostics", tc.str("title"))
    }

    @Test
    fun mcpToolNameWithDoubleUnderscoreKeepsRestAsTool() {
        val tc = toolCall("mcp__srv__first__second", buildJsonObject {})

        assertEquals("srv: first__second", tc.str("title"))
    }

    @Test
    fun unknownToolMapsToOtherWithNameTitle() {
        val tc = toolCall("SomeNewTool", buildJsonObject { put("x", 1) })

        assertEquals("other", tc.str("kind"))
        assertEquals("SomeNewTool", tc.str("title"))
        assertFalse(tc.containsKey("content"))
        assertFalse(tc.containsKey("locations"))
    }

    @Test
    fun kindOfMapsEachToolFamily() {
        val m = mapper()

        assertEquals("read", m.kindOf("Read"))
        assertEquals("edit", m.kindOf("Edit"))
        assertEquals("edit", m.kindOf("MultiEdit"))
        assertEquals("edit", m.kindOf("Write"))
        assertEquals("edit", m.kindOf("NotebookEdit"))
        assertEquals("execute", m.kindOf("Bash"))
        assertEquals("search", m.kindOf("Glob"))
        assertEquals("search", m.kindOf("Grep"))
        assertEquals("fetch", m.kindOf("WebFetch"))
        assertEquals("fetch", m.kindOf("WebSearch"))
        assertEquals("think", m.kindOf("Task"))
        assertEquals("think", m.kindOf("Agent"))
        assertEquals("switch_mode", m.kindOf("ExitPlanMode"))
        assertEquals("other", m.kindOf("mcp__ide__getDiagnostics"))
        assertEquals("other", m.kindOf("SomeNewTool"))
    }

    @Test
    fun displayPathIsRelativeInsideCwdAndUnchangedOutside() {
        val m = mapper()

        assertEquals("src/app/Main.kt", m.displayPath(cwd.resolve("src/app/Main.kt").toString()))

        val sibling = cwd.resolveSibling(cwd.fileName.toString() + "-other").resolve("x.txt").toString()
        assertEquals(sibling, m.displayPath(sibling))

        val outside = cwd.parent.resolve("elsewhere.txt").toString()
        assertEquals(outside, m.displayPath(outside))
    }

    @Test
    fun missingFieldsDoNotThrow() {
        val empty = buildJsonObject {}
        val names = listOf(
            "Read", "Edit", "MultiEdit", "Write", "NotebookEdit", "Bash", "Glob", "Grep",
            "WebFetch", "WebSearch", "Task", "Agent", "ExitPlanMode", "mcp__ide__tool", "Unknown",
        )

        names.forEach { name ->
            assertEquals("tool_call", toolCall(name, empty).str("sessionUpdate"))
        }

        val edit = toolCall("Edit", empty)
        assertFalse(edit.containsKey("locations"))
        assertFalse(edit.containsKey("content"))

        val plan = requireNotNull(mapper().map(TOOL_USE_ID, "TodoWrite", empty).plan)
        assertEquals(0, plan.getValue("entries").jsonArray.size)
    }
}
