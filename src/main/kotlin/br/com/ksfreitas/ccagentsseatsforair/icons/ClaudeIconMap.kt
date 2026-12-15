package br.com.ksfreitas.ccagentsseatsforair.icons

import br.com.ksfreitas.ccagentsseatsforair.acp.AcpJsonSync
import javax.swing.Icon

/**
 * Read-only map that answers [claude] for the agent ids of this plugin's acp.json entries and delegates every
 * other lookup to [original]. [valueOf] turns a key into its agent id string, or null when it is not an agent id.
 * [original] is kept so that [ClaudeIconPatch.restore] can put Air's own map back.
 */
class ClaudeIconMap(
    val original: Map<*, *>,
    private val claude: Icon,
    private val valueOf: (Any?) -> String?,
) : AbstractMap<Any?, Any?>() {
    override val entries: Set<Map.Entry<Any?, Any?>>
        get() = original.entries

    override fun containsKey(key: Any?): Boolean = isOwnAgentId(valueOf(key)) || original.containsKey(key)

    override fun get(key: Any?): Any? = if (isOwnAgentId(valueOf(key))) claude else original[key]

    companion object {
        private const val DYNAMIC_PREFIX = "acp.dynamic."

        /** Full id of an agent this plugin writes, when Air keeps the acp.json name as is. */
        private const val OWN_RAW_PREFIX = "acp." + AcpJsonSync.NAME_PREFIX

        /** Full id of an agent this plugin writes, when Air sanitizes the acp.json name. */
        private const val OWN_SANITIZED_PREFIX = "acp.claude-code-"

        /** True when [agentId] is Air's id ("acp.dynamic." + hex of the UTF-8 full id) of an agent this plugin writes. */
        fun isOwnAgentId(agentId: String?): Boolean {
            if (agentId == null || !agentId.startsWith(DYNAMIC_PREFIX)) return false
            val fullId = decodeHex(agentId.substring(DYNAMIC_PREFIX.length)) ?: return false
            return fullId.startsWith(OWN_RAW_PREFIX) || fullId.startsWith(OWN_SANITIZED_PREFIX)
        }

        /** Decodes hex of UTF-8 bytes; null when [hex] is empty, odd-length or not hex. */
        fun decodeHex(hex: String): String? {
            if (hex.isEmpty() || hex.length % 2 != 0) return null
            val bytes = ByteArray(hex.length / 2)
            for (i in bytes.indices) {
                val high = Character.digit(hex[2 * i], 16)
                val low = Character.digit(hex[2 * i + 1], 16)
                if (high < 0 || low < 0) return null
                bytes[i] = ((high shl 4) or low).toByte()
            }
            return String(bytes, Charsets.UTF_8)
        }
    }
}
