package br.com.ksfreitas.ccagentsseatsforair.catalog

import com.intellij.ide.AppLifecycleListener

/**
 * Starts the catalog mode when the IDE frame is created and hands the Air Registry key back when the IDE
 * closes, so that uninstalling the plugin never leaves Air pointing at a catalog that no longer exists.
 */
class CatalogAppListener : AppLifecycleListener {
    override fun appFrameCreated(commandLineArgs: List<String>) {
        // start() only schedules the work on a background executor, so it does not block the caller.
        AgentCatalogService.getInstance().start()
    }

    override fun appWillBeClosed(isRestart: Boolean) {
        AgentCatalogService.getInstance().stop(resetKey = true)
    }
}
