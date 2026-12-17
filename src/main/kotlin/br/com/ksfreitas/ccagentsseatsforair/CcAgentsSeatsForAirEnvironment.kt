package br.com.ksfreitas.ccagentsseatsforair

import br.com.ksfreitas.ccagentsseatsforair.acp.AcpJsonException
import br.com.ksfreitas.ccagentsseatsforair.acp.AcpJsonSync
import br.com.ksfreitas.ccagentsseatsforair.acp.SyncResult
import br.com.ksfreitas.ccagentsseatsforair.catalog.AgentCatalogService
import br.com.ksfreitas.ccagentsseatsforair.notifications.CcAgentsSeatsForAirNotifier
import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import com.intellij.DynamicBundle
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.SystemInfo
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/** Runtime facts the plugin needs: file locations, the bridge jar and the IDE language. */
object CcAgentsSeatsForAirEnvironment {
    private val log = logger<CcAgentsSeatsForAirEnvironment>()

    /** Plugin data locations, derived from the user home directory. */
    val paths: CcAgentsSeatsForAirPaths by lazy { CcAgentsSeatsForAirPaths() }

    /** The java executable of the IDE runtime, used as the agent command. */
    fun javaExecutable(): Path =
        Path.of(System.getProperty("java.home"), "bin", if (SystemInfo.isWindows) "java.exe" else "java")

    /**
     * The bridge jar shipped in the plugin folder, or null when it is missing. The plugin folder is
     * derived from the jar that holds this class (the parent of its `lib` folder), because the
     * plugin-descriptor APIs are internal and must not be used.
     */
    fun bridgeJar(): Path? {
        val jarPath = PathManager.getJarPathForClass(CcAgentsSeatsForAirEnvironment::class.java) ?: return null
        return pluginDirOf(Path.of(jarPath))?.let(::bridgeJarIn)
    }

    /**
     * The plugin folder of a jar that ships in it: the parent of its `lib` folder, or the folder of the
     * jar itself when it is not inside `lib`. Null when the jar has no parent folder.
     */
    fun pluginDirOf(jar: Path): Path? {
        val lib = jar.parent ?: return null
        return if (lib.fileName?.toString() == "lib") lib.parent else lib
    }

    /** The bridge jar inside a plugin folder, or null when that file is not a regular file. */
    fun bridgeJarIn(pluginDir: Path): Path? =
        pluginDir
            .resolve("bridge")
            .resolve("cc-agents-seats-for-air-bridge.jar")
            .takeIf { Files.isRegularFile(it) }

    /** BCP 47 tag of the IDE language, for example "pt-BR". */
    fun localeTag(): String = DynamicBundle.getLocale().toLanguageTag()

    /**
     * Brings the Air agents in line with the profiles. The accounts reach Air only through the local catalog, so
     * acp.json only loses the plugin's old entries (see [clearAcpJson]), and the catalog service, when it is serving
     * or starting, is asked to recompose. Returns null when acp.json could not be written; the user is notified then.
     * Must not be called on the EDT.
     */
    fun syncAgents(): SyncResult? {
        val result = clearAcpJson()
        catalogService()?.takeIf { it.isCatalogMode() }?.refresh(false)
        return result
    }

    /** The catalog service, or null when it was not created yet (nothing is serving the accounts then). */
    private fun catalogService(): AgentCatalogService? =
        ApplicationManager.getApplication()?.getServiceIfCreated(AgentCatalogService::class.java)

    /**
     * Removes the plugin's own entries from acp.json (the keys recorded in state.json `acpKeys`, including the legacy
     * agents of 0.1.27 to 0.1.30), keeping the third-party ones. Reports the real `changed`: Air reads acp.json only
     * at start, so a removal needs one restart. Returns null when acp.json could not be written.
     */
    fun clearAcpJson(): SyncResult? = syncWith { AcpJsonSync(paths).sync(emptyList()) }

    /** Runs [sync] and turns its failures into a notification and a null result. */
    private fun syncWith(sync: () -> SyncResult): SyncResult? {
        return try {
            sync()
        } catch (e: AcpJsonException) {
            log.warn("acp.json could not be updated: ${e.javaClass.simpleName}")
            CcAgentsSeatsForAirNotifier.acpJsonInvalid(null)
            null
        } catch (e: IOException) {
            log.warn("acp.json could not be written: ${e.javaClass.simpleName}")
            CcAgentsSeatsForAirNotifier.acpWriteFailed(null, e.message ?: e.javaClass.simpleName)
            null
        }
    }
}
