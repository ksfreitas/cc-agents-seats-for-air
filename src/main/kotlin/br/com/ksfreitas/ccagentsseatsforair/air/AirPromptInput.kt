package br.com.ksfreitas.ccagentsseatsforair.air

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.EditorTextField
import java.awt.Component
import java.awt.Container
import java.util.concurrent.atomic.AtomicBoolean

/**
 * What an Air chat tab says about itself: the ACP session id (null for a new-chat composer that has none yet) and the
 * id of the agent it runs on (null when unreadable).
 */
internal data class AirChatTab(val sessionId: String?, val agentId: String?)

/**
 * Fills the input box of one JetBrains Air chat with a prompt suggestion, all of the text selected, so that typing
 * replaces it and Enter sends it.
 *
 * This is the only file of the plugin that names Air's internal classes. It uses reflection on Air internals, a
 * decision the owner made on 2026-12-16, accepting the risk of breaking with an Air update (ADR-017). It uses public
 * members only: public methods, public constructors and public enum constants. It never turns off the Java access
 * checks, never reads private fields and never declares a dependency on the Air plugin. When Air changes, the lookups
 * fail: the failure is logged once per IDE session, the suggestion is not filled, and nothing else is affected.
 * [chatTabOf] also reads, read-only and by public members, the session id and agent id of an Air chat tab for the
 * usage widget, a decision the owner made on 2026-12-18 and recorded in AGENTS.md.
 *
 * [fill] must run on the EDT; [chatTabOf] may run on any thread. Failures never escape this object.
 */
internal object AirPromptInput {
    private val log = logger<AirPromptInput>()

    private const val TAB_CLASS = "com.intellij.air.thread.view.AgentThreadViewVirtualFile"
    private const val SCREEN_CLASS = "com.intellij.air.frontend.session.view.gui.screen.ThreadGuiThreadScreen"
    private const val FIELD_CLASS = "com.intellij.air.frontend.prompt.AirPromptEditorTextField"
    private const val MODE_CLASS = "com.intellij.air.shared.prompt.AgentPromptTextMode"
    private const val TEXT_CLASS = "com.intellij.air.shared.prompt.AgentPromptSubmittedText"

    private val warnedNoTab = AtomicBoolean(false)
    private val warnedNoField = AtomicBoolean(false)
    private val warnedReflection = AtomicBoolean(false)
    private val warnedFallback = AtomicBoolean(false)
    private val warnedChatIdentity = AtomicBoolean(false)

    /**
     * Puts [text] in the input box of the open chat whose ACP session id is [sessionId], selects all of it, and
     * does not request focus. Does nothing when no chat matches, when the terminal (TUI) view is open instead, when
     * the input box is not found, or when the input box already holds any text, even a single space.
     */
    fun fill(sessionId: String, text: String) {
        if (!ApplicationManager.getApplication().isDispatchThread) {
            log.warn("AirPromptInput.fill was called off the EDT; the suggestion is not filled.")
            return
        }
        try {
            val tabs = matchingTabs(sessionId)
            if (tabs.isEmpty()) {
                warnOnce(warnedNoTab, "No open Air chat matches a prompt suggestion; the suggestion is not filled.")
                return
            }
            // The terminal (TUI) view has no ThreadGuiThreadScreen; it is skipped on purpose.
            val screen = tabs.firstNotNullOfOrNull { (manager, file) -> screenOf(manager, file) } ?: return
            val field = findField(screen)
            if (field == null) {
                warnOnce(warnedNoField, "The Air prompt input was not found; the suggestion is not filled.")
                return
            }
            // A draft typed by the user is never overwritten, not even by a single space.
            if (field.text.isNotEmpty()) return

            val applied = applyThroughAir(screen, text)
            if (!applied) {
                warnOnce(warnedFallback, "The Air prompt API did not apply the suggestion; the plain text field was used.")
                field.text = text
            }
            field.editor?.let { editor ->
                val end = editor.document.textLength
                editor.selectionModel.setSelection(0, end)
                editor.caretModel.moveToOffset(end)
            }
        } catch (e: LinkageError) {
            warnOnce(warnedReflection, "The Air prompt API could not be linked (${e.javaClass.simpleName}); the suggestion is not filled.")
        } catch (e: Exception) {
            warnOnce(warnedReflection, "The Air prompt API could not be reached (${e.javaClass.simpleName}); the suggestion is not filled.")
        }
    }

    /**
     * Identity of [file] when it is an Air chat tab, null for null or for any other file (Agents page, diffs, ...).
     * May run on any thread; never throws. A tab whose session id and agent id are both unreadable is still a chat
     * tab: it yields AirChatTab(null, null), and one warning is logged per IDE session. After an IDE restart a
     * cold-restored tab has no agent id getter value yet, so its agent id comes from the tab path (see [agentIdOf]).
     */
    fun chatTabOf(file: VirtualFile?): AirChatTab? {
        if (file == null || file.javaClass.name != TAB_CLASS) return null
        val sessionId = sessionIdOf(file)
        val agentId = agentIdOf(file)
        if (sessionId == null && agentId == null) {
            warnOnce(
                warnedChatIdentity,
                "An Air chat tab did not expose its session id or agent id; the usage widget hides.",
            )
        }
        return AirChatTab(sessionId, agentId)
    }

    /**
     * The ACP session id of the chat tab [target], or null when unreadable. It reads only
     * `getAgentSessionId().getValue()`. The getThreadIdentity fallback that [matchesSession] uses on the older Air
     * build is NOT used here, so on that build the session id is null and the agent id decides. Internal, so that a
     * test can call it with a fake class.
     */
    internal fun sessionIdOf(target: Any): String? =
        try {
            val idObj = target.javaClass.getMethod("getAgentSessionId").invoke(target)
            idObj?.javaClass?.getMethod("getValue")?.invoke(idObj) as? String
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        }

    /**
     * The agent id of the chat tab [target]: the result of the first public no-argument getter that returns a String
     * and whose name is getAgentId or starts with getAgentId-. Kotlin names the getter of a value class
     * getAgentId-<suffix>, and the suffix is build dependent, so the match accepts any suffix after the dash. The dash
     * keeps other getters such as getAgentIdentity out of the match. When that getter is missing, cannot be called,
     * or returns null or a blank string, the agent id is the second segment of the tab path (see [agentIdFromPath]).
     * Null when neither gives one. Internal, so that a test can call it with a fake class.
     */
    internal fun agentIdOf(target: Any): String? {
        val fromGetter = try {
            val getter = target.javaClass.methods.firstOrNull { method ->
                (method.name == "getAgentId" || method.name.startsWith("getAgentId-")) &&
                    method.parameterCount == 0 &&
                    method.returnType == String::class.java
            }
            getter?.invoke(target) as? String
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        }
        if (!fromGetter.isNullOrBlank()) return fromGetter
        return agentIdFromPath(pathOf(target))
    }

    /**
     * The agent id carried by [path], the path of an Air chat tab, or null when it carries none. Air builds the path
     * from the tab URL as `4/<agentId>/<projectHash or "single">/<tabKey>`, so the agent id is its second segment.
     * After an IDE restart a cold-restored tab returns null from its agent id getter until Air resolves its session,
     * while the path already names the agent; that is why [agentIdOf] falls back to it. Null for a null path, for a
     * path with fewer than four segments, and for a blank second segment. Internal, so that a test can call it.
     */
    internal fun agentIdFromPath(path: String?): String? {
        if (path == null) return null
        val segments = path.split('/')
        // A path with fewer than four segments has no agent segment.
        if (segments.size < 4) return null
        return segments[1].takeIf { it.isNotBlank() }
    }

    /**
     * The path of the chat tab [target], read through its public no-argument getPath method, or null when it cannot
     * be read.
     */
    private fun pathOf(target: Any): String? =
        try {
            target.javaClass.getMethod("getPath").invoke(target) as? String
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        }

    /** The open tabs of the chat [sessionId], as pairs of its file manager and file. */
    private fun matchingTabs(sessionId: String): List<Pair<FileEditorManager, VirtualFile>> =
        ProjectManager.getInstance().openProjects
            .filter { !it.isDisposed }
            .flatMap { project ->
                val manager = FileEditorManager.getInstance(project)
                manager.openFiles
                    .filter { it.javaClass.name == TAB_CLASS && matchesSession(it, sessionId) }
                    .map { manager to it }
            }

    /**
     * Whether the chat tab [file] belongs to the ACP session [sessionId]. Two Air versions are supported:
     * - Air 263.8311.230 has the public getAgentSessionId method; its getValue gives the ACP session id, which is
     *   compared exactly.
     * - Air 263.8311.190 has no getAgentSessionId, only the public getThreadIdentity method, whose text is expected
     *   to contain the ACP session id. The check is a substring match, which is safe because the session id is a
     *   UUID: a UUID cannot match another identity by accident.
     *
     * Throws the NoSuchMethodException of getAgentSessionId when neither method exists; the caller reports it.
     */
    private fun matchesSession(file: VirtualFile, sessionId: String): Boolean {
        val idMethod = try {
            file.javaClass.getMethod("getAgentSessionId")
        } catch (e: NoSuchMethodException) {
            val identityMethod = try {
                file.javaClass.getMethod("getThreadIdentity")
            } catch (_: NoSuchMethodException) {
                throw e
            }
            val identity = identityMethod.invoke(file) as? String
            return identity?.contains(sessionId) == true
        }
        val idObj = idMethod.invoke(file)
        val value = idObj?.javaClass?.getMethod("getValue")?.invoke(idObj)
        return value == sessionId
    }

    /** The ThreadGuiThreadScreen shown in the tab [file], or null when the tab shows another view. */
    private fun screenOf(manager: FileEditorManager, file: VirtualFile): Component? =
        manager.getAllEditors(file).firstNotNullOfOrNull { editor ->
            findDescendant(editor.component) { it.javaClass.name == SCREEN_CLASS }
        }

    /** The prompt input box inside [screen], or null when it is not there. */
    private fun findField(screen: Component): EditorTextField? =
        findDescendant(screen) { it is EditorTextField && it.javaClass.name == FIELD_CLASS } as? EditorTextField

    /**
     * Calls the public applyPromptText method of [screen] with the text in REPLACE mode. Returns what the method
     * reports. Throws when a class, constructor, method or constant cannot be found or called; the caller reports it.
     */
    private fun applyThroughAir(screen: Component, text: String): Boolean {
        val cl = screen.javaClass.classLoader
        val modeClass = Class.forName(MODE_CLASS, false, cl)
        val replace = modeClass.enumConstants.first { (it as Enum<*>).name == "REPLACE" }
        val textClass = Class.forName(TEXT_CLASS, false, cl)
        val submitted = textClass.getConstructor(String::class.java, modeClass).newInstance(text, replace)
        return screen.javaClass.getMethod("applyPromptText", textClass).invoke(screen, submitted) as? Boolean ?: false
    }

    /** The first component at or under [root] that [matches], searched depth first, or null. */
    private fun findDescendant(root: Component, matches: (Component) -> Boolean): Component? {
        if (matches(root)) return root
        if (root !is Container) return null
        for (child in root.components) {
            findDescendant(child, matches)?.let { return it }
        }
        return null
    }

    /** Logs [message] as a warning the first time [flag] is raised in this IDE session; the text is never logged. */
    private fun warnOnce(flag: AtomicBoolean, message: String) {
        if (flag.compareAndSet(false, true)) log.warn(message)
    }
}
