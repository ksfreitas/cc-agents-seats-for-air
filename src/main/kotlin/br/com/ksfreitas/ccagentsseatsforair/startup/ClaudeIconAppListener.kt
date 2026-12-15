package br.com.ksfreitas.ccagentsseatsforair.startup

import br.com.ksfreitas.ccagentsseatsforair.icons.ClaudeIconPatch
import br.com.ksfreitas.ccagentsseatsforair.icons.ClaudeIconSetting
import com.intellij.ide.AppLifecycleListener

/** Applies the opt-in Claude icon patch as soon as the IDE frame exists, before Air builds its agent list. */
class ClaudeIconAppListener : AppLifecycleListener {
    override fun appFrameCreated(commandLineArgs: List<String>) {
        if (ClaudeIconSetting.enabled) ClaudeIconPatch.apply()
    }
}
