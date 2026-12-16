package br.com.ksfreitas.ccagentsseatsforair.catalog

import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirBundle
import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirEnvironment
import br.com.ksfreitas.ccagentsseatsforair.notifications.CcAgentsSeatsForAirNotifier
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfileStore
import kotlinx.serialization.json.JsonObject
import java.nio.file.Path

/** The state of the catalog mode, as described in the state machine of the architecture. */
sealed interface CatalogState {
    /** Not running: the preference is off, the IDE is closing or the plugin is unloading. */
    data object Off : CatalogState

    /** A start is in progress on the background executor. */
    data object Starting : CatalogState

    /** The key points at the merged catalog and the local server is serving the archive and the icon. */
    data object Active : CatalogState

    /** The catalog mode could not start and the accounts stay in acp.json. */
    data class Fallback(val reason: FallbackReason) : CatalogState
}

/** Why the catalog mode did not start. */
enum class FallbackReason { NO_KEY, FOREIGN_REGISTRY, NO_OFFICIAL, UNSUPPORTED_PLATFORM, SERVER, NO_BRIDGE }

/** The local server as the service sees it, so tests can replace it. */
interface CatalogServer {
    /** Binds to loopback, on [preferredPort] when free, and returns the bound port. */
    fun start(preferredPort: Int?): Int

    /** Replaces what the server serves. */
    fun publish(version: String, zip: ByteArray, icon: ByteArray)

    /** Stops the server. Does nothing when it is not running. */
    fun stop()
}

/** Production [CatalogServer]: the loopback [LocalCatalogServer]. */
class LoopbackCatalogServer(private val delegate: LocalCatalogServer = LocalCatalogServer()) : CatalogServer {
    override fun start(preferredPort: Int?): Int = delegate.start(preferredPort)

    override fun publish(version: String, zip: ByteArray, icon: ByteArray) = delegate.publish(version, zip, icon)

    override fun stop() = delegate.stop()
}

/**
 * Everything the catalog engine needs from the outside world. The production implementation is
 * [ProductionCatalogDeps]; tests use fakes. Members that do I/O must be called off the EDT.
 */
interface CatalogDeps {
    /** Folder of the merged catalog files, the official copy and `catalog-state.json`. */
    val catalogDir: Path

    /** The Air Registry keys. */
    val registryKey: AirRegistryKey

    /** The local server. One instance for the whole life of the engine. */
    val server: CatalogServer

    /** True when the user preference asks for the catalog mode. */
    fun enabled(): Boolean

    /** The latest valid official catalog, or null; see [OfficialCatalogFetcher.latest]. */
    fun officialCatalog(forceNetwork: Boolean): JsonObject?

    /** One account per profile, in profiles.json order. */
    fun accounts(): List<CatalogAccount>

    /** Catalog key of the running platform, or null when it is not supported. */
    fun platformKey(): String?

    /** The java executable of the IDE runtime. */
    fun javaPath(): Path

    /** The bridge jar, or null when it is missing. */
    fun bridgeJar(): Path?

    /** BCP 47 tag of the IDE language. */
    fun localeTag(): String

    /** Version of the plugin. */
    fun pluginVersion(): String

    /** Description of the agent of the account [accountName], in the IDE language. */
    fun description(accountName: String): String

    /** Removes the plugin's own entries from acp.json, keeping the third-party ones. */
    fun clearAcpJson()

    /** Writes the accounts to acp.json again. */
    fun restoreAcpJson()

    /** Tells the user, the first time ever, that the catalog mode is on. */
    fun notifyEnabled()

    /** Tells the user that the catalog mode could not start. */
    fun notifyFallback(reason: FallbackReason)
}

/** The real dependencies of the catalog mode. */
class ProductionCatalogDeps : CatalogDeps {
    private val paths get() = CcAgentsSeatsForAirEnvironment.paths

    override val catalogDir: Path by lazy { paths.catalogDir }

    override val registryKey: AirRegistryKey by lazy { AirRegistryKey(catalogDir) }

    override val server: CatalogServer = LoopbackCatalogServer()

    private val fetcher by lazy { OfficialCatalogFetcher(catalogDir.resolve("official").resolve("registry.zip")) }

    override fun enabled(): Boolean = CatalogSetting.enabled

    override fun officialCatalog(forceNetwork: Boolean): JsonObject? = fetcher.latest(forceNetwork)

    // The default profile gets its display name from the same bundle key that syncAgents() uses for acp.json.
    override fun accounts(): List<CatalogAccount> =
        ProfileStore(paths).load(CcAgentsSeatsForAirBundle.message("profile.default.name")).profiles
            .map { CatalogAccount(it.id, it.name) }

    override fun platformKey(): String? = CatalogPlatform.current()

    override fun javaPath(): Path = CcAgentsSeatsForAirEnvironment.javaExecutable()

    override fun bridgeJar(): Path? = CcAgentsSeatsForAirEnvironment.bridgeJar()

    override fun localeTag(): String = CcAgentsSeatsForAirEnvironment.localeTag()

    override fun pluginVersion(): String = PluginVersion.current

    override fun description(accountName: String): String =
        CcAgentsSeatsForAirBundle.message("catalog.agent.description", accountName)

    override fun clearAcpJson() {
        CcAgentsSeatsForAirEnvironment.clearAcpJson()
    }

    override fun restoreAcpJson() {
        CcAgentsSeatsForAirEnvironment.syncAcpJson()
    }

    override fun notifyEnabled() = CcAgentsSeatsForAirNotifier.catalogEnabled()

    override fun notifyFallback(reason: FallbackReason) = CcAgentsSeatsForAirNotifier.catalogFallback(reason)
}
