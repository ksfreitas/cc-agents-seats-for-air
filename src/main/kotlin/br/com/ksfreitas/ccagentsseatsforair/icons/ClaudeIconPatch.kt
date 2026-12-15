package br.com.ksfreitas.ccagentsseatsforair.icons

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import javax.swing.Icon

/**
 * Experimental, on by default (can be turned off in Settings): makes JetBrains Air show its own
 * Claude icon for this plugin's agents.
 *
 * Air takes the icon of an acp.json agent from a private, immutable map in an internal module
 * (`AcpCatalogAgentDescriptorKt.ACP_CATALOG_ICONS`) when it builds each agent descriptor. This replaces that
 * map with a [ClaudeIconMap] and drops Air's cached descriptors so they are rebuilt with the new icon.
 * It runs at IDE start, when the plugin is loaded without a restart, and on Settings Apply; [restore] undoes it before the plugin is unloaded.
 *
 * Everything is reflective; any failure is logged and leaves Air as it was. Air updates may break it.
 */
object ClaudeIconPatch {
    private val LOG = Logger.getInstance(ClaudeIconPatch::class.java)
    private const val CATALOG_CONTRIBUTOR_EP = "com.intellij.air.agentCatalogContributor"
    private const val ACP_CONTRIBUTOR_CLASS = "com.intellij.air.acp.AcpAgentCatalogContributor"
    private const val ICON_MAP_OWNER = "com.intellij.air.acp.AcpCatalogAgentDescriptorKt"
    private const val ICON_MAP_FIELD = "ACP_CATALOG_ICONS"
    private const val AGENT_ID_CLASS = "com.intellij.air.shared.core.thread.AgentId"
    private const val ICONS_CLASS = "com.intellij.air.shared.core.icons.AirSharedCoreIcons"
    private const val DESCRIPTOR_CACHE_FIELD = "catalogDescriptors"
    private const val DESCRIPTOR_CACHE_LOCK_FIELD = "cacheLock"

    @Volatile
    private var applied = false

    /** Replaces Air's icon map once. Returns true when the Claude icon map is in place. Never throws. */
    @Synchronized
    fun apply(): Boolean {
        if (applied) return true
        try {
            val contributor = acpContributor() ?: return false.also { LOG.info("Claude icon: Air ACP catalog not found") }
            val loader = contributor.javaClass.classLoader
            val field = Class.forName(ICON_MAP_OWNER, true, loader).getDeclaredField(ICON_MAP_FIELD)
            if (!Modifier.isStatic(field.modifiers) || !Map::class.java.isAssignableFrom(field.type)) {
                LOG.info("Claude icon: unexpected icon map field")
                return false
            }
            field.isAccessible = true
            val original = field.get(null) as? Map<*, *> ?: return false
            if (original !is ClaudeIconMap) {
                val claude = Class.forName(ICONS_CLASS, true, loader).getField("Claude").get(null) as? Icon ?: return false
                val unbox = Class.forName(AGENT_ID_CLASS, true, loader).getMethod("unbox-impl")
                writeStatic(field, ClaudeIconMap(original, claude) { key -> agentIdValue(unbox, key) })
            }
            val mapped = field.get(null) is ClaudeIconMap
            // applied is set only after the descriptor cache is cleared, so a failed clear is retried on the next call.
            if (mapped) clearDescriptorCache(contributor)
            applied = mapped
            LOG.info("Claude icon: applied=$applied")
            return applied
        } catch (e: ReflectiveOperationException) {
            LOG.warn("Claude icon: could not patch Air; the generic icon stays", e)
        } catch (e: RuntimeException) {
            LOG.warn("Claude icon: could not patch Air; the generic icon stays", e)
        } catch (e: LinkageError) {
            LOG.warn("Claude icon: could not patch Air; the generic icon stays", e)
        }
        return false
    }

    /** Puts Air's original icon map back and drops the cached descriptors, so an unloaded plugin leaves Air as it was. Never throws. */
    @Synchronized
    fun restore() {
        if (!applied) return
        try {
            val contributor = acpContributor() ?: return
            val field = Class.forName(ICON_MAP_OWNER, true, contributor.javaClass.classLoader).getDeclaredField(ICON_MAP_FIELD)
            field.isAccessible = true
            val current = field.get(null) as? ClaudeIconMap ?: return
            writeStatic(field, current.original)
            clearDescriptorCache(contributor)
            applied = false
            LOG.info("Claude icon: restored")
        } catch (e: ReflectiveOperationException) {
            LOG.warn("Claude icon: could not restore Air's icon map", e)
        } catch (e: RuntimeException) {
            LOG.warn("Claude icon: could not restore Air's icon map", e)
        } catch (e: LinkageError) {
            LOG.warn("Claude icon: could not restore Air's icon map", e)
        }
    }

    /** Air's ACP catalog contributor, whose class loader also sees the icon map, AgentId and Air's icons. */
    private fun acpContributor(): Any? {
        val point = ApplicationManager.getApplication().extensionArea
            .getExtensionPointIfRegistered<Any>(CATALOG_CONTRIBUTOR_EP) ?: return null
        return point.extensionList.firstOrNull { it.javaClass.name == ACP_CONTRIBUTOR_CLASS }
    }

    /** String value of an AgentId key, or null for any other key. */
    private fun agentIdValue(unbox: Method, key: Any?): String? {
        if (key == null || !unbox.declaringClass.isInstance(key)) return null
        return try {
            unbox.invoke(key) as? String
        } catch (e: ReflectiveOperationException) {
            null
        }
    }

    /** Writes a static final field through sun.misc.Unsafe, looked up reflectively. */
    private fun writeStatic(field: Field, value: Any) {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val unsafe = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        val base = unsafeClass.getMethod("staticFieldBase", Field::class.java).invoke(unsafe, field)
        val offset = unsafeClass.getMethod("staticFieldOffset", Field::class.java).invoke(unsafe, field) as Long
        unsafeClass.getMethod("putObjectVolatile", Any::class.java, Long::class.javaPrimitiveType, Any::class.java)
            .invoke(unsafe, base, offset, value)
    }

    /**
     * Empties the contributor's descriptor cache, when present, so existing agents get the icon on the next snapshot.
     * Air guards that cache with its own lock, which is held here too when it exists.
     */
    private fun clearDescriptorCache(contributor: Any) {
        try {
            val cache = contributor.javaClass.getDeclaredField(DESCRIPTOR_CACHE_FIELD).apply { isAccessible = true }.get(contributor)
                as? MutableMap<*, *> ?: return
            val lock = try {
                contributor.javaClass.getDeclaredField(DESCRIPTOR_CACHE_LOCK_FIELD).apply { isAccessible = true }.get(contributor)
            } catch (e: NoSuchFieldException) {
                null
            }
            if (lock != null) synchronized(lock) { cache.clear() } else cache.clear()
        } catch (e: ReflectiveOperationException) {
            LOG.info("Claude icon: descriptor cache not cleared; restart the IDE if the icon does not show")
        }
    }
}
