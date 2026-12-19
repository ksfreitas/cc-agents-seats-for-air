package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import java.nio.file.Files
import java.nio.file.Path
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

private const val SESSION_ID = "6f1c2d3e-4a5b-4c6d-8e7f-9a0b1c2d3e4f"

class ClaudeCommandTest {

    @TempDir
    lateinit var tmp: Path

    @Test
    fun newSessionUsesSessionIdAndNotResume() {
        val argv = launch(resume = false).command
        assertTrue(argv.contains("--session-id"))
        assertEquals(SESSION_ID, argv[argv.indexOf("--session-id") + 1])
        assertFalse(argv.contains("--resume"))
    }

    @Test
    fun resumeUsesResumeAndNotSessionId() {
        val argv = launch(resume = true).command
        assertTrue(argv.contains("--resume"))
        assertEquals(SESSION_ID, argv[argv.indexOf("--resume") + 1])
        assertFalse(argv.contains("--session-id"))
    }

    @Test
    fun fixedFlagsAppearInOrder() {
        val argv = launch().command
        assertEquals(
            listOf(
                "claude",
                "-p",
                "--input-format", "stream-json",
                "--output-format", "stream-json",
                "--verbose",
                "--include-partial-messages",
                "--session-id", SESSION_ID,
                "--permission-mode", "default",
                "--mcp-config", tmp.resolve("mcp.json").toAbsolutePath().toString(),
                "--permission-prompt-tool", ClaudeCommand.PERMISSION_TOOL,
            ),
            argv,
        )
    }

    @Test
    fun permissionPromptToolIsFollowedByConstant() {
        val argv = launch().command
        assertEquals(ClaudeCommand.PERMISSION_TOOL, argv[argv.indexOf("--permission-prompt-tool") + 1])
    }

    @Test
    fun terminalMcpConfigComesBeforeGeneratedConfigWhenSet() {
        val terminal = tmp.resolve("terminal").resolve(".claude.json")
        val argv = launch(terminalMcpConfig = terminal).command
        val index = argv.indexOf("--mcp-config")
        assertEquals(
            listOf(
                "--mcp-config",
                terminal.toAbsolutePath().toString(),
                tmp.resolve("mcp.json").toAbsolutePath().toString(),
                "--permission-prompt-tool",
            ),
            argv.subList(index, index + 4),
        )
    }

    @Test
    fun nullTerminalMcpConfigAddsNoPathAndMatchesDefault() {
        val argv = launch(terminalMcpConfig = null).command
        assertEquals(launch().command, argv)
        assertEquals(1, argv.count { it == "--mcp-config" })
    }

    @Test
    fun knownPermissionModesArePassedThrough() {
        for (mode in listOf("default", "acceptEdits", "auto", "dontAsk", "plan", "bypassPermissions")) {
            val argv = launch(mode = mode).command
            assertEquals(mode, argv[argv.indexOf("--permission-mode") + 1])
        }
    }

    @Test
    fun autoPermissionModeIsPassedThrough() {
        val argv = launch(mode = "auto").command
        assertEquals("auto", argv[argv.indexOf("--permission-mode") + 1])
    }

    @Test
    fun unknownPermissionModeThrows() {
        assertThrows(IllegalArgumentException::class.java) { launch(mode = "unknownMode") }
    }

    @Test
    fun defaultModelEffortAndAutocompactAddNoFlags() {
        val argv = launch().command
        assertFalse(argv.contains("--model"))
        assertFalse(argv.contains("--effort"))
        assertFalse(argv.contains("--autocompact"))
    }

    @Test
    fun modelEffortAndAutocompactFollowThePermissionModePair() {
        val argv = launch(model = "opus", effort = "high", autocompact = "200000").command
        val index = argv.indexOf("--permission-mode")
        assertEquals(
            listOf(
                "--permission-mode", "default",
                "--model", "opus",
                "--effort", "high",
                "--autocompact", "200000",
                "--mcp-config",
            ),
            argv.subList(index, index + 9),
        )
    }

    @Test
    fun unsupportedModelEffortOrAutocompactThrows() {
        assertThrows(IllegalArgumentException::class.java) { launch(model = "opus; rm") }
        assertThrows(IllegalArgumentException::class.java) { launch(effort = "huge") }
        assertThrows(IllegalArgumentException::class.java) { launch(autocompact = "50000") }
        assertThrows(IllegalArgumentException::class.java) { launch(autocompact = "abc") }
    }

    @Test
    fun customModelIdIsPassedAsModelArg() {
        val argv = launch(model = "claude-opus-5-5").command
        val index = argv.indexOf("--model")
        assertEquals(listOf("--model", "claude-opus-5-5"), argv.subList(index, index + 2))
    }

    @Test
    fun bracketedModelAliasIsAccepted() {
        val argv = launch(model = "opus[1m]").command
        assertEquals("opus[1m]", argv[argv.indexOf("--model") + 1])
    }

    @Test
    fun modelIdThatIsNotASafeTokenThrows() {
        assertThrows(IllegalArgumentException::class.java) { launch(model = "a b") }
        assertThrows(IllegalArgumentException::class.java) { launch(model = "-x") }
        assertThrows(IllegalArgumentException::class.java) { launch(model = "") }
    }

    @Test
    fun customModelIdIsLimitedTo80Characters() {
        assertTrue(ClaudeCommand.isCustomModelId("a".repeat(80)))
        assertFalse(ClaudeCommand.isCustomModelId("a".repeat(81)))
    }

    @Test
    fun defaultFallbackChromeSafeModeAndBudgetAddNoFlags() {
        val argv = launch().command
        assertFalse(argv.contains("--fallback-model"))
        assertFalse(argv.contains("--chrome"))
        assertFalse(argv.contains("--no-chrome"))
        assertFalse(argv.contains("--safe-mode"))
        assertFalse(argv.contains("--max-budget-usd"))
    }

    @Test
    fun fallbackModelIsPassedOnlyForAnExplicitModelDifferentFromIt() {
        val argv = launch(model = "sonnet", fallbackModel = "opus").command
        assertEquals("opus", argv[argv.indexOf("--fallback-model") + 1])
        assertTrue(launch(model = "sonnet", fallbackModel = "haiku").command.contains("--fallback-model"))
        assertFalse(launch(model = "opus", fallbackModel = "opus").command.contains("--fallback-model"))
        assertFalse(launch(model = "default", fallbackModel = "opus").command.contains("--fallback-model"))
    }

    @Test
    fun chromeOnAddsChromeAndOffAddsNoChrome() {
        val on = launch(chrome = "on").command
        assertTrue(on.contains("--chrome"))
        assertFalse(on.contains("--no-chrome"))
        val off = launch(chrome = "off").command
        assertTrue(off.contains("--no-chrome"))
        assertFalse(off.contains("--chrome"))
    }

    @Test
    fun safeModeOnAddsSafeModeFlag() {
        assertTrue(launch(safeMode = "on").command.contains("--safe-mode"))
        assertFalse(launch(safeMode = "off").command.contains("--safe-mode"))
    }

    @Test
    fun maxBudgetAddsUsdFlagUnlessNone() {
        val argv = launch(maxBudget = "25").command
        assertEquals("25", argv[argv.indexOf("--max-budget-usd") + 1])
        assertFalse(launch(maxBudget = "none").command.contains("--max-budget-usd"))
    }

    @Test
    fun promptSuggestionsAreOffByDefault() {
        val result = launch()
        assertFalse(result.command.contains("--prompt-suggestions"))
        assertFalse(result.env.containsKey("CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION"))
    }

    @Test
    fun promptSuggestionsFlagFollowsIncludePartialMessagesAndSetsEnvVar() {
        val result = launch(promptSuggestions = true)
        val index = result.command.indexOf("--include-partial-messages")
        assertEquals("--prompt-suggestions", result.command[index + 1])
        assertEquals("1", result.env["CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION"])
    }

    @Test
    fun newFlagsFollowTheAutocompactPair() {
        val argv = launch(
            model = "sonnet",
            autocompact = "200000",
            fallbackModel = "opus",
            chrome = "on",
            safeMode = "on",
            maxBudget = "5",
        ).command
        val index = argv.indexOf("--autocompact")
        assertEquals(
            listOf(
                "--autocompact", "200000",
                "--fallback-model", "opus",
                "--chrome",
                "--safe-mode",
                "--max-budget-usd", "5",
                "--mcp-config",
            ),
            argv.subList(index, index + 9),
        )
    }

    @Test
    fun unsupportedFallbackChromeSafeModeOrBudgetThrows() {
        assertThrows(IllegalArgumentException::class.java) { launch(fallbackModel = "fable") }
        assertThrows(IllegalArgumentException::class.java) { launch(chrome = "auto") }
        assertThrows(IllegalArgumentException::class.java) { launch(safeMode = "yes") }
        assertThrows(IllegalArgumentException::class.java) { launch(maxBudget = "7") }
        assertThrows(IllegalArgumentException::class.java) { launch(maxBudget = "5; rm") }
    }

    @Test
    fun settingsAddedWhenConfigDirSetAndFileExists() {
        createUserSettings()
        val argv = launch(configDir = "C:/profiles/ksfreitas/claude").command
        val index = argv.indexOf("--settings")
        assertTrue(index >= 0)
        assertEquals(userSettings().toString(), argv[index + 1])
    }

    @Test
    fun settingsOmittedWhenConfigDirNullEvenIfFileExists() {
        createUserSettings()
        assertFalse(launch(configDir = null).command.contains("--settings"))
    }

    @Test
    fun settingsOmittedWhenFileMissing() {
        assertFalse(launch(configDir = "C:/profiles/ksfreitas/claude").command.contains("--settings"))
    }

    @Test
    fun configDirIsExportedAsClaudeConfigDir() {
        val result = launch(configDir = "C:/profiles/ksfreitas/claude")
        assertEquals("C:/profiles/ksfreitas/claude", result.env["CLAUDE_CONFIG_DIR"])
    }

    @Test
    fun inheritedConfigDirIsRemovedWhenConfigDirNull() {
        val result = launch(
            configDir = null,
            baseEnv = mapOf("CLAUDE_CONFIG_DIR" to "C:/old", "PATH" to "C:/bin"),
        )
        assertFalse(result.env.containsKey("CLAUDE_CONFIG_DIR"))
        assertEquals("C:/bin", result.env["PATH"])
    }

    @Test
    fun apiKeyIsNeverAdded() {
        val result = launch(configDir = "C:/profiles/ksfreitas/claude", baseEnv = mapOf("PATH" to "C:/bin"))
        assertFalse(result.env.containsKey("ANTHROPIC_API_KEY"))
    }

    @Test
    fun workDirIsCwd() {
        assertEquals(tmp, launch().workDir)
    }

    @Test
    fun singleTextBlockBecomesUserText() {
        val line = ClaudeCommand.promptToUserLine(prompt(textBlock("oi")))
        assertEquals("oi", contentText(line))
    }

    @Test
    fun fileLinkBecomesAtPathAfterTextPiece() {
        val line = ClaudeCommand.promptToUserLine(
            prompt(textBlock("revise"), resourceLink("file:///C:/proj/a.kt", "a.kt")),
        )
        assertEquals("revise\n\n@C:/proj/a.kt", contentText(line))
    }

    @Test
    fun httpLinkBecomesMarkdownLinkWithName() {
        val line = ClaudeCommand.promptToUserLine(prompt(resourceLink("https://example.com/doc", "Doc")))
        assertEquals("[Doc](https://example.com/doc)", contentText(line))
    }

    @Test
    fun linkWithoutNameUsesUriAsName() {
        val line = ClaudeCommand.promptToUserLine(prompt(resourceLink("https://example.com/doc", null)))
        assertEquals("[https://example.com/doc](https://example.com/doc)", contentText(line))
    }

    @Test
    fun embeddedResourceWithTextBecomesFileBlock() {
        val block = buildJsonObject {
            put("type", "resource")
            put(
                "resource",
                buildJsonObject {
                    put("uri", "file:///C:/proj/b.kt")
                    put("text", "val x = 1")
                },
            )
        }
        val line = ClaudeCommand.promptToUserLine(prompt(block))
        assertEquals("\n<file path=\"C:/proj/b.kt\">\nval x = 1\n</file>\n", contentText(line))
    }

    @Test
    fun unknownBlocksAreIgnored() {
        val line = ClaudeCommand.promptToUserLine(prompt(textBlock("oi"), imageBlock()))
        assertEquals("oi", contentText(line))
    }

    @Test
    fun promptWithoutUsableContentThrows() {
        assertThrows(IllegalArgumentException::class.java) {
            ClaudeCommand.promptToUserLine(prompt(imageBlock()))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ClaudeCommand.promptToUserLine(prompt(textBlock("   ")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ClaudeCommand.promptToUserLine(JsonArray(emptyList()))
        }
    }

    @Test
    fun outputIsOneUserJsonLine() {
        val line = ClaudeCommand.promptToUserLine(prompt(textBlock("oi")))
        assertFalse(line.contains("\n"))
        val parsed = Json.parseToJsonElement(line).jsonObject
        assertEquals("user", parsed.getValue("type").jsonPrimitive.content)
        assertEquals(JsonNull, parsed.getValue("parent_tool_use_id"))
    }

    @Test
    fun windowsDriveUriLosesLeadingSlash() {
        assertEquals("C:/x/y.kt", ClaudeCommand.fileUriToPath("file:///C:/x/y.kt"))
    }

    @Test
    fun fileUriWithHostBecomesDoubleSlashPath() {
        assertEquals("//server/share/a.kt", ClaudeCommand.fileUriToPath("file://server/share/a.kt"))
    }

    @Test
    fun localhostHostIsTreatedAsNoHost() {
        assertEquals("/home/a", ClaudeCommand.fileUriToPath("file://localhost/home/a"))
        assertEquals("C:/x/y.kt", ClaudeCommand.fileUriToPath("file://LOCALHOST/C:/x/y.kt"))
    }

    @Test
    fun unixFileUriKeepsRootSlash() {
        assertEquals("/home/a", ClaudeCommand.fileUriToPath("file:///home/a"))
    }

    @Test
    fun percentEncodedSpaceIsDecoded() {
        assertEquals("C:/My Docs/a b.kt", ClaudeCommand.fileUriToPath("file:///C:/My%20Docs/a%20b.kt"))
    }

    @Test
    fun nonFileUriIsNull() {
        assertNull(ClaudeCommand.fileUriToPath("https://example.com/a.kt"))
    }

    @Test
    fun malformedFileUriIsNull() {
        assertNull(ClaudeCommand.fileUriToPath("file:///C:/My Docs/a.kt"))
    }

    private fun userHome(): Path = tmp.resolve("home")

    private fun userSettings(): Path = userHome().resolve(".claude").resolve("settings.json")

    private fun createUserSettings() {
        Files.createDirectories(userSettings().parent)
        Files.writeString(userSettings(), "{}")
    }

    private fun launch(
        resume: Boolean = false,
        mode: String = "default",
        model: String = "default",
        effort: String = "default",
        autocompact: String = "auto",
        fallbackModel: String = "none",
        chrome: String = "default",
        safeMode: String = "off",
        maxBudget: String = "none",
        promptSuggestions: Boolean = false,
        terminalMcpConfig: Path? = null,
        configDir: String? = null,
        baseEnv: Map<String, String> = emptyMap(),
    ): ClaudeLaunch = ClaudeCommand.build(
        claude = Path.of("claude"),
        sessionId = SESSION_ID,
        resume = resume,
        mode = mode,
        model = model,
        effort = effort,
        autocompact = autocompact,
        fallbackModel = fallbackModel,
        chrome = chrome,
        safeMode = safeMode,
        maxBudget = maxBudget,
        promptSuggestions = promptSuggestions,
        mcpConfig = tmp.resolve("mcp.json"),
        terminalMcpConfig = terminalMcpConfig,
        configDir = configDir,
        userHome = userHome(),
        cwd = tmp,
        baseEnv = baseEnv,
        isWindows = false,
    )

    private fun textBlock(value: String): JsonObject = buildJsonObject {
        put("type", "text")
        put("text", value)
    }

    private fun imageBlock(): JsonObject = buildJsonObject {
        put("type", "image")
        put("data", "AAAA")
        put("mimeType", "image/png")
    }

    private fun resourceLink(uri: String, name: String?): JsonObject = buildJsonObject {
        put("type", "resource_link")
        put("uri", uri)
        if (name != null) put("name", name)
    }

    private fun prompt(vararg blocks: JsonObject): JsonArray = JsonArray(blocks.toList())

    /** Text of the single content block inside a stream-json user line. */
    private fun contentText(line: String): String =
        Json.parseToJsonElement(line).jsonObject
            .getValue("message").jsonObject
            .getValue("content").jsonArray
            .single().jsonObject
            .getValue("text").jsonPrimitive.content
}
