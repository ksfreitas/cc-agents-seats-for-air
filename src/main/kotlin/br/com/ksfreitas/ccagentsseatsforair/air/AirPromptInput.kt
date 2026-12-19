package br.com.ksfreitas.ccagentsseatsforair.air

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.EditorTextField
import java.awt.Component
import java.awt.Container
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.StateFlow

/**
 * What an Air chat tab says about itself: the ACP session id (null for a new-chat composer that has none yet) and the
 * id of the agent it runs on (null when unreadable).
 *
 * [localSession] is the tab's Air local session identity (its `LocalSessionIdentity`). It is kept as an opaque [Any]
 * so that no other file names an Air type; [AirPromptInput.withCatalogSessionId] compares it with the entries of Air's session
 * catalog. [loader] is the class loader of the tab's class, used to reach Air's session catalog. Both are null when
 * unreadable, and both default to null so that a tab built from the two ids alone still works.
 */
internal data class AirChatTab(
    val sessionId: String?,
    val agentId: String?,
    val localSession: Any? = null,
    val loader: ClassLoader? = null,
)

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
 * usage widget, a decision the owner made on 2026-12-18 and recorded in AGENTS.md. [withCatalogSessionId] also
 * reads, read-only and by public members, the session id of a tab that has none from Air's session catalog, a
 * decision the owner delegated to the assistant on 2026-12-19 and recorded in AGENTS.md and ADR-021.
 *
 * [fill] must run on the EDT, and reads Air's session catalog on a pooled thread when it needs to; [chatTabOf] may
 * run on any thread; [withCatalogSessionId] may run on any thread except the EDT. Failures never escape this object.
 */
internal object AirPromptInput {
    private val log = logger<AirPromptInput>()

    private const val TAB_CLASS = "com.intellij.air.thread.view.AgentThreadViewVirtualFile"
    private const val SCREEN_CLASS = "com.intellij.air.frontend.session.view.gui.screen.ThreadGuiThreadScreen"
    private const val FIELD_CLASS = "com.intellij.air.frontend.prompt.AirPromptEditorTextField"
    private const val MODE_CLASS = "com.intellij.air.shared.prompt.AgentPromptTextMode"
    private const val TEXT_CLASS = "com.intellij.air.shared.prompt.AgentPromptSubmittedText"
    private const val SESSION_CATALOG_CLASS = "com.intellij.air.frontend.session.catalog.SessionDiscoveryState"

    private val warnedNoTab = AtomicBoolean(false)
    private val warnedNoField = AtomicBoolean(false)
    private val warnedReflection = AtomicBoolean(false)
    private val warnedFallback = AtomicBoolean(false)
    private val warnedChatIdentity = AtomicBoolean(false)
    private val warnedCatalog = AtomicBoolean(false)

    /** An open Air chat tab, with the file manager that shows it and what the tab says about itself. */
    private data class OpenChat(val manager: FileEditorManager, val file: VirtualFile, val tab: AirChatTab)

    /**
     * Puts [text] in the input box of the open chat whose ACP session id is [sessionId], selects all of it, and
     * does not request focus. Does nothing when no chat matches, when the terminal (TUI) view is open instead, when
     * the input box is not found, or when the input box already holds any text, even a single space.
     * When no tab has [sessionId] as its own id, the tabs without a session id are looked up in Air's session catalog
     * on a pooled thread, and the one that matches is filled back on the EDT.
     */
    fun fill(sessionId: String, text: String) {
        if (!ApplicationManager.getApplication().isDispatchThread) {
            log.warn("AirPromptInput.fill was called off the EDT; the suggestion is not filled.")
            return
        }
        try {
            val tabs = matchingTabs(sessionId)
            if (tabs.isNotEmpty()) {
                fillTabs(tabs, text)
                return
            }
            // A chat born in Air's new-chat screen has no session id on its tab until Air resolves the tab, so its id is
            // read from Air's session catalog. That read must not run on the EDT.
            val unresolved = unresolvedChatTabs()
            if (unresolved.isEmpty()) {
                warnOnce(warnedNoTab, "No open Air chat matches a prompt suggestion; the suggestion is not filled.")
                return
            }
            ApplicationManager.getApplication().executeOnPooledThread { resolveAndFill(unresolved, sessionId, text) }
        } catch (e: LinkageError) {
            warnOnce(warnedReflection, "The Air prompt API could not be linked (${e.javaClass.simpleName}); the suggestion is not filled.")
        } catch (e: Exception) {
            warnOnce(warnedReflection, "The Air prompt API could not be reached (${e.javaClass.simpleName}); the suggestion is not filled.")
        }
    }

    /**
     * Pooled thread: finds which of [unresolved] belong to [sessionId] through Air's session catalog, then fills them
     * on the EDT. Failures are logged once and never escape.
     */
    private fun resolveAndFill(unresolved: List<OpenChat>, sessionId: String, text: String) {
        try {
            val found = catalogMatches(unresolved, sessionId) { it.tab }
            // nonModal: a write into the chat input must not run while a modal dialog is open; it runs when the dialog closes.
            ApplicationManager.getApplication().invokeLater({ fillResolved(found, text) }, ModalityState.nonModal())
        } catch (e: LinkageError) {
            warnOnce(warnedReflection, "The Air prompt API could not be linked (${e.javaClass.simpleName}); the suggestion is not filled.")
        } catch (e: Exception) {
            warnOnce(warnedReflection, "The Air prompt API could not be reached (${e.javaClass.simpleName}); the suggestion is not filled.")
        }
    }

    /** EDT: fills the chats that Air's session catalog matched. A tab closed meanwhile is skipped. Never throws. */
    private fun fillResolved(found: List<OpenChat>, text: String) {
        try {
            val open = found.filter { !it.manager.project.isDisposed && it.manager.isFileOpen(it.file) }
            if (open.isEmpty()) {
                warnOnce(warnedNoTab, "No open Air chat matches a prompt suggestion; the suggestion is not filled.")
                return
            }
            fillTabs(open.map { it.manager to it.file }, text)
        } catch (e: LinkageError) {
            warnOnce(warnedReflection, "The Air prompt API could not be linked (${e.javaClass.simpleName}); the suggestion is not filled.")
        } catch (e: Exception) {
            warnOnce(warnedReflection, "The Air prompt API could not be reached (${e.javaClass.simpleName}); the suggestion is not filled.")
        }
    }

    /**
     * EDT: puts [text] in the input box of the first of [tabs] that shows the chat view, as [fill] describes. Throws
     * when a reflection step fails; the caller reports it.
     */
    private fun fillTabs(tabs: List<Pair<FileEditorManager, VirtualFile>>, text: String) {
        // The terminal (TUI) view has no ThreadGuiThreadScreen; it is skipped on purpose.
        val screen = tabs.firstNotNullOfOrNull { (manager, file) -> screenOf(manager, file) } ?: return
        val field = findField(screen)
        if (field == null) {
            warnOnce(warnedNoField, "The Air prompt input was not found; the suggestion is not filled.")
            return
        }
        val filled = applySuggestion(
            current = field.text,
            text = text,
            apply = { applyThroughAir(screen, it) },
            setPlain = {
                warnOnce(warnedFallback, "The Air prompt API did not apply the suggestion; the plain text field was used.")
                field.text = it
            },
        )
        if (!filled) return
        field.editor?.let { editor ->
            val end = editor.document.textLength
            editor.selectionModel.setSelection(0, end)
            editor.caretModel.moveToOffset(end)
        }
    }

    /**
     * Puts [text] in an input box that holds [current]. A non-empty [current], even a single space, is a draft and is
     * kept: nothing is called and false is returned. Otherwise [apply] is tried first (Air's prompt API), and when it
     * reports false, [setPlain] puts the text in the plain field. Returns true when the text was put in. Internal, so
     * that a test can call it with fakes.
     */
    internal fun applySuggestion(current: String, text: String, apply: (String) -> Boolean, setPlain: (String) -> Unit): Boolean {
        // A draft typed by the user is never overwritten, not even by a single space.
        if (current.isNotEmpty()) return false
        if (!apply(text)) setPlain(text)
        return true
    }

    /**
     * Identity of [file] when it is an Air chat tab, null for null or for any other file (Agents page, diffs, ...).
     * May run on any thread; never throws. A tab whose session id and agent id are both unreadable is still a chat
     * tab: it yields AirChatTab(null, null), and one warning is logged per IDE session. After an IDE restart a
     * cold-restored tab has no agent id getter value yet, so its agent id comes from the tab path (see [agentIdOf]).
     * The tab's local session identity and its class loader are captured as well, for [withCatalogSessionId]. No
     * catalog is read here, so this stays cheap on the EDT.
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
        return AirChatTab(sessionId, agentId, localSessionOf(file), file.javaClass.classLoader)
    }

    /**
     * Any thread except the EDT; never throws. Returns [tab] unchanged when it already has a session id, or when it has
     * no local session identity to look up. Otherwise it reads Air's session catalog (`SessionDiscoveryState`) through
     * public members only, and takes the ACP session id of the catalog entry that has the same local session identity.
     * This fills the session id of a chat born in Air's new-chat screen, which Air does not set on its tab until it
     * resolves the tab. It returns `tab.copy(sessionId = found)` when an id is found, and [tab] otherwise, for example
     * when the chat has no catalog entry yet. When the catalog cannot be read, one warning is logged per IDE session.
     * A catalog whose shape changed also logs the one warning.
     * [catalogClass] is the catalog class name; only a test passes another one.
     */
    fun withCatalogSessionId(tab: AirChatTab, catalogClass: String = SESSION_CATALOG_CLASS): AirChatTab {
        val localSession = tab.localSession
        if (tab.sessionId != null || localSession == null) return tab
        return try {
            val loader = tab.loader ?: localSession.javaClass.classLoader
            val catalog = Class.forName(catalogClass, true, loader)
            // getInstance is a public static method of the catalog interface.
            val instance = catalog.getMethod("getInstance").invoke(null)
                ?: throw IllegalStateException("SessionDiscoveryState.getInstance returned null")
            val found = sessionIdFromCatalog(instance, localSession)
            if (found != null) tab.copy(sessionId = found) else tab
        } catch (e: LinkageError) {
            warnOnce(
                warnedCatalog,
                "Air's session catalog could not be read, so a chat started from the new-chat screen is not resolved: " +
                    "the usage widget shows its opening agent and its prompt suggestion is not filled. (${e.javaClass.simpleName})",
            )
            tab
        } catch (e: Exception) {
            warnOnce(
                warnedCatalog,
                "Air's session catalog could not be read, so a chat started from the new-chat screen is not resolved: " +
                    "the usage widget shows its opening agent and its prompt suggestion is not filled. (${e.javaClass.simpleName})",
            )
            tab
        }
    }

    /**
     * The ACP session id of the catalog entry whose local session identity equals [localSession], or null when no
     * entry matches. [catalog] is the SessionDiscoveryState instance, read through public members only: getSessions
     * (a StateFlow), its value (the snapshot) and the snapshot's allSessions (a Sequence). A composer before its first
     * message has no entry, which is normal, so null stays silent. Throws IllegalStateException when a step of this
     * chain is missing or has the wrong type, so that the caller logs its one warning. Internal, so that a test can
     * call it with fakes.
     */
    internal fun sessionIdFromCatalog(catalog: Any, localSession: Any): String? {
        // getSessions is public on the catalog interface; its StateFlow holds the current snapshot.
        val state = publicMethod(catalog, "getSessions")?.invoke(catalog) as? StateFlow<*>
            ?: throw IllegalStateException("The catalog has no readable sessions flow")
        val snapshot = state.value ?: throw IllegalStateException("The catalog sessions flow holds no snapshot")
        val allSessions = publicMethod(snapshot, "allSessions")?.invoke(snapshot) as? Sequence<*>
            ?: throw IllegalStateException("The catalog snapshot has no readable session sequence")
        return agentSessionIdIn(allSessions.filterNotNull(), localSession)
    }

    /**
     * The ACP session id of the chat tab [target], or null when unreadable. A blank id counts as missing, so it gives
     * null too. It reads only `getAgentSessionId().getValue()`. The getThreadIdentity fallback that [matchesSession]
     * uses on the older Air build is NOT used here, so on that build the session id is null and the agent id decides.
     * Internal, so that a test can call it with a fake class.
     */
    internal fun sessionIdOf(target: Any): String? =
        try {
            val idObj = target.javaClass.getMethod("getAgentSessionId").invoke(target)
            (idObj?.javaClass?.getMethod("getValue")?.invoke(idObj) as? String)?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        }

    /**
     * The Air local session identity of the chat tab [target], read through its public no-argument
     * getLocalSessionIdentity method, or null when it cannot be read. It stays opaque, as [AirChatTab.localSession].
     * Internal, so that a test can call it with a fake class.
     */
    internal fun localSessionOf(target: Any): Any? =
        try {
            publicMethod(target, "getLocalSessionIdentity")?.invoke(target)
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        }

    /**
     * The ACP session id of the first catalog entry in [sessions] whose public getLocalSessionIdentity equals
     * [localSession] and whose public getAgentSessionId().getValue() is a non-blank String, or null when there is none.
     * An entry that matches but has no id does not stop the search, and an entry whose getters throw is skipped.
     * Internal, so that a test can call it with fake entries.
     */
    internal fun agentSessionIdIn(sessions: Sequence<Any>, localSession: Any): String? {
        for (session in sessions) {
            val found = try {
                val identity = publicMethod(session, "getLocalSessionIdentity")?.invoke(session)
                if (identity != localSession) {
                    null
                } else {
                    val idObj = publicMethod(session, "getAgentSessionId")?.invoke(session)
                    idObj?.let { publicMethod(it, "getValue")?.invoke(it) as? String }
                }
            } catch (_: Exception) {
                null
            } catch (_: LinkageError) {
                null
            }
            if (!found.isNullOrBlank()) return found
        }
        return null
    }

    /**
     * The public no-argument method named [name] of [target], or null when there is none. The search covers the class
     * of [target], then its superclasses and all its interfaces, breadth first. A method counts only when it is
     * declared in a public class or interface: a public method of a non-public implementation class cannot be invoked
     * from outside its package, so the method is taken from the public type that declares it. Only public members are
     * listed, and the Java access checks are never turned off.
     */
    private fun publicMethod(target: Any, name: String): Method? {
        val queue = ArrayDeque<Class<*>>()
        val visited = HashSet<Class<*>>()
        queue.add(target.javaClass)
        while (queue.isNotEmpty()) {
            val type = queue.removeFirst()
            if (!visited.add(type)) continue
            // getMethods lists the public methods of the type and of its supertypes; only one declared in a public type counts.
            val method = type.methods.firstOrNull { candidate ->
                candidate.name == name &&
                    candidate.parameterCount == 0 &&
                    Modifier.isPublic(candidate.declaringClass.modifiers)
            }
            if (method != null) return method
            type.superclass?.let { queue.add(it) }
            for (iface in type.interfaces) queue.add(iface)
        }
        return null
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
     * EDT: the open Air chat tabs that have no session id of their own but do have a local session identity, that is
     * chats born in Air's new-chat screen that Air has not resolved yet. Reads getters only.
     */
    private fun unresolvedChatTabs(): List<OpenChat> =
        ProjectManager.getInstance().openProjects
            .filter { !it.isDisposed }
            .flatMap { project ->
                val manager = FileEditorManager.getInstance(project)
                manager.openFiles.mapNotNull { file ->
                    chatTabOf(file)
                        ?.takeIf { it.sessionId == null && it.localSession != null }
                        ?.let { OpenChat(manager, file, it) }
                }
            }

    /**
     * The entries of [chats] whose tab has no session id of its own and whose session id, read through [resolve], is
     * [sessionId]. A tab that has its own session id is never looked up, so another chat's id is never guessed. Runs
     * off the EDT, because [resolve] is [withCatalogSessionId] in production. Internal, so that a test can call it with
     * fakes.
     */
    internal fun <T> catalogMatches(
        chats: List<T>,
        sessionId: String,
        resolve: (AirChatTab) -> AirChatTab = { withCatalogSessionId(it) },
        tabOf: (T) -> AirChatTab,
    ): List<T> =
        chats.filter { chat ->
            val tab = tabOf(chat)
            tab.sessionId == null && resolve(tab).sessionId == sessionId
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
