package br.com.ksfreitas.ccagentsseatsforair

import br.com.ksfreitas.ccagentsseatsforair.acp.AcpJsonException
import br.com.ksfreitas.ccagentsseatsforair.acp.AcpJsonSync
import br.com.ksfreitas.ccagentsseatsforair.acp.SyncResult
import br.com.ksfreitas.ccagentsseatsforair.notifications.CcAgentsSeatsForAirNotifier
import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import br.com.ksfreitas.ccagentsseatsforair.shared.CorruptJsonException
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfileStore
import com.intellij.DynamicBundle
import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.util.SystemInfo
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/** Runtime facts the plugin needs: file locations, the bridge jar and the IDE language. */
object CcAgentsSeatsForAirEnvironment {
    private val log = logger<CcAgentsSeatsForAirEnvironment>()

    /** Plugin id as declared in plugin.xml. */
    const val PLUGIN_ID = "br.com.ksfreitas.ccagentsseatsforair"

    /** Plugin data locations, derived from the user home directory. */
    val paths: CcAgentsSeatsForAirPaths by lazy { CcAgentsSeatsForAirPaths() }

    /** The java executable of the IDE runtime, used as the agent command. */
    fun javaExecutable(): Path =
        Path.of(System.getProperty("java.home"), "bin", if (SystemInfo.isWindows) "java.exe" else "java")

    /** The bridge jar shipped in the plugin folder, or null when it is missing. */
    fun bridgeJar(): Path? =
        PluginManagerCore.getPlugin(PluginId.getId(PLUGIN_ID))
            ?.pluginPath
            ?.resolve("bridge")
            ?.resolve("cc-agents-seats-for-air-bridge.jar")
            ?.takeIf { Files.isRegularFile(it) }

    /** BCP 47 tag of the IDE language, for example "pt-BR". */
    fun localeTag(): String = DynamicBundle.getLocale().toLanguageTag()

    /**
     * Loads profiles (creating the default one with the localized name), builds the agent entries
     * and syncs acp.json. Returns null when the bridge jar is missing, profiles.json cannot be read,
     * or acp.json cannot be written; the user is notified in each case. Must not be called on the EDT.
     */
    fun syncAgents(): SyncResult? {
        val jar = bridgeJar()
        if (jar == null) {
            log.warn("CC Agents Seats for Air bridge jar not found; acp.json was not updated")
            CcAgentsSeatsForAirNotifier.bridgeMissing(null)
            return null
        }
        return try {
            val config = ProfileStore(paths).load(CcAgentsSeatsForAirBundle.message("profile.default.name"))
            val entries = AcpJsonSync.desiredEntries(
                config,
                CcAgentsSeatsForAirPaths.toPortable(javaExecutable()),
                CcAgentsSeatsForAirPaths.toPortable(jar),
                localeTag(),
            )
            AcpJsonSync(paths).sync(entries)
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
