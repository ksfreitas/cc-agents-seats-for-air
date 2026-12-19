package br.com.ksfreitas.ccagentsseatsforair.bridge.session

import br.com.ksfreitas.ccagentsseatsforair.bridge.BridgeArgs
import br.com.ksfreitas.ccagentsseatsforair.bridge.BridgeLog
import br.com.ksfreitas.ccagentsseatsforair.bridge.acp.AcpError
import br.com.ksfreitas.ccagentsseatsforair.bridge.acp.AcpErrorCodes
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.ClaudeLaunch
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.ClaudeRunner
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.ClaudeRunnerFactory
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.CommandProbe
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.TranscriptIndex
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.TranscriptSummary
import br.com.ksfreitas.ccagentsseatsforair.bridge.i18n.BridgeMessages
import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import br.com.ksfreitas.ccagentsseatsforair.shared.AuthState
import br.com.ksfreitas.ccagentsseatsforair.shared.AuthStatus
import br.com.ksfreitas.ccagentsseatsforair.shared.ClaudeLocator
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfileStore
import br.com.ksfreitas.ccagentsseatsforair.shared.UsageStore
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.FileTime
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** Session and SessionManager with a fake claude process, fake environment and fake client. */
class SessionManagerTest {

    @TempDir
    lateinit var tmp: Path

    private lateinit var paths: CcAgentsSeatsForAirPaths
    private lateinit var messages: BridgeMessages
    private lateinit var log: BridgeLog
    private lateinit var client: FakeClient
    private lateinit var factory: FakeFactory
    private lateinit var claudeFile: Path
    private lateinit var env: FakeEnv
    private lateinit var cwd: Path
    private val managers = mutableListOf<SessionManager>()
    private val http: HttpClient = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()

    @BeforeEach
    fun setUp() {
        paths = CcAgentsSeatsForAirPaths(userHome = tmp)
        messages = BridgeMessages("en")
        log = BridgeLog(tmp.resolve("logs").resolve("bridge.log"))
        client = FakeClient()
        factory = FakeFactory()
        factory.fallbackClaudeDir = paths.defaultClaudeDir
        claudeFile = Files.createFile(tmp.resolve("claude"))
        env = FakeEnv(claudeFile)
        cwd = Files.createDirectories(tmp.resolve("project"))
    }

    @AfterEach
    fun tearDown() {
        Session.exitSettleMillis = DEFAULT_EXIT_SETTLE_MILLIS
        managers.forEach { it.shutdown() }
    }

    @Test
    fun `newSession rejects a relative cwd`() {
        val error = assertThrows(AcpError::class.java) { manager().newSession(Path.of("project"), null) }
        assertEquals(AcpErrorCodes.INVALID_PARAMS, error.code)
        assertEquals(messages.get("cwd.invalid"), error.message)
    }

    @Test
    fun `newSession rejects a missing cwd`() {
        val error = assertThrows(AcpError::class.java) { manager().newSession(tmp.resolve("missing"), null) }
        assertEquals(AcpErrorCodes.INVALID_PARAMS, error.code)
    }

    @Test
    fun `newSession rejects an unknown fixed profile`() {
        val error = assertThrows(AcpError::class.java) { manager("nope").newSession(cwd, null) }
        assertEquals(AcpErrorCodes.INVALID_PARAMS, error.code)
        assertEquals(messages.get("profile.unknown", "nope"), error.message)
    }

    @Test
    fun `corrupt profiles file fails new session with a localized error`() {
        Files.createDirectories(paths.profilesFile.parent)
        Files.writeString(paths.profilesFile, "{ not json")

        val error = assertThrows(AcpError::class.java) { manager().newSession(cwd, null) }

        assertEquals(AcpErrorCodes.INTERNAL_ERROR, error.code)
        assertEquals(messages.get("profiles.corrupt", paths.profilesFile.toString()), error.message)
    }

    @Test
    fun `fixed default profile creates a session`() {
        val result = manager("default").newSession(cwd, null)
        assertTrue(result.sessionId.isNotBlank())
        assertEquals("default", result.modeId)
    }

    @Test
    fun `fixed profile runs claude with its own config dir`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("one"))
        val manager = manager(work.id)
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("first")).stopReason)

        assertEquals(work.configDir, factory.launches.single().env["CLAUDE_CONFIG_DIR"])
    }

    @Test
    fun `the default account starts claude with its own config folder`() {
        Files.createDirectories(paths.defaultClaudeDir)
        Files.writeString(paths.defaultClaudeDir.resolve("settings.json"), "{}")
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        val launch = factory.launches.single()
        assertEquals(
            CcAgentsSeatsForAirPaths.toPortable(paths.profileConfigDir(Profile.DEFAULT_ID)),
            launch.env[ClaudeLocator.CONFIG_DIR_ENV],
        )
        assertTrue(launch.command.contains("--settings"), "the launch has no --settings")
    }

    @Test
    fun `missing claude is reported as a chunk and starts no process`() {
        env = FakeEnv(claudePath = null)
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        assertEquals(listOf(notice(messages.get("claude.notFound"))), client.chunks())
        assertTrue(factory.launches.isEmpty())
    }

    @Test
    fun `too old claude warns and still starts`() {
        env = FakeEnv(claudeFile, version = "2.1.300")
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        val warning = notice(messages.get("claude.tooOld", "2.1.300", ClaudeLocator.MIN_VERSION))
        assertTrue(client.chunks().contains(warning), "chunks were ${client.chunks()}")
        assertEquals(1, factory.launches.size)
    }

    @Test
    fun `unknown claude version warns once and continues`() {
        env = FakeEnv(claudeFile, version = null)
        factory.script(turn("one"), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("first")).stopReason)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)

        val warning = notice(messages.get("claude.versionUnknown", ClaudeLocator.MIN_VERSION))
        assertEquals(1, client.chunks().count { it == warning })
        assertEquals(1, factory.launches.size)
    }

    @Test
    fun `disconnected profile is reported as a chunk and starts no process`() {
        env = FakeEnv(claudeFile, auth = AuthStatus(AuthState.DISCONNECTED, null, null, null))
        val name = ProfileStore(paths).load().find(Profile.DEFAULT_ID)!!.name
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        assertEquals(listOf(notice(messages.get("profile.notConnected", name))), client.chunks())
        assertTrue(factory.launches.isEmpty())
    }

    @Test
    fun `text turn streams the chunk and ends with end_turn`() {
        factory.script(TurnScript(textTurnLines("Hi")))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hello")).stopReason)

        assertTrue(client.chunks().contains("Hi"), "chunks were ${client.chunks()}")
        val launch = factory.launches.single()
        assertEquals(sessionId, launch.command.valueAfter("--session-id"))
        assertFalse(launch.command.contains("--resume"))
        assertTrue(Files.exists(paths.runDir.resolve("$sessionId-mcp.json")))
    }

    @Test
    fun `second prompt reuses the running process`() {
        factory.script(turn("one"), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("first")).stopReason)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)

        assertEquals(1, factory.launches.size)
    }

    @Test
    fun `connected sign-in is cached for 10 minutes per profile`() {
        factory.script(turn("1"), turn("2"), turn("3"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        manager.prompt(sessionId, textPrompt("a"))
        manager.prompt(sessionId, textPrompt("b"))
        assertEquals(1, env.authCalls.get())

        env.clock = env.clock.plusSeconds(601)
        manager.prompt(sessionId, textPrompt("c"))
        assertEquals(2, env.authCalls.get())
    }

    @Test
    fun `a non-zero claude exit clears the cached sign-in`() {
        factory.script(TurnScript(listOf(MESSAGE_START), exit = 1 to listOf("boom")), turn("after"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("a")).stopReason)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("b")).stopReason)

        assertEquals(2, env.authCalls.get())
    }

    @Test
    fun `cancel ends the turn as cancelled and the next prompt resumes`() {
        factory.script(recorded(TurnScript(listOf(MESSAGE_START, textDelta("partial")))), turn("next"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        val running = CompletableFuture.supplyAsync { manager.prompt(sessionId, textPrompt("long")).stopReason }
        assertTrue(factory.writeSignal.tryAcquire(5, TimeUnit.SECONDS), "turn did not start")

        manager.cancel(sessionId)

        assertEquals("cancelled", running.get(5, TimeUnit.SECONDS))
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("again")).stopReason)
        assertEquals(2, factory.launches.size)
        assertEquals(sessionId, factory.launches[1].command.valueAfter("--resume"))
    }

    @Test
    fun `cancel before claude records the prompt starts the next prompt with the session id`() {
        // The first claude never prints a line nor records the prompt, as when Stop comes before claude has started.
        factory.script(TurnScript(emptyList()), turn("next"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        val running = CompletableFuture.supplyAsync { manager.prompt(sessionId, textPrompt("long")).stopReason }
        assertTrue(factory.writeSignal.tryAcquire(5, TimeUnit.SECONDS), "turn did not start")

        manager.cancel(sessionId)

        assertEquals("cancelled", running.get(5, TimeUnit.SECONDS))
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("again")).stopReason)
        assertEquals(2, factory.launches.size)
        assertEquals(sessionId, factory.launches[1].command.valueAfter("--session-id"))
        assertFalse(factory.launches[1].command.contains("--resume"))
    }

    @Test
    fun `cancel denies pending approval and ends turn as cancelled`() {
        factory.script(TurnScript(listOf(MESSAGE_START, bashToolUseLine("toolu_1"))))
        client.holdPermissions = true
        val manager = manager()
        val sessionId = newSessionId(manager)
        val running = CompletableFuture.supplyAsync { manager.prompt(sessionId, textPrompt("run ls")).stopReason }
        assertTrue(factory.writeSignal.tryAcquire(5, TimeUnit.SECONDS), "turn did not start")

        val approval = http.sendAsync(approveRequest(sessionId), HttpResponse.BodyHandlers.ofString())
        awaitPermissionRequest()
        manager.cancel(sessionId)

        assertEquals("cancelled", running.get(5, TimeUnit.SECONDS))
        assertEquals("deny", approvalDecision(approval.get(5, TimeUnit.SECONDS)).string("behavior"))
    }

    @Test
    fun `a prompt suggestion that arrives after the result is written for the plugin and never printed in the chat`() {
        ProfileStore(paths).setPromptSuggestions(true)
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)
        // claude prints the suggestion once the turn has settled; emitting it after prompt returns keeps that order.
        factory.runners.single().emit(listOf(PROMPT_SUGGESTION_LINE))

        assertTrue(
            client.chunks().none { it.contains("Suggestion:") || it.contains("Run the tests") },
            "chunks were ${client.chunks()}",
        )
        val file = paths.suggestionsDir.resolve("$sessionId.json")
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!Files.exists(file) && System.nanoTime() < deadline) Thread.sleep(20)
        assertTrue(Files.exists(file), "no suggestion file was written")
        assertTrue(Files.readString(file).contains("Run the tests"))
        val launch = factory.launches.single()
        assertTrue(launch.command.contains("--prompt-suggestions"), "the launch has no --prompt-suggestions")
        assertEquals("1", launch.env["CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION"])
    }

    @Test
    fun `a prompt suggestion printed right after the result is written though the turn is still being cleared`() {
        ProfileStore(paths).setPromptSuggestions(true)
        factory.script(TurnScript(listOf(MESSAGE_START, textDelta("ok"), RESULT_SUCCESS, PROMPT_SUGGESTION_LINE)))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        val file = paths.suggestionsDir.resolve("$sessionId.json")
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!Files.exists(file) && System.nanoTime() < deadline) Thread.sleep(20)
        assertTrue(Files.exists(file), "no suggestion file was written")
        assertTrue(Files.readString(file).contains("Run the tests"))
    }

    @Test
    fun `a turn without a suggestion ends at its result and writes no file`() {
        ProfileStore(paths).setPromptSuggestions(true)
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        assertFalse(Files.exists(paths.suggestionsDir.resolve("$sessionId.json")))
        assertTrue(factory.launches.single().command.contains("--prompt-suggestions"))
    }

    @Test
    fun `suggestions stay off by default and claude gets no suggestion flag`() {
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        val launch = factory.launches.single()
        assertFalse(launch.command.contains("--prompt-suggestions"))
        assertNull(launch.env["CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION"])
    }

    @Test
    fun `a prompt suggestion that arrives while the turn still runs is dropped`() {
        ProfileStore(paths).setPromptSuggestions(true)
        factory.script(TurnScript(listOf(MESSAGE_START, textDelta("ok"), PROMPT_SUGGESTION_LINE, RESULT_SUCCESS)))
        // A fixed clock keeps the suggestion inside the window, so only the busy check can drop it.
        val manager = manager(clock = { 1_000L })
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        assertFalse(Files.exists(paths.suggestionsDir.resolve("$sessionId.json")), "a suggestion of a running turn was written")
        assertTrue(bridgeLogText().contains("suggestion dropped: a turn is running"), "the log was ${bridgeLogText()}")
    }

    @Test
    fun `a suggestion of a finished reply is dropped while the next prompt runs`() {
        ProfileStore(paths).setPromptSuggestions(true)
        factory.script(turn("ok"), TurnScript(listOf(MESSAGE_START, textDelta("ok"), PROMPT_SUGGESTION_LINE, RESULT_SUCCESS)))
        val now = AtomicLong(1_000L)
        val manager = manager(clock = { now.get() })
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("first")).stopReason)
        // Turn two runs while lastEndedTurn is turn one, and the fixed clock keeps the window out, so only the busy check drops it.
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)

        assertFalse(Files.exists(paths.suggestionsDir.resolve("$sessionId.json")), "a suggestion of a running turn was written")
        assertTrue(bridgeLogText().contains("suggestion dropped: a turn is running"), "the log was ${bridgeLogText()}")
    }

    @Test
    fun `a prompt suggestion that arrives just after the thirty second window is dropped`() {
        ProfileStore(paths).setPromptSuggestions(true)
        factory.script(turn("ok"))
        val now = AtomicLong(1_000L)
        val manager = manager(clock = { now.get() })
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)
        now.addAndGet(30_001L)
        factory.runners.single().emit(listOf(PROMPT_SUGGESTION_LINE))

        assertFalse(Files.exists(paths.suggestionsDir.resolve("$sessionId.json")), "a late suggestion was written")
        assertTrue(bridgeLogText().contains("suggestion dropped: too late"), "the log was ${bridgeLogText()}")
    }

    @Test
    fun `a prompt suggestion that arrives six seconds after the result is still written`() {
        // claude 2.1.346 on Windows sent a suggestion 6.2 s after the result (issue #2); a 5 s window dropped it.
        ProfileStore(paths).setPromptSuggestions(true)
        factory.script(turn("ok"))
        val now = AtomicLong(1_000L)
        val manager = manager(clock = { now.get() })
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)
        now.addAndGet(6_200L)
        factory.runners.single().emit(listOf(PROMPT_SUGGESTION_LINE))

        val file = paths.suggestionsDir.resolve("$sessionId.json")
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!Files.exists(file) && System.nanoTime() < deadline) Thread.sleep(20)
        assertTrue(Files.exists(file), "a suggestion 6.2 s after the result was dropped")
    }

    @Test
    fun `a prompt suggestion that arrives exactly thirty seconds after the result is still written`() {
        // The window drops only a suggestion that arrives more than thirty seconds after the result.
        ProfileStore(paths).setPromptSuggestions(true)
        factory.script(turn("ok"))
        val now = AtomicLong(1_000L)
        val manager = manager(clock = { now.get() })
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)
        now.addAndGet(30_000L)
        factory.runners.single().emit(listOf(PROMPT_SUGGESTION_LINE))

        val file = paths.suggestionsDir.resolve("$sessionId.json")
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!Files.exists(file) && System.nanoTime() < deadline) Thread.sleep(20)
        assertTrue(Files.exists(file), "a suggestion 30 s after the result was dropped")
    }

    @Test
    fun `a suggestion written for an earlier reply is removed when the next prompt starts`() {
        ProfileStore(paths).setPromptSuggestions(true)
        factory.script(turn("one"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        val file = paths.suggestionsDir.resolve("$sessionId.json")
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("first")).stopReason)
        factory.runners.single().emit(listOf(PROMPT_SUGGESTION_LINE))
        assertTrue(Files.exists(file), "no suggestion file was written")

        // The second turn looks at the file just before its result, so the removal at its start is already done.
        val absentDuringTurn = AtomicBoolean(false)
        factory.script(TurnScript(textTurnLines("two"), beforeResult = { absentDuringTurn.set(!Files.exists(file)) }))
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)

        assertTrue(absentDuringTurn.get(), "the suggestion of the first reply was still there during the second turn")
        assertFalse(Files.exists(file), "the suggestion of the first reply was not removed")
    }

    @Test
    fun `a prompt suggestion during an autonomous turn is dropped`() {
        ProfileStore(paths).setPromptSuggestions(true)
        factory.script(turn("one"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("start"))
        val runner = factory.runners.single()
        runner.emit(listOf(INIT_LINE, AUTONOMOUS_TEXT))

        runner.emit(listOf(PROMPT_SUGGESTION_LINE))

        assertFalse(
            Files.exists(paths.suggestionsDir.resolve("$sessionId.json")),
            "a suggestion of an autonomous turn was written",
        )
        assertTrue(bridgeLogText().contains("suggestion dropped: a turn is running"), "the log was ${bridgeLogText()}")
    }

    @Test
    fun `a suggestion written before an autonomous turn opens is removed when it opens`() {
        ProfileStore(paths).setPromptSuggestions(true)
        factory.script(turn("one"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("start"))
        val file = paths.suggestionsDir.resolve("$sessionId.json")
        val runner = factory.runners.single()
        runner.emit(listOf(PROMPT_SUGGESTION_LINE))
        assertTrue(Files.exists(file), "no suggestion file was written")

        runner.emit(listOf(INIT_LINE, AUTONOMOUS_TEXT))

        assertFalse(Files.exists(file), "the suggestion of the last reply survived an autonomous turn")
    }

    @Test
    fun `claude below the suggestion version gets no suggestion flag and the skip is logged once`() {
        env = FakeEnv(claudeFile, version = "2.1.200")
        ProfileStore(paths).setPromptSuggestions(true)
        factory.script(turn("one"), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("first")).stopReason)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)

        val launch = factory.launches.single()
        assertFalse(launch.command.contains("--prompt-suggestions"), "the launch has --prompt-suggestions")
        assertNull(launch.env["CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION"])
        val skips = bridgeLogText().lines().count { it.contains("prompt suggestions skipped") }
        assertEquals(1, skips, "the log was ${bridgeLogText()}")
    }

    @Test
    fun `a claude version that knows the flag gets the suggestion flag`() {
        env = FakeEnv(claudeFile, version = "2.1.347")
        ProfileStore(paths).setPromptSuggestions(true)
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        val launch = factory.launches.single()
        assertTrue(launch.command.contains("--prompt-suggestions"), "the launch has no --prompt-suggestions")
        assertEquals("1", launch.env["CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION"])
    }

    @Test
    fun `claude with an unknown version gets no suggestion flag`() {
        env = FakeEnv(claudeFile, version = null)
        ProfileStore(paths).setPromptSuggestions(true)
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        val launch = factory.launches.single()
        assertFalse(launch.command.contains("--prompt-suggestions"), "the launch has --prompt-suggestions")
        assertNull(launch.env["CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION"])
    }

    @Test
    fun `turning the option off stops the suggestions of a running process at once`() {
        ProfileStore(paths).setPromptSuggestions(true)
        factory.script(turn("one"), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        ProfileStore(paths).setPromptSuggestions(false)
        // The next prompt reads the option again, and claude keeps running with the flag it was started with.
        manager.prompt(sessionId, textPrompt("second"))

        factory.runners.single().emit(listOf(PROMPT_SUGGESTION_LINE))

        assertEquals(1, factory.launches.size, "claude was restarted")
        assertFalse(
            Files.exists(paths.suggestionsDir.resolve("$sessionId.json")),
            "a suggestion was written with the option off",
        )
        assertTrue(bridgeLogText().contains("suggestion dropped: option off"), "the log was ${bridgeLogText()}")
    }

    @Test
    fun `approve through session MCP server reaches client and allows`() {
        factory.script(TurnScript(listOf(MESSAGE_START, bashToolUseLine("toolu_1"), RESULT_SUCCESS)))
        client.permissionOutcome = selectedOutcome()
        val manager = manager()
        val sessionId = newSessionId(manager)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("run ls")).stopReason)

        val response = http.send(approveRequest(sessionId), HttpResponse.BodyHandlers.ofString())

        assertEquals(200, response.statusCode())
        assertEquals("allow", approvalDecision(response).string("behavior"))
        val request = client.permissionRequests.single()
        assertEquals("toolu_1", (request["toolCall"] as JsonObject).string("toolCallId"))
    }

    @Test
    fun `set_mode while idle restarts with the new mode and resume`() {
        factory.script(recorded(turn("one")), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))

        manager.setMode(sessionId, "plan")
        assertTrue(
            client.updates.any { (id, update) ->
                id == sessionId &&
                    update.string("sessionUpdate") == "current_mode_update" &&
                    update.string("currentModeId") == "plan"
            },
            "current_mode_update was not sent",
        )

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)
        assertEquals(2, factory.launches.size)
        val restarted = factory.launches[1].command
        assertEquals("plan", restarted.valueAfter("--permission-mode"))
        assertEquals(sessionId, restarted.valueAfter("--resume"))
    }

    @Test
    fun `set_mode during a turn sends the deferred notice`() {
        factory.script(TurnScript(listOf(MESSAGE_START, textDelta("partial"))))
        val manager = manager()
        val sessionId = newSessionId(manager)
        val running = CompletableFuture.supplyAsync { manager.prompt(sessionId, textPrompt("long")).stopReason }
        assertTrue(factory.writeSignal.tryAcquire(5, TimeUnit.SECONDS), "turn did not start")

        manager.setMode(sessionId, "plan")
        manager.cancel(sessionId)

        assertEquals("cancelled", running.get(5, TimeUnit.SECONDS))
        assertEquals(1, client.chunks().count { it == notice(messages.get("mode.deferred")) })
    }

    @Test
    fun `setOption model effort and autocompact apply on the next claude start with resume`() {
        factory.script(recorded(turn("one")), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))

        manager.setOption(sessionId, "model", "opus")
        manager.setOption(sessionId, "effort", "high")
        manager.setOption(sessionId, "autocompact", "200000")
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)

        assertEquals(2, factory.launches.size)
        val restarted = factory.launches[1].command
        assertEquals("opus", restarted.valueAfter("--model"))
        assertEquals("high", restarted.valueAfter("--effort"))
        assertEquals("200000", restarted.valueAfter("--autocompact"))
        assertEquals(sessionId, restarted.valueAfter("--resume"))
        assertEquals(
            SessionSettings(mode = "default", model = "opus", effort = "high", autocompact = "200000"),
            manager.settings(sessionId),
        )
    }

    @Test
    fun `setOption rejects an unknown config id and a value the option does not offer`() {
        val manager = manager()
        val sessionId = newSessionId(manager)

        val unknown = assertThrows(AcpError::class.java) { manager.setOption(sessionId, "other", "x") }
        assertEquals(AcpErrorCodes.INVALID_PARAMS, unknown.code)
        val badValue = assertThrows(AcpError::class.java) { manager.setOption(sessionId, "effort", "huge") }
        assertEquals(AcpErrorCodes.INVALID_PARAMS, badValue.code)
        assertEquals(SessionSettings(), manager.settings(sessionId))
    }

    @Test
    fun `set_mode rejects an unknown mode`() {
        val manager = manager()
        val sessionId = newSessionId(manager)

        val error = assertThrows(AcpError::class.java) { manager.setMode(sessionId, "unknownMode") }

        assertEquals(AcpErrorCodes.INVALID_PARAMS, error.code)
    }

    @Test
    fun `claude code settings pre-select the mode, model and effort of a new chat`() {
        writeUserSettings("""{"model":"opus","effortLevel":"high","permissions":{"defaultMode":"acceptEdits"}}""")
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals(
            SessionSettings(mode = "acceptEdits", model = "opus", effort = "high"),
            manager.settings(sessionId),
        )

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)
        val command = factory.launches.single().command
        assertEquals("opus", command.valueAfter("--model"))
        assertEquals("high", command.valueAfter("--effort"))
        assertEquals("acceptEdits", command.valueAfter("--permission-mode"))
    }

    @Test
    fun `a custom model id of claude code settings is the model of a new chat and is launched as it is`() {
        writeUserSettings("""{"model":"claude-opus-5-5"}""")
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("claude-opus-5-5", manager.settings(sessionId).model)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)
        assertEquals("claude-opus-5-5", factory.launches.single().command.valueAfter("--model"))
    }

    @Test
    fun `without claude code settings a new chat keeps the built-in defaults`() {
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        val settings = manager.settings(sessionId)
        assertEquals(Session.DEFAULT_MODE, settings.mode)
        assertEquals("default", settings.model)
        assertEquals("default", settings.effort)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)
        val command = factory.launches.single().command
        assertFalse(command.contains("--model"), "the launch has a --model flag: $command")
        assertFalse(command.contains("--effort"), "the launch has an --effort flag: $command")
        assertEquals("default", command.valueAfter("--permission-mode"))
    }

    @Test
    fun `a pre-selected model can be set back to the default`() {
        writeUserSettings("""{"model":"opus"}""")
        val manager = manager()
        val sessionId = newSessionId(manager)
        assertEquals("opus", manager.settings(sessionId).model)

        manager.setOption(sessionId, "model", "default")

        assertEquals("default", manager.settings(sessionId).model)
    }

    @Test
    fun `the ANTHROPIC_MODEL variable is the model of a new chat instead of claude code settings`() {
        writeUserSettings("""{"model":"opus"}""")
        env.variables = mapOf("ANTHROPIC_MODEL" to "haiku")
        val manager = manager()

        val sessionId = newSessionId(manager)

        assertEquals("haiku", manager.settings(sessionId).model)
    }

    @Test
    fun `a new chat reads claude code settings when it opens, not when an earlier chat did`() {
        writeUserSettings("""{"model":"opus"}""")
        val manager = manager()
        val first = newSessionId(manager)

        writeUserSettings("""{"model":"haiku"}""")
        val second = newSessionId(manager)

        assertEquals("opus", manager.settings(first).model)
        assertEquals("haiku", manager.settings(second).model)
    }

    @Test
    fun `loadSession takes the model of claude code settings`() {
        writeUserSettings("""{"model":"opus"}""")
        val sessionId = UUID.randomUUID().toString()
        val manager = manager()

        manager.loadSession(sessionId, cwd, null)

        assertEquals("opus", manager.settings(sessionId).model)
    }

    @Test
    fun `setOption rejects a model value that is not a model id`() {
        val manager = manager()
        val sessionId = newSessionId(manager)

        val error = assertThrows(AcpError::class.java) { manager.setOption(sessionId, "model", "a b") }

        assertEquals(AcpErrorCodes.INVALID_PARAMS, error.code)
        assertEquals(SessionSettings(), manager.settings(sessionId))
    }

    @Test
    fun `setOption accepts a custom model id and the launch passes it as it is`() {
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        manager.setOption(sessionId, "model", "claude-opus-5-5")
        assertEquals("claude-opus-5-5", manager.settings(sessionId).model)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)
        assertEquals("claude-opus-5-5", factory.launches.single().command.valueAfter("--model"))
    }

    @Test
    fun `setOption accepts a model id with the 1m context suffix and the launch passes it as it is`() {
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        manager.setOption(sessionId, "model", "opus[1m]")
        assertEquals("opus[1m]", manager.settings(sessionId).model)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)
        assertEquals("opus[1m]", factory.launches.single().command.valueAfter("--model"))
    }

    @Test
    fun `idle session releases its claude process and the next prompt resumes`() {
        factory.script(recorded(turn("one")), turn("two"))
        var now = 0L
        val manager = manager(idleMillis = 1_000L, clock = { now })
        val sessionId = newSessionId(manager)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("first")).stopReason)

        now = 999L
        manager.releaseIdleSessions()
        assertTrue(factory.runners.single().isAlive, "a recently used process must stay alive")

        now = 1_000L
        manager.releaseIdleSessions()
        assertFalse(factory.runners.single().isAlive, "an idle process must be stopped")

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)
        assertEquals(2, factory.launches.size)
        assertEquals(sessionId, factory.launches[1].command.valueAfter("--resume"))
    }

    @Test
    fun `process exit during a turn is reported and ends the turn`() {
        factory.script(TurnScript(listOf(MESSAGE_START), exit = 1 to listOf("boom")))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("x")).stopReason)

        assertEquals(notice(messages.get("process.exited", 1, "boom")), client.chunks().last())
    }

    @Test
    fun `a prompt while a turn runs is rejected with internal error`() {
        factory.script(TurnScript(listOf(MESSAGE_START)))
        val manager = manager()
        val sessionId = newSessionId(manager)
        val running = CompletableFuture.supplyAsync { manager.prompt(sessionId, textPrompt("a")).stopReason }
        assertTrue(factory.writeSignal.tryAcquire(5, TimeUnit.SECONDS), "turn did not start")

        val error = assertThrows(AcpError::class.java) { manager.prompt(sessionId, textPrompt("b")) }
        assertEquals(AcpErrorCodes.INTERNAL_ERROR, error.code)

        manager.cancel(sessionId)
        assertEquals("cancelled", running.get(5, TimeUnit.SECONDS))
    }

    @Test
    fun `shutdown stops the process and deletes the mcp config`() {
        factory.script(turn("done"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("x"))
        val mcpConfig = paths.runDir.resolve("$sessionId-mcp.json")
        assertTrue(Files.exists(mcpConfig))

        manager.shutdown()

        assertFalse(factory.runners.single().isAlive)
        assertFalse(Files.exists(mcpConfig))
    }

    @Test
    fun `new session sends available commands with skills`() {
        writeSkill()
        val manager = manager(commandProbe = CommandProbe { _, _, _, _ -> commandsJson() })

        newSessionId(manager)
        val update = awaitAvailableCommands()

        val commands = update["availableCommands"]!!.jsonArray.map { it.jsonObject }
        val mySkill = commands.filter { it.string("name") == "my-skill" }
        assertEquals(1, mySkill.size, "a skill is listed once, marked as a skill")
        val skill = mySkill.single()
        val meta = skill["_meta"]!!.jsonObject
        val air = meta["jetbrains"]!!.jsonObject["air"]!!.jsonObject
        assertEquals("skill", air.string("kind"))
        val compact = commands.single { it.string("name") == "compact" }
        assertNull(compact["_meta"])
    }

    @Test
    fun `skill reference in prompt is sent as slash command`() {
        writeSkill()
        factory.script(turn("ok"))
        val manager = manager(commandProbe = CommandProbe { _, _, _, _ -> commandsJson() })
        val sessionId = newSessionId(manager)
        awaitAvailableCommands()

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt($$"$my-skill run it")).stopReason)

        val line = factory.written.single()
        assertTrue(line.contains("/my-skill run it"), "the skill reference was not rewritten")
        assertFalse(line.contains($$"$my-skill"), "the skill reference was not rewritten")
    }

    @Test
    fun `probe failure sends no commands`() {
        val probed = CountDownLatch(1)
        val manager = manager(commandProbe = CommandProbe { _, _, _, _ -> probed.countDown(); null })
        newSessionId(manager)

        assertTrue(probed.await(5, TimeUnit.SECONDS), "the probe did not run")
        Thread.sleep(200) // a late update, if any, has time to arrive
        assertFalse(
            client.updates.any { (_, update) -> update.string("sessionUpdate") == "available_commands_update" },
            "available_commands_update was sent",
        )
    }

    @Test
    fun `command probe receives the user home of the bridge`() {
        val received = AtomicReference<Path>()
        val probed = CountDownLatch(1)
        val manager = manager(commandProbe = CommandProbe { _, _, userHome, _ -> received.set(userHome); probed.countDown(); null })
        newSessionId(manager)

        assertTrue(probed.await(5, TimeUnit.SECONDS), "the probe did not run")
        assertEquals(paths.userHome, received.get())
    }

    @Test
    fun `loadSession with a saved transcript starts claude with resume`() {
        val sessionId = UUID.randomUUID().toString()
        val projectDir = Files.createDirectories(tmp.resolve(".claude").resolve("projects").resolve("some-project"))
        Files.writeString(projectDir.resolve("$sessionId.jsonl"), USER_PROMPT_LINE)
        factory.script(turn("ok"))
        val manager = manager()

        assertEquals(Session.DEFAULT_MODE, manager.loadSession(sessionId, cwd, null).modeId)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        assertEquals(sessionId, factory.launches.single().command.valueAfter("--resume"))
    }

    @Test
    fun `loadSession without a saved transcript starts claude with the session id`() {
        val sessionId = UUID.randomUUID().toString()
        factory.script(turn("ok"))
        val manager = manager()

        manager.loadSession(sessionId, cwd, null)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        val command = factory.launches.single().command
        assertEquals(sessionId, command.valueAfter("--session-id"))
        assertFalse(command.contains("--resume"))
    }

    @Test
    fun `loadSession with a transcript that has no conversation line starts claude with the session id`() {
        val sessionId = UUID.randomUUID().toString()
        val projectDir = Files.createDirectories(tmp.resolve(".claude").resolve("projects").resolve("some-project"))
        Files.writeString(projectDir.resolve("$sessionId.jsonl"), """{"type":"summary","summary":"x"}""")
        factory.script(turn("ok"))
        val manager = manager()

        manager.loadSession(sessionId, cwd, null)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        val command = factory.launches.single().command
        assertEquals(sessionId, command.valueAfter("--session-id"))
        assertFalse(command.contains("--resume"))
    }

    @Test
    fun `loadSession of a legacy chat copies it to the own folder, resumes it there and keeps the origin`() {
        val sessionId = UUID.randomUUID().toString()
        val origin = writeTranscriptIn(paths.defaultClaudeDir, sessionId, USER_PROMPT_LINE)
        factory.script(turn("ok"))
        val manager = manager()

        manager.loadSession(sessionId, cwd, null)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        assertTrue(Files.exists(projectFolderIn(defaultDir()).resolve("$sessionId.jsonl")), "the transcript was not copied")
        assertTrue(Files.exists(origin), "the legacy transcript was removed")
        assertEquals(sessionId, factory.launches.single().command.valueAfter("--resume"))
        assertEquals(
            CcAgentsSeatsForAirPaths.toPortable(defaultDir()),
            factory.launches.single().env[ClaudeLocator.CONFIG_DIR_ENV],
        )
    }

    @Test
    fun `loadSession with the id in both folders keeps the own transcript and copies nothing`() {
        val sessionId = UUID.randomUUID().toString()
        val legacy = writeTranscriptIn(paths.defaultClaudeDir, sessionId, USER_PROMPT_LINE)
        val own = writeTranscriptIn(defaultDir(), sessionId, USER_PROMPT_LINE, customTitleLine(sessionId, "Own"))
        val legacyBefore = Files.readString(legacy)
        factory.script(turn("ok"))
        val manager = manager()

        manager.loadSession(sessionId, cwd, null)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        assertTrue(Files.readString(own).contains(customTitleLine(sessionId, "Own")), "the own transcript was replaced")
        assertEquals(legacyBefore, Files.readString(legacy), "the legacy transcript was changed")
        assertEquals(sessionId, factory.launches.single().command.valueAfter("--resume"))
    }

    @Test
    fun `loadSession fails when the legacy copy fails and does not start claude`() {
        val sessionId = UUID.randomUUID().toString()
        writeTranscriptIn(paths.defaultClaudeDir, sessionId, USER_PROMPT_LINE)
        // A regular file in place of the projects folder of the own folder blocks the copy.
        Files.createDirectories(defaultDir())
        Files.writeString(defaultDir().resolve("projects"), "not a folder")
        val manager = manager()

        val error = assertThrows(AcpError::class.java) { manager.loadSession(sessionId, cwd, null) }

        assertEquals(messages.get("session.legacyCopyFailed"), error.message)
        assertTrue(factory.launches.isEmpty(), "claude was started")
    }

    @Test
    fun `loadSession fails when the legacy projects folder is a symbolic link`() {
        val sessionId = UUID.randomUUID().toString()
        // The legacy projects folder is a link to a folder that holds the transcript: the copy writes nothing.
        val linkedProjects = tmp.resolve("linked-projects")
        val linkedProject = Files.createDirectories(linkedProjects.resolve(TranscriptIndex.encodeCwd(cwd)))
        Files.writeString(linkedProject.resolve("$sessionId.jsonl"), USER_PROMPT_LINE)
        Files.createDirectories(paths.defaultClaudeDir)
        try {
            Files.createSymbolicLink(paths.defaultClaudeDir.resolve("projects"), linkedProjects)
        } catch (_: IOException) {
            Assumptions.assumeTrue(false, "symbolic links are not available")
        } catch (_: UnsupportedOperationException) {
            Assumptions.assumeTrue(false, "symbolic links are not supported")
        } catch (_: SecurityException) {
            Assumptions.assumeTrue(false, "symbolic links are not permitted")
        }
        val manager = manager()

        val error = assertThrows(AcpError::class.java) { manager.loadSession(sessionId, cwd, null) }

        assertEquals(messages.get("session.legacyCopyFailed"), error.message)
        assertTrue(factory.launches.isEmpty(), "claude was started")
    }

    @Test
    fun `loadSession of an open session answers its current mode`() {
        val sessionId = UUID.randomUUID().toString()
        val manager = manager()
        manager.loadSession(sessionId, cwd, null)
        manager.setMode(sessionId, "plan")

        assertEquals("plan", manager.loadSession(sessionId, cwd, null).modeId)
    }

    @Test
    fun `loadSession rejects a sessionId that is not a uuid`() {
        val error = assertThrows(AcpError::class.java) { manager().loadSession("../x", cwd, null) }

        assertEquals(AcpErrorCodes.INVALID_PARAMS, error.code)
    }

    @Test
    fun `deleteSession removes the saved transcript and the subagent folder`() {
        val sessionId = UUID.randomUUID().toString()
        val projectDir = Files.createDirectories(tmp.resolve(".claude").resolve("projects").resolve("some-project"))
        val transcript = Files.writeString(projectDir.resolve("$sessionId.jsonl"), "")
        val other = Files.writeString(projectDir.resolve("${UUID.randomUUID()}.jsonl"), "")
        val subagents = Files.createDirectories(projectDir.resolve(sessionId).resolve("subagents"))
        Files.writeString(subagents.resolve("agent-1.jsonl"), "")

        assertEquals(2, manager().deleteSession(sessionId))

        assertFalse(Files.exists(transcript))
        assertFalse(Files.exists(projectDir.resolve(sessionId)))
        assertTrue(Files.exists(other))
    }

    @Test
    fun `deleteSession of the default account also deletes the legacy copy`() {
        val sessionId = UUID.randomUUID().toString()
        val legacy = writeTranscriptIn(paths.defaultClaudeDir, sessionId, USER_PROMPT_LINE)
        val own = writeTranscriptIn(defaultDir(), sessionId, USER_PROMPT_LINE)

        assertEquals(2, manager().deleteSession(sessionId))

        assertFalse(Files.exists(legacy), "the legacy transcript was kept")
        assertFalse(Files.exists(own), "the own transcript was kept")
    }

    @Test
    fun `deleteSession closes an open session`() {
        val sessionId = UUID.randomUUID().toString()
        val manager = manager()
        manager.loadSession(sessionId, cwd, null)

        assertEquals(0, manager.deleteSession(sessionId))

        val error = assertThrows(AcpError::class.java) { manager.prompt(sessionId, textPrompt("hi")) }
        assertEquals(AcpErrorCodes.INVALID_PARAMS, error.code)
    }

    @Test
    fun `deleteSession rejects a sessionId that is not a uuid`() {
        val error = assertThrows(AcpError::class.java) { manager().deleteSession("../x") }

        assertEquals(AcpErrorCodes.INVALID_PARAMS, error.code)
    }

    @Test
    fun `listSessions returns the saved conversations of the cwd`() {
        val sessionId = UUID.randomUUID().toString()
        writeTranscript(sessionId, USER_PROMPT_LINE)

        val summaries = manager().listSessions(cwd)

        assertEquals(1, summaries.size)
        assertEquals(sessionId, summaries.single().sessionId)
        assertEquals("first prompt", summaries.single().title)
    }

    @Test
    fun `listSessions of the default account shows legacy transcripts from the user claude folder`() {
        val sessionId = UUID.randomUUID().toString()
        writeTranscriptIn(paths.defaultClaudeDir, sessionId, USER_PROMPT_LINE)

        val summaries = manager().listSessions(cwd)

        assertTrue(summaries.any { it.sessionId == sessionId }, "the legacy transcript is not listed")
    }

    @Test
    fun `listSessions prefers the own folder when an id exists in both`() {
        val sessionId = UUID.randomUUID().toString()
        writeTranscriptIn(paths.defaultClaudeDir, sessionId, USER_PROMPT_LINE)
        writeTranscriptIn(defaultDir(), sessionId, USER_PROMPT_LINE, customTitleLine(sessionId, "Own"))

        val listed = manager().listSessions(cwd).filter { it.sessionId == sessionId }

        assertEquals(listOf("Own"), listed.map { it.title })
    }

    @Test
    fun `listSessions of the origin falls back to the legacy transcript of an old default association`() {
        val work = ProfileStore(paths).add("Work")
        val sessionId = UUID.randomUUID().toString()
        SessionAccounts(paths).record(sessionId, origin = work.id, account = Profile.DEFAULT_ID, copiedTo = null)
        writeTranscriptIn(paths.defaultClaudeDir, sessionId, USER_PROMPT_LINE)

        val listed = manager(work.id).listSessions(cwd)

        assertTrue(listed.any { it.sessionId == sessionId }, "the legacy transcript of the default account is not listed")
    }

    @Test
    fun `loadSession of a chat whose association points to the default account resumes its legacy transcript`() {
        val work = ProfileStore(paths).add("Work")
        val sessionId = UUID.randomUUID().toString()
        SessionAccounts(paths).record(sessionId, origin = work.id, account = Profile.DEFAULT_ID, copiedTo = null)
        val legacy = writeTranscriptIn(paths.defaultClaudeDir, sessionId, USER_PROMPT_LINE)
        factory.script(turn("ok"))
        val manager = manager(work.id)

        manager.loadSession(sessionId, cwd, null)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        assertTrue(Files.exists(projectFolderIn(defaultDir()).resolve("$sessionId.jsonl")), "the transcript was not copied")
        assertTrue(Files.exists(legacy), "the legacy transcript was removed")
        val launch = factory.launches.single()
        assertEquals(sessionId, launch.command.valueAfter("--resume"))
        assertEquals(CcAgentsSeatsForAirPaths.toPortable(defaultDir()), launch.env[ClaudeLocator.CONFIG_DIR_ENV])
    }

    @Test
    fun `loadSession with replay sends the saved conversation before answering`() {
        val sessionId = UUID.randomUUID().toString()
        writeTranscript(sessionId, USER_PROMPT_LINE, ASSISTANT_HI_LINE)
        val manager = manager()

        manager.loadSession(sessionId, cwd, null, replay = true)

        val updates = client.updates.filter { it.first == sessionId }.map { it.second }
        val userIndex = updates.indexOfFirst {
            it.string("sessionUpdate") == "user_message_chunk" && it.contentText() == "first prompt"
        }
        val agentIndex = updates.indexOfFirst {
            it.string("sessionUpdate") == "agent_message_chunk" && it.contentText() == "Hi"
        }
        assertTrue(userIndex >= 0, "updates were $updates")
        assertTrue(agentIndex > userIndex, "updates were $updates")
    }

    @Test
    fun `loadSession without replay sends no history`() {
        val sessionId = UUID.randomUUID().toString()
        writeTranscript(sessionId, USER_PROMPT_LINE, ASSISTANT_HI_LINE)
        val manager = manager()

        manager.loadSession(sessionId, cwd, null)

        assertFalse(
            client.updates.any { (id, update) ->
                id == sessionId && update.string("sessionUpdate") == "user_message_chunk"
            },
            "the history was replayed",
        )
    }

    @Test
    fun `result sends usage_update with context and cost, and the prompt answers its usage`() {
        factory.script(TurnScript(listOf(MESSAGE_START, ASSISTANT_USAGE, RESULT_WITH_USAGE)))
        val manager = manager()
        val sessionId = newSessionId(manager)

        val outcome = manager.prompt(sessionId, textPrompt("hi"))

        assertEquals("end_turn", outcome.stopReason)
        assertEquals(
            buildJsonObject {
                put("inputTokens", 12L)
                put("outputTokens", 5L)
                put("cachedReadTokens", 0L)
                put("cachedWriteTokens", 0L)
                put("totalTokens", 17L)
            },
            outcome.usage,
        )
        val update = usageUpdates().single()
        assertEquals(1550.0, update.number("used"))
        assertEquals(200_000.0, update.number("size"))
        val cost = update.getValue("cost").jsonObject
        assertEquals(0.0012, cost.number("amount"), 1e-9)
        assertEquals("USD", cost.string("currency"))
    }

    @Test
    fun `session cost adds the growth of each process and restarts from zero with a new process`() {
        factory.script(turnWithCost(0.5), turnWithCost(0.75), turnWithCost(0.1))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("one"))
        manager.prompt(sessionId, textPrompt("two"))
        manager.setMode(sessionId, "plan")
        manager.prompt(sessionId, textPrompt("three"))

        val costs = usageUpdates().map { it.getValue("cost").jsonObject.number("amount") }
        assertEquals(3, costs.size)
        assertEquals(0.5, costs[0], 1e-9)
        assertEquals(0.75, costs[1], 1e-9)
        assertEquals(0.85, costs[2], 1e-9)
    }

    @Test
    fun `plan limit warning is announced once per change and recorded in the usage file`() {
        factory.script(
            TurnScript(listOf(MESSAGE_START, RATE_WARNING, RATE_WARNING, RATE_ALLOWED, RATE_REJECTED, RESULT_SUCCESS)),
        )
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        val limits = client.chunks().filter { it.contains("Claude plan:") }
        assertEquals(2, limits.size, "chunks were ${client.chunks()}")
        assertTrue(limits[0].startsWith("\n\nClaude plan: 5-hour limit is at 85% (resets "), limits[0])
        assertTrue(limits[1].startsWith("\n\nClaude plan: 5-hour limit reached (resets "), limits[1])
        assertEquals("rejected", UsageStore(paths).load(Profile.DEFAULT_ID)!!.windows.getValue("five_hour").status)
    }

    @Test
    fun `session info title is sent on the first prompt only`() {
        factory.script(turn("one"), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        manager.prompt(sessionId, textPrompt("\n   \nFix the login bug\nmore detail"))
        manager.prompt(sessionId, textPrompt("second question"))

        assertEquals(listOf("Fix the login bug"), sessionInfoTitles())
    }

    @Test
    fun `session info title is cut to sixty characters with an ellipsis`() {
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        manager.prompt(sessionId, textPrompt("  ${"x".repeat(70)}  "))

        assertEquals(listOf("x".repeat(60) + "…"), sessionInfoTitles())
    }

    @Test
    fun `a session that resumed a transcript sends no title`() {
        val sessionId = UUID.randomUUID().toString()
        val projectDir = Files.createDirectories(tmp.resolve(".claude").resolve("projects").resolve("some-project"))
        Files.writeString(projectDir.resolve("$sessionId.jsonl"), "")
        factory.script(turn("ok"))
        val manager = manager()
        manager.loadSession(sessionId, cwd, null)

        manager.prompt(sessionId, textPrompt("hi"))

        assertEquals(emptyList<String>(), sessionInfoTitles())
    }

    @Test
    fun `session info title follows a rename written to the transcript`() {
        factory.script(turn("one"), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        manager.prompt(sessionId, textPrompt("hello"))
        writeTranscriptIn(defaultDir(), sessionId, customTitleLine(sessionId, "Renamed"))
        manager.prompt(sessionId, textPrompt("second question"))

        assertEquals(listOf("hello", "Renamed"), sessionInfoTitles())
    }

    @Test
    fun `session info title is sent before the prompt that renamed it completes`() {
        val manager = manager()
        val sessionId = newSessionId(manager)
        val renamed = customTitleLine(sessionId, "Renamed")
        factory.script(
            TurnScript(
                textTurnLines("Hi"),
                beforeResult = { writeTranscriptIn(defaultDir(), sessionId, renamed) },
            ),
        )

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hello")).stopReason)

        // The title is sent when the turn ends, before the prompt that renamed it returns.
        assertEquals(listOf("hello", "Renamed"), sessionInfoTitles())
    }

    @Test
    fun `an unchanged custom title is sent only once`() {
        factory.script(turn("one"), turn("two"), turn("three"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        manager.prompt(sessionId, textPrompt("hello"))
        writeTranscriptIn(defaultDir(), sessionId, customTitleLine(sessionId, "Renamed"))
        manager.prompt(sessionId, textPrompt("second question"))
        manager.prompt(sessionId, textPrompt("third question"))

        assertEquals(listOf("hello", "Renamed"), sessionInfoTitles())
    }

    @Test
    fun `a resumed session with a custom title announces it after its first turn`() {
        val sessionId = UUID.randomUUID().toString()
        writeTranscriptIn(paths.defaultClaudeDir, sessionId, USER_PROMPT_LINE, customTitleLine(sessionId, "Saved name"))
        factory.script(turn("ok"))
        val manager = manager()
        manager.loadSession(sessionId, cwd, null)

        manager.prompt(sessionId, textPrompt("hi"))

        assertEquals(listOf("Saved name"), sessionInfoTitles())
    }

    @Test
    fun `a failure while announcing the custom title still completes the prompt`() {
        val broken = ProfileStore(paths).add("Broken")
        val configDir = broken.configDir!!
        // A NUL character in the config dir makes claudeDirOf throw InvalidPathException when the title is read.
        val profiles = Files.readString(paths.profilesFile)
        Files.writeString(paths.profilesFile, profiles.replace(configDir, "$configDir\\u0000"))
        factory.script(turn("ok"))
        val manager = manager(broken.id)
        val sessionId = newSessionId(manager)

        val running = CompletableFuture.supplyAsync { manager.prompt(sessionId, textPrompt("hi")).stopReason }

        assertEquals("end_turn", running.get(5, TimeUnit.SECONDS))
        assertTrue(bridgeLogText().contains("title announce failed"), "the title announcement did not fail")
    }

    @Test
    fun `listSessions shows the custom title`() {
        val sessionId = UUID.randomUUID().toString()
        writeTranscript(sessionId, USER_PROMPT_LINE, customTitleLine(sessionId, "Renamed"))

        val summaries = manager().listSessions(cwd)

        assertEquals(1, summaries.size)
        assertEquals("Renamed", summaries.single().title)
    }

    @Test
    fun `new session sends the account label of its profile after the answer`() {
        val manager = manager()
        newSessionId(manager)

        val deadline = System.currentTimeMillis() + 5_000L
        while (client.authStatuses.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        val name = ProfileStore(paths).load().find(Profile.DEFAULT_ID)!!.name
        assertEquals(listOf(name), client.authStatuses.toList())
    }

    @Test
    fun `unified rate limit windows of a claude line are each recorded as a percentage`() {
        factory.script(TurnScript(listOf(MESSAGE_START, RATE_UNIFIED, RESULT_SUCCESS)))
        val manager = manager()
        val sessionId = newSessionId(manager)

        manager.prompt(sessionId, textPrompt("hi"))

        val windows = UsageStore(paths).load(Profile.DEFAULT_ID)!!.windows
        assertEquals(5.0, windows.getValue("five_hour").utilizationPercent!!, 1e-9)
        assertEquals(10.0, windows.getValue("seven_day").utilizationPercent!!, 1e-9)
    }

    @Test
    fun `claude resumed on its own after a background task runs an announced autonomous turn`() {
        factory.script(turn("one"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("start")).stopReason)

        factory.runners.single().emit(listOf(INIT_LINE, AUTONOMOUS_TEXT, RESULT_WITH_USAGE))

        val updates = client.updates.map { it.second }
        val spawned = updates.single { it.string("sessionUpdate") == "async_task_spawned" }
        assertEquals("turn-1", spawned.string("asyncTaskId"))
        assertEquals("turn", spawned.string("taskType"))
        assertEquals("false", spawned.string("showInTranscript"))
        assertTrue(client.chunks().contains("Background done."), "chunks were ${client.chunks()}")
        val state = updates.single { it.string("sessionUpdate") == "async_task_state_update" }
        assertEquals("turn-1", state.string("asyncTaskId"))
        assertEquals("completed", state.string("state"))
        assertEquals(2, usageUpdates().size, "the autonomous result records its usage too")
        assertEquals(1, factory.launches.size)

        // The next prompt still runs on the same process, and its own result ends it.
        factory.script(turn("two"))
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("next")).stopReason)
        assertEquals(1, factory.launches.size)
    }

    @Test
    fun `a rename during an autonomous turn is announced at its end`() {
        factory.script(turn("one"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("start")).stopReason)
        val runner = factory.runners.single()
        runner.emit(listOf(INIT_LINE, AUTONOMOUS_TEXT))

        // claude writes the /rename during the autonomous turn, before the result that ends it.
        writeTranscriptIn(defaultDir(), sessionId, customTitleLine(sessionId, "Renamed"))
        runner.emit(listOf(RESULT_WITH_USAGE))

        assertEquals(listOf("start", "Renamed"), sessionInfoTitles())
        val updates = client.updates.map { it.second }
        val state = updates.single { it.string("sessionUpdate") == "async_task_state_update" }
        assertEquals("completed", state.string("state"))
    }

    @Test
    fun `stopAsyncTask writes a stop_task request for an active background task only`() {
        factory.script(turn("one"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("start"))
        factory.runners.single().emit(listOf(BACKGROUND_TASK_STARTED))

        assertTrue(manager.stopAsyncTask(sessionId, "b4dl350fc"))
        assertFalse(manager.stopAsyncTask(sessionId, "unknown-task"))

        val request = Json.parseToJsonElement(factory.controls.single()).jsonObject
        assertEquals("control_request", request.string("type"))
        assertTrue(request.string("request_id")!!.isNotBlank())
        val inner = request["request"]!!.jsonObject
        assertEquals("stop_task", inner.string("subtype"))
        assertEquals("b4dl350fc", inner.string("task_id"))
    }

    @Test
    fun `setting changed during a turn does not stop claude while a background task runs`() {
        factory.script(TurnScript(listOf(MESSAGE_START, textDelta("partial"))), turn("next"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        val running = CompletableFuture.supplyAsync { manager.prompt(sessionId, textPrompt("long")).stopReason }
        assertTrue(factory.writeSignal.tryAcquire(5, TimeUnit.SECONDS), "turn did not start")
        factory.runners.single().emit(listOf(BACKGROUND_TASK_STARTED))

        manager.setOption(sessionId, "effort", "high")
        factory.runners.single().emit(listOf(RESULT_SUCCESS))

        assertEquals("end_turn", running.get(5, TimeUnit.SECONDS))
        assertTrue(factory.runners.single().isAlive, "the process was stopped while a background task runs")
        assertTrue(failedTaskUpdates().isEmpty(), "a background task was failed: ${failedTaskUpdates()}")
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("next")).stopReason)
        assertEquals(1, factory.launches.size, "the process restarted while a background task runs")
    }

    @Test
    fun `pending restart applies once the background task ends`() {
        factory.script(recorded(TurnScript(listOf(MESSAGE_START, textDelta("partial")))), turn("next"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        val running = CompletableFuture.supplyAsync { manager.prompt(sessionId, textPrompt("long")).stopReason }
        assertTrue(factory.writeSignal.tryAcquire(5, TimeUnit.SECONDS), "turn did not start")
        factory.runners.single().emit(listOf(BACKGROUND_TASK_STARTED))
        manager.setOption(sessionId, "effort", "high")
        factory.runners.single().emit(listOf(RESULT_SUCCESS))
        assertEquals("end_turn", running.get(5, TimeUnit.SECONDS))
        assertTrue(factory.runners.single().isAlive, "the process was stopped while a background task runs")

        factory.runners.single().emit(listOf(BACKGROUND_TASK_COMPLETED))

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("again")).stopReason)
        assertEquals(2, factory.launches.size)
        assertFalse(factory.runners.first().isAlive, "the old process was not stopped for the restart")
        val restarted = factory.launches[1].command
        assertEquals(sessionId, restarted.valueAfter("--resume"))
        assertEquals("high", restarted.valueAfter("--effort"))
    }

    @Test
    fun `setting changed between turns does not stop claude while a background task runs`() {
        factory.script(turn("one"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        factory.runners.single().emit(listOf(BACKGROUND_TASK_STARTED))

        manager.setOption(sessionId, "effort", "high")

        assertTrue(factory.runners.single().isAlive, "the process was stopped while a background task runs")
        assertTrue(failedTaskUpdates().isEmpty(), "a background task was failed: ${failedTaskUpdates()}")
        assertEquals(1, client.chunks().count { it == notice(messages.get("config.deferred")) })
    }

    @Test
    fun `setting changed during an autonomous turn does not stop claude`() {
        factory.script(turn("one"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("start"))
        factory.runners.single().emit(listOf(INIT_LINE, AUTONOMOUS_TEXT))

        manager.setOption(sessionId, "effort", "high")

        assertTrue(factory.runners.single().isAlive, "the process was stopped during an autonomous turn")
        assertEquals(1, factory.launches.size)
    }

    @Test
    fun `account switch waits for a background task`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("one"), turn("two"), turn("three"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        writeTranscriptIn(defaultDir(), sessionId, USER_PROMPT_LINE, ASSISTANT_HI_LINE)
        factory.runners.single().emit(listOf(BACKGROUND_TASK_STARTED))

        manager.setOption(sessionId, "account", work.id)

        assertTrue(factory.runners.single().isAlive, "the process was stopped for a switch that waits for the task")
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)
        assertEquals(1, factory.launches.size, "the process restarted while a background task runs")
        assertTrue(failedTaskUpdates().isEmpty(), "a background task was failed: ${failedTaskUpdates()}")

        factory.runners.single().emit(listOf(BACKGROUND_TASK_COMPLETED))
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("third")).stopReason)
        assertEquals(2, factory.launches.size)
        assertEquals(work.configDir, factory.launches[1].env[ClaudeLocator.CONFIG_DIR_ENV])
        assertEquals(sessionId, factory.launches[1].command.valueAfter("--resume"))
    }

    @Test
    fun `same value does not request a restart`() {
        factory.script(turn("one"), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))

        // The defaults are model default, effort default and autocompact auto: setting them again changes nothing.
        manager.setOption(sessionId, "model", "default")
        manager.setOption(sessionId, "effort", "default")
        manager.setOption(sessionId, "autocompact", "auto")

        assertTrue(factory.runners.single().isAlive, "a setting already in use stopped the process")
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)
        assertEquals(1, factory.launches.size, "the process restarted for a setting already in use")
    }

    @Test
    fun `deferred notice is sent once per turn`() {
        factory.script(
            TurnScript(listOf(MESSAGE_START, textDelta("partial"))),
            TurnScript(listOf(MESSAGE_START, textDelta("partial"))),
        )
        val manager = manager()
        val sessionId = newSessionId(manager)
        val running = CompletableFuture.supplyAsync { manager.prompt(sessionId, textPrompt("long")).stopReason }
        assertTrue(factory.writeSignal.tryAcquire(5, TimeUnit.SECONDS), "turn did not start")

        manager.setOption(sessionId, "effort", "high")
        manager.setOption(sessionId, "model", "opus")
        factory.runners.single().emit(listOf(RESULT_SUCCESS))

        assertEquals("end_turn", running.get(5, TimeUnit.SECONDS))
        assertEquals(1, client.chunks().count { it == notice(messages.get("config.deferred")) })

        // The first change restarts claude on the next prompt, so the second turn runs on the new process.
        val next = CompletableFuture.supplyAsync { manager.prompt(sessionId, textPrompt("again")).stopReason }
        assertTrue(factory.writeSignal.tryAcquire(5, TimeUnit.SECONDS), "the next turn did not start")
        manager.setOption(sessionId, "autocompact", "200000")
        factory.runners.last().emit(listOf(RESULT_SUCCESS))

        assertEquals("end_turn", next.get(5, TimeUnit.SECONDS))
        assertEquals(2, client.chunks().count { it == notice(messages.get("config.deferred")) })
    }

    @Test
    fun `deferred notice starts and ends with a blank line so the client cannot glue it to the text around it`() {
        factory.script(TurnScript(listOf(MESSAGE_START, textDelta("partial"))))
        val manager = manager()
        val sessionId = newSessionId(manager)
        val running = CompletableFuture.supplyAsync { manager.prompt(sessionId, textPrompt("long")).stopReason }
        assertTrue(factory.writeSignal.tryAcquire(5, TimeUnit.SECONDS), "turn did not start")

        manager.setOption(sessionId, "effort", "high")
        factory.runners.single().emit(listOf(RESULT_SUCCESS))

        assertEquals("end_turn", running.get(5, TimeUnit.SECONDS))
        val sentence = messages.get("config.deferred")
        val notices = client.chunks().filter { it.contains(sentence) }
        assertEquals(1, notices.size, "chunks were ${client.chunks()}")
        assertTrue(notices.single().startsWith("\n\n"), "notice was ${notices.single()}")
        assertTrue(notices.single().endsWith("\n\n"), "notice was ${notices.single()}")
    }

    @Test
    fun `stopAsyncTask interrupts the running autonomous turn and refuses a turn that is not running`() {
        factory.script(turn("one"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("start"))
        factory.runners.single().emit(listOf(INIT_LINE, AUTONOMOUS_TEXT))

        assertTrue(manager.stopAsyncTask(sessionId, "turn-1"))
        assertFalse(manager.stopAsyncTask(sessionId, "turn-2"))

        assertEquals(1, factory.controls.size)
        val request = Json.parseToJsonElement(factory.controls.single()).jsonObject
        assertEquals("interrupt", request["request"]!!.jsonObject.string("subtype"))
    }

    @Test
    fun `the account option lists every profile with the account of the bridge as its value`() {
        val work = ProfileStore(paths).add("Work")
        val manager = manager()

        val option = accountOptionOf(manager.configOptions(newSessionId(manager)))

        assertEquals(ProfileStore(paths).load().profiles.map { it.id to it.name }, accountChoices(option))
        assertEquals(Profile.DEFAULT_ID, option.string("currentValue"))
        val fromWork = manager(work.id)
        assertEquals(work.id, accountValueOf(fromWork.configOptions(newSessionId(fromWork))))
    }

    @Test
    fun `switching the account without a turn copies the transcript and the next prompt resumes it there`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("one"), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        val origin = writeTranscriptIn(defaultDir(), sessionId, USER_PROMPT_LINE, ASSISTANT_HI_LINE)
        val subagents = Files.createDirectories(projectFolderIn(defaultDir()).resolve(sessionId).resolve("subagents"))
        Files.writeString(subagents.resolve("agent-1.jsonl"), ASSISTANT_HI_LINE)

        manager.setOption(sessionId, "account", work.id)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)

        assertEquals(2, factory.launches.size)
        val restarted = factory.launches[1]
        assertEquals(work.configDir, restarted.env[ClaudeLocator.CONFIG_DIR_ENV])
        assertEquals(sessionId, restarted.command.valueAfter("--resume"))
        val copied = projectFolderIn(configFolderOf(work))
        assertTrue(Files.exists(copied.resolve("$sessionId.jsonl")), "the transcript was not copied")
        assertTrue(
            Files.exists(copied.resolve(sessionId).resolve("subagents").resolve("agent-1.jsonl")),
            "the subagent folder was not copied",
        )
        // The own folder of the default account is not watched by Air, so the origin keeps its copy (ADR-011).
        assertTrue(Files.exists(origin), "the origin account lost its transcript")
        assertTrue(
            Files.exists(projectFolderIn(defaultDir()).resolve(sessionId)),
            "the origin account lost its subagent folder",
        )
        assertFalse(
            Files.exists(projectFolderIn(paths.defaultClaudeDir).resolve("$sessionId.jsonl")),
            "the chat was written to the user claude folder",
        )
        assertTrue(client.authStatuses.contains(work.name), "authStatuses were ${client.authStatuses}")
        assertEquals(
            SessionAccounts.Entry(origin = Profile.DEFAULT_ID, account = work.id, copies = setOf(work.id)),
            SessionAccounts(paths).find(sessionId),
        )
    }

    @Test
    fun `switching during a turn answers at once, copies on the next prompt and keeps the running process`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(TurnScript(listOf(MESSAGE_START, textDelta("partial"))), turn("next"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        val running = CompletableFuture.supplyAsync { manager.prompt(sessionId, textPrompt("long")).stopReason }
        assertTrue(factory.writeSignal.tryAcquire(5, TimeUnit.SECONDS), "turn did not start")
        writeTranscriptIn(defaultDir(), sessionId, USER_PROMPT_LINE, ASSISTANT_HI_LINE)
        val copy = projectFolderIn(configFolderOf(work)).resolve("$sessionId.jsonl")

        manager.setOption(sessionId, "account", work.id)

        assertEquals(work.id, accountValueOf(manager.configOptions(sessionId)), "the selector did not answer at once")
        assertFalse(running.isDone, "the turn ended before the test finished it")
        assertTrue(factory.runners.single().isAlive, "the running process was stopped")
        assertFalse(Files.exists(copy), "the transcript was copied during the turn")

        factory.runners.single().emit(listOf(RESULT_SUCCESS))
        assertEquals("end_turn", running.get(5, TimeUnit.SECONDS))
        assertFalse(Files.exists(copy), "the transcript was copied when the turn ended")

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("next")).stopReason)
        assertTrue(Files.exists(copy), "the transcript was not copied on the next prompt")
        assertEquals(2, factory.launches.size)
        assertEquals(work.configDir, factory.launches[1].env[ClaudeLocator.CONFIG_DIR_ENV])
        assertEquals(sessionId, factory.launches[1].command.valueAfter("--resume"))
    }

    @Test
    fun `a new session that never started switches without copying and starts with the session id`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.setOption(sessionId, "account", work.id)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        val launch = factory.launches.single()
        assertEquals(work.configDir, launch.env[ClaudeLocator.CONFIG_DIR_ENV])
        assertEquals(sessionId, launch.command.valueAfter("--session-id"))
        assertFalse(launch.command.contains("--resume"))
        assertFalse(Files.exists(configFolderOf(work).resolve("projects")), "a session that never started was copied")
        assertEquals(emptySet<String>(), SessionAccounts(paths).find(sessionId)?.copies)
    }

    @Test
    fun `switching to an account that is not signed in starts nothing and keeps the pending account`() {
        val work = ProfileStore(paths).add("Work")
        env.signedOut.add(work.configDir!!)
        factory.script(turn("one"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        writeTranscriptIn(paths.defaultClaudeDir, sessionId, USER_PROMPT_LINE, ASSISTANT_HI_LINE)
        manager.setOption(sessionId, "account", work.id)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)

        assertEquals(notice(messages.get("profile.notConnected", work.name)), client.chunks().last())
        assertEquals(1, factory.launches.size, "claude was started")
        assertFalse(Files.exists(configFolderOf(work).resolve("projects")), "the transcript was copied")
        assertEquals(work.id, manager.settings(sessionId).account)
        assertEquals(work.id, accountValueOf(manager.configOptions(sessionId)))
    }

    @Test
    fun `a failed copy cancels the switch and the process starts on the account in use`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("one"), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        writeTranscriptIn(defaultDir(), sessionId, USER_PROMPT_LINE, ASSISTANT_HI_LINE)
        // A regular file in place of the projects folder of the new account blocks the copy.
        Files.createDirectories(configFolderOf(work))
        Files.writeString(configFolderOf(work).resolve("projects"), "not a folder")
        manager.setOption(sessionId, "account", work.id)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)

        val origin = ProfileStore(paths).load().find(Profile.DEFAULT_ID)!!.name
        assertTrue(
            client.chunks().contains(notice(messages.get("account.switchFailed", work.name, origin))),
            "chunks were ${client.chunks()}",
        )
        assertEquals(2, factory.launches.size)
        assertEquals(sessionId, factory.launches[1].command.valueAfter("--resume"))
        assertEquals(
            ProfileStore(paths).load().find(Profile.DEFAULT_ID)!!.configDir,
            factory.launches[1].env[ClaudeLocator.CONFIG_DIR_ENV],
            "the process did not start on the account in use",
        )
        assertEquals(Profile.DEFAULT_ID, manager.settings(sessionId).account)
        assertEquals(Profile.DEFAULT_ID, accountValueOf(configUpdates().last()["configOptions"]!!.jsonArray))
        assertNull(SessionAccounts(paths).find(sessionId))
        assertTrue(
            Files.exists(projectFolderIn(defaultDir()).resolve("$sessionId.jsonl")),
            "a cancelled switch removed the origin transcript",
        )
    }

    @Test
    fun `an account that is not in profiles json is an invalid-params error`() {
        val manager = manager()
        val sessionId = newSessionId(manager)

        val error = assertThrows(AcpError::class.java) { manager.setOption(sessionId, "account", "nope") }

        assertEquals(AcpErrorCodes.INVALID_PARAMS, error.code)
        assertEquals("Unsupported value for account: nope", error.message)
        assertEquals(Profile.DEFAULT_ID, manager.settings(sessionId).account)
    }

    @Test
    fun `switching back to the account in use before the next prompt cancels the switch`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("one"), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        writeTranscriptIn(defaultDir(), sessionId, USER_PROMPT_LINE, ASSISTANT_HI_LINE)
        manager.setOption(sessionId, "account", work.id)
        manager.setOption(sessionId, "account", Profile.DEFAULT_ID)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)

        assertEquals(2, factory.launches.size)
        assertEquals(
            ProfileStore(paths).load().find(Profile.DEFAULT_ID)!!.configDir,
            factory.launches[1].env[ClaudeLocator.CONFIG_DIR_ENV],
        )
        assertEquals(sessionId, factory.launches[1].command.valueAfter("--resume"))
        assertFalse(Files.exists(configFolderOf(work).resolve("projects")), "the transcript was copied")
        assertNull(SessionAccounts(paths).find(sessionId))
        assertEquals(Profile.DEFAULT_ID, manager.settings(sessionId).account)
    }

    @Test
    fun `after an IDE restart a new manager loads the chat on the account it was moved to`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("one"), turn("two"), turn("three"))
        val first = manager()
        val sessionId = newSessionId(first)
        first.prompt(sessionId, textPrompt("first"))
        writeTranscriptIn(defaultDir(), sessionId, USER_PROMPT_LINE, ASSISTANT_HI_LINE)
        first.setOption(sessionId, "account", work.id)
        first.prompt(sessionId, textPrompt("second"))
        first.shutdown()

        val second = manager()
        second.loadSession(sessionId, cwd, null, replay = true)

        assertTrue(
            client.updates.any { (id, update) ->
                id == sessionId &&
                    update.string("sessionUpdate") == "user_message_chunk" &&
                    update.contentText() == "first prompt"
            },
            "the saved conversation was not replayed",
        )
        assertEquals(work.id, second.settings(sessionId).account)
        assertEquals("end_turn", second.prompt(sessionId, textPrompt("third")).stopReason)
        val restarted = factory.launches[2]
        assertEquals(work.configDir, restarted.env[ClaudeLocator.CONFIG_DIR_ENV])
        assertEquals(sessionId, restarted.command.valueAfter("--resume"))
    }

    @Test
    fun `a scheduled account is written as pending in session accounts until the next prompt`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("one"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))

        manager.setOption(sessionId, "account", work.id)

        assertEquals(
            SessionAccounts.Entry(
                origin = Profile.DEFAULT_ID,
                account = Profile.DEFAULT_ID,
                copies = emptySet(),
                pending = work.id,
            ),
            SessionAccounts(paths).find(sessionId),
        )
    }

    @Test
    fun `switching back to the account in use removes the pending account and the entry that held it`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("one"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        manager.setOption(sessionId, "account", work.id)
        assertEquals(work.id, SessionAccounts(paths).find(sessionId)?.pending)

        manager.setOption(sessionId, "account", Profile.DEFAULT_ID)

        assertNull(SessionAccounts(paths).find(sessionId))
        assertEquals(Profile.DEFAULT_ID, manager.settings(sessionId).account)
    }

    @Test
    fun `after an IDE restart the scheduled account is restored and the account in use stays until the next prompt`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("one"))
        val first = manager()
        val sessionId = newSessionId(first)
        first.prompt(sessionId, textPrompt("first"))
        writeTranscriptIn(defaultDir(), sessionId, USER_PROMPT_LINE, ASSISTANT_HI_LINE)
        first.setOption(sessionId, "account", work.id)
        first.shutdown()

        val second = manager()
        second.loadSession(sessionId, cwd, null)

        assertEquals(work.id, second.settings(sessionId).account)
        assertEquals(work.id, accountValueOf(second.configOptions(sessionId)))
        assertEquals(Profile.DEFAULT_ID, SessionAccounts(paths).find(sessionId)?.account)
        assertFalse(
            Files.exists(configFolderOf(work).resolve("projects")),
            "the transcript was copied before the prompt",
        )
    }

    @Test
    fun `the next prompt after an IDE restart applies the restored account and clears its pending account`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("one"), turn("two"))
        val first = manager()
        val sessionId = newSessionId(first)
        first.prompt(sessionId, textPrompt("first"))
        writeTranscriptIn(defaultDir(), sessionId, USER_PROMPT_LINE, ASSISTANT_HI_LINE)
        first.setOption(sessionId, "account", work.id)
        first.shutdown()
        val second = manager()
        second.loadSession(sessionId, cwd, null)

        assertEquals("end_turn", second.prompt(sessionId, textPrompt("second")).stopReason)

        val restarted = factory.launches[1]
        assertEquals(work.configDir, restarted.env[ClaudeLocator.CONFIG_DIR_ENV])
        assertEquals(sessionId, restarted.command.valueAfter("--resume"))
        assertEquals(
            SessionAccounts.Entry(origin = Profile.DEFAULT_ID, account = work.id, copies = setOf(work.id)),
            SessionAccounts(paths).find(sessionId),
        )
    }

    @Test
    fun `a pending account removed from profiles json is cleared at load and the chat stays on its account`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("one"))
        val first = manager()
        val sessionId = newSessionId(first)
        first.prompt(sessionId, textPrompt("first"))
        first.setOption(sessionId, "account", work.id)
        first.shutdown()
        ProfileStore(paths).remove(work.id)

        val second = manager()
        second.loadSession(sessionId, cwd, null)

        assertNull(SessionAccounts(paths).find(sessionId), "the pending account of a removed profile was kept")
        assertEquals(Profile.DEFAULT_ID, second.settings(sessionId).account)
    }

    @Test
    fun `a pending account equal to the account in use is cleared at load and no switch is scheduled`() {
        val sessionId = UUID.randomUUID().toString()
        val defaultId = Profile.DEFAULT_ID
        Files.createDirectories(paths.sessionAccountsFile.parent)
        Files.writeString(
            paths.sessionAccountsFile,
            """
            {"version":1,"sessions":{"$sessionId":{"origin":"$defaultId","account":"$defaultId",
              "copies":[],"pending":"$defaultId","updatedAt":"2026-12-15T10:00:00Z"}}}
            """.trimIndent(),
        )
        val manager = manager()

        manager.loadSession(sessionId, cwd, null)

        assertNull(SessionAccounts(paths).find(sessionId), "the pending account equal to the account was kept")
        assertEquals(Profile.DEFAULT_ID, manager.settings(sessionId).account)
    }

    @Test
    fun `a switch made after the chat was shut down for deletion leaves no entry in session accounts`() {
        val work = ProfileStore(paths).add("Work")
        val other = ProfileStore(paths).add("Other")
        val sessionId = UUID.randomUUID().toString()
        val accounts = SessionAccounts(paths)
        // Built directly, because deleteSession does not hand out the Session it removes.
        val session = Session(
            id = sessionId,
            initialProfile = ProfileStore(paths).load().find(Profile.DEFAULT_ID)!!,
            cwd = cwd,
            mcpServers = null,
            client = client,
            paths = paths,
            messages = messages,
            log = log,
            runnerFactory = factory,
            env = env,
            checks = PreflightCache(env),
            accounts = accounts,
        )
        session.setAccount(work)
        assertEquals(work.id, accounts.find(sessionId)?.pending)

        // deleteSession shuts the chat down first and removes its entry last; a late switch must not bring it back.
        session.shutdown()
        accounts.remove(sessionId)
        // A different account than the scheduled one, so the call is not answered as a repeat of the same choice.
        session.setAccount(other)

        assertNull(accounts.find(sessionId), "the late switch recreated the entry of a deleted chat")
    }

    @Test
    fun `listSessions of the origin shows the copy in the account in use, and the target account does not list the chat`() {
        val work = ProfileStore(paths).add("Work")
        val sessionId = UUID.randomUUID().toString()
        writeTranscriptIn(paths.defaultClaudeDir, sessionId, USER_PROMPT_LINE)
        factory.script(turn("one"))
        val manager = manager()
        manager.loadSession(sessionId, cwd, null)
        manager.setOption(sessionId, "account", work.id)
        manager.prompt(sessionId, textPrompt("hi"))
        // The copy in the account in use is the current version of the chat: its title and date are the ones listed.
        val copy = projectFolderIn(configFolderOf(work)).resolve("$sessionId.jsonl")
        Files.writeString(copy, """{"type":"user","message":{"role":"user","content":"from the current account"}}""")
        val copiedAt = Instant.parse("2026-12-12T10:00:00Z")
        Files.setLastModifiedTime(copy, FileTime.from(copiedAt))

        assertEquals(
            listOf(TranscriptSummary(sessionId, "from the current account", copiedAt)),
            manager.listSessions(cwd),
        )
        assertEquals(emptyList<TranscriptSummary>(), manager(work.id).listSessions(cwd))
    }

    @Test
    fun `deleteSession removes the chat from the accounts that still hold a copy and the session accounts entry`() {
        defaultOnUserClaudeFolder()
        val work = ProfileStore(paths).add("Work")
        val sessionId = UUID.randomUUID().toString()
        val other = UUID.randomUUID().toString()
        writeTranscriptIn(paths.defaultClaudeDir, sessionId, USER_PROMPT_LINE)
        writeTranscriptIn(paths.defaultClaudeDir, other, USER_PROMPT_LINE)
        val subagents = Files.createDirectories(projectFolderIn(paths.defaultClaudeDir).resolve(sessionId).resolve("subagents"))
        Files.writeString(subagents.resolve("agent-1.jsonl"), ASSISTANT_HI_LINE)
        factory.script(turn("one"))
        val manager = manager()
        manager.loadSession(sessionId, cwd, null)
        manager.setOption(sessionId, "account", work.id)
        manager.prompt(sessionId, textPrompt("hi"))
        val originProject = projectFolderIn(paths.defaultClaudeDir)
        val copyProject = projectFolderIn(configFolderOf(work))
        assertTrue(Files.exists(copyProject.resolve("$sessionId.jsonl")), "the transcript was not copied")

        // The transcript and its subagent folder in the account in use; the switch already removed them from the default account.
        assertEquals(2, manager.deleteSession(sessionId))

        assertFalse(Files.exists(originProject.resolve("$sessionId.jsonl")))
        assertFalse(Files.exists(originProject.resolve(sessionId)))
        assertFalse(Files.exists(copyProject.resolve("$sessionId.jsonl")))
        assertFalse(Files.exists(copyProject.resolve(sessionId)))
        assertTrue(Files.exists(originProject.resolve("$other.jsonl")), "another session was deleted")
        assertNull(SessionAccounts(paths).find(sessionId))
    }

    @Test
    fun `a setting changed while claude starts still restarts the next prompt`() {
        factory.script(recorded(turn("one")), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        // The change lands after the start settings were read, so only the restart flag can carry it to the next prompt.
        factory.onCreate = { if (factory.launches.size == 1) manager.setOption(sessionId, "model", "opus") }

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("first")).stopReason)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)

        assertEquals(2, factory.launches.size, "the change made while claude started was lost")
        assertEquals("opus", factory.launches[1].command.valueAfter("--model"))
        assertEquals(sessionId, factory.launches[1].command.valueAfter("--resume"))
    }

    @Test
    fun `choosing the account in use during a turn undoes the restart that the switch asked for`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(TurnScript(listOf(MESSAGE_START, textDelta("partial"))), turn("next"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        val running = CompletableFuture.supplyAsync { manager.prompt(sessionId, textPrompt("long")).stopReason }
        assertTrue(factory.writeSignal.tryAcquire(5, TimeUnit.SECONDS), "turn did not start")

        manager.setOption(sessionId, "account", work.id)
        manager.setOption(sessionId, "account", Profile.DEFAULT_ID)
        factory.runners.single().emit(listOf(RESULT_SUCCESS))

        assertEquals("end_turn", running.get(5, TimeUnit.SECONDS))
        assertTrue(factory.runners.single().isAlive, "the process was stopped for a switch that was undone")
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("next")).stopReason)
        assertEquals(1, factory.launches.size, "the process restarted for a switch that was undone")
        assertEquals(Profile.DEFAULT_ID, manager.settings(sessionId).account)
    }

    @Test
    fun `cancel sends the pending tool calls as failed`() {
        factory.script(TurnScript(listOf(MESSAGE_START, bashToolUseLine("toolu_cancel"))))
        val manager = manager()
        val sessionId = newSessionId(manager)
        val running = CompletableFuture.supplyAsync { manager.prompt(sessionId, textPrompt("run ls")).stopReason }
        assertTrue(factory.writeSignal.tryAcquire(5, TimeUnit.SECONDS), "turn did not start")
        awaitToolCall("toolu_cancel")

        manager.cancel(sessionId)

        assertEquals("cancelled", running.get(5, TimeUnit.SECONDS))
        assertEquals(listOf("toolu_cancel"), failedToolCallIds())
    }

    @Test
    fun `process exit denies the pending approval and fails the pending tool calls`() {
        factory.script(TurnScript(listOf(MESSAGE_START, bashToolUseLine("toolu_1"))))
        client.holdPermissions = true
        val manager = manager()
        val sessionId = newSessionId(manager)
        val running = CompletableFuture.supplyAsync { manager.prompt(sessionId, textPrompt("run ls")).stopReason }
        assertTrue(factory.writeSignal.tryAcquire(5, TimeUnit.SECONDS), "turn did not start")
        awaitToolCall("toolu_1")

        val approval = http.sendAsync(approveRequest(sessionId), HttpResponse.BodyHandlers.ofString())
        awaitPermissionRequest()
        factory.runners.single().stop()

        assertEquals("end_turn", running.get(5, TimeUnit.SECONDS))
        assertEquals("deny", approvalDecision(approval.get(5, TimeUnit.SECONDS)).string("behavior"))
        assertEquals(listOf("toolu_1"), failedToolCallIds())
    }

    @Test
    fun `an applied switch is announced in the chat and reported in the account option`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("one"), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        manager.setOption(sessionId, "account", work.id)

        manager.prompt(sessionId, textPrompt("second"))

        assertTrue(
            client.chunks().contains(notice(messages.get("account.switched", work.name))),
            "chunks were ${client.chunks()}",
        )
        assertEquals(work.id, accountValueOf(configUpdates().last()["configOptions"]!!.jsonArray))
        assertEquals(work.id, manager.settings(sessionId).account)
    }

    @Test
    fun `usage of a turn after a switch is recorded under the new account`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("one"), TurnScript(listOf(MESSAGE_START, RATE_WARNING, RESULT_SUCCESS)))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        manager.setOption(sessionId, "account", work.id)

        manager.prompt(sessionId, textPrompt("second"))

        assertEquals("allowed_warning", UsageStore(paths).load(work.id)!!.windows.getValue("five_hour").status)
        assertNull(UsageStore(paths).load(Profile.DEFAULT_ID), "the usage was recorded under the account before the switch")
    }

    @Test
    fun `a switch while idle stops the live process at once`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("one"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        assertTrue(factory.runners.single().isAlive)

        manager.setOption(sessionId, "account", work.id)

        assertFalse(factory.runners.single().isAlive, "the live process was kept after the switch")
    }

    @Test
    fun `a switch waits for the detached runner to stop before copying`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("one"), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        val origin = writeTranscriptIn(defaultDir(), sessionId, USER_PROMPT_LINE, ASSISTANT_HI_LINE)
        val runner = factory.runners.single()
        // The stop is held until the test has appended the last line of the origin transcript.
        val gate = CountDownLatch(1)
        runner.stopGate = gate
        val lastLine = """{"type":"user","message":{"role":"user","content":"last words"}}"""

        val switching = CompletableFuture.runAsync { manager.setOption(sessionId, "account", work.id) }
        assertTrue(runner.stopEntered.await(5, TimeUnit.SECONDS), "the switch did not stop the process")
        val next = CompletableFuture.supplyAsync { manager.prompt(sessionId, textPrompt("second")).stopReason }
        Files.writeString(origin, "\n$lastLine", StandardOpenOption.APPEND)
        gate.countDown()

        switching.get(5, TimeUnit.SECONDS)
        assertEquals("end_turn", next.get(5, TimeUnit.SECONDS))
        val copy = projectFolderIn(configFolderOf(work)).resolve("$sessionId.jsonl")
        assertTrue(Files.readString(copy).contains(lastLine), "the copy was made before the detached process stopped")
    }

    @Test
    fun `a started session with no transcript on disk switches without copying and starts with the session id`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("one"), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        manager.setOption(sessionId, "account", work.id)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)

        val restarted = factory.launches[1]
        assertEquals(work.configDir, restarted.env[ClaudeLocator.CONFIG_DIR_ENV])
        assertEquals(sessionId, restarted.command.valueAfter("--session-id"))
        assertFalse(restarted.command.contains("--resume"))
        assertFalse(Files.exists(projectFolderIn(configFolderOf(work)).resolve("$sessionId.jsonl")), "a transcript was copied")
        assertEquals(
            SessionAccounts.Entry(origin = Profile.DEFAULT_ID, account = work.id, copies = emptySet()),
            SessionAccounts(paths).find(sessionId),
        )
    }

    @Test
    fun `switching away from the default account removes its transcript from the default claude folder and the chat is still listed once`() {
        defaultOnUserClaudeFolder()
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("one"), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        writeTranscriptIn(paths.defaultClaudeDir, sessionId, USER_PROMPT_LINE, ASSISTANT_HI_LINE)
        val subagents = Files.createDirectories(projectFolderIn(paths.defaultClaudeDir).resolve(sessionId).resolve("subagents"))
        Files.writeString(subagents.resolve("agent-1.jsonl"), ASSISTANT_HI_LINE)

        manager.setOption(sessionId, "account", work.id)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)
        // The copy in the account in use is the current version of the chat: its title and date are the ones listed.
        val copy = projectFolderIn(configFolderOf(work)).resolve("$sessionId.jsonl")
        Files.writeString(copy, """{"type":"user","message":{"role":"user","content":"from the current account"}}""")
        val copiedAt = Instant.parse("2026-12-12T10:00:00Z")
        Files.setLastModifiedTime(copy, FileTime.from(copiedAt))

        assertFalse(
            Files.exists(projectFolderIn(paths.defaultClaudeDir).resolve("$sessionId.jsonl")),
            "the origin transcript stayed in the default claude folder",
        )
        assertFalse(
            Files.exists(projectFolderIn(paths.defaultClaudeDir).resolve(sessionId)),
            "the origin subagent folder stayed in the default claude folder",
        )
        assertTrue(Files.exists(projectFolderIn(configFolderOf(work)).resolve("$sessionId.jsonl")), "the transcript was not copied")
        assertEquals(
            listOf(TranscriptSummary(sessionId, "from the current account", copiedAt)),
            manager.listSessions(cwd),
        )
        assertEquals(emptyList<TranscriptSummary>(), manager(work.id).listSessions(cwd))
    }

    @Test
    fun `a failed origin cleanup keeps the switch applied`() {
        defaultOnUserClaudeFolder()
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("one"), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        val originProject = projectFolderIn(paths.defaultClaudeDir)
        val subagents = Files.createDirectories(originProject.resolve(sessionId).resolve("subagents"))
        Files.writeString(subagents.resolve("agent-1.jsonl"), ASSISTANT_HI_LINE)
        // A folder in place of the origin transcript: the copy skips it and the cleanup cannot delete it.
        val blocked = Files.createDirectories(originProject.resolve("$sessionId.jsonl"))
        Files.writeString(blocked.resolve("inside.txt"), "not a transcript")
        val origin = ProfileStore(paths).load().find(Profile.DEFAULT_ID)!!.name
        val switchFailed = messages.get("account.switchFailed", work.name, origin)

        manager.setOption(sessionId, "account", work.id)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)
        assertEquals(work.id, manager.settings(sessionId).account)
        assertEquals(
            SessionAccounts.Entry(origin = Profile.DEFAULT_ID, account = work.id, copies = setOf(work.id)),
            SessionAccounts(paths).find(sessionId),
        )
        assertTrue(
            Files.exists(projectFolderIn(configFolderOf(work)).resolve(sessionId).resolve("subagents").resolve("agent-1.jsonl")),
            "the subagent folder was not copied",
        )
        assertFalse(client.chunks().any { it.contains(switchFailed) }, "chunks were ${client.chunks()}")
        assertTrue(
            client.chunks().contains(notice(messages.get("account.switched", work.name))),
            "chunks were ${client.chunks()}",
        )
        assertTrue(
            bridgeLogText().contains("account switch origin cleanup failed"),
            "the cleanup failure was not logged",
        )
        assertTrue(Files.exists(originProject.resolve(sessionId)), "the origin subagent folder was removed")
    }

    @Test
    fun `a chat that returns to the default account is removed from it again when it leaves`() {
        defaultOnUserClaudeFolder()
        val work = ProfileStore(paths).add("Work")
        val home = ProfileStore(paths).add("Home")
        factory.script(turn("one"), turn("two"), turn("three"), turn("four"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        writeTranscriptIn(paths.defaultClaudeDir, sessionId, USER_PROMPT_LINE, ASSISTANT_HI_LINE)

        manager.setOption(sessionId, "account", work.id)
        manager.prompt(sessionId, textPrompt("second"))
        manager.setOption(sessionId, "account", Profile.DEFAULT_ID)
        manager.prompt(sessionId, textPrompt("third"))
        manager.setOption(sessionId, "account", home.id)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("fourth")).stopReason)

        val defaultCopy = projectFolderIn(paths.defaultClaudeDir).resolve("$sessionId.jsonl")
        val homeCopy = projectFolderIn(configFolderOf(home)).resolve("$sessionId.jsonl")
        assertFalse(Files.exists(defaultCopy), "the transcript stayed in the default claude folder")
        assertTrue(Files.exists(homeCopy), "the transcript was not copied to the account the chat moved to")
        assertEquals(listOf(sessionId), manager.listSessions(cwd).map { it.sessionId })

        manager.deleteSession(sessionId)

        assertFalse(Files.exists(defaultCopy), "the default account kept the transcript after delete")
        assertFalse(
            Files.exists(projectFolderIn(configFolderOf(work)).resolve("$sessionId.jsonl")),
            "the Work account kept the transcript after delete",
        )
        assertFalse(Files.exists(homeCopy), "the Home account kept the transcript after delete")
    }

    @Test
    fun `switching between two accounts with their own folder keeps the origin transcript`() {
        val work = ProfileStore(paths).add("Work")
        val home = ProfileStore(paths).add("Home")
        factory.script(turn("one"), turn("two"))
        val manager = manager(work.id)
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        writeTranscriptIn(configFolderOf(work), sessionId, USER_PROMPT_LINE, ASSISTANT_HI_LINE)

        manager.setOption(sessionId, "account", home.id)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)

        assertTrue(
            Files.exists(projectFolderIn(configFolderOf(work)).resolve("$sessionId.jsonl")),
            "the origin account lost its transcript",
        )
        assertTrue(Files.exists(projectFolderIn(configFolderOf(home)).resolve("$sessionId.jsonl")), "the transcript was not copied")
    }

    @Test
    fun `a switch to the default account keeps the transcript of the origin account`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("one"), turn("two"))
        val manager = manager(work.id)
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        writeTranscriptIn(configFolderOf(work), sessionId, USER_PROMPT_LINE, ASSISTANT_HI_LINE)

        manager.setOption(sessionId, "account", Profile.DEFAULT_ID)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)

        assertTrue(
            Files.exists(projectFolderIn(configFolderOf(work)).resolve("$sessionId.jsonl")),
            "the origin account lost its transcript",
        )
        assertTrue(
            Files.exists(projectFolderIn(defaultDir()).resolve("$sessionId.jsonl")),
            "the transcript was not copied to the default account",
        )
    }

    @Test
    fun `a switch to an account whose projects folder links to the default one keeps the transcript`() {
        defaultOnUserClaudeFolder()
        val work = ProfileStore(paths).add("Work")
        factory.script(turn("one"), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        writeTranscriptIn(paths.defaultClaudeDir, sessionId, USER_PROMPT_LINE, ASSISTANT_HI_LINE)
        val originSubagents = projectFolderIn(paths.defaultClaudeDir).resolve(sessionId).resolve("subagents")
        Files.createDirectories(originSubagents)
        Files.writeString(originSubagents.resolve("agent-1.jsonl"), ASSISTANT_HI_LINE)
        val workProjects = configFolderOf(work).resolve("projects")
        try {
            Files.createDirectories(configFolderOf(work))
            val emptyFolder = Files.isDirectory(workProjects, LinkOption.NOFOLLOW_LINKS) &&
                Files.list(workProjects).use { it.findAny().isEmpty }
            if (emptyFolder) Files.delete(workProjects)
            // The projects folder of the new account is the default one, so both accounts share the transcript.
            Files.createSymbolicLink(workProjects, paths.defaultClaudeDir.resolve("projects"))
        } catch (_: IOException) {
            Assumptions.assumeTrue(false, "symbolic links are not available")
        } catch (_: UnsupportedOperationException) {
            Assumptions.assumeTrue(false, "symbolic links are not supported")
        } catch (_: SecurityException) {
            Assumptions.assumeTrue(false, "symbolic links are not permitted")
        }

        manager.setOption(sessionId, "account", work.id)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)

        assertTrue(
            Files.exists(projectFolderIn(paths.defaultClaudeDir).resolve("$sessionId.jsonl")),
            "the transcript was removed although both accounts share it",
        )
        assertTrue(
            Files.exists(originSubagents.resolve("agent-1.jsonl")),
            "the subagent folder was removed although both accounts share it",
        )
        assertEquals(sessionId, factory.launches[1].command.valueAfter("--resume"))
    }

    @Test
    fun `a chat whose account is no longer in profiles json loads on the account of the bridge`() {
        val sessionId = UUID.randomUUID().toString()
        SessionAccounts(paths).record(sessionId, origin = Profile.DEFAULT_ID, account = "removed-account", copiedTo = null)
        factory.script(turn("one"))
        val manager = manager()

        manager.loadSession(sessionId, cwd, null)

        assertEquals(Profile.DEFAULT_ID, manager.settings(sessionId).account)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)
        assertEquals(
            ProfileStore(paths).load().find(Profile.DEFAULT_ID)!!.configDir,
            factory.launches.single().env[ClaudeLocator.CONFIG_DIR_ENV],
        )
    }

    @Test
    fun `deleteSession from another account also deletes the origin transcript`() {
        defaultOnUserClaudeFolder()
        val work = ProfileStore(paths).add("Work")
        val sessionId = UUID.randomUUID().toString()
        writeTranscriptIn(paths.defaultClaudeDir, sessionId, USER_PROMPT_LINE)
        factory.script(turn("one"))
        val manager = manager()
        manager.loadSession(sessionId, cwd, null)
        manager.setOption(sessionId, "account", work.id)
        manager.prompt(sessionId, textPrompt("hi"))
        assertTrue(Files.exists(projectFolderIn(configFolderOf(work)).resolve("$sessionId.jsonl")), "the transcript was not copied")

        // Deleted from the Work bridge: the Work account holds the copy and the switch already removed the default account's transcript.
        assertEquals(1, manager(work.id).deleteSession(sessionId))

        assertFalse(
            Files.exists(projectFolderIn(paths.defaultClaudeDir).resolve("$sessionId.jsonl")),
            "the origin transcript was kept",
        )
        assertNull(SessionAccounts(paths).find(sessionId))
    }

    @Test
    fun `deleteSession from another account removes the default own-folder origin that the switch kept`() {
        val work = ProfileStore(paths).add("Work")
        factory.script(recorded(turn("one")), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        val origin = projectFolderIn(defaultDir()).resolve("$sessionId.jsonl")
        assertTrue(Files.exists(origin), "the transcript was not written in the own folder of the default account")
        manager.setOption(sessionId, "account", work.id)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)
        assertTrue(Files.exists(projectFolderIn(configFolderOf(work)).resolve("$sessionId.jsonl")), "the transcript was not copied")

        // Deleted from the Work bridge: the Work copy and the own-folder origin of the default account, which the switch kept.
        assertEquals(2, manager(work.id).deleteSession(sessionId))

        assertFalse(Files.exists(origin), "the origin in the own folder of the default account was kept")
        assertNull(SessionAccounts(paths).find(sessionId))
    }

    @Test
    fun `deleteSession removes the origin copy that a switch between two accounts with their own folder kept`() {
        val work = ProfileStore(paths).add("Work")
        val home = ProfileStore(paths).add("Home")
        factory.script(turn("one"), turn("two"))
        val manager = manager(work.id)
        val sessionId = newSessionId(manager)
        manager.prompt(sessionId, textPrompt("first"))
        writeTranscriptIn(configFolderOf(work), sessionId, USER_PROMPT_LINE, ASSISTANT_HI_LINE)
        manager.setOption(sessionId, "account", home.id)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("second")).stopReason)
        val workCopy = projectFolderIn(configFolderOf(work)).resolve("$sessionId.jsonl")
        val homeCopy = projectFolderIn(configFolderOf(home)).resolve("$sessionId.jsonl")
        assertTrue(Files.exists(homeCopy), "the transcript was not copied")

        // The Work transcript and the Home copy: two files, both removed from the Home bridge.
        assertEquals(2, manager(home.id).deleteSession(sessionId))

        assertFalse(Files.exists(workCopy), "the origin transcript was kept")
        assertFalse(Files.exists(homeCopy), "the copy in the account in use was kept")
        assertNull(SessionAccounts(paths).find(sessionId))
    }

    @Test
    fun `deleteSession with an unreadable association file deletes only this account's transcript`() {
        val sessionId = UUID.randomUUID().toString()
        writeTranscriptIn(paths.defaultClaudeDir, sessionId, USER_PROMPT_LINE)
        Files.createDirectories(paths.sessionAccountsFile.parent)
        Files.writeString(paths.sessionAccountsFile, "{ not json")

        assertEquals(1, manager().deleteSession(sessionId))

        assertFalse(
            Files.exists(projectFolderIn(paths.defaultClaudeDir).resolve("$sessionId.jsonl")),
            "the own transcript was kept",
        )
        assertEquals("{ not json", Files.readString(paths.sessionAccountsFile), "the unreadable file was changed")
    }

    /** Every usage_update the client received, in send order. */
    private fun usageUpdates(): List<JsonObject> =
        client.updates.map { it.second }.filter { it.string("sessionUpdate") == "usage_update" }

    /** The title of every session_info_update the client received, in send order. */
    private fun sessionInfoTitles(): List<String> =
        client.updates.map { it.second }
            .filter { it.string("sessionUpdate") == "session_info_update" }
            .map { it.string("title").orEmpty() }

    /** The text of the bridge log that this test wrote, or empty when nothing was logged. */
    private fun bridgeLogText(): String {
        val file = tmp.resolve("logs").resolve("bridge.log")
        return if (Files.exists(file)) Files.readString(file) else ""
    }

    /** The async_task_state_update objects with state failed that the client received, in send order. */
    private fun failedTaskUpdates(): List<JsonObject> =
        client.updates.map { it.second }
            .filter { it.string("sessionUpdate") == "async_task_state_update" && it.string("state") == "failed" }

    /** The number stored under [key]. */
    private fun JsonObject.number(key: String): Double = (this[key] as JsonPrimitive).content.toDouble()

    @Test
    fun `a launch with the value on passes the terminal config right after --mcp-config`() {
        terminalConfig()
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        val command = factory.launches.single().command
        assertEquals(terminalConfigPath(), command.valueAfter("--mcp-config"))
        assertEquals(
            paths.runDir.resolve("$sessionId-mcp.json").toAbsolutePath().toString(),
            command[command.indexOf("--mcp-config") + 2],
        )
    }

    @Test
    fun `a launch with the value off in profiles json passes no terminal config`() {
        terminalConfig()
        setUseTerminalMcp(false)
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        assertFalse(factory.launches.single().command.contains(terminalConfigPath()))
    }

    @Test
    fun `a claude that dies at launch with the terminal config is restarted once without it and the turn goes on`() {
        terminalConfig()
        factory.scriptLaunches(LaunchScript(exitAtStart = 1 to listOf("Invalid MCP configuration")))
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        assertEquals(2, factory.launches.size)
        assertTrue(factory.launches[0].command.contains(terminalConfigPath()))
        assertFalse(factory.launches[1].command.contains(terminalConfigPath()))
        assertEquals(1, factory.written.size, "the dead process got no line, the retry got one")
        assertTrue(client.chunks().contains("ok"), "chunks were ${client.chunks()}")
        assertNoProcessExitedChunk()
    }

    @Test
    fun `a claude that exits after the prompt line with no output is restarted once without the terminal config`() {
        terminalConfig()
        factory.script(TurnScript(emptyList(), exit = 1 to listOf("Invalid MCP configuration")), turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        assertEquals(2, factory.launches.size)
        assertTrue(factory.launches[0].command.contains(terminalConfigPath()))
        assertFalse(factory.launches[1].command.contains(terminalConfigPath()))
        assertEquals(2, factory.written.size)
        assertEquals(factory.written[0], factory.written[1], "the retry must write the same prompt line")
        assertTrue(client.chunks().contains("ok"), "chunks were ${client.chunks()}")
        assertNoProcessExitedChunk()
    }

    @Test
    fun `after a rejection a new session skips the terminal config while the file is unchanged`() {
        terminalConfig()
        factory.scriptLaunches(LaunchScript(exitAtStart = 1 to listOf("Invalid MCP configuration")))
        factory.script(turn("one"), turn("two"))
        val manager = manager()
        val first = newSessionId(manager)
        assertEquals("end_turn", manager.prompt(first, textPrompt("a")).stopReason)
        assertEquals(2, factory.launches.size)

        val second = newSessionId(manager)
        assertEquals("end_turn", manager.prompt(second, textPrompt("b")).stopReason)

        assertEquals(3, factory.launches.size)
        assertFalse(factory.launches[2].command.contains(terminalConfigPath()))
    }

    @Test
    fun `after a rejection a changed file gets the terminal config again`() {
        val file = terminalConfig()
        factory.scriptLaunches(LaunchScript(exitAtStart = 1 to listOf("Invalid MCP configuration")))
        factory.script(turn("one"), turn("two"))
        val manager = manager()
        assertEquals("end_turn", manager.prompt(newSessionId(manager), textPrompt("a")).stopReason)
        Files.setLastModifiedTime(file, FileTime.from(Files.getLastModifiedTime(file).toInstant().plusSeconds(60)))

        assertEquals("end_turn", manager.prompt(newSessionId(manager), textPrompt("b")).stopReason)

        assertEquals(3, factory.launches.size)
        assertTrue(factory.launches[2].command.contains(terminalConfigPath()))
    }

    @Test
    fun `when the retry also exits early the exit is reported once and the next launch tries the terminal config again`() {
        terminalConfig()
        factory.scriptLaunches(
            LaunchScript(exitAtStart = 1 to listOf("first")),
            LaunchScript(exitAtStart = 1 to listOf("second")),
        )
        factory.script(turn("later"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        assertEquals(2, factory.launches.size)
        assertEquals(listOf(notice(messages.get("process.exited", 1, "second"))), exitedChunks())
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("again")).stopReason)
        assertEquals(3, factory.launches.size)
        assertTrue(factory.launches[2].command.contains(terminalConfigPath()), "the gate must be cleared")
    }

    @Test
    fun `an exit after output is not retried and is reported as before`() {
        terminalConfig()
        factory.script(TurnScript(listOf(MESSAGE_START), exit = 1 to listOf("boom")))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("x")).stopReason)

        assertEquals(1, factory.launches.size)
        assertTrue(factory.launches[0].command.contains(terminalConfigPath()))
        assertEquals(listOf(notice(messages.get("process.exited", 1, "boom"))), exitedChunks())
    }

    @Test
    fun `an early exit of a launch without the terminal config is not retried`() {
        terminalConfig()
        setUseTerminalMcp(false)
        factory.script(TurnScript(emptyList(), exit = 1 to listOf("boom")), turn("never"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("x")).stopReason)

        assertEquals(1, factory.launches.size)
        assertFalse(factory.launches[0].command.contains(terminalConfigPath()))
        assertEquals(listOf(notice(messages.get("process.exited", 1, "boom"))), exitedChunks())
    }

    @Test
    fun `a cancelled turn is not retried without the terminal config`() {
        terminalConfig()
        factory.script(TurnScript(emptyList()), turn("never"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        val running = CompletableFuture.supplyAsync { manager.prompt(sessionId, textPrompt("long")).stopReason }
        assertTrue(factory.writeSignal.tryAcquire(5, TimeUnit.SECONDS), "turn did not start")

        manager.cancel(sessionId)

        assertEquals("cancelled", running.get(5, TimeUnit.SECONDS))
        assertEquals(1, factory.launches.size)
        assertNoProcessExitedChunk()
        // The Stop is not a rejection of the file: a later chat still gets the terminal config.
        val later = newSessionId(manager)
        assertEquals("end_turn", manager.prompt(later, textPrompt("again")).stopReason)
        assertEquals(2, factory.launches.size)
        assertTrue(factory.launches[1].command.contains(terminalConfigPath()), "the gate was poisoned by a Stop")
    }

    @Test
    fun `a stop during the restart ends the turn as cancelled with no process exited text`() {
        terminalConfig()
        factory.scriptLaunches(LaunchScript(exitAtStart = 1 to listOf("Invalid MCP configuration")))
        factory.script(turn("never"), turn("later"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        // The Stop arrives while the second claude is being created, after the first one was rejected.
        factory.onCreate = { launch ->
            if (factory.launches.size == 2) {
                assertFalse(launch.command.contains(terminalConfigPath()))
                manager.cancel(sessionId)
            }
        }

        assertEquals("cancelled", manager.prompt(sessionId, textPrompt("long")).stopReason)

        assertEquals(2, factory.launches.size)
        assertNoProcessExitedChunk()
        assertTrue(factory.written.isEmpty(), "the prompt line must not reach a cancelled restart: ${factory.written}")
        // The first early exit already rejected the unchanged file, so a later chat does not get it.
        factory.onCreate = {}
        val later = newSessionId(manager)
        assertEquals("end_turn", manager.prompt(later, textPrompt("again")).stopReason)
        assertEquals(3, factory.launches.size)
        assertFalse(factory.launches[2].command.contains(terminalConfigPath()))
    }

    @Test
    fun `turning the value off keeps the running process and the next launch passes no terminal config`() {
        terminalConfig()
        factory.script(turn("one"), turn("two"), turn("three"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("a")).stopReason)
        assertTrue(factory.launches[0].command.contains(terminalConfigPath()))

        setUseTerminalMcp(false)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("b")).stopReason)
        assertEquals(1, factory.launches.size, "the running process must not restart")

        manager.setOption(sessionId, "model", "opus")
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("c")).stopReason)
        assertEquals(2, factory.launches.size)
        assertFalse(factory.launches[1].command.contains(terminalConfigPath()))
    }

    @Test
    fun `a start that throws leaves no current runner and the next prompt launches again`() {
        factory.scriptLaunches(LaunchScript(throwAtStart = true))
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertThrows(IOException::class.java) { manager.prompt(sessionId, textPrompt("hi")) }

        assertEquals(1, factory.launches.size)
        // No runner may stay current: a stop or a cancel must not reach a process that never started.
        manager.cancel(sessionId)
        assertEquals(1L, factory.runners[0].stopEntered.count, "the runner that failed to start was stopped")
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("again")).stopReason)
        assertEquals(2, factory.launches.size)
        assertEquals(1L, factory.runners[0].stopEntered.count, "the runner that failed to start was stopped")
        assertTrue(client.chunks().contains("ok"), "chunks were ${client.chunks()}")
        assertEquals(1, factory.written.size)
    }

    @Test
    fun `a write that fails before the exit callback runs waits for the exit and retries`() {
        terminalConfig()
        Session.exitSettleMillis = 2_000L
        factory.scriptLaunches(
            LaunchScript(writeFailure = WriteFailure(exitAfterMillis = 50L, exit = 1 to listOf("Invalid MCP configuration"))),
        )
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        assertEquals(2, factory.launches.size)
        assertTrue(factory.launches[0].command.contains(terminalConfigPath()))
        assertFalse(factory.launches[1].command.contains(terminalConfigPath()))
        assertTrue(client.chunks().contains("ok"), "chunks were ${client.chunks()}")
        assertNoProcessExitedChunk()
    }

    @Test
    fun `a write that fails and never gets an exit callback rethrows after the settle wait`() {
        Session.exitSettleMillis = 150L
        factory.scriptLaunches(LaunchScript(writeFailure = WriteFailure(exitAfterMillis = null)))
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        val started = System.nanoTime()
        assertThrows(IllegalStateException::class.java) { manager.prompt(sessionId, textPrompt("hi")) }
        val waitedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)

        assertTrue(waitedMillis >= 100L, "the failure was rethrown after only $waitedMillis ms")
        // The turn was cleared, so the next prompt is not refused as busy; the process is still there and takes the line.
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("again")).stopReason)
        assertEquals(1, factory.launches.size)
    }

    @Test
    fun `a claude that is gone before the turn thread looks still reports its exit before the turn ends`() {
        val gapEntered = CountDownLatch(1)
        val release = CountDownLatch(1)
        factory.scriptLaunches(
            LaunchScript(asyncExit = AsyncExit(listOf(bashToolUseLine("toolu_gap")), 1 to listOf("boom"), gapEntered)),
        )
        // The exit callback is held between clearing the runner and completing the turn, by its failed tool call update.
        client.onUpdate = { update ->
            if (update.string("sessionUpdate") == "tool_call_update" && update.string("status") == "failed") {
                gapEntered.countDown()
                release.await(5, TimeUnit.SECONDS)
            }
        }
        val manager = manager()
        val sessionId = newSessionId(manager)
        Thread {
            Thread.sleep(300)
            release.countDown()
        }.apply { isDaemon = true }.start()

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        assertEquals(
            listOf(notice(messages.get("process.exited", 1, "boom"))),
            exitedChunks(),
            "the turn ended before the exit was reported",
        )
    }

    @Test
    fun `a rejected terminal config keeps the cached sign-in`() {
        terminalConfig()
        factory.scriptLaunches(LaunchScript(exitAtStart = 1 to listOf("Invalid MCP configuration")))
        factory.script(turn("one"), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("a")).stopReason)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("b")).stopReason)

        assertEquals(1, env.authCalls.get(), "the rejection cleared the cached sign-in")
    }

    @Test
    fun `an exit that is not a rejection still clears the cached sign-in`() {
        terminalConfig()
        setUseTerminalMcp(false)
        factory.scriptLaunches(LaunchScript(exitAtStart = 1 to listOf("boom")))
        factory.script(turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("a")).stopReason)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("b")).stopReason)

        assertEquals(2, env.authCalls.get())
    }

    @Test
    fun `with two accounts only the one turned off gets no terminal config`() {
        terminalConfig()
        val work = ProfileStore(paths).add("Work")
        setUseTerminalMcp(false, work.id)
        factory.script(turn("one"), turn("two"))
        val defaultManager = manager()
        val workManager = manager(work.id)

        assertEquals("end_turn", defaultManager.prompt(newSessionId(defaultManager), textPrompt("a")).stopReason)
        assertEquals("end_turn", workManager.prompt(newSessionId(workManager), textPrompt("b")).stopReason)

        assertEquals(2, factory.launches.size)
        assertTrue(factory.launches[0].command.contains(terminalConfigPath()))
        assertEquals(work.configDir, factory.launches[1].env[ClaudeLocator.CONFIG_DIR_ENV])
        assertFalse(factory.launches[1].command.contains(terminalConfigPath()))
    }

    @Test
    fun `with two accounts the one turned on keeps the terminal config when the other one is off`() {
        terminalConfig()
        val work = ProfileStore(paths).add("Work")
        setUseTerminalMcp(false)
        setUseTerminalMcp(true, work.id)
        factory.script(turn("one"), turn("two"))
        val defaultManager = manager()
        val workManager = manager(work.id)

        assertEquals("end_turn", defaultManager.prompt(newSessionId(defaultManager), textPrompt("a")).stopReason)
        assertEquals("end_turn", workManager.prompt(newSessionId(workManager), textPrompt("b")).stopReason)

        assertFalse(factory.launches[0].command.contains(terminalConfigPath()))
        assertTrue(factory.launches[1].command.contains(terminalConfigPath()))
    }

    @Test
    fun `an account added after the last preflight falls back to the value it had when chosen`() {
        terminalConfig()
        factory.script(turn("one"), turn("two"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("a")).stopReason)
        assertTrue(factory.launches[0].command.contains(terminalConfigPath()))
        writeTranscriptIn(defaultDir(), sessionId, USER_PROMPT_LINE, ASSISTANT_HI_LINE)
        // The account appears, with the value off, and the chat is switched to it after the second preflight read
        // profiles.json, so the map of that preflight does not know it.
        val added = AtomicReference<Profile>()
        env.onLocate = {
            env.onLocate = {}
            val store = ProfileStore(paths)
            val work = store.add("Work")
            store.setUseTerminalMcp(mapOf(work.id to false))
            added.set(work)
            manager.setOption(sessionId, "account", work.id)
        }

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("b")).stopReason)

        assertEquals(2, factory.launches.size)
        assertEquals(added.get().configDir, factory.launches[1].env[ClaudeLocator.CONFIG_DIR_ENV])
        assertFalse(factory.launches[1].command.contains(terminalConfigPath()))
    }

    @Test
    fun `an account switch scheduled during the failed start applies to the restart`() {
        terminalConfig()
        val work = ProfileStore(paths).add("Work")
        factory.scriptLaunches(LaunchScript(exitAtStart = 1 to listOf("Invalid MCP configuration")))
        factory.script(turn("ok"))
        val manager = manager()
        val sessionId = newSessionId(manager)
        factory.onCreate = {
            if (factory.launches.size == 1) manager.setOption(sessionId, "account", work.id)
        }

        assertEquals("end_turn", manager.prompt(sessionId, textPrompt("hi")).stopReason)

        assertEquals(2, factory.launches.size)
        assertEquals(defaultDir().toString(), factory.launches[0].env[ClaudeLocator.CONFIG_DIR_ENV])
        assertTrue(factory.launches[0].command.contains(terminalConfigPath()))
        assertEquals(work.configDir, factory.launches[1].env[ClaudeLocator.CONFIG_DIR_ENV])
        assertFalse(factory.launches[1].command.contains(terminalConfigPath()))
        assertEquals(1, Regex("terminal MCP config rejected").findAll(bridgeLogText()).count(), bridgeLogText())
        assertNoProcessExitedChunk()
    }

    /** Creates the terminal's `.claude.json` in the temp user home with `{}` and returns it. */
    private fun terminalConfig(): Path = Files.writeString(tmp.resolve(".claude.json"), "{}")

    /** The absolute path the bridge passes to claude for the terminal's config. */
    private fun terminalConfigPath(): String = tmp.resolve(".claude.json").toAbsolutePath().toString()

    /** Writes `useTerminalMcp` of the profile [profileId] (the default profile when omitted) in profiles.json. */
    private fun setUseTerminalMcp(value: Boolean, profileId: String = Profile.DEFAULT_ID) {
        val store = ProfileStore(paths)
        store.load(messages.get("profile.default.name"))
        store.setUseTerminalMcp(mapOf(profileId to value))
    }

    /** Every chunk that is a process.exited notice, whatever its code and tail. */
    private fun exitedChunks(): List<String> {
        val prefix = messages.get("process.exited", 0, "").substringBefore("0")
        return client.chunks().filter { it.contains(prefix) }
    }

    private fun assertNoProcessExitedChunk() {
        assertTrue(exitedChunks().isEmpty(), "chunks were ${client.chunks()}")
    }

    private fun manager(
        profile: String = "default",
        idleMillis: Long = 30 * 60 * 1000L,
        clock: () -> Long = System::currentTimeMillis,
        commandProbe: CommandProbe = CommandProbe { _, _, _, _ -> null },
    ): SessionManager =
        SessionManager(
            client,
            BridgeArgs(profile, "en", tmp),
            paths,
            messages,
            log,
            factory,
            env,
            idleMillis = idleMillis,
            clock = clock,
            commandProbe = commandProbe,
        ).also { managers += it }

    private fun newSessionId(manager: SessionManager): String = manager.newSession(cwd, null).sessionId

    /** POST of an `approve` call for Bash tool_use toolu_1, built from the session's MCP config file. */
    private fun approveRequest(sessionId: String): HttpRequest {
        val config = Json.parseToJsonElement(Files.readString(paths.runDir.resolve("$sessionId-mcp.json")))
        val agentseats = config.jsonObject["mcpServers"]!!.jsonObject["cc-agents-seats-for-air"]!!.jsonObject
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", 1)
            put("method", "tools/call")
            put(
                "params",
                buildJsonObject {
                    put("name", "approve")
                    put(
                        "arguments",
                        buildJsonObject {
                            put("tool_name", "Bash")
                            put("input", buildJsonObject { put("command", "ls") })
                            put("tool_use_id", "toolu_1")
                        },
                    )
                },
            )
        }
        return HttpRequest.newBuilder(URI.create(agentseats.string("url")!!))
            .header("Content-Type", "application/json")
            .header("Authorization", agentseats["headers"]!!.jsonObject.string("Authorization")!!)
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
            .build()
    }

    /** The allow or deny object that the MCP server returned as the approve tool text. */
    private fun approvalDecision(response: HttpResponse<String>): JsonObject {
        val result = Json.parseToJsonElement(response.body()).jsonObject["result"]!!.jsonObject
        val text = result["content"]!!.jsonArray[0].jsonObject.string("text")!!
        return Json.parseToJsonElement(text).jsonObject
    }

    /** Waits until the client has been asked for a permission, or fails after five seconds. */
    private fun awaitPermissionRequest() {
        val deadline = System.currentTimeMillis() + 5_000L
        while (client.permissionRequests.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        assertFalse(client.permissionRequests.isEmpty(), "the permission was not requested")
    }

    /** True when the client has received the tool_call of [toolCallId]. */
    private fun sentToolCall(toolCallId: String): Boolean = client.updates.any { (_, update) ->
        update.string("sessionUpdate") == "tool_call" && update.string("toolCallId") == toolCallId
    }

    /** Waits until the client has received the tool_call of [toolCallId], or fails after five seconds. */
    private fun awaitToolCall(toolCallId: String) {
        val deadline = System.currentTimeMillis() + 5_000L
        while (!sentToolCall(toolCallId) && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        assertTrue(sentToolCall(toolCallId), "the tool_call $toolCallId was not sent")
    }

    /** The toolCallId of every tool_call_update with status failed that the client received, in send order. */
    private fun failedToolCallIds(): List<String> =
        client.updates.map { it.second }
            .filter { it.string("sessionUpdate") == "tool_call_update" && it.string("status") == "failed" }
            .map { it.string("toolCallId").orEmpty() }

    /** The own claude config folder of the default profile. */
    private fun defaultDir(): Path = paths.profileConfigDir(Profile.DEFAULT_ID)

    /**
     * Points the default profile's configDir to ~/.claude by hand, as a profiles.json written by hand could, so that the
     * ADR-009 origin cleanup applies.
     */
    private fun defaultOnUserClaudeFolder() {
        ProfileStore(paths).load()
        val root = Json.parseToJsonElement(Files.readString(paths.profilesFile)).jsonObject
        val profiles = root["profiles"]!!.jsonArray.map { element ->
            val profile = element.jsonObject
            if (profile.string("id") == Profile.DEFAULT_ID) {
                JsonObject(profile + ("configDir" to JsonPrimitive(CcAgentsSeatsForAirPaths.toPortable(paths.defaultClaudeDir))))
            } else {
                profile
            }
        }
        Files.writeString(paths.profilesFile, JsonObject(root + ("profiles" to JsonArray(profiles))).toString())
    }

    /**
     * Creates `skills/my-skill/SKILL.md` in the claude folder of the default profile: once in `<home>/.claude` and once in
     * [defaultDir], whose `skills` folder is a link to `~/.claude/skills` in production.
     */
    private fun writeSkill() {
        val name = "my-skill"
        listOf(tmp.resolve(".claude"), defaultDir()).forEach { claudeDir ->
            val dir = Files.createDirectories(claudeDir.resolve("skills").resolve(name))
            Files.writeString(dir.resolve("SKILL.md"), "---\nname: $name\ndescription: test skill\n---\n")
        }
    }

    /** Writes the user settings of Claude Code, ~/.claude/settings.json, which is the settings file of the default account. */
    private fun writeUserSettings(json: String) {
        Files.createDirectories(paths.defaultClaudeDir)
        Files.writeString(paths.defaultClaudeDir.resolve("settings.json"), json)
    }

    /** Writes the saved transcript [sessionId] with [lines] into the project folder claude uses for [cwd]. */
    private fun writeTranscript(sessionId: String, vararg lines: String) {
        val project = cwd.toString().replace(Regex("[^A-Za-z0-9]"), "-")
        val projectDir = Files.createDirectories(tmp.resolve(".claude").resolve("projects").resolve(project))
        Files.writeString(projectDir.resolve("$sessionId.jsonl"), lines.joinToString("\n"))
    }

    /** The project folder of [cwd] under the claude config folder [claudeDir]. */
    private fun projectFolderIn(claudeDir: Path): Path =
        claudeDir.resolve("projects").resolve(TranscriptIndex.encodeCwd(cwd))

    /** Writes the saved transcript [sessionId] with [lines] into the project folder of [cwd] under [claudeDir]. */
    private fun writeTranscriptIn(claudeDir: Path, sessionId: String, vararg lines: String): Path {
        val projectDir = Files.createDirectories(projectFolderIn(claudeDir))
        return Files.writeString(projectDir.resolve("$sessionId.jsonl"), lines.joinToString("\n"))
    }

    /** The claude config folder of [profile], which must have one. */
    private fun configFolderOf(profile: Profile): Path = Path.of(checkNotNull(profile.configDir))

    /** The account option of [configOptions], the array that session responses and config_option_update carry. */
    private fun accountOptionOf(configOptions: JsonArray): JsonObject =
        configOptions.map { it.jsonObject }.single { it.string("id") == ModeOptions.ACCOUNT_CONFIG_ID }

    /** The current value of the account option of [configOptions]. */
    private fun accountValueOf(configOptions: JsonArray): String? =
        accountOptionOf(configOptions).string("currentValue")

    /** The value and name of every choice of the account option [option]. */
    private fun accountChoices(option: JsonObject): List<Pair<String, String>> =
        option["options"]!!.jsonArray.map { it.jsonObject }.map { it.string("value")!! to it.string("name")!! }

    /** The config_option_update notifications the client received, in send order. */
    private fun configUpdates(): List<JsonObject> =
        client.updates.map { it.second }.filter { it.string("sessionUpdate") == "config_option_update" }

    /** Commands of the fake probe: the skill "my-skill" and the built-in "compact". */
    private fun commandsJson(): JsonArray = buildJsonArray {
        add(
            buildJsonObject {
                put("name", "my-skill")
                put("description", "d")
            },
        )
        add(
            buildJsonObject {
                put("name", "compact")
                put("description", "c")
            },
        )
    }

    /** Waits until the client has received an available_commands_update, or fails after five seconds. */
    private fun awaitAvailableCommands(): JsonObject {
        val deadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < deadline) {
            val update = client.updates.map { it.second }
                .firstOrNull { it.string("sessionUpdate") == "available_commands_update" }
            if (update != null) return update
            Thread.sleep(10)
        }
        return fail("the available_commands_update was not sent")
    }
}

private const val MESSAGE_START =
    """{"type":"stream_event","event":{"type":"message_start","message":{"id":"msg_1"}}}"""

private const val RESULT_SUCCESS = """{"type":"result","subtype":"success","is_error":false}"""

private const val RESULT_WITH_USAGE =
    """{"type":"result","subtype":"success","is_error":false,"total_cost_usd":0.0012,"usage":{"input_tokens":12,"output_tokens":5}}"""

/** A top-level assistant message whose usage gives 1550 context tokens (1000 + 200 + 300 + 50). */
private const val ASSISTANT_USAGE =
    """{"type":"assistant","message":{"id":"msg_u","content":[{"type":"text","text":"ok"}],"usage":{"input_tokens":1000,"cache_creation_input_tokens":200,"cache_read_input_tokens":300,"output_tokens":50}},"parent_tool_use_id":null}"""

private const val RATE_WARNING =
    """{"type":"rate_limit_event","rate_limit_info":{"status":"allowed_warning","rateLimitType":"five_hour","resetsAt":1767225600000,"utilization":0.85}}"""

private const val RATE_ALLOWED =
    """{"type":"rate_limit_event","rate_limit_info":{"status":"allowed","rateLimitType":"five_hour","resetsAt":1767225600000,"utilization":0.2}}"""

private const val RATE_REJECTED =
    """{"type":"rate_limit_event","rate_limit_info":{"status":"rejected","rateLimitType":"five_hour","resetsAt":1767225600000,"utilization":1.0}}"""

/** A rate_limit_event of claude 2.1.346 with unifiedWindows: five_hour at 0.05 and seven_day at 0.1 (fractions). */
private const val RATE_UNIFIED =
    """{"type":"rate_limit_event","rate_limit_info":{"status":"allowed","resetsAt":1797306000,"rateLimitType":"five_hour","overageStatus":"rejected","isUsingOverage":false,"unifiedWindows":{"five_hour":{"utilization":0.05,"resetsAt":1797306000,"status":"allowed"},"seven_day":{"utilization":0.1,"resetsAt":1797638400,"status":"allowed"}}},"uuid":"u1","session_id":"s"}"""

/** The task_started line of a background task, as claude 2.1.346 prints it. */
private const val BACKGROUND_TASK_STARTED =
    """{"type":"system","subtype":"task_started","task_id":"b4dl350fc","run_id":"r1","tool_use_id":"toolu_01VL","description":"Run the background probe","is_backgrounded":true,"task_type":"local_bash","uuid":"u2","session_id":"s"}"""

/** The task_notification line that ends the background task b4dl350fc as completed. */
private const val BACKGROUND_TASK_COMPLETED =
    """{"type":"system","subtype":"task_notification","task_id":"b4dl350fc","status":"completed"}"""

/** The init line that claude prints when it starts a turn on its own. */
private const val INIT_LINE =
    """{"type":"system","subtype":"init","model":"claude-sonnet-4-5","claude_code_version":"2.1.346","session_id":"s"}"""

/** An assistant line of an autonomous turn; the turn has no result yet. */
private const val AUTONOMOUS_TEXT =
    """{"type":"assistant","message":{"id":"msg_auto","content":[{"type":"text","text":"Background done."}]},"parent_tool_use_id":null}"""

/** A user line of a saved conversation whose first prompt is "first prompt", the title of the session. */
private const val USER_PROMPT_LINE = """{"type":"user","message":{"role":"user","content":"first prompt"}}"""

/** An assistant text line of a saved conversation. */
private const val ASSISTANT_HI_LINE =
    """{"type":"assistant","message":{"id":"m1","role":"assistant","content":[{"type":"text","text":"Hi"}]}}"""

/** The prompt_suggestion line that claude prints after the result of a turn, when prompt suggestions are on. */
private const val PROMPT_SUGGESTION_LINE =
    """{"type":"prompt_suggestion","suggestion":"Run the tests","uuid":"u","session_id":"s"}"""

/** The custom-title line that /rename writes to the saved transcript [sessionId], named [title]. */
private fun customTitleLine(sessionId: String, title: String): String =
    """{"type":"custom-title","customTitle":${JsonPrimitive(title)},"sessionId":"$sessionId"}"""

/** A successful result line whose cumulative total_cost_usd is [total]. */
private fun resultWithCost(total: Double): String =
    """{"type":"result","subtype":"success","is_error":false,"total_cost_usd":$total}"""

/** A turn that streams one text and ends with a result whose cumulative cost is [total]. */
private fun turnWithCost(total: Double): TurnScript =
    TurnScript(listOf(MESSAGE_START, textDelta("ok"), resultWithCost(total)))

private fun textDelta(text: String): String =
    """{"type":"stream_event","event":{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"$text"}}}"""

/** An assistant message that announces one Bash tool_use with the given id. */
private fun bashToolUseLine(toolUseId: String): String =
    """{"type":"assistant","message":{"content":[{"type":"tool_use","id":"$toolUseId","name":"Bash","input":{"command":"ls"}}]}}"""

/** Outcome of a permission request that the user answered with the option allow_once. */
private fun selectedOutcome(): JsonElement =
    JsonObject(
        mapOf(
            "outcome" to JsonObject(
                mapOf("outcome" to JsonPrimitive("selected"), "optionId" to JsonPrimitive("allow_once")),
            ),
        ),
    )

private fun textTurnLines(text: String): List<String> = listOf(MESSAGE_START, textDelta(text), RESULT_SUCCESS)

/** A turn that streams [text] and ends with a successful result. */
private fun turn(text: String): TurnScript = TurnScript(textTurnLines(text))

/** The same turn, with the fake claude recording the prompt in the transcript as soon as it receives it. */
private fun recorded(script: TurnScript): TurnScript = script.copy(records = true)

private fun textPrompt(text: String): JsonArray = buildJsonArray {
    add(
        buildJsonObject {
            put("type", "text")
            put("text", text)
        },
    )
}

private fun List<String>.valueAfter(flag: String): String? {
    val index = indexOf(flag)
    return if (index >= 0) getOrNull(index + 1) else null
}

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

/** The text of the content of a chunk update, or null. */
private fun JsonObject.contentText(): String? = (this["content"] as? JsonObject)?.string("text")

/** A notice as Session.sendText sends it: the text framed by a blank line before and after. */
private fun notice(text: String): String = "\n\n$text\n\n"

/**
 * What the fake claude does after one user line: stdout lines, then an optional exit. [beforeResult] runs just before
 * the result line of the turn, so a test can change the transcript while the turn is still running. [records] makes
 * the fake claude append a user line to the session transcript as soon as it receives the prompt, as the real claude does.
 */
private data class TurnScript(
    val stdout: List<String>,
    val exit: Pair<Int, List<String>>? = null,
    val beforeResult: (() -> Unit)? = null,
    val records: Boolean = false,
)

/**
 * What one launched fake claude does at start, consumed by successive [FakeFactory.create] calls. [exitAtStart] makes the
 * process exit with (code, stderr tail) INSIDE start(), before any line is written to it, as a claude that dies at launch.
 */
private data class LaunchScript(
    val exitAtStart: Pair<Int, List<String>>? = null,
    /** Makes start() throw an IOException, as a launcher that cannot create the process. */
    val throwAtStart: Boolean = false,
    /** Makes the first line written to the process fail with an IllegalStateException. */
    val writeFailure: WriteFailure? = null,
    /** Makes the process print lines and exit on another thread while start() is still running. */
    val asyncExit: AsyncExit? = null,
)

/**
 * A write to the process that fails as if its stdin were closed. The process then exits with [exit] after
 * [exitAfterMillis] on another thread, or never when that is null.
 */
private class WriteFailure(val exitAfterMillis: Long?, val exit: Pair<Int, List<String>> = 1 to emptyList())

/**
 * A process that prints [lines] and exits with [exit] on another thread. start() does not return until [gapEntered] is
 * counted down, which the test does once the exit callback is held part-way, with the runner already cleared.
 */
private class AsyncExit(val lines: List<String>, val exit: Pair<Int, List<String>>, val gapEntered: CountDownLatch)

/** The default wait of Session for the exit of a process that is gone; the tests that shorten it restore this. */
private const val DEFAULT_EXIT_SETTLE_MILLIS = 5_000L

/**
 * Records every sent update and permission request. Permission requests get the configured
 * outcome, or stay unanswered while [holdPermissions] is set.
 */
private class FakeClient : AcpClient {
    val updates = CopyOnWriteArrayList<Pair<String, JsonObject>>()
    val permissionRequests = CopyOnWriteArrayList<JsonObject>()

    /** Account labels sent with sendAuthStatus, in send order. */
    val authStatuses = CopyOnWriteArrayList<String>()

    @Volatile
    var permissionOutcome: JsonElement =
        JsonObject(mapOf("outcome" to JsonObject(mapOf("outcome" to JsonPrimitive("cancelled")))))

    @Volatile
    var holdPermissions = false

    /** Runs on the sending thread after each update is recorded; a test uses it to hold that thread. */
    @Volatile
    var onUpdate: (JsonObject) -> Unit = {}

    override fun sendUpdate(sessionId: String, update: JsonObject) {
        updates.add(sessionId to update)
        onUpdate(update)
    }

    override fun sendAuthStatus(label: String) {
        authStatuses.add(label)
    }

    override fun requestPermission(params: JsonObject): CompletableFuture<JsonElement> {
        permissionRequests.add(params)
        return if (holdPermissions) {
            CompletableFuture<JsonElement>()
        } else {
            CompletableFuture.completedFuture(permissionOutcome)
        }
    }

    /** Text of every agent_message_chunk, in send order. */
    fun chunks(): List<String> = updates.mapNotNull { (_, update) ->
        if (update.string("sessionUpdate") == "agent_message_chunk") {
            (update["content"] as? JsonObject)?.string("text")
        } else {
            null
        }
    }
}

/**
 * Fixed claude path, version, login state and a mutable clock. The config folders in [signedOut] answer DISCONNECTED;
 * every other config folder answers [auth].
 */
private class FakeEnv(
    private val claudePath: Path?,
    var version: String? = "2.1.400",
    var auth: AuthStatus = AuthStatus(AuthState.CONNECTED, "claude.ai", null, null),
) : BridgeEnvironment {
    @Volatile
    var clock: Instant = Instant.parse("2026-01-01T00:00:00Z")

    val authCalls = AtomicInteger(0)

    /** Config folders whose login is not connected. */
    val signedOut: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Values of the environment variables the bridge reads; a name not in this map is unset. */
    var variables: Map<String, String> = emptyMap()

    /** Runs on every locateClaude call, which the preflight makes right after it reads profiles.json. */
    @Volatile
    var onLocate: () -> Unit = {}

    override fun locateClaude(configured: String?): Path? {
        onLocate()
        return claudePath
    }

    override fun claudeVersion(claude: Path): String? = version

    override fun authStatus(claude: Path, configDir: String?): AuthStatus {
        authCalls.incrementAndGet()
        if (configDir != null && configDir in signedOut) return AuthStatus(AuthState.DISCONNECTED, null, null, null)
        return auth
    }

    override fun now(): Instant = clock

    override fun variable(name: String): String? = variables[name]
}

/** Records launches and written lines. Each written user line consumes the next scripted turn. */
private class FakeFactory : ClaudeRunnerFactory {
    val launches = CopyOnWriteArrayList<ClaudeLaunch>()
    val runners = CopyOnWriteArrayList<FakeRunner>()
    val written = CopyOnWriteArrayList<String>()

    /** Control lines written with sendLine; they do not consume a scripted turn. */
    val controls = CopyOnWriteArrayList<String>()

    /** Released once for every user line written to any fake process. */
    val writeSignal = Semaphore(0)

    private val turns = ConcurrentLinkedQueue<TurnScript>()
    private val launchScripts = ConcurrentLinkedQueue<LaunchScript>()

    fun script(vararg scripted: TurnScript) {
        turns.addAll(scripted.toList())
    }

    /** Queues one [LaunchScript] per upcoming launch, in order; a launch with none left behaves normally. */
    fun scriptLaunches(vararg scripted: LaunchScript) {
        launchScripts.addAll(scripted.toList())
    }

    fun nextTurn(): TurnScript? = turns.poll()

    /** Runs once for every process created, after its launch is recorded and before the process starts. */
    @Volatile
    var onCreate: (ClaudeLaunch) -> Unit = {}

    /** Claude folder used when a launch sets no CLAUDE_CONFIG_DIR. */
    @Volatile
    var fallbackClaudeDir: Path? = null

    override fun create(launch: ClaudeLaunch): ClaudeRunner {
        launches.add(launch)
        onCreate(launch)
        return FakeRunner(this, launch, launchScripts.poll() ?: LaunchScript()).also { runners.add(it) }
    }
}

/** A claude stand-in. Its scripted stdout is replayed on a separate thread. */
private class FakeRunner(
    private val factory: FakeFactory,
    private val launch: ClaudeLaunch,
    private val launchScript: LaunchScript = LaunchScript(),
) : ClaudeRunner {
    private val alive = AtomicBoolean(false)

    @Volatile
    private var lineSink: ((String) -> Unit)? = null

    @Volatile
    private var exitSink: ((Int, List<String>) -> Unit)? = null

    private val writeFailed = AtomicBoolean(false)

    override fun start(onLine: (String) -> Unit, onExit: (exitCode: Int, stderrTail: List<String>) -> Unit) {
        if (launchScript.throwAtStart) throw IOException("fake claude cannot be started")
        lineSink = onLine
        exitSink = onExit
        alive.set(true)
        launchScript.asyncExit?.let { async ->
            Thread {
                async.lines.forEach { line -> lineSink?.invoke(line) }
                finish(async.exit.first, async.exit.second)
            }.apply { isDaemon = true }.start()
            check(async.gapEntered.await(5, TimeUnit.SECONDS)) { "the exit callback never reached the gap" }
        }
        // A claude that dies at launch: its exit is reported before start() returns.
        launchScript.exitAtStart?.let { (code, tail) -> finish(code, tail) }
    }

    override fun writeLine(line: String) {
        check(alive.get()) { "fake claude is not running" }
        val failure = launchScript.writeFailure
        if (failure != null && writeFailed.compareAndSet(false, true)) {
            failure.exitAfterMillis?.let { delay ->
                Thread {
                    Thread.sleep(delay)
                    finish(failure.exit.first, failure.exit.second)
                }.apply { isDaemon = true }.start()
            }
            throw IllegalStateException("fake claude refused the line")
        }
        factory.written.add(line)
        val turn = factory.nextTurn()
        if (turn?.records == true) recordPrompt()
        factory.writeSignal.release()
        if (turn == null) return
        Thread {
            turn.stdout.forEach { line ->
                // The result line ends the turn: the hook of the turn runs right before it.
                if (line.startsWith("""{"type":"result",""")) turn.beforeResult?.invoke()
                lineSink?.invoke(line)
            }
            turn.exit?.let { (code, tail) -> finish(code, tail) }
        }.apply { isDaemon = true }.start()
    }

    /** Appends the user line to the transcript, in <config folder>/projects/<encoded cwd>/<session id>.jsonl. */
    private fun recordPrompt() {
        val configDir = launch.env[ClaudeLocator.CONFIG_DIR_ENV]?.let { Path.of(it) } ?: factory.fallbackClaudeDir ?: return
        val sessionId = launch.command.valueAfter("--session-id") ?: launch.command.valueAfter("--resume") ?: return
        val folder = Files.createDirectories(configDir.resolve("projects").resolve(TranscriptIndex.encodeCwd(launch.workDir)))
        Files.writeString(folder.resolve("$sessionId.jsonl"), USER_PROMPT_LINE + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND)
    }

    override fun sendLine(line: String): Boolean {
        if (!alive.get()) return false
        factory.controls.add(line)
        return true
    }

    /** Delivers [lines] as if claude had printed them, without a user line being written. */
    fun emit(lines: List<String>) {
        lines.forEach { lineSink?.invoke(it) }
    }

    /** When set, stop() waits for this latch (at most five seconds) before it ends the process. */
    @Volatile
    var stopGate: CountDownLatch? = null

    /** Counted down when stop() is entered, before it waits for [stopGate]. */
    val stopEntered = CountDownLatch(1)

    override fun stop() {
        stopEntered.countDown()
        stopGate?.await(5, TimeUnit.SECONDS)
        finish(143, emptyList())
    }

    override val isAlive: Boolean
        get() = alive.get()

    /** Reports the exit once, and only while the process is alive. */
    private fun finish(code: Int, tail: List<String>) {
        if (alive.compareAndSet(true, false)) exitSink?.invoke(code, tail)
    }
}
