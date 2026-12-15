package br.com.ksfreitas.ccagentsseatsforair.startup

import br.com.ksfreitas.ccagentsseatsforair.CcAgentsSeatsForAirEnvironment
import br.com.ksfreitas.ccagentsseatsforair.icons.ClaudeIconPatch
import com.intellij.ide.plugins.DynamicPluginListener
import com.intellij.ide.plugins.IdeaPluginDescriptor

/** Puts Air's icon map back before this plugin is unloaded or updated without a restart. */
class ClaudeIconPluginListener : DynamicPluginListener {
    override fun beforePluginUnload(pluginDescriptor: IdeaPluginDescriptor, isUpdate: Boolean) {
        if (pluginDescriptor.pluginId.idString == CcAgentsSeatsForAirEnvironment.PLUGIN_ID) ClaudeIconPatch.restore()
    }
}
