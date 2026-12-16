package br.com.ksfreitas.ccagentsseatsforair.catalog

import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import br.com.ksfreitas.ccagentsseatsforair.shared.JsonFiles
import br.com.ksfreitas.ccagentsseatsforair.shared.bool
import br.com.ksfreitas.ccagentsseatsforair.shared.jsonOf
import br.com.ksfreitas.ccagentsseatsforair.shared.long
import com.intellij.openapi.diagnostic.logger
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * The state machine of the catalog mode. All start and refresh work runs on [executor], which must run
 * tasks one at a time and never on the EDT; [start], [refresh] and [isActive] never block the caller.
 * [stop] is synchronous.
 *
 * Slow work (network, signature check) runs without a lock. The quick part that changes the world (server,
 * files, key, acp.json, state) runs under [lock], and a task that was queued before a [stop] drops itself
 * through [generation], so a closing IDE never waits for a download and never ends up with a server left running.
 */
class AgentCatalogEngine(
    private val deps: CatalogDeps,
    private val executor: Executor,
    scheduler: ScheduledExecutorService? = null,
    refreshPeriodHours: Long = REFRESH_HOURS,
) {
    /** What a successful start needs to recompute the catalog later. */
    private class Session(
        val platformKey: String,
        val port: Int,
        val version: String,
        val archiveSha256: String,
        val javaPath: String,
        val bridgeJar: String,
    )

    /** Result of the checks that run before the server starts. */
    private sealed interface Prepared {
        class Ready(val platformKey: String, val bridgeJar: Path, val official: JsonObject) : Prepared

        class Failed(val reason: FallbackReason) : Prepared
    }

    private val log = logger<AgentCatalogEngine>()
    private val lock = Any()
    private val generation = AtomicInteger()
    private val stateRef = AtomicReference<CatalogState>(CatalogState.Off)
    private val fallbackNotified = AtomicBoolean(false)
    private val timer: ScheduledFuture<*>? = scheduler?.scheduleWithFixedDelay(
        { refresh(forceNetwork = true) },
        refreshPeriodHours,
        refreshPeriodHours,
        TimeUnit.HOURS,
    )

    // Guarded by lock.
    private var session: Session? = null
    private var currentFile: String? = null

    /** Current state. */
    val state: CatalogState get() = stateRef.get()

    /** True when the merged catalog is the one Air reads. */
    fun isActive(): Boolean = state == CatalogState.Active

    /** True when the accounts are, or are about to be, served by the catalog, so acp.json must not carry them. */
    fun isCatalogMode(): Boolean = state.let { it == CatalogState.Active || it == CatalogState.Starting }

    /**
     * Starts the catalog mode in the background. Does nothing when the preference is off or when a start is
     * in progress or done. From Off or Fallback it moves to Starting right away.
     */
    fun start() {
        if (!deps.enabled()) return
        val previous = state
        if (previous == CatalogState.Starting || previous == CatalogState.Active) return
        // Read before the state changes, so a stop() that lands in between is seen by the queued task.
        val queuedAt = generation.get()
        if (!stateRef.compareAndSet(previous, CatalogState.Starting)) return
        submit { runStart(queuedAt) }
    }

    /**
     * Recomputes the catalog in the background. When Active it re-reads the official catalog (from the
     * network when [forceNetwork]) and the accounts, and changes the key only when the content changed.
     * When not Active it runs the start logic again, if the preference is on.
     */
    fun refresh(forceNetwork: Boolean) {
        val queuedAt = generation.get()
        submit { runRefresh(queuedAt, forceNetwork) }
    }

    /**
     * Stops the local server and, when [resetKey] is true, gives the Air Registry key back (only when its
     * value is ours). Leaves the state Off and cancels the queued work. acp.json is not touched: the caller
     * decides whether the accounts go back to it.
     */
    fun stop(resetKey: Boolean) {
        generation.incrementAndGet()
        synchronized(lock) {
            stopServer()
            if (resetKey) handKeyBack()
            session = null
            currentFile = null
            stateRef.set(CatalogState.Off)
        }
    }

    /** Cancels the 6 hour timer and stops, handing the key back. */
    fun dispose() {
        timer?.cancel(false)
        stop(resetKey = true)
    }

    private fun submit(task: () -> Unit) {
        try {
            executor.execute {
                try {
                    task()
                } catch (e: Exception) {
                    logFailure("Catalog task failed", e)
                } catch (e: LinkageError) {
                    logFailure("Catalog task failed", e)
                }
            }
        } catch (_: RejectedExecutionException) {
            // The application is shutting down; nothing is left to do.
            stateRef.compareAndSet(CatalogState.Starting, CatalogState.Off)
        }
    }

    private fun runRefresh(queuedAt: Int, forceNetwork: Boolean) {
        when (state) {
            CatalogState.Active -> refreshActive(queuedAt, forceNetwork)
            CatalogState.Starting -> Unit
            else -> if (deps.enabled()) runStart(queuedAt)
        }
    }

    private fun runStart(queuedAt: Int) {
        synchronized(lock) {
            if (generation.get() != queuedAt) return
            stateRef.set(CatalogState.Starting)
        }
        val prepared = try {
            prepare()
        } catch (e: Exception) {
            logFailure("Catalog preparation failed", e)
            Prepared.Failed(FallbackReason.SERVER)
        } catch (e: LinkageError) {
            logFailure("Catalog preparation failed", e)
            Prepared.Failed(FallbackReason.SERVER)
        }
        synchronized(lock) {
            if (generation.get() != queuedAt) return
            when (prepared) {
                is Prepared.Failed -> enterFallback(prepared.reason)
                is Prepared.Ready -> try {
                    if (!activate(prepared)) enterFallback(FallbackReason.FOREIGN_REGISTRY)
                } catch (e: Exception) {
                    logFailure("Catalog could not start", e)
                    enterFallback(FallbackReason.SERVER)
                } catch (e: LinkageError) {
                    logFailure("Catalog could not start", e)
                    enterFallback(FallbackReason.SERVER)
                }
            }
        }
    }

    /** The checks of the start flow that need no server and no file: key, platform, bridge, official catalog. */
    private fun prepare(): Prepared {
        val key = deps.registryKey
        if (!key.isAvailable()) return Prepared.Failed(FallbackReason.NO_KEY)
        if (!key.isFreeOrOurs()) return Prepared.Failed(FallbackReason.FOREIGN_REGISTRY)
        val platform = deps.platformKey() ?: return Prepared.Failed(FallbackReason.UNSUPPORTED_PLATFORM)
        val bridge = deps.bridgeJar() ?: return Prepared.Failed(FallbackReason.NO_BRIDGE)
        // At the start the network comes first, so a stale copy on disk does not hold the catalog back.
        val official = officialAtStart() ?: return Prepared.Failed(FallbackReason.NO_OFFICIAL)
        return Prepared.Ready(platform, bridge, official)
    }

    /**
     * Reads the official catalog for a start. A LinkageError here means the catalog cannot be read, so it is
     * reported as no official catalog (null) and maps to NO_OFFICIAL, not to SERVER.
     */
    private fun officialAtStart(): JsonObject? =
        try {
            deps.officialCatalog(true)
        } catch (e: LinkageError) {
            log.warn("Official catalog step failed: ${e.javaClass.name}")
            null
        }

    /**
     * Starts the server and makes Air read the merged catalog. Called under [lock]; any exception means Fallback(SERVER).
     * Returns false, with no catalog file written and the key untouched, when the key became someone else's since the checks.
     */
    private fun activate(ready: Prepared.Ready): Boolean {
        val dir = deps.catalogDir
        val stateFile = dir.resolve(STATE_FILE)
        val saved = JsonFiles.readObject(stateFile) { JsonObject(emptyMap()) }
        val noticeShown = saved.bool("firstRunNoticeShown") == true

        val port = deps.server.start(saved.long("port")?.toInt())
        val version = deps.pluginVersion()
        val zip = AgentArchive.build(AgentAssets.readme())
        deps.server.publish(version, zip, AgentAssets.icon())
        val started = Session(
            platformKey = ready.platformKey,
            port = port,
            version = version,
            archiveSha256 = AgentArchive.sha256Hex(zip),
            javaPath = CcAgentsSeatsForAirPaths.toPortable(deps.javaPath()),
            bridgeJar = CcAgentsSeatsForAirPaths.toPortable(ready.bridgeJar),
        )

        val text = compose(ready.official, deps.accounts(), started)
        val name = CatalogComposer.fileName(text)
        // The key may have changed since prepare(); never override a setting that is not ours, and leave no orphan file.
        if (!deps.registryKey.isFreeOrOurs()) return false
        val file = writeCatalog(dir, name, text)
        deps.registryKey.point(file)
        session = started
        currentFile = name
        deps.clearAcpJson()
        deleteOtherCatalogs(dir, name)
        saveState(stateFile, port, name, ready.official)

        stateRef.set(CatalogState.Active)
        if (!noticeShown) deps.notifyEnabled()
        return true
    }

    private fun refreshActive(queuedAt: Int, forceNetwork: Boolean) {
        val official = deps.officialCatalog(forceNetwork) ?: return
        val accounts = deps.accounts()
        synchronized(lock) {
            val current = session ?: return
            if (generation.get() != queuedAt || state != CatalogState.Active) return
            val text = compose(official, accounts, current)
            val name = CatalogComposer.fileName(text)
            val dir = deps.catalogDir
            if (name == currentFile && Files.isRegularFile(dir.resolve(name))) return
            // Re-check the ownership before every change of the key; a foreign key ends the catalog mode.
            if (!deps.registryKey.isFreeOrOurs()) {
                enterFallback(FallbackReason.FOREIGN_REGISTRY)
                return
            }
            val file = writeCatalog(dir, name, text)
            deps.registryKey.point(file)
            currentFile = name
            deleteOtherCatalogs(dir, name)
            saveState(dir.resolve(STATE_FILE), current.port, name, official)
        }
    }

    private fun compose(official: JsonObject, accounts: List<CatalogAccount>, session: Session): String {
        val setup = CatalogSetup(
            platformKey = session.platformKey,
            port = session.port,
            version = session.version,
            javaPath = session.javaPath,
            bridgeJar = session.bridgeJar,
            localeTag = deps.localeTag(),
            archiveSha256 = session.archiveSha256,
            description = deps::description,
        )
        return CatalogComposer.compose(official, accounts, setup).toString()
    }

    /** Leaves the catalog mode: stops the server, hands the key back when it is ours, and puts the accounts back in acp.json. */
    private fun enterFallback(reason: FallbackReason) {
        stopServer()
        // With no key, or a key that is someone else's, there is nothing of ours to hand back.
        if (reason != FallbackReason.NO_KEY && reason != FallbackReason.FOREIGN_REGISTRY) handKeyBack()
        session = null
        currentFile = null
        stateRef.set(CatalogState.Fallback(reason))
        try {
            deps.restoreAcpJson()
        } catch (e: Exception) {
            logFailure("acp.json could not be restored", e)
        } catch (e: LinkageError) {
            logFailure("acp.json could not be restored", e)
        }
        // Only the first fallback of the session notifies, however many times the start is retried.
        if (fallbackNotified.compareAndSet(false, true)) deps.notifyFallback(reason)
    }

    private fun stopServer() {
        try {
            deps.server.stop()
        } catch (e: Exception) {
            logFailure("The local catalog server did not stop cleanly", e)
        } catch (e: LinkageError) {
            logFailure("The local catalog server did not stop cleanly", e)
        }
    }

    private fun handKeyBack() {
        try {
            deps.registryKey.reset()
        } catch (e: Exception) {
            logFailure("The Air catalog key could not be reset", e)
        } catch (e: LinkageError) {
            logFailure("The Air catalog key could not be reset", e)
        }
    }

    /** Logs a failure as "<what>: <class name>" only; the message and any path are never logged. */
    private fun logFailure(what: String, e: Throwable) {
        log.warn("$what: ${e.javaClass.name}")
    }

    /** Writes the catalog as UTF-8 without a BOM, through a temporary file and an atomic move. Returns the file. */
    private fun writeCatalog(dir: Path, name: String, text: String): Path {
        Files.createDirectories(dir)
        val target = dir.resolve(name)
        // The name holds a hash of the content, so an existing file already has this content.
        if (Files.isRegularFile(target)) return target
        val tmp = dir.resolve("$name.tmp")
        Files.write(tmp, text.toByteArray(Charsets.UTF_8))
        try {
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
        }
        return target
    }

    /** Deletes the `registry-*.json` files of the folder except [keep]. A file that cannot be deleted stays. */
    private fun deleteOtherCatalogs(dir: Path, keep: String) {
        try {
            Files.newDirectoryStream(dir, "registry-*.json").use { files ->
                for (file in files) {
                    if (file.fileName.toString() == keep) continue
                    try {
                        Files.deleteIfExists(file)
                    } catch (e: IOException) {
                        log.warn("An old catalog file was not deleted: ${e.javaClass.name}")
                    }
                }
            }
        } catch (e: IOException) {
            log.warn("The catalog folder could not be listed: ${e.javaClass.name}")
        }
    }

    /** Saves `catalog-state.json`, keeping the fields this class does not know. A failure is logged, not fatal. */
    private fun saveState(stateFile: Path, port: Int, name: String, official: JsonObject) {
        try {
            val officialHash = AgentArchive.sha256Hex(official.toString().toByteArray(Charsets.UTF_8))
            JsonFiles.update(stateFile, { JsonObject(emptyMap()) }) { old ->
                JsonObject(
                    old + jsonOf(
                        "version" to 1,
                        "port" to port,
                        "catalogFile" to name,
                        "officialSha256" to officialHash,
                        "firstRunNoticeShown" to true,
                    ),
                )
            }
        } catch (e: IOException) {
            log.warn("catalog-state.json could not be saved: ${e.javaClass.name}")
        }
    }

    companion object {
        /** Name of the state file inside the catalog folder. */
        const val STATE_FILE = "catalog-state.json"

        /** Period of the official catalog refresh. */
        const val REFRESH_HOURS = 6L
    }
}
