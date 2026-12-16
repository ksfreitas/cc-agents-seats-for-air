package br.com.ksfreitas.ccagentsseatsforair

import br.com.ksfreitas.ccagentsseatsforair.acp.AcpJsonException
import br.com.ksfreitas.ccagentsseatsforair.acp.AcpJsonSync
import br.com.ksfreitas.ccagentsseatsforair.acp.LegacyAgentsPolicy
import br.com.ksfreitas.ccagentsseatsforair.acp.SyncResult
import br.com.ksfreitas.ccagentsseatsforair.catalog.AgentCatalogService
import br.com.ksfreitas.ccagentsseatsforair.notifications.CcAgentsSeatsForAirNotifier
import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import br.com.ksfreitas.ccagentsseatsforair.shared.CorruptJsonException
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfileStore
import com.intellij.DynamicBundle
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.SystemInfo
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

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
     * Brings the Air agents in line with the profiles. While the catalog mode serves the accounts (or is
     * starting to), acp.json gets only the legacy agents that [LegacyAgentsPolicy] keeps (or nothing, see
     * [clearAcpJson]), and the catalog service is asked to recompose; otherwise the accounts are written to
     * acp.json. Returns null when the sync could not run; the user is notified in that case, except for a
     * missing bridge jar, which is not reported here. Must not be called on the EDT.
     *
     * An emptying sync reports `changed = false`: Air picks the accounts up from the catalog without a restart.
     * Writing the legacy agents reports the real value, since Air reads acp.json at start.
     */
    fun syncAgents(): SyncResult? {
        val service = catalogService()
        val catalogMode = service?.isCatalogMode() == true
        var result = if (catalogMode) clearAcpJson() else syncAcpJson()
        if (service != null) {
            if (service.isCatalogMode()) {
                service.refresh(false)
            } else if (catalogMode) {
                // The catalog mode fell back while acp.json was being emptied: the accounts must be there.
                result = syncAcpJson()
            }
        }
        return result
    }

    /** The catalog service, or null when it was not created yet (nothing is serving the accounts then). */
    private fun catalogService(): AgentCatalogService? =
        ApplicationManager.getApplication()?.getServiceIfCreated(AgentCatalogService::class.java)

    /**
     * Used while the catalog mode serves the accounts. [LegacyAgentsPolicy] decides which accounts get a legacy
     * agent (see [AcpJsonSync.legacyEntries]): the ones its 14-day window covers. When any are covered, the legacy
     * agents are written and the real `changed` is reported, because Air sees them only after a restart. Otherwise
     * (the window is closed, or the bridge jar is missing) only the plugin's own entries are removed and `changed`
     * is false. Third-party entries are kept. Returns null when acp.json could not be written.
     */
    fun clearAcpJson(): SyncResult? {
        val jar = bridgeJar()
        if (jar == null) {
            // No bridge jar, so no legacy agent can run: the plugin's entries are removed, no profile is loaded.
            return syncWith { AcpJsonSync(paths).syncForCatalogMode(null) }
        }
        return syncWith {
            val config = ProfileStore(paths).load(CcAgentsSeatsForAirBundle.message("profile.default.name"))
            val entries = LegacyAgentsPolicy.entriesFor(
                paths,
                config,
                Instant.now(),
                CcAgentsSeatsForAirPaths.toPortable(javaExecutable()),
                CcAgentsSeatsForAirPaths.toPortable(jar),
                localeTag(),
            )
            // Empty when no account is covered by the window: the plugin's entries are removed, changed is false.
            AcpJsonSync(paths).syncForCatalogMode(entries.takeIf { it.isNotEmpty() })
        }
    }

    /**
     * Loads profiles (creating the default one with the localized name), builds the agent entries
     * and syncs acp.json. Returns null when the bridge jar is missing, profiles.json cannot be read,
     * or acp.json cannot be written. The user is notified in the last two cases only; a missing bridge jar
     * is not reported here. Must not be called on the EDT.
     * This is the acp.json mode, used when the catalog mode is off or fell back.
     */
    fun syncAcpJson(): SyncResult? {
        val jar = bridgeJar()
        if (jar == null) {
            log.warn("CC Agents Seats for Air bridge jar not found; acp.json was not updated")
            return null
        }
        return syncWith {
            val config = ProfileStore(paths).load(CcAgentsSeatsForAirBundle.message("profile.default.name"))
            val entries = AcpJsonSync.desiredEntries(
                config,
                CcAgentsSeatsForAirPaths.toPortable(javaExecutable()),
                CcAgentsSeatsForAirPaths.toPortable(jar),
                localeTag(),
            )
            AcpJsonSync(paths).sync(entries)
        }
    }

    /** Runs [sync] and turns its failures into a notification and a null result. */
    private fun syncWith(sync: () -> SyncResult): SyncResult? {
        return try {
            sync()
        } catch (e: CorruptJsonException) {
            log.warn("profiles.json could not be read: ${e.javaClass.simpleName}")
            CcAgentsSeatsForAirNotifier.profilesCorrupt(null, e.path.toString())
            null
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
