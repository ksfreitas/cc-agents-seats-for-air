package br.com.ksfreitas.ccagentsseatsforair.usage

import br.com.ksfreitas.ccagentsseatsforair.air.AirChatTab
import br.com.ksfreitas.ccagentsseatsforair.catalog.CatalogComposer

/**
 * Finds the account (profile id) that an Air chat tab runs on. Pure: no file IO and no IDE API.
 *
 * Internal because [AirChatTab] is internal: a public function here would expose it.
 */
internal object ChatAccountResolver {
    /** Prefix of an agent id that Air publishes in hex: this prefix, then the UTF-8 bytes of the real id in hex. */
    private const val DYNAMIC_PREFIX = "acp.dynamic."

    /** The hex digits, in both cases. */
    private const val HEX_DIGITS = "0123456789abcdefABCDEF"

    /**
     * Agent id (as the catalog publishes it) -> profile id, for [profileIds] in the given order. The ids are
     * made with [CatalogComposer.agentId] and one shared set of taken ids, so collision suffixes match the catalog.
     */
    fun agentProfiles(profileIds: List<String>): Map<String, String> {
        val taken = mutableSetOf<String>()
        val agentProfiles = LinkedHashMap<String, String>()
        for (profileId in profileIds) {
            agentProfiles[CatalogComposer.agentId(profileId, taken)] = profileId
        }
        return agentProfiles
    }

    /**
     * The agent id that [raw] stands for. Air may publish a catalog agent as `acp.dynamic.<hex>`, where `<hex>` is
     * the UTF-8 bytes of the real id in lowercase hex: `acp.dynamic.6163...` stands for
     * `acp.registry.cc-agents-seats-work`. That form is decoded to the real id. [raw] is returned unchanged when it is
     * not that form: no prefix, an empty rest, an odd length, or a character that is not a hex digit. It never throws.
     */
    internal fun decodeDynamicAgentId(raw: String): String {
        if (!raw.startsWith(DYNAMIC_PREFIX)) return raw
        val hex = raw.substring(DYNAMIC_PREFIX.length)
        if (hex.isEmpty() || hex.length % 2 != 0 || hex.any { it !in HEX_DIGITS }) return raw
        return hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray().toString(Charsets.UTF_8)
    }

    /**
     * The plugin agent id inside [raw], after [decodeDynamicAgentId]: the text from the first
     * [CatalogComposer.ID_PREFIX] on. For example `acp.registry.cc-agents-seats-work` gives `cc-agents-seats-work`,
     * and so does `acp.dynamic.` followed by the hex of that id. The decoded id is returned as it is when it has no
     * such prefix.
     */
    fun normalizeAgentId(raw: String): String {
        val id = decodeDynamicAgentId(raw)
        val start = id.indexOf(CatalogComposer.ID_PREFIX)
        return if (start < 0) id else id.substring(start)
    }

    /**
     * True when the chat tab is, or may be, a chat of this plugin, so that a failure to match it to an account is worth
     * a warning. A tab without an agent id cannot be told apart, so it counts as this plugin's. An agent id that
     * contains [CatalogComposer.ID_PREFIX] is this plugin's, with or without the registry prefix. An agent id in the
     * `acp.dynamic.<hex>` form that Air uses is decoded first (see [decodeDynamicAgentId]). Any other agent, for
     * example `acp.registry.claude-acp`, is not, and its chat is not a problem when it has no account.
     */
    fun isPluginChat(tab: AirChatTab): Boolean {
        val agentId = tab.agentId ?: return true
        return decodeDynamicAgentId(agentId).contains(CatalogComposer.ID_PREFIX)
    }

    /**
     * Profile id of the account the chat tab runs on, or null when it cannot be told. The accounts of the tab's session
     * come from [switchedAccountsOf] in order (the pending account, then the account in use), and the first one that is
     * one of the [agentProfiles] values wins. An account that no profile lists is skipped, so a pending account whose
     * profile was removed falls back to the account in use. When no candidate is known, or the tab has no session, the
     * agent of the tab decides, through [agentProfiles].
     */
    fun profileOf(
        tab: AirChatTab,
        switchedAccountsOf: (String) -> List<String>,
        agentProfiles: Map<String, String>,
    ): String? {
        val sessionId = tab.sessionId
        if (sessionId != null) {
            switchedAccountsOf(sessionId).firstOrNull { it in agentProfiles.values }?.let { return it }
        }
        val agentId = tab.agentId ?: return null
        return agentProfiles[normalizeAgentId(agentId)]
    }
}
