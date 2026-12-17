package br.com.ksfreitas.ccagentsseatsforair.air

import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirEnvironment
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.util.concurrency.AppExecutorUtil
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Application service that checks the folder where the bridge writes the prompt suggestions. It runs only while the
 * prompt suggestion option is on. Every [POLL_MILLIS] it takes the new suggestions through [PromptSuggestionInbox],
 * which reads and deletes their files off the EDT, and hands each valid suggestion to [AirPromptInput.fill] on the EDT.
 *
 * The poll is a task on the application's scheduled executor. [stop] cancels it, and [dispose] stops it when the
 * application closes. Nothing thrown by the poll escapes it, because an exception would end the schedule.
 */
@Service(Service.Level.APP)
class PromptSuggestionWatcher : Disposable {
    /** Guards [future]; the poll itself does not take it. */
    private val lock = Any()

    /** The scheduled poll, or null when the watcher is stopped. */
    private var future: ScheduledFuture<*>? = null

    /** The inbox of the suggestions folder, created on first use. */
    private val inbox by lazy { PromptSuggestionInbox(CcAgentsSeatsForAirEnvironment.paths.suggestionsDir) }

    private val warnedFolder = AtomicBoolean(false)
    private val warnedPoll = AtomicBoolean(false)

    /** Turns the watcher on or off, as the option says. */
    fun apply(enabled: Boolean) {
        if (enabled) start() else stop()
    }

    /**
     * Starts polling when it is not running yet. Creates the suggestions folder first; a folder that cannot be created
     * is logged once and the watcher stays off. Call off the EDT.
     */
    fun start() {
        val dir = CcAgentsSeatsForAirEnvironment.paths.suggestionsDir
        try {
            Files.createDirectories(dir)
        } catch (e: IOException) {
            warnOnce(warnedFolder, "Could not create the prompt suggestions folder: ${e.javaClass.simpleName}")
            return
        }
        synchronized(lock) {
            if (future != null) return
            future = AppExecutorUtil.getAppScheduledExecutorService()
                .scheduleWithFixedDelay({ poll() }, 0L, POLL_MILLIS, TimeUnit.MILLISECONDS)
        }
    }

    /** Stops polling. The pending poll is cancelled, not waited for, so this is safe during the IDE shutdown. */
    fun stop() {
        synchronized(lock) {
            future?.cancel(false)
            future = null
        }
    }

    override fun dispose() = stop()

    /**
     * One poll, run every [POLL_MILLIS] on the scheduled executor, off the EDT. Each suggestion is written into its
     * chat's input box on the EDT. Any failure is logged once and never thrown out of here.
     */
    private fun poll() {
        try {
            for ((sessionId, text) in inbox.take(System.currentTimeMillis())) {
                // nonModal: a write into the chat input must not run while a modal dialog is open; it runs when the dialog closes.
                ApplicationManager.getApplication().invokeLater(
                    { AirPromptInput.fill(sessionId, text) },
                    ModalityState.nonModal(),
                )
            }
        } catch (e: Exception) {
            warnOnce(warnedPoll, "The prompt suggestions could not be taken: ${e.javaClass.simpleName}")
        }
    }

    /** Logs [message] as a warning the first time [flag] is raised in this IDE session. */
    private fun warnOnce(flag: AtomicBoolean, message: String) {
        if (flag.compareAndSet(false, true)) log.warn(message)
    }

    companion object {
        /** The application-wide instance. */
        fun getInstance(): PromptSuggestionWatcher = service()

        /** Time between two polls of the suggestions folder, in milliseconds. */
        private const val POLL_MILLIS = 300L

        private val log = logger<PromptSuggestionWatcher>()
    }
}
