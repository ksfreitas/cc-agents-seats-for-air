# Baseline do verifyPlugin (2026-12-15)

## Antes (main + build.gradle.kts novo, versão 0.1.21)

| Achado | API | Onde |
|---|---|---|
| Depreciada | DynamicPluginListener.checkUnloadPlugin | ClaudeIconPluginListener (removido na fase 2) |
| Depreciada | StatusBarWidget.getPresentation(PlatformType) | UsageStatusBarWidget (bridge gerada pelo Kotlin; tratado com jvmDefault = NO_COMPATIBILITY) |
| Experimental | DynamicPluginListener.pluginsLoaded() e beforePluginsLoaded() | ClaudeIconPluginListener (removido) |
| Interna | PluginManagerCore.getPlugin(PluginId) | CcAgentsSeatsForAirEnvironment.bridgeJar() (trocado por PluginManager.getPluginByClass) |

Nas IDEs 2026.2.6 (262.13037.15) e 2026.3 EAP (263.9005.22) o veredito foi o mesmo: compatível, sem problemas críticos. Os dois problemas críticos da 0.1.20 (DynamicPluginListener.beforePluginsUnloaded() e pluginsUnloaded() sem parâmetros) não aparecem num build contra a plataforma 2026.2.5; vinham de compilar contra uma IDE local mais nova. A trava de -Prelease no build.gradle.kts impede isso.

APIs que o plano listava como candidatas e o verificador não apontou (Application.restart, executeOnPooledThread, Consumer, TextPresentation, createWidget): ficam como estão.

## Depois

`.\gradlew.bat test verifyPlugin` em 2026-12-15, depois da fase 2: IU-262.13037.15 e IU-263.9005.22, ambas 'Compatible' sem nenhum uso de API depreciada, experimental ou interna. Correções: remoção do `ClaudeIconPatch` e dos listeners; `jvmDefault = NO_COMPATIBILITY`; `PathManager.getJarPathForClass` no lugar de `PluginManagerCore.getPlugin` (o substituto óbvio, `PluginManager.getPluginByClass`, também é `@ApiStatus.Internal`).
