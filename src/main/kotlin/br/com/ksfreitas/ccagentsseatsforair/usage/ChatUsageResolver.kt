package br.com.ksfreitas.ccagentsseatsforair.usage

import br.com.ksfreitas.ccagentsseatsforair.air.AirChatTab
import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import br.com.ksfreitas.ccagentsseatsforair.shared.UsageSnapshot

/** What the usage widget does for the selected chat: it hides, or it shows the usage of the chat's account. */
internal sealed interface ChatUsage {
    /** The widget hides; [warn] asks for the one-time warning (a chat of this plugin that matches no account). */
    data class Hidden(val warn: Boolean) : ChatUsage

    /**
     * The widget shows [snapshot] (null: no usage yet) under [accountName], with the mascot in [color], the icon color
     * of the account the chat resolves to.
     */
    data class Shown(val snapshot: UsageSnapshot?, val accountName: String, val color: MascotColor) : ChatUsage
}

/**
 * Decides what the usage widget shows for the selected chat. Pure: the account is found through [ChatAccountResolver],
 * and the reads are passed in as functions, so no file IO and no IDE API are used here.
 *
 * Internal because [AirChatTab] is internal: a public function here would expose it.
 */
internal object ChatUsageResolver {
    /**
     * [tab] is the selected chat, or null when the selected editor is not a chat. [profiles] are the profiles of the
     * plugin, [switchedAccountsOf] reads the accounts a chat was switched to (see [ChatAccountResolver.profileOf]), and
     * [usageOf] reads the usage of one profile id. Only the usage of the resolved account is read, and nothing is read
     * for a hidden widget. A shown result carries the name and the icon color of the resolved account (orange when that
     * profile is not in [profiles]).
     */
    fun resolve(
        tab: AirChatTab?,
        profiles: List<Profile>,
        switchedAccountsOf: (String) -> List<String>,
        usageOf: (String) -> UsageSnapshot?,
    ): ChatUsage {
        if (tab == null) return ChatUsage.Hidden(warn = false)
        val agentProfiles = ChatAccountResolver.agentProfiles(profiles.map { it.id })
        val profileId = ChatAccountResolver.profileOf(tab, switchedAccountsOf, agentProfiles)
            ?: return ChatUsage.Hidden(warn = ChatAccountResolver.isPluginChat(tab))
        val profile = profiles.firstOrNull { it.id == profileId }
        val accountName = profile?.name ?: profileId
        return ChatUsage.Shown(usageOf(profileId), accountName, profile?.iconColor ?: MascotColor.ORANGE)
    }
}
