package br.com.ksfreitas.ccagentsseatsforair.icons

import br.com.ksfreitas.ccagentsseatsforair.air.AirPromptInput
import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import br.com.ksfreitas.ccagentsseatsforair.usage.ChatAccountResolver
import com.intellij.ide.FileIconPatcher
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import javax.swing.Icon

/**
 * Paints the mascot of a plugin chat tab in the color of the account the chat runs on. The patcher runs on the icon Air
 * already produced, so Air's own overlays, such as its activity dot, are kept. Every other file, and every chat of
 * another agent, keeps its icon.
 *
 * It runs on the EDT, so it only reads memory: [AccountColorIndex] is filled by [ChatTabIconRefresher]. It never throws;
 * any failure returns the base icon.
 */
class ChatTabIconPatcher : FileIconPatcher {
    override fun patchIcon(baseIcon: Icon, file: VirtualFile, flags: Int, project: Project?): Icon =
        try {
            val color = colorOf(file)
            if (color == null) baseIcon else MascotIcons.recolor(baseIcon, color)
        } catch (_: Exception) {
            baseIcon
        }

    /**
     * The color of the plugin chat [file], or null when [file] is not a plugin chat or its account is not known. The
     * file's own color, computed by its project's refresh, comes first, but only for the agent it was computed for. It
     * covers a new-chat tab whose session id only the catalog knows, and it is ignored once the tab switched agent.
     * Otherwise the tab's agent id and session id decide.
     */
    private fun colorOf(file: VirtualFile): MascotColor? {
        val tab = AirPromptInput.chatTabOf(file) ?: return null
        if (!ChatAccountResolver.isPluginChat(tab)) return null
        val index = AccountColorIndex.getInstance()
        return AccountColorIndex.cachedColor(index.colorOfFile(file), tab.agentId)
            ?: index.colorOf(tab.agentId, tab.sessionId)
    }
}
