package br.com.ksfreitas.ccagentsseatsforair.icons

import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirEnvironment
import br.com.ksfreitas.ccagentsseatsforair.air.AirChatTab
import br.com.ksfreitas.ccagentsseatsforair.air.AirPromptInput
import br.com.ksfreitas.ccagentsseatsforair.usage.ChatAccountResolver
import br.com.ksfreitas.ccagentsseatsforair.usage.UsageFilesStamp
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.fileEditor.ex.FileEditorManagerEx
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.concurrency.AppExecutorUtil
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Project service that keeps the tab colors of this project's plugin chats current. Every [POLL_MILLIS] a pooled task
 * stats the bridge's files (profiles.json, session-accounts.json and the usage files) and posts an identity check to
 * the EDT. When one changed, and on the first check, and when a file is opened or closed, a refresh round runs:
 * 1. on the EDT, the open files that are plugin chats are listed (cheap, no IO);
 * 2. on a pooled thread, the new-chat tabs get their session ids from Air's catalog, [AccountColorIndex] is reloaded and
 *    each file's color is computed;
 * 3. the colors are published, and on the EDT the tabs whose color or agent id changed are repainted.
 *
 * The identity check runs on the EDT and only reads getters. When an open plugin chat changes its agent id or its
 * session id, for example when the composer switches the account of a new chat before any message is sent, a round
 * starts, so the tab is recolored and repainted within one poll.
 *
 * Every round takes a sequence number, and only the latest one publishes, so a slow round never overwrites a newer one.
 * [start] is called once per project from the startup activity; [dispose] stops the poll and forgets the colors.
 */
@Service(Service.Level.PROJECT)
class ChatTabIconRefresher(private val project: Project) : Disposable {
    /** Guards [future] and the subscription, so that [start] does nothing when it already ran. */
    private val lock = Any()

    /** Guards the publish step, so that a round publishes only while no newer round has started. */
    private val publishLock = Any()

    /** The periodic file check; null until [start], and after [dispose]. */
    private var future: ScheduledFuture<*>? = null

    /** Bumped by every round and by [dispose]; a round publishes only while its number is the latest. */
    private val sequence = AtomicLong(0L)

    /** The last [UsageFilesStamp] seen by [checkFiles]; null until the first check. */
    @Volatile
    private var lastStamp: String? = null

    /** The colors last published for this project's open chat files, to see which tabs need a repaint. */
    @Volatile
    private var shownColors: Map<VirtualFile, FileColor> = emptyMap()

    /**
     * The open plugin chats as of the last [checkIdentities], as (file, agent id, session id). Null until the first
     * check. Touched on the EDT only.
     */
    private var lastIdentities: List<Triple<VirtualFile, String?, String?>>? = null

    /** Set once a failed file check is logged, for the lifetime of the project. */
    private val checkFailureLogged = AtomicBoolean(false)

    /** Set once a failed refresh is logged, for the lifetime of the project. */
    private val refreshFailureLogged = AtomicBoolean(false)

    /** Set once a failed repaint is logged, for the lifetime of the project. */
    private val repaintFailureLogged = AtomicBoolean(false)

    /** A plugin chat file open in this project, with the tab identity it had when it was listed on the EDT. */
    private data class OpenChat(val file: VirtualFile, val tab: AirChatTab)

    /**
     * Subscribes to the editor manager and starts the periodic file check. Does nothing when it already started. It only
     * registers a listener and a timer, so it may run off the EDT.
     */
    fun start() {
        synchronized(lock) {
            if (future != null) return
            project.messageBus.connect(this).subscribe(
                FileEditorManagerListener.FILE_EDITOR_MANAGER,
                object : FileEditorManagerListener {
                    override fun fileOpened(source: FileEditorManager, file: VirtualFile) {
                        requestRefresh()
                    }

                    override fun fileClosed(source: FileEditorManager, file: VirtualFile) {
                        requestRefresh()
                    }
                },
            )
            future = AppExecutorUtil.getAppScheduledExecutorService()
                .scheduleWithFixedDelay({ checkFiles() }, POLL_MILLIS, POLL_MILLIS, TimeUnit.MILLISECONDS)
        }
    }

    /** Cancels the periodic check, drops the colors of this project, and makes any round still running publish nothing. */
    override fun dispose() {
        synchronized(lock) {
            future?.cancel(false)
            future = null
        }
        sequence.incrementAndGet()
        AccountColorIndex.getInstance().updateFileColors(project, emptyMap())
    }

    /**
     * Pooled thread, every [POLL_MILLIS]: stats the bridge's files and asks for a refresh when they changed since the last
     * check. The first check always asks, so the open tabs are colored once the plugin starts. No file content is read.
     * Then it posts the identity check to the EDT. A failure is logged once, by its exception class, and never escapes:
     * an exception would end the schedule.
     */
    private fun checkFiles() {
        try {
            val stamp = UsageFilesStamp.of(CcAgentsSeatsForAirEnvironment.paths)
            if (stamp != lastStamp) {
                lastStamp = stamp
                requestRefresh()
            }
            ApplicationManager.getApplication()
                .invokeLater({ checkIdentities() }, ModalityState.any(), project.disposed)
        } catch (e: Exception) {
            // Only the exception class is logged: a message or a stack trace can contain paths.
            warnOnce(checkFailureLogged, "Could not check the Claude files for the tab colors: ${e.javaClass.simpleName}")
        }
    }

    /**
     * EDT, after every check: lists the open plugin chats with their agent id and session id. A round starts when that
     * list differs from the last one seen. The first check always differs from null, and a round started twice is
     * harmless, because the sequence number drops the stale one. Getters only, so it is cheap on the EDT.
     */
    private fun checkIdentities() {
        val identities = openChats().map { Triple(it.file, it.tab.agentId, it.tab.sessionId) }
        if (identities != lastIdentities) {
            lastIdentities = identities
            startRound()
        }
    }

    /** Any thread: asks the EDT to start a round, which lists the open files before the work moves to a pooled thread. */
    private fun requestRefresh() {
        ApplicationManager.getApplication().invokeLater({ startRound() }, ModalityState.any(), project.disposed)
    }

    /** EDT: numbers this round, lists the open plugin chat files, and hands the round to a pooled thread. */
    private fun startRound() {
        val seq = sequence.incrementAndGet()
        val chats = openChats()
        AppExecutorUtil.getAppExecutorService().execute { refresh(seq, chats) }
    }

    /**
     * EDT: the open files of this project that are chats of this plugin, each with the tab identity it has now. It reads
     * getters only: no IO and no catalog.
     */
    private fun openChats(): List<OpenChat> =
        FileEditorManager.getInstance(project).openFiles.mapNotNull { file ->
            AirPromptInput.chatTabOf(file)
                ?.takeIf { ChatAccountResolver.isPluginChat(it) }
                ?.let { OpenChat(file, it) }
        }

    /**
     * Pooled thread, never the EDT: fills the session ids of the new-chat tabs (Air's session catalog is read here, which
     * is why this does not run on the EDT), reloads the index for those sessions, and computes each file's color from the
     * snapshot that this reload produced. Never throws.
     */
    private fun refresh(seq: Long, chats: List<OpenChat>) {
        if (seq != sequence.get()) return
        try {
            val resolved = chats.map { it.file to AirPromptInput.withCatalogSessionId(it.tab) }
            if (seq != sequence.get()) return
            val snapshot = AccountColorIndex.getInstance().reload(resolved.mapNotNull { (_, tab) -> tab.sessionId })
            val colors = resolved
                .mapNotNull { (file, tab) ->
                    snapshot.colorOf(tab.agentId, tab.sessionId)?.let { file to FileColor(tab.agentId, it) }
                }
                .toMap()
            publish(seq, colors, chats.map { it.file })
        } catch (e: Exception) {
            warnOnce(refreshFailureLogged, "Could not refresh the plugin chat tab colors: ${e.javaClass.simpleName}")
        }
    }

    /**
     * Publishes [colors] for the open [files] if [seq] is still the latest round, and asks the EDT to repaint the files
     * whose color or agent id changed. Publishing and the check are under one lock, so a stale round cannot overwrite a
     * newer one.
     */
    private fun publish(seq: Long, colors: Map<VirtualFile, FileColor>, files: List<VirtualFile>) {
        val changed = synchronized(publishLock) {
            if (seq != sequence.get()) return
            val previous = shownColors
            shownColors = colors
            AccountColorIndex.getInstance().updateFileColors(project, colors)
            files.filter { previous[it] != colors[it] }
        }
        if (changed.isNotEmpty()) repaint(changed)
    }

    /** Asks the EDT to repaint the tabs of [files]: the editor manager is only touched there. */
    private fun repaint(files: List<VirtualFile>) {
        ApplicationManager.getApplication().invokeLater(
            {
                try {
                    val manager = FileEditorManagerEx.getInstanceEx(project)
                    files.forEach { manager.updateFilePresentation(it) }
                } catch (e: Exception) {
                    warnOnce(repaintFailureLogged, "Could not repaint the plugin chat tabs: ${e.javaClass.simpleName}")
                }
            },
            ModalityState.any(),
            project.disposed,
        )
    }

    /** Logs [message] as a warning the first time [flag] is raised; the message names only an exception class. */
    private fun warnOnce(flag: AtomicBoolean, message: String) {
        if (flag.compareAndSet(false, true)) thisLogger().warn(message)
    }

    companion object {
        /** Milliseconds between two checks of the bridge's files; the same period as the usage widget. */
        private const val POLL_MILLIS = 500L
    }
}
