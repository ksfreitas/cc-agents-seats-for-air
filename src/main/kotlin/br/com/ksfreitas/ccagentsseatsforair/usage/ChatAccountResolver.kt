package br.com.ksfreitas.ccagentsseatsforair.usage

import br.com.ksfreitas.ccagentsseatsforair.air.AirChatTab
import br.com.ksfreitas.ccagentsseatsforair.catalog.CatalogComposer

/**
 * Finds the account (profile id) that an Air chat tab runs on. Pure: no file IO and no IDE API.
 *
 * Internal because [AirChatTab] is internal: a public function here would expose it.
 */
internal object ChatAccountResolver {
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
     * The plugin agent id inside [raw]: the text from the first [CatalogComposer.ID_PREFIX] on, for example
     * `acp.registry.cc-agents-seats-work` gives `cc-agents-seats-work`. [raw] is returned as it is when it has
     * no such prefix.
     */
    fun normalizeAgentId(raw: String): String {
        val start = raw.indexOf(CatalogComposer.ID_PREFIX)
        return if (start < 0) raw else raw.substring(start)
    }

    /**
     * True when the chat tab is, or may be, a chat of this plugin, so that a failure to match it to an account is worth
     * a warning. A tab without an agent id cannot be told apart, so it counts as this plugin's. An agent id that
     * contains [CatalogComposer.ID_PREFIX] is this plugin's, with or without the registry prefix. Any other agent, for
     * example `acp.registry.claude-acp`, is not, and its chat is not a problem when it has no account.
     */
    fun isPluginChat(tab: AirChatTab): Boolean {
        val agentId = tab.agentId ?: return true
        return agentId.contains(CatalogComposer.ID_PREFIX)
    }

    /**
     * Profile id of the account the chat tab runs on, or null when it cannot be told. A switched account of the
     * tab's session wins, but only when it is one of the [agentProfiles] values: a switch to an account that no
     * profile lists is ignored. Otherwise the agent of the tab decides, through [agentProfiles].
     */
    fun profileOf(
        tab: AirChatTab,
        switchedAccountOf: (String) -> String?,
        agentProfiles: Map<String, String>,
    ): String? {
        val sessionId = tab.sessionId
        if (sessionId != null) {
            switchedAccountOf(sessionId)?.takeIf { it in agentProfiles.values }?.let { return it }
        }
        val agentId = tab.agentId ?: return null
        return agentProfiles[normalizeAgentId(agentId)]
    }
}
