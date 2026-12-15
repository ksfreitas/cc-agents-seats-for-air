package br.com.ksfreitas.ccagentsseatsforair.settings

import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirBundle
import br.com.ksfreitas.ccagentsseatsforair.claude.ClaudeCli
import br.com.ksfreitas.ccagentsseatsforair.shared.AuthState
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import com.intellij.execution.ExecutionException
import com.intellij.execution.process.OSProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.editor.colors.EditorFontType
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.ui.JBUI
import java.awt.datatransfer.StringSelection
import java.nio.file.Path
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JEditorPane
import javax.swing.event.HyperlinkEvent

/**
 * Runs `claude auth login` for one profile and shows its output and the sign-in link, with buttons to
 * open or copy it. Codes that Claude Code asks for are typed in the field and sent to the process
 * stdin; they are never stored or logged. The dialog closes with OK once the profile is connected.
 * Cancel, close and the 10-minute limit stop the process.
 *
 * Create and show it on the EDT. Process output and typed text are never logged or persisted.
 */
class LoginDialog(
    project: Project?,
    private val claude: Path,
    private val profile: Profile,
) : DialogWrapper(project, true) {
    /** Read-only HTML view of the process output; http(s) links open in the browser. */
    private val output = JEditorPane().apply {
        isEditable = false
        contentType = "text/html"
        putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true)
        font = EditorFontType.getGlobalPlainFont()
        border = JBUI.Borders.empty(6)
        addHyperlinkListener { event -> openLink(event) }
    }

    /** HTML of the output so far. Only touched on the EDT. */
    private val transcript = StringBuilder()
    private val inputField = JBTextField()
    private val copyStatus = JBLabel()
    private val loginStatus = JBLabel()

    /** First https sign-in link printed by Claude Code, once seen. Only touched on the EDT. */
    private var loginUrl: String? = null
    private lateinit var openPageButton: JButton
    private lateinit var copyLinkButton: JButton

    @Volatile
    private var handler: OSProcessHandler? = null

    @Volatile
    private var timeout: ScheduledFuture<*>? = null

    /** Set when the process has ended, whatever the reason. */
    @Volatile
    private var ended = false

    /** Set when the dialog is closing or the timeout fired; the process end then shows nothing. */
    @Volatile
    private var closing = false

    /** Set when the dialog has been disposed; a process created after that is destroyed at once. */
    @Volatile
    private var disposed = false

    /** Process callbacks run on process threads, so all UI work is posted to the EDT. */
    private val listener = object : ProcessListener {
        override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) {
            val text = event.text
            ApplicationManager.getApplication().invokeLater(Runnable { appendOutput(text) }, ModalityState.any())
        }

        override fun processTerminated(event: ProcessEvent) {
            ended = true
            timeout?.cancel(false)
            val exitCode = event.exitCode
            if (!closing) {
                ApplicationManager.getApplication().executeOnPooledThread(Runnable { onProcessEnded(exitCode) })
            }
        }
    }

    init {
        title = CcAgentsSeatsForAirBundle.message("login.title", profile.name)
        init()
        // Disabled until the sign-in succeeds; the dialog then closes with OK.
        isOKActionEnabled = false
        inputField.addActionListener { sendInput() }
        startProcess()
    }

    override fun createCenterPanel(): JComponent {
        val scroll = JBScrollPane(output).apply { preferredSize = JBUI.size(620, 150) }
        return panel {
            row { text(CcAgentsSeatsForAirBundle.message("login.instructions", StringUtil.escapeXmlEntities(profile.name))) }
            row { comment(CcAgentsSeatsForAirBundle.message("login.hint")) }
            row {
                openPageButton = button(CcAgentsSeatsForAirBundle.message("login.openPage")) { loginUrl?.let { BrowserUtil.browse(it) } }
                    .applyToComponent { isEnabled = false }.component
                copyLinkButton = button(CcAgentsSeatsForAirBundle.message("login.copyLink")) { copyLink() }
                    .applyToComponent { isEnabled = false }.component
                cell(copyStatus)
            }
            group(CcAgentsSeatsForAirBundle.message("login.output.title")) {
                row { cell(scroll).align(Align.FILL) }.resizableRow()
            }.resizableRow()
            row(CcAgentsSeatsForAirBundle.message("login.input.label")) {
                cell(inputField).resizableColumn().align(AlignX.FILL)
                button(CcAgentsSeatsForAirBundle.message("login.send")) { sendInput() }
            }
            row { cell(loginStatus) }
            row {
                link(CcAgentsSeatsForAirBundle.message("login.manual")) { copyCommand() }
            }
        }
    }

    override fun doCancelAction() {
        stopProcess()
        super.doCancelAction()
    }

    override fun dispose() {
        disposed = true
        stopProcess()
        super.dispose()
    }

    /**
     * Starts the login process and the 10-minute timeout. Called once from init. Creating and
     * starting the process run on a pooled thread; a creation failure is shown on the EDT.
     */
    private fun startProcess() {
        ApplicationManager.getApplication().executeOnPooledThread(Runnable {
            val started = try {
                OSProcessHandler(ClaudeCli.loginCommandLine(claude, profile))
            } catch (e: ExecutionException) {
                ApplicationManager.getApplication().invokeLater(Runnable {
                    loginStatus.text = CcAgentsSeatsForAirBundle.message("login.failed", -1)
                }, ModalityState.any())
                return@Runnable
            }
            handler = started
            // dispose() may have run before the handler was published, so it cannot stop this one.
            if (disposed) {
                started.destroyProcess()
                return@Runnable
            }
            started.addProcessListener(listener)
            started.startNotify()
            timeout = AppExecutorUtil.getAppScheduledExecutorService()
                .schedule(Runnable { onTimeout() }, TIMEOUT_MINUTES, TimeUnit.MINUTES)
        })
    }

    /** Checks the sign-in state after the process has ended. Runs on a pooled thread. */
    private fun onProcessEnded(exitCode: Int) {
        val state = ClaudeCli.status(claude, profile).state
        ApplicationManager.getApplication().invokeLater(Runnable {
            if (closing) return@Runnable
            if (state == AuthState.CONNECTED) {
                loginStatus.text = CcAgentsSeatsForAirBundle.message("login.success")
                close(OK_EXIT_CODE)
            } else {
                loginStatus.text = CcAgentsSeatsForAirBundle.message("login.failed", exitCode)
            }
        }, ModalityState.any())
    }

    /** Stops the process after the time limit and tells the user. Runs on the scheduler thread. */
    private fun onTimeout() {
        if (ended || closing) return
        closing = true
        handler?.destroyProcess()
        ApplicationManager.getApplication().invokeLater(Runnable {
            loginStatus.text = CcAgentsSeatsForAirBundle.message("login.timeout")
        }, ModalityState.any())
    }

    /**
     * Cancels the timeout and marks the dialog closing on the calling thread. The process, if still
     * running, is destroyed on a pooled thread because process calls never run on the EDT. Safe to call twice.
     */
    private fun stopProcess() {
        closing = true
        timeout?.cancel(false)
        val running = handler?.takeUnless { it.isProcessTerminated } ?: return
        ApplicationManager.getApplication().executeOnPooledThread(Runnable { running.destroyProcess() })
    }

    /** Appends one chunk of output and scrolls to its end. EDT only. */
    private fun appendOutput(text: String) {
        if (loginUrl == null) {
            // Only https links are taken as the sign-in link; an http link is ignored.
            URL_PATTERN.findAll(text)
                .map { it.value.trimEnd('.', ',', ';', ':', ')') }
                .firstOrNull { it.startsWith("https://") }
                ?.let { url ->
                    loginUrl = url
                    openPageButton.isEnabled = true
                    copyLinkButton.isEnabled = true
                }
        }
        transcript.append(toHtml(text))
        output.text = "<html><body>$transcript</body></html>"
        output.caretPosition = output.document.length
    }

    /** Escapes one chunk of output, turns http(s) URLs into links and newlines into line breaks. */
    private fun toHtml(text: String): String {
        val html = StringBuilder()
        var last = 0
        for (match in URL_PATTERN.findAll(text)) {
            // Trailing sentence punctuation is left out of the link.
            val url = match.value.trimEnd('.', ',', ';', ':', ')')
            html.append(escape(text.substring(last, match.range.first)))
            html.append("<a href=\"").append(escape(url)).append("\">").append(escape(url)).append("</a>")
            last = match.range.first + url.length
        }
        html.append(escape(text.substring(last)))
        return html.toString().replace(LINE_BREAK, "<br>")
    }

    private fun escape(text: String): String = StringUtil.escapeXmlEntities(text)

    /** Opens a clicked link in the browser. */
    private fun openLink(event: HyperlinkEvent) {
        if (event.eventType != HyperlinkEvent.EventType.ACTIVATED) return
        val url = event.url
        if (url != null) {
            BrowserUtil.browse(url)
        } else {
            event.description?.let { BrowserUtil.browse(it) }
        }
    }

    /** Sends the typed text and a newline to the process stdin, then clears the field. The write runs off the EDT. */
    private fun sendInput() {
        val bytes = (inputField.text + "\n").toByteArray(Charsets.UTF_8)
        inputField.text = ""
        val stdin = handler?.processInput ?: return
        ApplicationManager.getApplication().executeOnPooledThread(Runnable {
            runCatching {
                stdin.write(bytes)
                stdin.flush()
            }
        })
    }

    /** Copies the manual sign-in command for this profile to the clipboard. */
    private fun copyCommand() {
        CopyPasteManager.getInstance().setContents(StringSelection(ClaudeCli.manualLoginCommand(claude, profile)))
        copyStatus.text = CcAgentsSeatsForAirBundle.message("login.copyCommand.done")
    }

    /** Copies the sign-in link printed by Claude Code to the clipboard. */
    private fun copyLink() {
        val url = loginUrl ?: return
        CopyPasteManager.getInstance().setContents(StringSelection(url))
        copyStatus.text = CcAgentsSeatsForAirBundle.message("login.copyLink.done")
    }

    private companion object {
        const val TIMEOUT_MINUTES = 10L
        val URL_PATTERN = Regex("""https?://[^\s<>"']+""")
        val LINE_BREAK = Regex("\r\n|\r|\n")
    }
}
