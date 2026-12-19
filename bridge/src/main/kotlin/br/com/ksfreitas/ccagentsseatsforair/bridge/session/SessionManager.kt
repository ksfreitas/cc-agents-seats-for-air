package br.com.ksfreitas.ccagentsseatsforair.bridge.session

import br.com.ksfreitas.ccagentsseatsforair.bridge.BridgeArgs
import br.com.ksfreitas.ccagentsseatsforair.bridge.BridgeLog
import br.com.ksfreitas.ccagentsseatsforair.bridge.acp.AcpError
import br.com.ksfreitas.ccagentsseatsforair.bridge.acp.AcpErrorCodes
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.AvailableCommands
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.ClaudeProcess
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.ClaudeRunnerFactory
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.CommandProbe
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.SkillCatalog
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.TerminalMcpGate
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.TranscriptIndex
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.TranscriptReplay
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.TranscriptSummary
import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.TranscriptTransfer
import br.com.ksfreitas.ccagentsseatsforair.bridge.i18n.BridgeMessages
import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import br.com.ksfreitas.ccagentsseatsforair.shared.CorruptJsonException
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfileStore
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfilesConfig
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Result of session/new and session/load: the session id and the settings of the session. */
data class NewSessionResult(val sessionId: String, val settings: SessionSettings) {
    /** The permission mode of the session, as the "modes" object of a response reports it. */
    val modeId: String
        get() = settings.mode
}

/**
 * Creates and routes the ACP sessions of one bridge process.
 * profiles.json is read again on every newSession and loadSession, so changes apply to new sessions.
 * A daemon scheduler stops the claude process of any session that was idle for [idleMillis].
 * Each new or loaded session probes the commands and skills of claude in the background.
 */
class SessionManager(
    private val client: AcpClient,
    private val args: BridgeArgs,
    private val paths: CcAgentsSeatsForAirPaths,
    private val messages: BridgeMessages,
    private val log: BridgeLog,
    private val runnerFactory: ClaudeRunnerFactory = ClaudeProcess.DEFAULT_FACTORY,
    private val env: BridgeEnvironment = BridgeEnvironment.Default,
    private val idleMillis: Long = 30 * 60 * 1000L,
    private val clock: () -> Long = System::currentTimeMillis,
    private val commandProbe: CommandProbe = CommandProbe.DEFAULT,
    private val terminalMcpGate: TerminalMcpGate = TerminalMcpGate(),
) {
    // Guards the session map only; each Session has its own lock.
    private val lock = Any()
    private val sessions = LinkedHashMap<String, Session>()
    private val checks = PreflightCache(env)
    private val accounts = SessionAccounts(paths)

    // Daemon thread, so the idle scheduler never keeps the bridge process alive.
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "cc-agents-seats-for-air-idle-release").apply { isDaemon = true }
    }

    // Daemon threads, so a command probe that is still running never keeps the bridge process alive.
    private val probes: ExecutorService = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "cc-agents-seats-for-air-command-probe").apply { isDaemon = true }
    }

    init {
        scheduler.scheduleAtFixedRate(
            { releaseIdleSessionsSafely() },
            IDLE_CHECK_SECONDS,
            IDLE_CHECK_SECONDS,
            TimeUnit.SECONDS,
        )
    }

    /**
     * Resolves the fixed profile of this bridge (args.profile) and creates the session. A relative or
     * missing [cwd] and an unknown profile are invalid-params errors. Unreadable profiles.json is an
     * internal error.
     */
    fun newSession(cwd: Path, mcpServers: JsonArray?): NewSessionResult {
        checkCwd(cwd)
        val sessionId = UUID.randomUUID().toString()
        val session = createSession(
            sessionId,
            cwd,
            mcpServers,
            resolveProfile(),
            resumeIfPossible = false,
            replay = false,
        )
        submitAccountStatus(session.profileName)
        return NewSessionResult(sessionId, session.currentSettings())
    }

    /**
     * Lists the saved claude conversations of [cwd] for this bridge's profile, newest first. Titles come from the saved
     * conversations and are never logged. A relative or missing [cwd] is an invalid-params error; the profile rules are
     * those of [newSession].
     *
     * A chat that was moved to another account (see [SessionAccounts]) is listed under its origin only, with the title
     * and date of its copy in the current account. Its copies in the other accounts are hidden.
     * For the default account, the chats still saved in ~/.claude (its legacy folder) are listed too.
     */
    fun listSessions(cwd: Path): List<TranscriptSummary> {
        checkCwd(cwd)
        val config = loadConfig()
        val bridgeProfile = resolveProfile(config)
        val own = TranscriptIndex(claudeDirOf(bridgeProfile, paths)).list(cwd)
        val entries = savedAccounts()
        val hidden = entries.filterValues { it.origin != args.profile }.keys
        val listed = LinkedHashMap<String, TranscriptSummary>()
        own.filter { it.sessionId !in hidden }.forEach { listed[it.sessionId] = it }
        // Chats saved in ~/.claude before the default account got its own folder; the own folder wins on the same id.
        legacyClaudeDirOf(bridgeProfile, paths)?.let { legacy ->
            TranscriptIndex(legacy).list(cwd)
                .filter { it.sessionId !in hidden && it.sessionId !in listed }
                .forEach { listed[it.sessionId] = it }
        }
        for ((sessionId, entry) in entries) {
            if (entry.origin != args.profile || entry.account == args.profile) continue
            val account = config.find(entry.account) ?: continue
            val summary = TranscriptIndex(claudeDirOf(account, paths)).summary(cwd, sessionId)
                ?: legacyClaudeDirOf(account, paths)?.let { TranscriptIndex(it).summary(cwd, sessionId) }
            summary?.let { listed[sessionId] = it }
        }
        return listed.values.sortedWith(compareByDescending<TranscriptSummary> { it.updatedAt }.thenBy { it.sessionId })
    }

    /**
     * Attaches to a saved session by its id (session/load and session/resume). The id must be a
     * canonical UUID, because it is used in file names and on the claude command line; any other id is
     * an invalid-params error. An id that is already open answers its current settings. Otherwise the session
     * is created with this id, on the account it was moved to (see [SessionAccounts]) when that account still exists,
     * and its first claude process resumes the saved transcript of that account when one exists.
     * When [replay] is true, the saved conversation is first sent to the client as session/update notifications;
     * an open session is never replayed. The cwd and profile rules are those of [newSession].
     */
    fun loadSession(sessionId: String, cwd: Path, mcpServers: JsonArray?, replay: Boolean = false): NewSessionResult {
        if (!isCanonicalUuid(sessionId)) throw AcpError(AcpErrorCodes.INVALID_PARAMS, "Invalid sessionId")
        checkCwd(cwd)
        val open = synchronized(lock) { sessions[sessionId] }
        if (open != null) {
            submitAccountStatus(open.profileName)
            return NewSessionResult(sessionId, open.currentSettings())
        }
        val session = createSession(
            sessionId,
            cwd,
            mcpServers,
            resolveProfile(),
            resumeIfPossible = true,
            replay = replay,
        )
        submitAccountStatus(session.profileName)
        return NewSessionResult(sessionId, session.currentSettings())
    }

    /** True when [sessionId] is a canonical UUID; only such ids are used in file names and on the command line. */
    private fun isCanonicalUuid(sessionId: String): Boolean = try {
        UUID.fromString(sessionId).toString() == sessionId.lowercase()
    } catch (_: IllegalArgumentException) {
        false
    }

    /** A relative or missing [cwd] is an invalid-params error. */
    private fun checkCwd(cwd: Path) {
        if (!cwd.isAbsolute || !Files.isDirectory(cwd)) {
            throw AcpError(AcpErrorCodes.INVALID_PARAMS, messages.get("cwd.invalid"))
        }
    }

    /**
     * Deletes the session [sessionId]: stops it when it is open, then deletes its saved claude transcript
     * (`<sessionId>.jsonl` and the `<sessionId>` folder of subagent transcripts) in every project folder under the
     * config folder of this bridge's profile, and in the folders of the account the chat is on, of its origin and of every
     * account that holds a copy of it (see [SessionAccounts]). Accounts that are no longer in profiles.json are skipped.
     * For the default account, its legacy ~/.claude copy is deleted too.
     * Then its entry in session-accounts.json is removed. When that file cannot be read, only this bridge's folder is
     * cleared and the file is left in place. Files are deleted without being read, and symbolic links are not followed. Returns the number of transcript entries deleted. An id that is not a canonical UUID is an
     * invalid-params error; an unknown profile or an unreadable profiles.json deletes nothing on disk.
     */
    fun deleteSession(sessionId: String): Int {
        if (!isCanonicalUuid(sessionId)) throw AcpError(AcpErrorCodes.INVALID_PARAMS, "Invalid sessionId")
        val open = synchronized(lock) { sessions.remove(sessionId) }
        open?.shutdown()
        val config = try {
            ProfileStore(paths).load(messages.get("profile.default.name"))
        } catch (_: CorruptJsonException) {
            return 0
        }
        val own = config.find(args.profile) ?: return 0
        // When the association file cannot be read, its copies are unknown: only the transcript of this account is
        // deleted, and the file is not touched.
        val saved = try {
            accounts.allOrThrow()
        } catch (e: IOException) {
            log.info("session/delete association unreadable: ${e.javaClass.simpleName}")
            return deleteTranscript(own, sessionId)
        }
        val entry = saved[sessionId]
        val holders = setOfNotNull(own.id, entry?.account, entry?.origin) + (entry?.copies ?: emptySet())
        var removed = 0
        for (accountId in holders) {
            val account = config.find(accountId) ?: continue
            removed += deleteTranscript(account, sessionId)
        }
        try {
            accounts.remove(sessionId)
        } catch (e: IOException) {
            log.info("session/delete association cleanup failed: ${e.javaClass.simpleName}")
        }
        return removed
    }

    /**
     * Deletes `<sessionId>.jsonl` and the `<sessionId>` folder in every project folder under the claude config folder of
     * [profile] and, for the default account, in its legacy ~/.claude folder (see [legacyClaudeDirOf]). Nothing is read,
     * and symbolic links are not followed. A `<sessionId>` folder whose real location is not under the projects folder
     * (a junction) is skipped, and only the count of skipped folders is logged. Returns the number of entries deleted. A
     * failure is logged by exception class only, and the entries deleted so far stay deleted.
     */
    private fun deleteTranscript(profile: Profile, sessionId: String): Int =
        listOfNotNull(claudeDirOf(profile, paths), legacyClaudeDirOf(profile, paths))
            .sumOf { deleteTranscriptIn(it, sessionId) }

    /** Deletes the transcript of [sessionId] in the claude folder [claudeDir]; see [deleteTranscript]. */
    private fun deleteTranscriptIn(claudeDir: Path, sessionId: String): Int {
        val result = TranscriptTransfer.delete(claudeDir, sessionId)
        result.failure?.let { log.info("session/delete transcript cleanup failed: ${it.javaClass.simpleName}") }
        if (result.outsideSkipped > 0) {
            log.info("session/delete folders outside projects skipped=${result.outsideSkipped}")
        }
        return result.removed
    }

    /**
     * The profiles of profiles.json. Unreadable profiles.json is an internal error. A missing profiles.json is created
     * with its default profile, as in every other read of the file.
     */
    private fun loadConfig(): ProfilesConfig = try {
        ProfileStore(paths).load(messages.get("profile.default.name"))
    } catch (e: CorruptJsonException) {
        throw AcpError(AcpErrorCodes.INTERNAL_ERROR, messages.get("profiles.corrupt", e.path.toString()))
    }

    /**
     * The profile of this bridge (args.profile), read from profiles.json. Unreadable profiles.json is an internal
     * error; an unknown profile is an invalid-params error.
     */
    private fun resolveProfile(config: ProfilesConfig = loadConfig()): Profile =
        config.find(args.profile)
            ?: throw AcpError(AcpErrorCodes.INVALID_PARAMS, messages.get("profile.unknown", args.profile))

    /**
     * Creates the session [sessionId] and starts its command probe. The session starts on the account that the chat was
     * moved to (see [accountOf]), or on [bridgeProfile]. With [resumeIfPossible], the session resumes claude when a
     * transcript of [sessionId] exists in that account. A chat found only in the legacy folder of the account is first
     * copied to its own folder (see [adoptLegacyTranscript]). With [replay], the saved conversation is sent to the client
     * before the probe starts. Only the call that creates the session replays it. A switch that was scheduled before a
     * restart of the bridge is restored first (see [restorePendingAccount]). The mode, model and effort start from
     * Claude Code's settings (see [ClaudeSettingsDefaults]).
     */
    private fun createSession(
        sessionId: String,
        cwd: Path,
        mcpServers: JsonArray?,
        bridgeProfile: Profile,
        resumeIfPossible: Boolean,
        replay: Boolean,
    ): Session {
        val account = accountOf(sessionId, bridgeProfile)
        if (resumeIfPossible) adoptLegacyTranscript(account, sessionId)
        val resumed = resumeIfPossible && transcriptExists(account, sessionId)
        if (resumeIfPossible) log.info("session/load resumed=$resumed")
        val defaults = settingsDefaults(cwd, account)
        val session = Session(
            id = sessionId,
            initialProfile = account,
            cwd = cwd,
            mcpServers = mcpServers,
            client = client,
            paths = paths,
            messages = messages,
            log = log,
            runnerFactory = runnerFactory,
            env = env,
            checks = checks,
            accounts = accounts,
            terminalMcpGate = terminalMcpGate,
            clock = clock,
            resumed = resumed,
            initialDefaults = defaults,
            onAccountChanged = { changed -> client.sendUpdate(changed.id, configUpdate(changed)) },
        )
        restorePendingAccount(session, sessionId, account)
        // Requests run on several threads, so two loads of one id may race; the first one wins.
        val existing = synchronized(lock) { sessions.putIfAbsent(sessionId, session) }
        if (existing != null) return existing
        if (replay) replayTranscript(sessionId, account, cwd)
        submitCommandProbe(session, account, cwd)
        return session
    }

    /**
     * The mode, model and effort that Claude Code's settings choose for a chat of [account] in [cwd] (see
     * [ClaudeSettingsDefaults]). Never fails: a config folder that is not a valid path, or any other error, gives the
     * built-in defaults, so a chat always opens.
     */
    private fun settingsDefaults(cwd: Path, account: Profile): SettingsDefaults = try {
        val configDir = account.configDir?.let { Path.of(it) }
        ClaudeSettingsDefaults.resolve(cwd, configDir, paths.userHome, env::variable).also { found ->
            log.info(
                "settings defaults model=${found.model ?: "-"} effort=${found.effort ?: "-"} mode=${found.mode ?: "-"}",
            )
        }
    } catch (e: RuntimeException) {
        log.info("settings defaults unavailable: ${e.javaClass.simpleName}")
        SettingsDefaults()
    }

    /**
     * The entries of session-accounts.json by session id. A file that cannot be read gives no entries; the failure is
     * logged by exception class only, so that a listing, a load or a delete still works.
     */
    private fun savedAccounts(): Map<String, SessionAccounts.Entry> = try {
        accounts.allOrThrow()
    } catch (e: IOException) {
        log.info("session-accounts read failed: ${e.javaClass.simpleName}")
        emptyMap()
    }

    /**
     * The account a session starts on: the account that the chat was moved to, as recorded in session-accounts.json,
     * when that account still exists in profiles.json. Otherwise [bridgeProfile], the account of this bridge.
     */
    private fun accountOf(sessionId: String, bridgeProfile: Profile): Profile {
        val saved = savedAccounts()[sessionId]?.account ?: return bridgeProfile
        val config = try {
            ProfileStore(paths).load(messages.get("profile.default.name"))
        } catch (_: CorruptJsonException) {
            return bridgeProfile
        }
        return config.find(saved) ?: bridgeProfile
    }

    /**
     * Restores the account that a chat was scheduled to move to before a restart of the bridge: the "pending" of its
     * entry in session-accounts.json. The session is then scheduled to it, so the selector shows that account and the
     * next prompt applies the switch; the account in use does not change here. [account] is the account the session
     * starts on. A pending account that is no longer in profiles.json, or that equals [account], needs no switch: it
     * is cleared in the file (see [clearStalePending]). Nothing is sent to the chat. A profiles.json that cannot be
     * read leaves the file untouched.
     */
    private fun restorePendingAccount(session: Session, sessionId: String, account: Profile) {
        val saved = savedAccounts()[sessionId] ?: return
        val pendingId = saved.pending ?: return
        val config = try {
            ProfileStore(paths).load(messages.get("profile.default.name"))
        } catch (_: CorruptJsonException) {
            return
        }
        val pending = config.find(pendingId)
        if (pending == null || pending.id == account.id) {
            clearStalePending(sessionId, saved)
            return
        }
        session.setAccount(pending)
    }

    /**
     * Clears the "pending" of [sessionId] in session-accounts.json, keeping its origin, account and copies, because the
     * switch it holds cannot be applied. Best effort, as in Session.persistPending: a failure is logged by exception
     * class only and never stops the session from loading.
     */
    private fun clearStalePending(sessionId: String, saved: SessionAccounts.Entry) {
        val failure: Exception? = try {
            accounts.schedule(sessionId, origin = saved.origin, account = saved.account, pending = null)
            null
        } catch (e: IOException) {
            e
        } catch (e: UncheckedIOException) {
            e
        } catch (e: SecurityException) {
            e
        }
        failure?.let { log.info("session-accounts stale pending cleanup failed: ${it.javaClass.simpleName}") }
    }

    private fun transcriptExists(profile: Profile, sessionId: String): Boolean =
        transcriptExistsIn(claudeDirOf(profile, paths), sessionId)

    /**
     * True when the claude folder [claudeDir] has a transcript named `<sessionId>.jsonl` in a project folder. Only the
     * existence of the file is checked: transcripts and credentials are never read. A folder that cannot be listed
     * counts as no transcript.
     */
    private fun transcriptExistsIn(claudeDir: Path, sessionId: String): Boolean {
        val projects = claudeDir.resolve("projects")
        if (!Files.isDirectory(projects)) return false
        return try {
            Files.list(projects).use { stream ->
                stream.anyMatch { Files.isRegularFile(it.resolve("$sessionId.jsonl")) }
            }
        } catch (_: IOException) {
            false
        } catch (_: UncheckedIOException) {
            false
        }
    }

    /**
     * Copies the transcript of [sessionId] from the legacy ~/.claude folder of [profile] (see [legacyClaudeDirOf]) to its
     * own config folder when only the legacy folder has it, so that claude resumes it there and Air does not list it
     * twice. The legacy copy is kept, because it may belong to a terminal or Claude Desktop session. Nothing is read.
     * A failed copy is logged by exception class only and fails the load: starting a new conversation with the same id
     * would fork the chat. A copy that leaves no transcript in the own folder also fails the load.
     */
    private fun adoptLegacyTranscript(profile: Profile, sessionId: String) {
        val legacy = legacyClaudeDirOf(profile, paths) ?: return
        if (transcriptExists(profile, sessionId) || !transcriptExistsIn(legacy, sessionId)) return
        val copied = try {
            TranscriptTransfer.copy(legacy, claudeDirOf(profile, paths), sessionId)
        } catch (e: IOException) {
            failLegacyCopy(e)
        } catch (e: UncheckedIOException) {
            failLegacyCopy(e)
        } catch (e: SecurityException) {
            failLegacyCopy(e)
        }
        // A copy that writes nothing (a linked projects folder, for example) must not let the load start a new conversation.
        if (!transcriptExists(profile, sessionId)) failLegacyCopy(IllegalStateException("legacy copy wrote nothing"))
        log.info("session/load legacy transcript copied entries=$copied")
    }

    private fun failLegacyCopy(e: Exception): Nothing {
        log.info("session/load legacy copy failed: ${e.javaClass.simpleName}")
        throw AcpError(AcpErrorCodes.INTERNAL_ERROR, messages.get("session.legacyCopyFailed"))
    }

    /**
     * Sends the saved conversation of [sessionId] to the client as session/update notifications, in order, when a
     * transcript of it exists. A failure is logged by exception class only and does not fail the load.
     */
    private fun replayTranscript(sessionId: String, profile: Profile, cwd: Path) {
        try {
            val transcript = TranscriptIndex(claudeDirOf(profile, paths)).transcriptOf(cwd, sessionId) ?: return
            val updates = TranscriptReplay(cwd, messages).updates(transcript)
            updates.forEach { client.sendUpdate(sessionId, it) }
            log.info("session/load replayed=${updates.size}")
        } catch (e: RuntimeException) {
            log.info("session/load replay failed: ${e.javaClass.simpleName}")
        }
    }

    /**
     * Runs one turn and returns its outcome: the stopReason, and the usage of the turn when claude reported one.
     * An unknown session is an invalid-params error.
     */
    fun prompt(sessionId: String, prompt: JsonArray): PromptOutcome = find(sessionId).prompt(prompt)

    /** Cancels the running turn of [sessionId]. Unknown sessions are ignored, as for a notification. */
    fun cancel(sessionId: String) {
        synchronized(lock) { sessions[sessionId] }?.cancel()
    }

    /**
     * Stops one async task of [sessionId]: the running autonomous turn is interrupted, an active background task is
     * stopped (see [Session.stopAsyncTask]). Returns true when the request was written to a live claude process.
     * An unknown session is an invalid-params error.
     */
    fun stopAsyncTask(sessionId: String, asyncTaskId: String): Boolean = find(sessionId).stopAsyncTask(asyncTaskId)

    /**
     * Changes the permission mode: the same as [setOption] for the "mode" config option. A mode other than
     * default, acceptEdits, auto, dontAsk, plan or bypassPermissions is an invalid-params error.
     */
    fun setMode(sessionId: String, modeId: String) {
        if (modeId !in ModeOptions.MODE_IDS) {
            throw AcpError(AcpErrorCodes.INVALID_PARAMS, "Unsupported mode: $modeId")
        }
        setOption(sessionId, ModeOptions.CONFIG_ID, modeId)
    }

    /**
     * The settings of [sessionId]: mode, model, effort, account, auto-compact, fallback model, Chrome, safe mode and
     * spending limit. The account is the scheduled one when a switch is pending. An unknown session is an
     * invalid-params error.
     */
    fun settings(sessionId: String): SessionSettings = find(sessionId).currentSettings()

    /**
     * Changes one config option of [sessionId]: "mode", "model", "effort", "account", "autocompact", "fallbackModel",
     * "chrome", "safeMode" or "maxBudget". The new value applies on the next claude start. A mode change sends
     * current_mode_update first; then config_option_update is sent with the new config options. When a turn is
     * running, the change waits for that turn, and the chat is told so with a chunk. An unknown config id, or a value
     * that the config option does not offer, is an invalid-params error.
     *
     * The "account" option moves the chat to another profile of profiles.json, from the next message on (see
     * [scheduleAccount]). Its value is checked against profiles.json, not against [ModeOptions.isValid].
     */
    fun setOption(sessionId: String, configId: String, value: String) {
        if (!ModeOptions.isKnown(configId)) {
            throw AcpError(AcpErrorCodes.INVALID_PARAMS, "Unsupported config option: $configId")
        }
        if (configId == ModeOptions.ACCOUNT_CONFIG_ID) {
            scheduleAccount(sessionId, value)
            return
        }
        if (!ModeOptions.isValid(configId, value)) {
            throw AcpError(AcpErrorCodes.INVALID_PARAMS, "Unsupported value for $configId: $value")
        }
        val session = find(sessionId)
        val deferred = session.setOption(configId, value)
        val isMode = configId == ModeOptions.CONFIG_ID
        if (isMode) {
            client.sendUpdate(
                sessionId,
                buildJsonObject {
                    put("sessionUpdate", "current_mode_update")
                    put("currentModeId", value)
                },
            )
        }
        client.sendUpdate(sessionId, configUpdate(session))
        if (deferred && session.takeDeferredNotice()) {
            session.sendText(messages.get(if (isMode) "mode.deferred" else "config.deferred"))
        }
    }

    /**
     * Schedules the account [accountId] for [sessionId]. The account must be in profiles.json: an unknown id is an
     * invalid-params error, and an unreadable profiles.json is an internal error. The switch takes effect on the next
     * message (see [Session.setAccount]). config_option_update is sent with the new current value, and the chat is told
     * the account when the scheduled account changes.
     */
    private fun scheduleAccount(sessionId: String, accountId: String) {
        val config = try {
            ProfileStore(paths).load(messages.get("profile.default.name"))
        } catch (e: CorruptJsonException) {
            throw AcpError(AcpErrorCodes.INTERNAL_ERROR, messages.get("profiles.corrupt", e.path.toString()))
        }
        val target = config.find(accountId)
            ?: throw AcpError(AcpErrorCodes.INVALID_PARAMS, "Unsupported value for account: $accountId")
        val session = find(sessionId)
        val before = session.currentSettings().account
        session.setAccount(target)
        client.sendUpdate(sessionId, configUpdate(session))
        if (session.currentSettings().account != before) {
            session.sendText(messages.get("account.switchScheduled", target.name))
        }
    }

    /**
     * The config options of [sessionId] as they are now, for the session responses and config_option_update. An unknown
     * session is an invalid-params error.
     */
    fun configOptions(sessionId: String): JsonArray = configOptionsOf(find(sessionId))

    /** The config options of [session] as they are now: its settings, and the accounts that the selector offers. */
    private fun configOptionsOf(session: Session): JsonArray =
        ModeOptions.configOptions(session.currentSettings(), accountChoices(session.selectedProfile()), messages)

    /** config_option_update of [session], carrying its config options as they are now. */
    private fun configUpdate(session: Session): JsonObject = buildJsonObject {
        put("sessionUpdate", "config_option_update")
        put("configOptions", configOptionsOf(session))
    }

    /**
     * The accounts that the account selector offers: every profile of profiles.json, in file order. [selected] is added
     * at the end when profiles.json does not list it (it was removed), so the current value is always one of the
     * choices. When profiles.json cannot be read, only [selected] is offered.
     */
    private fun accountChoices(selected: Profile): List<AccountChoice> {
        val listed: List<Profile> = try {
            ProfileStore(paths).load(messages.get("profile.default.name")).profiles
        } catch (_: CorruptJsonException) {
            emptyList()
        }
        val choices = listed.map { AccountChoice(it.id, it.name) }
        return if (choices.any { it.id == selected.id }) choices else choices + AccountChoice(selected.id, selected.name)
    }

    /**
     * Stops the idle scheduler, every process and server, and deletes the session files in
     * paths.runDir. Safe to call more than once.
     */
    fun shutdown() {
        scheduler.shutdownNow()
        probes.shutdownNow()
        val all = synchronized(lock) {
            val snapshot = sessions.values.toList()
            sessions.clear()
            snapshot
        }
        all.forEach { it.shutdown() }
    }

    /** Stops the claude process of every session that has been idle for [idleMillis] with no turn running. */
    internal fun releaseIdleSessions() {
        val snapshot = synchronized(lock) { sessions.values.toList() }
        snapshot.forEach { it.releaseIfIdle(clock(), idleMillis) }
    }

    /** Scheduler tick. A failure is logged, and the next tick still runs. */
    private fun releaseIdleSessionsSafely() {
        try {
            releaseIdleSessions()
        } catch (e: RuntimeException) {
            log.info("idle release failed: ${e.javaClass.simpleName}")
        }
    }

    /**
     * Probes the commands and skills of claude on a background thread, then sends them to the client
     * as available_commands_update. A failure is logged without the command list, and the session stays usable.
     */
    private fun submitCommandProbe(session: Session, profile: Profile, cwd: Path) {
        probes.execute {
            try {
                // The session/new response must reach the client before the first update of this session,
                // so the probe waits a moment first.
                Thread.sleep(COMMAND_PROBE_DELAY_MS)
                sendAvailableCommands(session, profile, cwd)
            } catch (_: InterruptedException) {
                // shutdown() interrupted the probe; that is expected and not a failure.
            } catch (e: Exception) {
                log.info("command probe failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /**
     * Sends the account label of the session to the client on the probes executor, [ACCOUNT_STATUS_DELAY_MS] after the
     * answer to session/new or session/load, so that the answer reaches the client first. A failure is logged by
     * exception class only.
     */
    private fun submitAccountStatus(profileName: String) {
        probes.execute {
            try {
                Thread.sleep(ACCOUNT_STATUS_DELAY_MS)
                client.sendAuthStatus(profileName)
            } catch (_: InterruptedException) {
                // shutdown() interrupted the send; that is expected and not a failure.
            } catch (e: Exception) {
                log.info("auth status send failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /** Runs the probe and sends the result. Nothing is sent when claude is missing or the probe returns null. */
    private fun sendAvailableCommands(session: Session, profile: Profile, cwd: Path) {
        val config = ProfileStore(paths).load(messages.get("profile.default.name"))
        val claude = env.locateClaude(config.claudePath) ?: return
        val commands = commandProbe.commands(claude, profile.configDir, paths.userHome, cwd) ?: return
        val claudeDir = claudeDirOf(profile, paths)
        val list = AvailableCommands.build(commands, SkillCatalog(claudeDir, cwd))
        // Counts only: command names and descriptions are never logged.
        val sent = (list.update["availableCommands"] as? JsonArray)?.size ?: 0
        val namespaced = commands.count { ((it as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull?.contains(':') == true }
        log.info("available commands sent=$sent skills=${list.skillNames.size} namespaced=$namespaced")
        session.setSkillNames(list.skillNames)
        client.sendUpdate(session.id, list.update)
    }

    private fun find(sessionId: String): Session =
        synchronized(lock) { sessions[sessionId] }
            ?: throw AcpError(AcpErrorCodes.INVALID_PARAMS, "Unknown session: $sessionId")

    private companion object {
        /** Seconds between two idle checks. */
        const val IDLE_CHECK_SECONDS = 60L

        /** Milliseconds a command probe waits after session/new, so that the response reaches the client first. */
        const val COMMAND_PROBE_DELAY_MS = 300L

        /** Milliseconds between the answer to session/new or session/load and the _auth/status_update notification. */
        const val ACCOUNT_STATUS_DELAY_MS = 300L
    }
}
