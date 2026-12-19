package br.com.ksfreitas.ccagentsseatsforair.bridge.session

import br.com.ksfreitas.ccagentsseatsforair.bridge.BridgeLog
import br.com.ksfreitas.ccagentsseatsforair.bridge.acp.AcpError
import br.com.ksfreitas.ccagentsseatsforair.bridge.acp.AcpErrorCodes
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.AvailableCommands
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.ClaudeCommand
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.ClaudeRunner
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.ClaudeRunnerFactory
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.MapperOutput
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.StreamJsonMapper
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.TerminalMcp
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.TerminalMcpFingerprint
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.TerminalMcpGate
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.ToolCallMapper
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.TranscriptIndex
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.TranscriptTransfer
import br.com.ksfreitas.ccagentsseatsforair.bridge.i18n.BridgeMessages
import br.com.ksfreitas.ccagentsseatsforair.bridge.permission.ApprovalRequest
import br.com.ksfreitas.ccagentsseatsforair.bridge.permission.McpPermissionServer
import br.com.ksfreitas.ccagentsseatsforair.bridge.permission.PermissionBroker
import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import br.com.ksfreitas.ccagentsseatsforair.shared.AuthState
import br.com.ksfreitas.ccagentsseatsforair.shared.AuthStatus
import br.com.ksfreitas.ccagentsseatsforair.shared.ClaudeLocator
import br.com.ksfreitas.ccagentsseatsforair.shared.CorruptJsonException
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfileStore
import br.com.ksfreitas.ccagentsseatsforair.shared.RateLimitWindow
import br.com.ksfreitas.ccagentsseatsforair.shared.UsageStore
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.math.roundToInt

/** What one turn settles with: its stopReason, and the usage of its result when claude reported one. */
data class PromptOutcome(val stopReason: String, val usage: JsonObject?)

/** Settles a turn that has no result of its own, so it has no usage. */
private fun settled(stopReason: String): PromptOutcome = PromptOutcome(stopReason, null)

/**
 * Internal outcome of a turn whose claude exited at launch, with no output, while it carried the terminal's
 * ~/.claude.json. It is never returned to the client: [Session.runTurn] restarts the turn without that file instead.
 * Compared by identity.
 */
private val TERMINAL_MCP_RETRY = settled("terminal-mcp-retry")

/**
 * The early exit that made [TERMINAL_MCP_RETRY]: the terminal config [path] claude was given, the [fingerprint] that file
 * had when the launch was started, and the exit [code].
 */
private class TerminalMcpRetry(val path: Path, val fingerprint: TerminalMcpFingerprint?, val code: Int)

/**
 * How the current claude process was launched: the terminal config it was given ([terminalPath], null when none) with the
 * [terminalFingerprint] that file had when it was chosen, whether it is the restart that follows a rejection ([retry]),
 * and whether it has printed a stdout line yet. Guarded by the session lock, like the runner it describes.
 */
private class LaunchInfo(val terminalPath: Path?, val terminalFingerprint: TerminalMcpFingerprint?, val retry: Boolean) {
    var sawOutput = false
}

/** What [Session.onExit] reads under the lock when a process exits. */
private class ExitState(
    val turn: CompletableFuture<PromptOutcome>?,
    val cancelled: Boolean,
    /** The terminal config of an early exit that must be retried without it; null when the exit is not such a case. */
    val rejectedPath: Path?,
    /** The fingerprint of [rejectedPath] when its launch was started; null when the exit is not such a case. */
    val rejectedFingerprint: TerminalMcpFingerprint?,
    /** True when the restart without the terminal config also exited early with no output. */
    val retryFailedEarly: Boolean,
)

/** A scheduled account switch as applyPendingAccount reads it, with the switch generation it was scheduled in. */
private class PendingSwitch(val target: Profile, val source: Profile, val started: Boolean, val generation: Long)

/** Chat titles are cut to this many characters, then an ellipsis is added. */
private const val TITLE_CHARS = 60

/**
 * Chat title of a prompt: the first non-blank line of its text blocks, trimmed and cut to [TITLE_CHARS]
 * characters with an ellipsis when longer. Null when no line has text.
 */
private fun promptTitle(prompt: JsonArray): String? {
    val texts = prompt.mapNotNull { block ->
        val obj = block as? JsonObject ?: return@mapNotNull null
        if ((obj["type"] as? JsonPrimitive)?.content != "text") return@mapNotNull null
        (obj["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
    val line = texts.asSequence()
        .flatMap { it.lineSequence() }
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() }
        ?: return null
    return if (line.length > TITLE_CHARS) line.take(TITLE_CHARS) + "…" else line
}

/**
 * Claude version and login lookups shared by the sessions of one manager.
 * The version is probed once per path. A login is reused for 10 minutes, but only while it is CONNECTED.
 */
internal class PreflightCache(private val env: BridgeEnvironment) {
    private val lock = Any()
    private val versions = HashMap<Path, String?>()
    private val logins = HashMap<String, CachedLogin>()

    /** Version reported by `claude --version`, probed once per [claude] path. */
    fun version(claude: Path): String? {
        synchronized(lock) {
            if (versions.containsKey(claude)) return versions[claude]
        }
        val probed = env.claudeVersion(claude)
        synchronized(lock) { versions[claude] = probed }
        return probed
    }

    /** Login state of [profile]. A CONNECTED answer is reused for [LOGIN_TTL_SECONDS]. */
    fun login(profile: Profile, claude: Path): AuthStatus {
        val now = env.now()
        synchronized(lock) {
            val cached = logins[profile.id]
            if (cached != null && now.isBefore(cached.checkedAt.plusSeconds(LOGIN_TTL_SECONDS))) {
                return cached.status
            }
        }
        val status = env.authStatus(claude, profile.configDir)
        synchronized(lock) {
            if (status.state == AuthState.CONNECTED) {
                logins[profile.id] = CachedLogin(now, status)
            } else {
                logins.remove(profile.id)
            }
        }
        return status
    }

    /** Forgets the cached login of the profile [profileId], so the next check asks claude again. */
    fun invalidateLogin(profileId: String) {
        synchronized(lock) { logins.remove(profileId) }
    }

    private class CachedLogin(val checkedAt: Instant, val status: AuthStatus)

    private companion object {
        /** How long a CONNECTED sign-in is reused, in seconds. */
        const val LOGIN_TTL_SECONDS = 10L * 60L
    }
}

/**
 * One ACP session: an account, a working directory, one MCP permission server and at most one
 * `claude` process. Turns run one at a time. The process is kept between turns and restarted
 * with --resume after a cancel, a crash, a changed setting or an idle release. A session that was
 * loaded from a saved transcript ([resumed]) starts its first process with --resume as well. [initialDefaults] gives
 * the mode, model and effort the chat starts with, read from Claude Code's settings; null fields keep the built-in defaults.
 *
 * The account can change in the chat ([setAccount]). The change is scheduled, and it is applied before the next
 * claude start: when claude already started, the transcript is copied to the new account, the association is
 * recorded in [accounts], and the process starts with the new account's config folder. [onAccountChanged] is told
 * when the account changes, either way.
 */
internal class Session(
    val id: String,
    initialProfile: Profile,
    private val cwd: Path,
    private val mcpServers: JsonArray?,
    private val client: AcpClient,
    private val paths: CcAgentsSeatsForAirPaths,
    private val messages: BridgeMessages,
    private val log: BridgeLog,
    private val runnerFactory: ClaudeRunnerFactory,
    private val env: BridgeEnvironment,
    private val checks: PreflightCache,
    private val accounts: SessionAccounts,
    private val terminalMcpGate: TerminalMcpGate = TerminalMcpGate(),
    private val clock: () -> Long = System::currentTimeMillis,
    resumed: Boolean = false,
    initialDefaults: SettingsDefaults = SettingsDefaults(),
    private val onAccountChanged: (Session) -> Unit = {},
) {
    // Skill names of the command list sent to the client. "$name" in a prompt becomes "/name" for these.
    @Volatile
    private var skillNames: Set<String> = emptySet()

    // Guards every mutable field below. Never held while blocking on a turn or calling the client.
    private val lock = Any()

    /**
     * Set by [shutdown], which deleteSession calls before it removes the chat's entry from session-accounts.json. Once
     * it is set, [persistPending] writes nothing, so a late [setAccount] cannot recreate that entry.
     */
    @Volatile
    private var shutDown = false

    // The account in use, and the account a scheduled switch moves the chat to (null when none is scheduled).
    private var profile: Profile = initialProfile
    private var pendingProfile: Profile? = null

    // The account this session started with. It becomes the origin in session-accounts.json for a new entry; an existing
    // entry keeps its own origin.
    private val originId: String = initialProfile.id
    private var mode = initialDefaults.mode ?: DEFAULT_MODE
    private var model = initialDefaults.model ?: "default"
    private var effort = initialDefaults.effort ?: "default"
    private var autocompact = "auto"
    private var fallbackModel = "none"
    private var chrome = "default"
    private var safeMode = "off"
    private var maxBudget = "none"
    private var runner: ClaudeRunner? = null

    // How the current [runner] was launched (null when there is none). Guarded by lock.
    private var runnerLaunch: LaunchInfo? = null

    // The early exit that completed the turn with TERMINAL_MCP_RETRY, until runTurn takes it. Guarded by lock.
    private var terminalMcpRetry: TerminalMcpRetry? = null

    // The future of the restart that follows a rejected terminal config, so that prompt() can clear it. Guarded by lock.
    private var retryTurn: CompletableFuture<PromptOutcome>? = null
    private var server: McpPermissionServer? = null
    /**
     * Set while [setAccount] stops a detached runner outside the lock; [ensureProcess] waits for it. Guarded by [lock].
     */
    private var stopping: CountDownLatch? = null
    private var claudeStarted = resumed
    private var restartRequested = false

    // Why restartRequested is set: a setting changed during a turn (optionRestart), or a scheduled account switch
    // (accountRestart). Reverting the switch clears only the account reason.
    private var optionRestart = false
    private var accountRestart = false

    // Counts every setAccount call, so that applyPendingAccount can tell whether the user chose again during its copy.
    private var switchGeneration = 0L
    private var versionWarned = false
    private var turn: CompletableFuture<PromptOutcome>? = null
    private var cancelled = false
    private var permissionCount = 0

    // The autonomous turn that claude runs on its own, as "turn-<n>" while it runs, and how many were started.
    private var autonomousId: String? = null
    private var autonomousCount = 0

    // True once the running turn has shown the deferred-setting notice, so several setting changes show it only once.
    private var deferredNoticeSent = false

    // Whether the profile's promptSuggestions was on at the last preflight. Read by each new claude start.
    private var suggestionsWanted = false

    // The useTerminalMcp of every profile in the profiles.json read at the last preflight. A profile that is not in it
    // (a switch to an account added since) falls back to its own snapshot. Read by each new claude start.
    private var terminalMcpByProfile: Map<String, Boolean> = emptyMap()

    // Whether the skip of prompt suggestions for an old or unknown claude version was logged. Guarded by lock.
    private var suggestionSkipLogged = false

    // Counts the prompt and autonomous turns started. A suggestion written while this count changes is withdrawn
    // (see onSuggestion). Guarded by lock.
    private var turnSerial = 0L

    // Clock reading (millis) when the last prompt turn received its result. Guarded by lock; see onSuggestion.
    private var lastTurnEndAt = 0L

    // The prompt turn whose result arrived last; a suggestion that follows it is not stale while that turn
    // is still being cleared.
    private var lastEndedTurn: CompletableFuture<PromptOutcome>? = null

    // Cost of the running claude process as its total_cost_usd reports it, and the cost of this session.
    private var lastProcessCost = 0.0
    private var sessionCost = 0.0

    // Last status seen per plan-limit type. A change to a warning or rejected status is announced in chat.
    private val limitStatuses = HashMap<String, String>()

    // The chat title comes from the first prompt, unless the session resumed a saved transcript. A name given with
    // /rename is announced after each turn (see announceCustomTitle).
    private var titlePending = !resumed

    // Last chat title sent to Air, guarded by lock, so a transcript name is sent again only when it changes.
    private var announcedTitle: String? = null

    /** Clock reading (millis) of the last prompt start or end, or stdout line. Drives the idle release. */
    private var lastActivity: Long = clock()

    private val tools = ToolCallMapper(cwd, messages)
    private val mapper = StreamJsonMapper(tools, messages, log::info)
    private val broker = PermissionBroker(id, client, { toolCallFor(it) }, messages, log::info)
    private val outbox = SuggestionOutbox(paths.suggestionsDir, clock, log::info)

    /** Runs one turn and returns its outcome. Throws [AcpError] when another turn is still running. */
    fun prompt(prompt: JsonArray): PromptOutcome {
        val current = CompletableFuture<PromptOutcome>()
        synchronized(lock) {
            if (turn != null) throw AcpError(AcpErrorCodes.INTERNAL_ERROR, messages.get("turn.busy"))
            turn = current
            turnSerial += 1
            cancelled = false
            deferredNoticeSent = false
            lastActivity = clock()
        }
        // The suggestion of the reply before this prompt is stale from now on; see onSuggestion.
        outbox.remove(id)
        try {
            return runTurn(current, prompt)
        } finally {
            synchronized(lock) {
                if (turn === current || (retryTurn != null && turn === retryTurn)) turn = null
                retryTurn = null
                lastActivity = clock()
            }
        }
    }

    /**
     * Cancels the running turn: the process is stopped, or the turn is completed when no process
     * runs yet. Then the pending permissions are denied.
     */
    fun cancel() {
        val (running, active) = synchronized(lock) {
            cancelled = true
            runner to turn
        }
        if (running != null) running.stop() else active?.complete(settled(CANCELLED))
        broker.cancelPending()
        failPendingToolCalls()
    }

    /**
     * The settings in effect: every config option of the session, as [SessionSettings] holds them. The account is the
     * scheduled one when a switch is pending, otherwise the one in use.
     */
    fun currentSettings(): SessionSettings = synchronized(lock) {
        SessionSettings(
            mode = mode,
            model = model,
            effort = effort,
            autocompact = autocompact,
            fallbackModel = fallbackModel,
            chrome = chrome,
            safeMode = safeMode,
            maxBudget = maxBudget,
            account = (pendingProfile ?: profile).id,
        )
    }

    /** The account the chat shows in its selector: the scheduled one when a switch is pending, otherwise the one in use. */
    internal fun selectedProfile(): Profile = synchronized(lock) { pendingProfile ?: profile }

    /**
     * Schedules the switch of this chat to the account [target]. Returns true when a turn is running. Choosing the
     * account in use cancels a scheduled switch; choosing the scheduled account again changes nothing. Otherwise the
     * switch waits like [setOption]: a running turn sets [restartRequested], and a live process is stopped now. The
     * switch itself is applied by [applyPendingAccount], before the next claude start.
     */
    fun setAccount(target: Profile): Boolean {
        var stopped: CountDownLatch? = null
        val (stale, deferred) = synchronized(lock) {
            switchGeneration += 1
            val busy = turn != null
            if (target.id == profile.id) {
                // Back to the account in use: nothing was applied yet, so nothing restarts. A restart that only this
                // switch asked for is undone; a restart asked for by a setting stays.
                pendingProfile = null
                persistPending()
                if (accountRestart) {
                    accountRestart = false
                    restartRequested = optionRestart
                }
                return busy
            }
            if (target.id == pendingProfile?.id) return busy
            pendingProfile = target
            persistPending()
            val current = runner
            when {
                // Background work runs outside a turn, and stopping claude now would kill it: the switch waits too.
                busy || backgroundBusyLocked() -> {
                    accountRestart = true
                    restartRequested = true
                    Pair<ClaudeRunner?, Boolean>(null, true)
                }
                current != null && current.isAlive -> {
                    runner = null
                    stopped = CountDownLatch(1).also { stopping = it }
                    Pair<ClaudeRunner?, Boolean>(current, false)
                }
                else -> Pair<ClaudeRunner?, Boolean>(null, false)
            }
        }
        try {
            stale?.stop()
        } finally {
            stopped?.let { latch ->
                latch.countDown()
                synchronized(lock) { if (stopping === latch) stopping = null }
            }
        }
        if (stale != null) settleBackgroundTasks()
        return deferred
    }

    /**
     * Writes the scheduled switch of this chat to session-accounts.json, so that a restart of the bridge keeps it. The
     * caller holds [lock]. Nothing is written after [shutdown], so a chat deleted meanwhile keeps no entry. Persistence
     * is best effort: a failure is logged by exception class only and never stops the switch.
     */
    private fun persistPending() {
        if (shutDown) return
        val failure: Exception? = try {
            accounts.schedule(id, origin = originId, account = profile.id, pending = pendingProfile?.id)
            null
        } catch (e: IOException) {
            e
        } catch (e: UncheckedIOException) {
            e
        } catch (e: SecurityException) {
            e
        }
        failure?.let { log.info("session-accounts pending write failed: ${it.javaClass.simpleName}") }
    }

    /**
     * Sets one config option: "mode", "model", "effort", "autocompact", "fallbackModel", "chrome", "safeMode"
     * or "maxBudget". The value must already be checked with [ModeOptions.isValid]; an unknown config id
     * throws [IllegalArgumentException].
     * A value equal to the one in use changes nothing and returns false.
     * Returns true when the change is deferred because a turn, an autonomous turn or a background task is running:
     * the restart then waits for that work to end, and the new value applies after it. Otherwise a live process is
     * stopped now and the next prompt resumes it with the new value.
     */
    fun setOption(configId: String, value: String): Boolean {
        val (stale, deferred) = synchronized(lock) {
            val previous = when (configId) {
                ModeOptions.CONFIG_ID -> mode
                ModeOptions.MODEL_CONFIG_ID -> model
                ModeOptions.EFFORT_CONFIG_ID -> effort
                ModeOptions.AUTOCOMPACT_CONFIG_ID -> autocompact
                ModeOptions.FALLBACK_MODEL_CONFIG_ID -> fallbackModel
                ModeOptions.CHROME_CONFIG_ID -> chrome
                ModeOptions.SAFE_MODE_CONFIG_ID -> safeMode
                ModeOptions.MAX_BUDGET_CONFIG_ID -> maxBudget
                else -> throw IllegalArgumentException("Unknown config option: $configId")
            }
            // The value already in use changes nothing, so claude is not restarted.
            if (previous == value) return false
            when (configId) {
                ModeOptions.CONFIG_ID -> mode = value
                ModeOptions.MODEL_CONFIG_ID -> model = value
                ModeOptions.EFFORT_CONFIG_ID -> effort = value
                ModeOptions.AUTOCOMPACT_CONFIG_ID -> autocompact = value
                ModeOptions.FALLBACK_MODEL_CONFIG_ID -> fallbackModel = value
                ModeOptions.CHROME_CONFIG_ID -> chrome = value
                ModeOptions.SAFE_MODE_CONFIG_ID -> safeMode = value
                ModeOptions.MAX_BUDGET_CONFIG_ID -> maxBudget = value
                else -> Unit
            }
            val current = runner
            when {
                // Background work runs outside a turn, and stopping claude now would kill it: the restart waits too.
                turn != null || backgroundBusyLocked() -> {
                    optionRestart = true
                    restartRequested = true
                    Pair<ClaudeRunner?, Boolean>(null, true)
                }
                current != null && current.isAlive -> {
                    runner = null
                    Pair<ClaudeRunner?, Boolean>(current, false)
                }
                else -> Pair<ClaudeRunner?, Boolean>(null, false)
            }
        }
        stale?.stop()
        if (stale != null) settleBackgroundTasks()
        return deferred
    }

    /** True the first time it is called in a turn, so the deferred-setting notice is shown once per turn. */
    internal fun takeDeferredNotice(): Boolean = synchronized(lock) {
        if (deferredNoticeSent) {
            false
        } else {
            deferredNoticeSent = true
            true
        }
    }

    /**
     * Display name of the account in use, used as the account label in Air. A scheduled switch does not change it
     * until the switch is applied.
     */
    internal val profileName: String
        get() = synchronized(lock) { profile.name }

    /**
     * Asks claude to stop one async task of this session. The autonomous turn "turn-<n>" is interrupted while it runs;
     * an active background task gets a stop_task request. Any other id is not stopped. Returns true when the request
     * line was written to a live process, false otherwise. The line is written outside [lock].
     */
    fun stopAsyncTask(taskId: String): Boolean {
        val (current, request) = synchronized(lock) {
            val control = when {
                taskId.startsWith(AUTONOMOUS_PREFIX) ->
                    if (autonomousId == taskId) controlRequest("interrupt", null) else null
                mapper.isActiveBackgroundTask(taskId) -> controlRequest("stop_task", taskId)
                else -> null
            }
            runner to control
        }
        val line = request ?: return false
        val written = current?.sendLine(line) == true
        log.info("async task stop written=$written")
        return written
    }

    /**
     * Stops the claude process when no turn runs, no autonomous turn is running, no background task is active and
     * the last activity is at least [idleMillis] old. A background task runs without a turn, and stopping claude
     * would kill it. The process is detached under the lock and stopped outside it. The next prompt starts claude
     * again with --resume. Returns true when a process was stopped.
     */
    internal fun releaseIfIdle(now: Long, idleMillis: Long): Boolean {
        val stale = synchronized(lock) {
            val current = runner ?: return false
            if (turn != null || autonomousId != null || !current.isAlive || now - lastActivity < idleMillis) {
                return false
            }
            if (mapper.activeBackgroundTaskCount() > 0) return false
            runner = null
            current
        }
        stale.stop()
        return true
    }

    /** Stops the process, closes the permission server, settles a running turn and deletes the MCP config. */
    fun shutdown() {
        shutDown = true
        broker.cancelPending()
        val (running, permissionServer, active) = synchronized(lock) {
            cancelled = true
            val taken = Triple(runner, server, turn)
            runner = null
            server = null
            taken
        }
        running?.stop()
        settleBackgroundTasks()
        permissionServer?.close()
        active?.complete(settled(CANCELLED))
        runCatching { Files.deleteIfExists(mcpConfigFile()) }
    }

    /** Sets the skill names that "$name" references are rewritten for. Called when the command list is built. */
    internal fun setSkillNames(names: Set<String>) {
        skillNames = names
    }

    /**
     * Prompt check, preflight, process start and prompt write, then waits until the turn settles. When claude was given
     * the terminal's ~/.claude.json and exits at launch with no output, the turn is restarted once without that file and
     * the same prompt line is written again; the user sees nothing of it.
     */
    private fun runTurn(current: CompletableFuture<PromptOutcome>, prompt: JsonArray): PromptOutcome {
        // Checked first, so that an unusable prompt never starts claude.
        val line = promptLine(prompt)
        announceTitleOnce(prompt)
        val claude = runPreflight() ?: return settled(END_TURN)
        if (isCancelled()) return settled(CANCELLED)
        val first = startAndAwait(current, claude, line, retry = false)
        if (first !== TERMINAL_MCP_RETRY) return first
        val rejection = synchronized(lock) {
            val taken = terminalMcpRetry
            terminalMcpRetry = null
            taken
        } ?: return settled(END_TURN)
        terminalMcpGate.reject(rejection.fingerprint)
        log.info("terminal MCP config rejected by claude (exit ${rejection.code}); retrying without it: ${rejection.path}")
        val again = CompletableFuture<PromptOutcome>()
        val restart = synchronized(lock) {
            if (cancelled) {
                false
            } else {
                // The new future takes the place of the first one, which is already settled.
                turn = again
                retryTurn = again
                lastActivity = clock()
                true
            }
        }
        if (!restart) return settled(CANCELLED)
        val second = startAndAwait(again, claude, line, retry = true)
        // The restart carries no terminal config, so it cannot ask for another retry; this only guards the invariant.
        return if (second === TERMINAL_MCP_RETRY) settled(END_TURN) else second
    }

    /**
     * Starts claude when needed, writes [line] and waits until the turn [current] settles. Returns [TERMINAL_MCP_RETRY]
     * when claude exited at launch with the terminal config and no output. A [retry] start never passes that config.
     */
    private fun startAndAwait(current: CompletableFuture<PromptOutcome>, claude: Path, line: String, retry: Boolean): PromptOutcome {
        ensureProcess(claude, withoutTerminalMcp = retry)
        val (started, abandoned, wasCancelled) = synchronized(lock) {
            if (cancelled) {
                // Cancelled right after the start: the process just started is detached here and stopped below.
                val detached = runner
                runner = null
                Triple<ClaudeRunner?, ClaudeRunner?, Boolean>(null, detached, true)
            } else {
                mapper.startTurn()
                Triple<ClaudeRunner?, ClaudeRunner?, Boolean>(runner, null, false)
            }
        }
        if (wasCancelled) {
            abandoned?.stop()
            return settled(CANCELLED)
        }
        // No runner: the process exited before this line, and its exit callback is still on its way to settle the turn.
        val target = started ?: return awaitSettled(current) ?: settled(END_TURN)
        val outcome = try {
            target.writeLine(line)
            current.get()
        } catch (e: IllegalStateException) {
            // The process exited before the line was written; its exit settles the turn. The exit callback may still be
            // on its way when the write fails, so it gets a short while.
            awaitExit(current, e)
        }
        if (outcome !== TERMINAL_MCP_RETRY) stopRunnerIfRestartRequested()
        return outcome
    }

    /** The outcome of [current] once the exit callback of a dead process settles it; rethrows [failure] when it does not. */
    private fun awaitExit(current: CompletableFuture<PromptOutcome>, failure: IllegalStateException): PromptOutcome =
        awaitSettled(current) ?: throw failure

    /** The outcome of [current], waiting at most [exitSettleMillis] for it; null when it is still not settled. */
    private fun awaitSettled(current: CompletableFuture<PromptOutcome>): PromptOutcome? {
        if (current.isDone) return current.get()
        return try {
            current.get(exitSettleMillis, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            null
        }
    }

    /**
     * Loads the profiles, then checks claude, its version and the login of the selected account (the scheduled one
     * when a switch is pending, so the switch waits for a sign-in there). A failing check sends one chunk and returns
     * null. A version problem only warns, and the turn continues.
     */
    private fun runPreflight(): Path? {
        val config = try {
            ProfileStore(paths).load(messages.get("profile.default.name"))
        } catch (e: CorruptJsonException) {
            sendText(messages.get("profiles.corrupt", e.path.toString()))
            return null
        }
        synchronized(lock) {
            suggestionsWanted = config.promptSuggestions
            terminalMcpByProfile = config.profiles.associate { it.id to it.useTerminalMcp }
        }
        val claude = env.locateClaude(config.claudePath)
        if (claude == null) {
            sendText(messages.get("claude.notFound"))
            return null
        }
        warnAboutVersion(checks.version(claude))
        val account = selectedProfile()
        if (checks.login(account, claude).state != AuthState.CONNECTED) {
            sendText(messages.get("profile.notConnected", account.name))
            return null
        }
        return claude
    }

    /** Warns about a claude version that is unknown or below MIN_VERSION. The turn continues either way. */
    private fun warnAboutVersion(version: String?) {
        if (version == null) {
            warnOnce(messages.get("claude.versionUnknown", ClaudeLocator.MIN_VERSION))
        } else if (!ClaudeLocator.isSupported(version)) {
            warnOnce(messages.get("claude.tooOld", version, ClaudeLocator.MIN_VERSION))
        }
    }

    /** Sends [text] unless a version warning was already sent in this session. */
    private fun warnOnce(text: String) {
        val first = synchronized(lock) {
            val wasWarned = versionWarned
            versionWarned = true
            !wasWarned
        }
        if (first) sendText(text)
    }

    /**
     * True when a claude of [version] knows --prompt-suggestions, that is MIN_PROMPT_SUGGESTIONS_VERSION or later.
     * An older or unknown version gets no flag, and the skip is logged once per session (the version is logged, never
     * the text).
     */
    private fun promptSuggestionsSupported(version: String?): Boolean {
        if (version != null && ClaudeLocator.isSupported(version, MIN_PROMPT_SUGGESTIONS_VERSION)) return true
        val first = synchronized(lock) {
            val wasLogged = suggestionSkipLogged
            suggestionSkipLogged = true
            !wasLogged
        }
        if (first) {
            val reason = if (version == null) "unknown" else "$version is older than $MIN_PROMPT_SUGGESTIONS_VERSION"
            log.info("prompt suggestions skipped: claude version $reason")
        }
        return false
    }

    /**
     * Starts `claude` unless the current process is alive and no restart is pending.
     * A pending restart waits while a background task or an autonomous turn runs, so that work is not killed.
     * A process that is replaced is detached first, so its late exit callback is ignored. The terminal's ~/.claude.json
     * goes to claude when the account wants it and the gate allows it, except for a [withoutTerminalMcp] restart.
     */
    private fun ensureProcess(claude: Path, withoutTerminalMcp: Boolean = false) {
        val stale = synchronized(lock) {
            val current = runner
            if (current != null && current.isAlive && (!restartRequested || backgroundBusyLocked())) return
            runner = null
            current
        }
        stale?.stop()
        if (stale != null) settleBackgroundTasks()
        // A runner that setAccount detached is stopped outside the lock. Wait for it, so the transcript it may still be
        // writing is complete before the account switch copies it and removes the origin.
        synchronized(lock) { stopping }?.let { latch ->
            try {
                latch.await(STOPPING_WAIT_SECONDS, TimeUnit.SECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        val configFile = mcpConfigFile()
        ensureServer(configFile)
        applyPendingAccount()
        val (settings, wasStarted, account) = synchronized(lock) {
            // The restart is done by this start. A switch still scheduled after applyPendingAccount, and any change made
            // from now on, keep it set, so the next prompt starts claude again.
            val stillScheduled = pendingProfile != null
            restartRequested = stillScheduled
            accountRestart = stillScheduled
            optionRestart = false
            Triple(
                SessionSettings(mode, model, effort, autocompact, fallbackModel, chrome, safeMode, maxBudget),
                claudeStarted,
                profile,
            )
        }
        // claude resumes only a transcript that holds a conversation. A process stopped before it recorded the first
        // prompt (a Stop right after sending it) leaves none, and --resume would then fail on every later prompt.
        val terminalWanted = synchronized(lock) { terminalMcpByProfile[account.id] } ?: account.useTerminalMcp
        // The fingerprint is taken now, before claude can read the file, so a later rewrite is not blamed on this launch.
        val terminalChoice = if (withoutTerminalMcp) {
            null
        } else {
            TerminalMcp.choose(terminalWanted, account.configDir, paths.userHome, terminalMcpGate)
        }
        val terminalConfig = terminalChoice?.path
        val resume = wasStarted && TranscriptIndex(claudeDirOf(account, paths)).hasConversation(id)
        // The flag goes only to a claude that knows it: an older claude rejects the unknown option and cannot start.
        val suggests = synchronized(lock) { suggestionsWanted } && promptSuggestionsSupported(checks.version(claude))
        val launch = ClaudeCommand.build(
            claude = claude,
            sessionId = id,
            resume = resume,
            mode = settings.mode,
            model = settings.model,
            effort = settings.effort,
            autocompact = settings.autocompact,
            fallbackModel = settings.fallbackModel,
            chrome = settings.chrome,
            safeMode = settings.safeMode,
            maxBudget = settings.maxBudget,
            promptSuggestions = suggests,
            mcpConfig = configFile,
            terminalMcpConfig = terminalConfig,
            configDir = account.configDir,
            userHome = paths.userHome,
            cwd = cwd,
        )
        val started = runnerFactory.create(launch)
        // The runner is current before start() returns: a claude that exits at launch must still be seen by onExit,
        // which ignores the exit of any process that is not the current runner.
        synchronized(lock) {
            runner = started
            runnerLaunch = LaunchInfo(terminalConfig, terminalChoice?.fingerprint, withoutTerminalMcp)
        }
        try {
            started.start(
                onLine = { line -> onLine(started, line) },
                onExit = { code, tail -> onExit(started, code, tail) },
            )
        } catch (e: Throwable) {
            synchronized(lock) {
                if (runner === started) {
                    runner = null
                    runnerLaunch = null
                }
            }
            throw e
        }
        synchronized(lock) {
            claudeStarted = true
            lastProcessCost = 0.0
        }
    }

    /**
     * Applies a scheduled account switch before claude starts; nothing happens when no switch is scheduled. The old
     * process is already stopped, so when claude started for this session its transcript is complete: it is copied to
     * the new account's config folder. The copy runs without the lock. Then, under the lock, the switch is applied only
     * when the user did not choose meanwhile: the same target is still scheduled, or nothing was changed or reverted.
     * Only an applied switch records the association and moves the session to the new account. A copy that is not
     * applied stays in the target folder unrecorded, which is harmless because listings read the recorded associations
     * only. A failure cancels the switch (see [cancelSwitch]), and the process starts on the account in use. When the
     * old account uses ~/.claude, which Air's built-in Claude Code integration watches, its transcript is removed after
     * an applied switch with a copy (see [removeWatchedOrigin]); other accounts keep theirs. The transcript bytes are
     * copied, never read or logged.
     */
    private fun applyPendingAccount() {
        val scheduled = synchronized(lock) {
            val pending = pendingProfile ?: return
            PendingSwitch(pending, profile, claudeStarted, switchGeneration)
        }
        val target = scheduled.target
        val copied = try {
            if (scheduled.started) {
                TranscriptTransfer.copy(claudeDirOf(scheduled.source, paths), claudeDirOf(target, paths), id)
            } else {
                0
            }
        } catch (e: IOException) {
            cancelSwitch(target, e)
            return
        } catch (e: UncheckedIOException) {
            cancelSwitch(target, e)
            return
        } catch (e: SecurityException) {
            cancelSwitch(target, e)
            return
        }
        var failure: Exception? = null
        val applied = synchronized(lock) {
            val applies = pendingProfile?.id == target.id ||
                (pendingProfile == null && switchGeneration == scheduled.generation)
            if (!applies) return@synchronized false
            try {
                accounts.record(id, origin = originId, account = target.id, copiedTo = if (copied > 0) target.id else null)
            } catch (e: IOException) {
                failure = e
                return@synchronized false
            } catch (e: UncheckedIOException) {
                failure = e
                return@synchronized false
            } catch (e: SecurityException) {
                failure = e
                return@synchronized false
            }
            profile = target
            // The switch applied here is cleared; a choice made during the copy and still scheduled stays scheduled.
            if (pendingProfile?.id == target.id) pendingProfile = null
            limitStatuses.clear()
            // Without a copied transcript the new account starts a new conversation, because --resume would fail there.
            claudeStarted = claudeStarted && copied > 0
            true
        }
        failure?.let { cancelSwitch(target, it) }
        if (failure != null) return
        if (!applied) {
            // The user chose the account in use, or another account, during the copy: the copy stays unrecorded.
            log.info("account switch skipped session=$id to=${target.id}")
            return
        }
        if (copied > 0) removeWatchedOrigin(scheduled.source, target)
        client.sendAuthStatus(target.name)
        sendText(messages.get("account.switched", target.name))
        onAccountChanged(this)
        log.info("account switch session=$id from=${scheduled.source.id} to=${target.id} copied=$copied")
    }

    /**
     * Removes the transcript of this session from the [source] account after an applied switch copied it to [target],
     * but only when [source] uses ~/.claude: Air's built-in Claude Code integration watches that folder and would keep
     * listing the frozen copy as a second row of the chat. Other accounts keep their copy, and so does a project folder
     * that [target] shares with ~/.claude through a link, because there the copy is the same file. Nothing is read. A
     * failure leaves the rest in place, logs only the exception class and keeps the switch applied.
     */
    private fun removeWatchedOrigin(source: Profile, target: Profile) {
        val dir = claudeDirOf(source, paths)
        if (dir.toAbsolutePath().normalize() != paths.defaultClaudeDir.toAbsolutePath().normalize()) return
        val result = try {
            TranscriptTransfer.delete(dir, id, keepSharedWith = claudeDirOf(target, paths))
        } catch (e: SecurityException) {
            TranscriptTransfer.Deleted(0, 0, e)
        }
        val failure = result.failure
        if (failure != null) {
            log.info("account switch origin cleanup failed session=$id error=${failure.javaClass.simpleName}")
        } else {
            log.info("account switch origin removed session=$id entries=${result.removed}")
        }
        if (result.outsideSkipped > 0) {
            log.info(
                "account switch origin folders outside projects skipped session=$id count=${result.outsideSkipped}",
            )
        }
    }

    /**
     * Cancels the switch to [target] after a failed copy or association write. The session stays on the account in use,
     * the chat is told, and the selector goes back to the account in use. Only the exception class is logged.
     */
    private fun cancelSwitch(target: Profile, cause: Exception) {
        val current = synchronized(lock) {
            if (pendingProfile?.id == target.id) pendingProfile = null
            persistPending()
            profile
        }
        sendText(messages.get("account.switchFailed", target.name, current.name))
        onAccountChanged(this)
        log.info("account switch failed session=$id to=${target.id} error=${cause.javaClass.simpleName}")
    }

    /**
     * Creates and starts the permission server once per session, then writes its MCP config and
     * restricts the file to its owner where POSIX permissions exist. A failed write closes the server.
     */
    private fun ensureServer(configFile: Path) {
        synchronized(lock) {
            if (server != null) return
            val created = McpPermissionServer({ broker.decide(it) }, { log.info(it) })
            created.start()
            try {
                created.writeMcpConfig(configFile, mcpServers)
                restrictToOwner(configFile)
            } catch (e: Throwable) {
                created.close()
                throw e
            }
            server = created
        }
    }

    /** Owner read and write only. Ignored on file systems without POSIX permissions. */
    private fun restrictToOwner(file: Path) {
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"))
        } catch (_: UnsupportedOperationException) {
            // Not a POSIX file system (Windows): the owner-only bits do not apply.
        }
    }

    /**
     * True when claude runs work outside a turn: an autonomous turn, or a background task not settled yet. Stopping the
     * process then would kill that work. The caller holds [lock].
     */
    private fun backgroundBusyLocked(): Boolean = autonomousId != null || mapper.activeBackgroundTaskCount() > 0

    /**
     * Stops the process after a turn in which a setting changed. The next prompt starts it again. While a background
     * task or an autonomous turn runs, the process is kept and the restart stays pending.
     */
    private fun stopRunnerIfRestartRequested() {
        val stale = synchronized(lock) {
            if (!restartRequested || backgroundBusyLocked()) return
            val current = runner
            runner = null
            current
        }
        stale?.stop()
        if (stale != null) settleBackgroundTasks()
    }

    /**
     * The stream-json line for [prompt], with its skill references rewritten. A prompt without
     * usable content is an invalid-params error.
     */
    private fun promptLine(prompt: JsonArray): String = try {
        ClaudeCommand.promptToUserLine(rewriteSkillReferences(prompt))
    } catch (_: IllegalArgumentException) {
        throw AcpError(AcpErrorCodes.INVALID_PARAMS, messages.get("prompt.empty"))
    }

    /**
     * Rewrites "$name" to "/name" in every text block, for the skills of this session. Claude Code
     * understands only the slash form. Other blocks are kept as they are.
     */
    private fun rewriteSkillReferences(prompt: JsonArray): JsonArray {
        val names = skillNames
        if (names.isEmpty()) return prompt
        return JsonArray(
            prompt.map { block ->
                val obj = block as? JsonObject
                val type = (obj?.get("type") as? JsonPrimitive)?.content
                val text = (obj?.get("text") as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (obj != null && type == "text" && text != null) {
                    val rewritten = AvailableCommands.rewriteSkillReferences(text, names)
                    JsonObject(obj + ("text" to JsonPrimitive(rewritten)))
                } else {
                    block
                }
            },
        )
    }

    /**
     * Reader-thread callback for one stdout line of [owner]. Lines of a replaced process are dropped.
     * A top-level init or assistant line that arrives while no prompt turn runs starts an autonomous turn: it is
     * announced before the output of its line. The result that ends it completes no prompt future.
     */
    private fun onLine(owner: ClaudeRunner, line: String) {
        var opened: JsonObject? = null
        val (outputs, current, wasCancelled) = synchronized(lock) {
            if (runner !== owner) return
            runnerLaunch?.sawOutput = true
            lastActivity = clock()
            if (turn == null && autonomousId == null && mapper.opensTurn(line)) {
                opened = openAutonomousLocked()
                mapper.startTurn()
            }
            Triple(mapper.map(line), turn, cancelled)
        }
        opened?.let {
            // A new autonomous turn is new work: the suggestion of the last reply is stale from now on.
            outbox.remove(id)
            client.sendUpdate(id, it)
        }
        for (output in outputs) {
            // One failing output must not stop the others: a later TurnEnd still settles the turn.
            try {
                when (output) {
                    is MapperOutput.Update -> client.sendUpdate(id, output.update)
                    is MapperOutput.ResultUsage -> sendResultUsage(output)
                    is MapperOutput.PlanLimit -> onPlanLimit(output)
                    is MapperOutput.TurnEnd -> {
                        output.errorText?.let { sendText(it) }
                        // claude writes /rename to the transcript before its result; send the title before completing.
                        // A failing title announcement must not keep the prompt from settling.
                        try {
                            announceCustomTitle()
                        } catch (e: RuntimeException) {
                            log.info("title announce failed: ${e.javaClass.simpleName}")
                        }
                        val autonomous = takeAutonomous()
                        if (autonomous != null) {
                            client.sendUpdate(id, stateUpdate(autonomous, if (output.isError) "failed" else "completed"))
                        } else {
                            val stopReason = if (wasCancelled) CANCELLED else output.stopReason
                            synchronized(lock) {
                                lastTurnEndAt = clock()
                                lastEndedTurn = current
                            }
                            current?.complete(PromptOutcome(stopReason, output.promptUsage))
                        }
                    }
                    is MapperOutput.PromptSuggestion -> onSuggestion(output.text)
                }
            } catch (e: RuntimeException) {
                // Only the class is logged: the output may carry text.
                log.info("output failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /**
     * A prompt suggestion from claude, which arrives after the turn's result, when the reply has already ended. It is
     * accepted only while the option is on, and within SUGGESTION_WINDOW_MILLIS after that result. It is handled in
     * the background: the reply and Air's message queue are never held for it. It is written for the IDE plugin, which fills
     * Air's chat input when the user has not typed anything. A suggestion that arrives while another turn already runs
     * (the user sent a new message, or claude started a turn by itself), or after the window, is stale and is dropped.
     * A turn that starts while the file is being written withdraws the suggestion: the file is removed again.
     */
    private fun onSuggestion(text: String) {
        val (dropReason, serial) = synchronized(lock) {
            val running = turn
            val busy = (running != null && running !== lastEndedTurn) || autonomousId != null
            val reason = when {
                !suggestionsWanted -> "suggestion dropped: option off"
                busy -> "suggestion dropped: a turn is running"
                clock() - lastTurnEndAt > SUGGESTION_WINDOW_MILLIS -> "suggestion dropped: too late"
                else -> null
            }
            reason to turnSerial
        }
        if (dropReason != null) {
            log.info(dropReason)
            return
        }
        outbox.write(id, text)
        // A turn that started after the checks above may have read the file before it was written; it is removed again.
        val withdrawn = synchronized(lock) { turnSerial != serial }
        if (withdrawn) {
            outbox.remove(id)
            log.info("suggestion withdrawn: a turn started")
        }
    }

    /**
     * Starts the autonomous turn "turn-<n>" and returns its async_task_spawned update. The caller holds [lock].
     * The turn is not a prompt, so it can be stopped with an interrupt and it is not shown in the transcript.
     */
    private fun openAutonomousLocked(): JsonObject {
        autonomousCount += 1
        turnSerial += 1
        val taskId = "$AUTONOMOUS_PREFIX$autonomousCount"
        autonomousId = taskId
        return buildJsonObject {
            put("sessionUpdate", "async_task_spawned")
            put("asyncTaskId", taskId)
            put("name", messages.get("autonomous.name"))
            put("taskType", "turn")
            put("description", messages.get("autonomous.desc"))
            put("canStop", true)
            put("turn", "turn")
            put("showInTranscript", false)
        }
    }

    /** Ends the autonomous turn that runs and returns its id, or null when none runs. */
    private fun takeAutonomous(): String? = synchronized(lock) {
        val taskId = autonomousId
        autonomousId = null
        taskId
    }

    /** async_task_state_update of [taskId] in [state]. */
    private fun stateUpdate(taskId: String, state: String): JsonObject = buildJsonObject {
        put("sessionUpdate", "async_task_state_update")
        put("asyncTaskId", taskId)
        put("state", state)
    }

    /** session_info_update that sets the chat title to [title]. */
    private fun sessionInfoUpdate(title: String): JsonObject = buildJsonObject {
        put("sessionUpdate", "session_info_update")
        put("title", title)
    }

    /** A stream-json control_request line with a fresh request id, for [subtype] and an optional [taskId]. */
    private fun controlRequest(subtype: String, taskId: String?): String = buildJsonObject {
        put("type", "control_request")
        put("request_id", UUID.randomUUID().toString())
        putJsonObject("request") {
            put("subtype", subtype)
            if (taskId != null) put("task_id", taskId)
        }
    }.toString()

    /**
     * Process-exit callback. It settles the running turn unless [owner] has already been replaced.
     * A non-zero exit clears the cached sign-in of the profile, so the next prompt checks it again.
     * A non-zero exit with no stdout line, of a claude that was given the terminal's ~/.claude.json, while a prompt
     * turn runs and is not cancelled, is not reported: the turn is completed with [TERMINAL_MCP_RETRY] and runTurn
     * restarts it without that file. The stderr tail of that exit is never logged. When that restart also exits early
     * with no output, the file was not the cause: the gate is cleared and the exit is reported as usual.
     */
    private fun onExit(owner: ClaudeRunner, code: Int, tail: List<String>) {
        val exit = synchronized(lock) {
            if (runner !== owner) return
            val launched = runnerLaunch
            runner = null
            runnerLaunch = null
            val early = launched != null && !launched.sawOutput && code != 0
            ExitState(
                turn = turn,
                cancelled = cancelled,
                rejectedPath = if (early) launched.terminalPath else null,
                rejectedFingerprint = if (early) launched.terminalFingerprint else null,
                retryFailedEarly = early && launched.retry,
            )
        }
        val current = exit.turn
        // The process that would answer the pending permissions and tool calls is gone.
        broker.cancelPending()
        failPendingToolCalls()
        settleBackgroundTasks()
        val rejected = exit.rejectedPath
        val willRetry = rejected != null && current != null && !current.isDone && !exit.cancelled
        // A rejected terminal config says nothing about the sign-in, so the cached login stays when the turn is restarted.
        if (code != 0 && !willRetry) checks.invalidateLogin(currentProfile().id)
        if (current == null || current.isDone) return
        if (exit.cancelled) {
            current.complete(settled(CANCELLED))
            return
        }
        if (rejected != null) {
            synchronized(lock) { terminalMcpRetry = TerminalMcpRetry(rejected, exit.rejectedFingerprint, code) }
            current.complete(TERMINAL_MCP_RETRY)
            return
        }
        if (exit.retryFailedEarly) terminalMcpGate.clear()
        val stderr = BridgeLog.redact(tail.takeLast(TAIL_LINES).joinToString("\n"))
        sendText(messages.get("process.exited", code, stderr))
        current.complete(settled(END_TURN))
    }

    /**
     * Sends the chat title once, from the first prompt of a session that did not resume a transcript.
     * The first prompt is the only one that can set it, so a first prompt without text leaves no title.
     */
    private fun announceTitleOnce(prompt: JsonArray) {
        val first = synchronized(lock) {
            val wasPending = titlePending
            titlePending = false
            wasPending
        }
        if (!first) return
        val title = promptTitle(prompt) ?: return
        synchronized(lock) { announcedTitle = title }
        client.sendUpdate(id, sessionInfoUpdate(title))
    }

    /**
     * Sends the name given with /rename, read from the saved transcript of the account in use,
     * when it differs from the last title sent.
     */
    private fun announceCustomTitle() {
        val title = TranscriptIndex(claudeDirOf(currentProfile(), paths)).customTitle(cwd, id) ?: return
        val changed = synchronized(lock) {
            if (title == announcedTitle) {
                false
            } else {
                announcedTitle = title
                true
            }
        }
        if (!changed) return
        client.sendUpdate(id, sessionInfoUpdate(title))
    }

    /**
     * usage_update of a top-level result: the context used, the window size and, when claude reported a cost,
     * the cost of this session. The cost of a claude process only grows, so the session adds its growth.
     */
    private fun sendResultUsage(result: MapperOutput.ResultUsage) {
        val cost = result.totalCostUsd?.let { total ->
            synchronized(lock) {
                sessionCost += maxOf(0.0, total - lastProcessCost)
                lastProcessCost = total
                sessionCost
            }
        }
        client.sendUpdate(
            id,
            buildJsonObject {
                put("sessionUpdate", "usage_update")
                put("used", result.used)
                put("size", result.size)
                if (cost != null) {
                    putJsonObject("cost") {
                        put("amount", cost)
                        put("currency", "USD")
                    }
                }
            },
        )
        if (cost != null) recordUsage { UsageStore(paths).recordCost(currentProfile().id, cost) }
    }

    /**
     * Stores one plan-limit window of the profile, then tells the chat when the window changes to a warning or
     * rejected status. Each change is announced once.
     */
    private fun onPlanLimit(event: MapperOutput.PlanLimit) {
        val window = RateLimitWindow(
            type = event.type,
            status = event.status,
            utilizationPercent = UsageStore.normalizeUtilization(event.utilization),
            resetsAtEpochSeconds = event.resetsAtEpochSeconds,
            updatedAtEpochMillis = clock(),
        )
        recordUsage { UsageStore(paths).recordWindow(currentProfile().id, window) }
        val previous = synchronized(lock) { limitStatuses.put(event.type, event.status) }
        val alert = event.status == "allowed_warning" || event.status == "rejected"
        if (!alert || previous == event.status) return
        sendText(limitMessage(event, window))
    }

    /** The chat text of a limit window: its label, its percentage and its reset time, "?" where unknown. */
    private fun limitMessage(event: MapperOutput.PlanLimit, window: RateLimitWindow): String {
        val label = if (event.type in KNOWN_LIMIT_TYPES) messages.get("limit.window.${event.type}") else event.type
        val percent = window.utilizationPercent?.roundToInt()?.toString() ?: "?"
        val resets = window.resetsAtEpochSeconds?.let { RESET_FORMAT.format(Instant.ofEpochSecond(it)) } ?: "?"
        val key = if (event.status == "rejected") "limit.rejected" else "limit.warning"
        return messages.get(key, label, percent, resets)
    }

    /** Runs one usage-file write. A failure is logged by exception class only and never stops the turn. */
    private fun recordUsage(write: () -> Unit) {
        try {
            write()
        } catch (e: Exception) {
            log.info("usage record failed: ${e.javaClass.simpleName}")
        }
    }

    /**
     * Settles the background tasks still active in the mapper, and the autonomous turn that runs, because their claude
     * process is gone: each one is sent to the client in state "failed". The state is taken under [lock]; the updates
     * are sent outside it. A failure is logged by exception class only and never propagates.
     */
    private fun settleBackgroundTasks() {
        try {
            val (updates, autonomous) = synchronized(lock) {
                val failed = mapper.failActiveBackgroundTasks()
                val running = autonomousId
                autonomousId = null
                failed to running
            }
            for (update in updates) client.sendUpdate(id, update.update)
            autonomous?.let { client.sendUpdate(id, stateUpdate(it, "failed")) }
        } catch (e: Exception) {
            log.info("background task settle failed: ${e.javaClass.simpleName}")
        }
    }

    /**
     * Sends every tool call that waits for its tool_result as failed, and forgets it: the claude process that would answer
     * it is gone. The updates are sent outside the lock. A failure is logged by exception class only.
     */
    private fun failPendingToolCalls() {
        try {
            val updates = synchronized(lock) { mapper.failPendingToolCalls() }
            for (update in updates) client.sendUpdate(id, update)
        } catch (e: Exception) {
            log.info("tool call settle failed: ${e.javaClass.simpleName}")
        }
    }

    /** tool_call shown with a permission request: the matching pending tool use, or a placeholder. */
    private fun toolCallFor(req: ApprovalRequest): JsonObject = synchronized(lock) {
        val pending = mapper.pendingToolUses()
        val found = req.toolUseId?.let { toolUseId -> pending.firstOrNull { it.id == toolUseId } }
            ?: pending.lastOrNull { it.name == req.toolName }
        val mapped = if (found != null) {
            tools.map(found.id, found.name, found.input).toolCall
        } else {
            tools.map(nextPermissionId(), req.toolName, req.input).toolCall
        }
        val call = mapped ?: buildJsonObject {
            put("toolCallId", nextPermissionId())
            put("title", req.toolName)
            put("kind", "other")
            put("status", "pending")
            put("rawInput", req.input)
        }
        JsonObject(call.filterKeys { it != "sessionUpdate" })
    }

    /** Next "perm-<n>" id. The caller holds [lock]. */
    private fun nextPermissionId(): String {
        permissionCount += 1
        return "perm-$permissionCount"
    }

    /**
     * Sends [text] to the client as an agent_message_chunk. The text is trimmed and framed by a blank line before and
     * after, because the client joins consecutive message chunks: the notice is its own paragraph and cannot run into
     * the text that precedes it or the model's text that follows it.
     */
    internal fun sendText(text: String) {
        client.sendUpdate(
            id,
            buildJsonObject {
                put("sessionUpdate", "agent_message_chunk")
                putJsonObject("content") {
                    put("type", "text")
                    put("text", "\n\n" + text.trim() + "\n\n")
                }
            },
        )
    }

    private fun isCancelled(): Boolean = synchronized(lock) { cancelled }

    /** The account in use now, read under the lock. A scheduled switch is not included until it is applied. */
    private fun currentProfile(): Profile = synchronized(lock) { profile }

    private fun mcpConfigFile(): Path = paths.runDir.resolve("$id-mcp.json")

    companion object {
        /** Mode used until session/set_mode changes it. */
        const val DEFAULT_MODE = "default"

        /** stopReason of a turn that was cancelled. */
        const val CANCELLED = "cancelled"

        /** stopReason of a turn that ends after a chunk, such as a failed preflight or a crash. */
        const val END_TURN = "end_turn"

        /** Id prefix of the autonomous turns, "turn-<n>". */
        private const val AUTONOMOUS_PREFIX = "turn-"

        /** Plan-limit windows that the bundle has a label for; another type is shown as it is reported. */
        private val KNOWN_LIMIT_TYPES = setOf("five_hour", "seven_day", "seven_day_opus", "seven_day_sonnet")

        /** Local short date and time of a plan-limit reset, in the default locale and time zone. */
        private val RESET_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault())

        private const val TAIL_LINES = 20

        /**
         * Longest wait, in milliseconds, for the exit callback of a process that is gone: one whose stdin refused the
         * prompt line, or that exited before the turn thread read it. Not a constant only so that a test can shorten it.
         */
        @Volatile
        internal var exitSettleMillis = 5_000L

        /** Longest wait for a detached runner to stop; ClaudeProcess.stop takes at most about 6 s. */
        private const val STOPPING_WAIT_SECONDS = 10L

        /**
         * How long after a turn's result claude's prompt suggestion is still accepted; a later one is dropped.
         * claude makes the suggestion with a separate model call after the result. On 2026-12-19, on Windows, it came
         * 0.6 s to 6.2 s after the result, so a 5 s window lost some (issue #2). A new turn still makes a waiting
         * suggestion stale. The reply is never held.
         */
        private const val SUGGESTION_WINDOW_MILLIS = 30_000L

        /**
         * Oldest claude version that accepts --prompt-suggestions, the one reported with that flag. An older claude
         * rejects the unknown option and cannot start, so the flag is not passed to it.
         */
        private const val MIN_PROMPT_SUGGESTIONS_VERSION = "2.1.287"
    }
}
