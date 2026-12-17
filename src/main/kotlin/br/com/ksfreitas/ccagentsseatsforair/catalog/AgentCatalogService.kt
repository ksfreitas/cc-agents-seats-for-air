package br.com.ksfreitas.ccagentsseatsforair.catalog

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.util.concurrency.AppExecutorUtil

/**
 * Application service that owns the catalog mode: the merged ACP catalog that Air reads through the Registry
 * key, and the local server that serves the agent archive and icon. When the catalog cannot start, the accounts
 * are not in Air until a later start works.
 *
 * The state machine lives in [AgentCatalogEngine]. This class wires it to one serialized background executor
 * and to the 6 hour timer, and hands everything back in [dispose], which covers the dynamic unload of the plugin.
 */
@Service(Service.Level.APP)
class AgentCatalogService : Disposable {
    private val engine = AgentCatalogEngine(
        deps = ProductionCatalogDeps(),
        executor = AppExecutorUtil.createBoundedApplicationPoolExecutor("CC Agents Seats for Air catalog", 1),
        scheduler = AppExecutorUtil.getAppScheduledExecutorService(),
    )

    /** Current state of the catalog mode. */
    val state: CatalogState get() = engine.state

    /** True when the merged catalog is the one Air reads. */
    fun isActive(): Boolean = engine.isActive()

    /** True when the accounts are, or are about to be, served by the catalog. */
    fun isCatalogMode(): Boolean = engine.isCatalogMode()

    /** Starts the catalog mode in the background; does nothing when it is running or starting. */
    fun start() = engine.start()

    /** Recomputes the catalog in the background, or starts it again when it is not active. */
    fun refresh(forceNetwork: Boolean) = engine.refresh(forceNetwork)

    /** Stops the server and, with [resetKey], gives the Air Registry key back. Synchronous. */
    fun stop(resetKey: Boolean) = engine.stop(resetKey)

    override fun dispose() = engine.dispose()

    companion object {
        /** The application-wide instance. */
        fun getInstance(): AgentCatalogService = service()
    }
}
