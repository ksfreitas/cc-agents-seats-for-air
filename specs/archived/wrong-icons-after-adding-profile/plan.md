# Bug: Ícones errados nas conversas e nas abas depois de cadastrar um perfil

## Bug Description

Ao cadastrar um perfil (Settings > AI > Air > CC Agents Seats for Air > Adicionar), o Air relê o `~/.jetbrains/acp.json` na hora e o novo agente "Claude Code · <nome>" aparece sem reiniciar. Mas as conversas (linhas da lista de sessões) e as abas de thread do editor mostram o ícone genérico do Air (`AllIcons.Toolwindows.ToolWindowMessages`) em vez do ícone do Claude. O mesmo vale para os agentes que já existiam. Depois de reiniciar o IntelliJ, todos aparecem com o ícone do Claude.

- **Esperado:** com a opção "Show the Claude icon for these agents (experimental)" ligada (padrão), todo agente do plugin, inclusive o recém-cadastrado, mostra o ícone do Claude nas conversas, nas abas e no seletor, sem reiniciar.
- **Atual:** o ícone genérico aparece até o próximo reinício.

Evidência (`~/Library/Logs/JetBrains/IntelliJIdea2026.3/idea.1.log` e `idea.log`, 2026-12-15):

| Hora | Evento |
|---|---|
| 09:52:28–09:52:30 | `DynamicPlugins` carrega o plugin 0.1.14 **sem reiniciar** (`load plugin 'CC Agents Seats for Air'`, `beforePluginLoaded`). |
| 09:53:42 | `ACP catalog generation changed: entries=45` (primeiro perfil cadastrado, relido ao vivo). |
| 09:55:34 | `ACP catalog generation changed: entries=46` (segundo perfil). |
| 09:52–09:56 | **Nenhuma** linha `Claude icon: applied=...` na sessão. O patch não rodou. |
| 09:56:19 | IDE reiniciada: `ClaudeIconPatch - Claude icon: applied=true`. Os ícones ficam corretos. |

## Problem Statement

O patch do ícone (`ClaudeIconPatch.apply()`) só roda em `AppLifecycleListener.appFrameCreated` (`startup/ClaudeIconAppListener.kt:9-11`) e no Apply da tela de Settings com a opção ligada (`settings/CcAgentsSeatsForAirConfigurable.kt:162-175`). A plataforma não chama `appFrameCreated` para um plugin carregado dinamicamente (instalado, atualizado ou habilitado sem reiniciar), porque o frame já existe. Nessa sessão, o mapa privado de ícones do Air continua o original. Cada descriptor que o Air monta depois, por exemplo quando o `acp.json` muda ao cadastrar um perfil, recebe o ícone genérico, até o reinício.

Também não há o caminho inverso. Ao descarregar ou atualizar o plugin, o campo estático do Air continua apontando para o `ClaudeIconMap` da versão antiga, preso ao classloader descarregado.

## Solution Statement

Amarrar o patch ao ciclo de vida dinâmico do plugin, sem mudar a lógica do mapa:

1. **Carga dinâmica:** chamar `ClaudeIconPatch.apply()` (idempotente, guardado por `applied`) também no `ProjectActivity` do plugin (`CcAgentsSeatsForAirStartup`), antes do guard `ran`. A plataforma executa os `postStartupActivity` de um plugin carregado dinamicamente nos projetos já abertos, então o patch passa a rodar logo após instalar ou atualizar sem reinício. O `appFrameCreated` continua cobrindo a partida normal, antes de o Air montar a lista.
2. **Descarga dinâmica:** um `DynamicPluginListener` (API pública `com.intellij.ide.plugins.DynamicPluginListener`) chama um novo `ClaudeIconPatch.restore()` em `beforePluginUnload` do próprio plugin. O `restore()` devolve ao campo estático o mapa original (`ClaudeIconMap.original`), limpa o cache de descriptors e zera `applied`, para que a nova versão aplique o patch do zero sobre o mapa original do Air.
3. **Cache sob a trava do Air:** como o `apply()` passa a rodar com o Air já ativo, e não só no início, `clearDescriptorCache` deve limpar `catalogDescriptors` dentro de `synchronized(cacheLock)` do contributor, o mesmo lock que o Air usa em `buildAgentDescriptors` e `catalogDescriptorFor` (checado por `Thread.holdsLock(cacheLock)` no bytecode). Se o campo `cacheLock` não existir, limpa como hoje.

## Steps to Reproduce

1. Rode `./gradlew buildPlugin` (gera `build/distributions/cc-agents-seats-for-air-0.1.14.zip` e `updatePlugins.xml`).
2. Em um IntelliJ 2026.3 com o Air aberto e um projeto aberto, instale ou atualize o plugin **sem reiniciar** (Settings > Plugins > Install Plugin from Disk, ou atualização pelo repositório `updatePlugins.xml`).
3. Confira que o patch não rodou: `grep "Claude icon" ~/Library/Logs/JetBrains/IntelliJIdea2026.3/idea.log | tail -3` não mostra nenhuma linha posterior à instalação.
4. Em Settings > AI > Air > CC Agents Seats for Air, cadastre um perfil (ex.: "Teste") e feche sem clicar em Apply. Clicar em Apply roda `applyClaudeIcon()` e mascara o bug.
5. No log aparece `ACP catalog generation changed: entries=N+1`. Na janela de threads do Air, o agente "Claude Code · Teste", as conversas e as abas de thread mostram o ícone genérico.
6. Reinicie o IntelliJ: `Claude icon: applied=true` aparece no log e os ícones passam a ser do Claude.

## Root Cause Analysis

Fluxo do Air, conferido no bytecode de `intellij.air.backend.session.acp.jar` (Air 263.8311.230):

- `BaseAcpCatalogAgentDescriptor.<init>` lê `AcpCatalogAgentDescriptorKt.ACP_CATALOG_ICONS` **no momento da construção**: `map.get(AgentId.box(agentId)) ?: AllIcons.Toolwindows.ToolWindowMessages` e `containsKey` → `AgentIconKind.OWN` ou `STAND_IN`. O ícone fica gravado em `presentation`, que alimenta as linhas de conversa e as abas de thread.
- `AcpAgentCatalogContributor.catalogDescriptorFor(key)` guarda os descriptors em `catalogDescriptors: HashMap<AcpCatalogDescriptorKey, AgentDescriptor>` sob `cacheLock`. Quando o `acp.json` muda (`ACP catalog generation changed`), as chaves novas (perfil novo, ou entrada alterada) geram descriptors novos, que leem o mapa nesse instante.
- O `ClaudeIconMap` (`icons/ClaudeIconMap.kt`) decide pelo id (`acp.dynamic.` + hex de `acp.claude-code-…`), então um perfil novo já seria coberto **se o mapa estivesse no lugar**. Não há falha de lógica no mapa.

Por que o mapa não estava no lugar: o único gatilho de partida é `ClaudeIconAppListener.appFrameCreated` (`startup/ClaudeIconAppListener.kt:9-11`, registrado em `plugin.xml:35-37`). Em carga dinâmica esse evento não ocorre, e nenhum outro ponto chama `apply()`. `ProfileOperations.add` → `syncAgents()` só grava o `acp.json` (`profiles/ProfileOperations.kt:47-52`, `acp/AcpJsonSync.kt:52-89`). Resultado: na sessão em que o plugin foi instalado ou atualizado sem reinício, todo descriptor montado depois do cadastro sai com o ícone genérico. O reinício "conserta" porque aí `appFrameCreated` roda antes de o Air montar o catálogo. O log de 2026-12-15 reproduz exatamente essa sequência.

Lado da descarga: `writeStatic` (`icons/ClaudeIconPatch.kt:86-93`) troca um campo `static final` do Air e nada o restaura. Depois de uma atualização dinâmica, o campo guarda o `ClaudeIconMap` da versão antiga (outro classloader). O novo `apply()` o trataria como "original" (`original !is ClaudeIconMap` compara a classe do novo loader) e o embrulharia de novo, deixando o classloader antigo preso.

## Relevant Files

- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/startup/CcAgentsSeatsForAirStartup.kt`: o `ProjectActivity`, que roda também na carga dinâmica. Ganha a chamada ao patch antes do guard `ran` (linha 20).
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/icons/ClaudeIconPatch.kt`: ganha `restore()`, e `clearDescriptorCache` (linhas 96-103) passa a usar o `cacheLock` do Air.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/icons/ClaudeIconMap.kt`: expõe `original` (hoje `private val`, linha 11) para o `restore()`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/startup/ClaudeIconAppListener.kt`: só referência. Continua como gatilho da partida normal e não muda.
- `src/main/resources/META-INF/plugin.xml`: registra o novo listener em `<applicationListeners>` (linhas 35-37).
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/icons/ClaudeIconMapTest.kt`: teste de regressão de `original`.
- `README.md` (linhas 120 e 294): diz que o patch roda "ao iniciar a IDE". Passa a citar também a instalação ou atualização sem reinício.
- `CHANGELOG.md`: entrada em `[Unreleased]` > `### Fixed`.

### New Files

- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/startup/ClaudeIconPluginListener.kt`: `DynamicPluginListener` que restaura o mapa do Air antes de o próprio plugin ser descarregado.

## Step by Step Tasks

Pela regra global do usuário, as edições são feitas por agentes Haiku com briefing mecânico, e o orquestrador verifica. Convenções do `AGENTS.md`: Kotlin, comentários em inglês, nenhuma API `@ApiStatus.Internal`, nenhuma string visível nova (se surgir, nos dois bundles). Não tocar em `ClaudeIconMap.isOwnAgentId`/`decodeHex`, em `AcpJsonSync` nem em `ProfileOperations`.

### [x] 1. Expor o mapa original em `ClaudeIconMap`

- `icons/ClaudeIconMap.kt:11`: de `private val original: Map<*, *>,` para `val original: Map<*, *>,`.
- KDoc da classe: acrescentar que [original] é o mapa do Air, mantido para que `ClaudeIconPatch.restore` o devolva.

### [x] 2. `ClaudeIconPatch`: `restore()` e limpeza sob `cacheLock`

- Constante nova: `private const val DESCRIPTOR_CACHE_LOCK_FIELD = "cacheLock"`.
- `clearDescriptorCache(contributor)`: ler o campo `cacheLock` do contributor (reflexão, `isAccessible = true`). Se existir, fazer `synchronized(lock) { cache.clear() }`. Se faltar o campo (`NoSuchFieldException`), limpar sem lock, como hoje. Manter o `catch (ReflectiveOperationException)` com o `LOG.info` atual.
- Novo método, logo depois de `apply()`:

  ```kotlin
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
      } catch (e: ReflectiveOperationException) { LOG.warn("Claude icon: could not restore Air's icon map", e) }
      catch (e: RuntimeException) { LOG.warn("Claude icon: could not restore Air's icon map", e) }
      catch (e: LinkageError) { LOG.warn("Claude icon: could not restore Air's icon map", e) }
  }
  ```
- Atualizar o KDoc do objeto: o patch roda na partida, na carga dinâmica e no Apply da tela, e é desfeito na descarga do plugin.

### [x] 3. Aplicar o patch na carga dinâmica (`CcAgentsSeatsForAirStartup`)

- Em `execute(project)`, **antes** de `if (!ran.compareAndSet(false, true)) return` (linha 20), inserir:

  ```kotlin
  // appFrameCreated never fires for a plugin loaded without a restart, so the icon patch also runs here (it is idempotent).
  if (ClaudeIconSetting.enabled) ClaudeIconPatch.apply()
  ```
- Imports: `br.com.ksfreitas.ccagentsseatsforair.icons.ClaudeIconPatch` e `br.com.ksfreitas.ccagentsseatsforair.icons.ClaudeIconSetting`.
- Ajustar o KDoc da classe para mencionar o patch.

### [x] 4. Restaurar na descarga (`ClaudeIconPluginListener`)

- Novo arquivo `startup/ClaudeIconPluginListener.kt`:

  ```kotlin
  package br.com.ksfreitas.ccagentsseatsforair.startup

  import br.com.ksfreitas.ccagentsseatsforair.icons.ClaudeIconPatch
  import com.intellij.ide.plugins.DynamicPluginListener
  import com.intellij.ide.plugins.IdeaPluginDescriptor

  /** Puts Air's icon map back before this plugin is unloaded or updated without a restart. */
  class ClaudeIconPluginListener : DynamicPluginListener {
      override fun beforePluginUnload(pluginDescriptor: IdeaPluginDescriptor, isUpdate: Boolean) {
          if (pluginDescriptor.pluginId.idString == PLUGIN_ID) ClaudeIconPatch.restore()
      }

      private companion object {
          const val PLUGIN_ID = "br.com.ksfreitas.ccagentsseatsforair"
      }
  }
  ```
  Antes de criar a constante, procurar uma já existente com o id do plugin (`grep -rn '"br.com.ksfreitas.ccagentsseatsforair"' src/main`) e reutilizá-la se houver.
- `plugin.xml`, dentro de `<applicationListeners>`, depois do listener atual:
  `<listener class="br.com.ksfreitas.ccagentsseatsforair.startup.ClaudeIconPluginListener" topic="com.intellij.ide.plugins.DynamicPluginListener"/>`

### [x] 5. Teste de regressão

- `ClaudeIconMapTest.kt`: novo teste `originalMapIsKeptForRestore`. Monta `ClaudeIconMap(original, claudeIcon) { it as? String }` e verifica `assertSame(original, map.original)`. É a garantia de que o `restore()` devolve ao Air exatamente o mapa recebido. O resto do `ClaudeIconPatch` depende de classes internas do Air e não é testável em unidade. A regressão do fluxo completo é a verificação manual da seção Validation Commands.

### [x] 6. Documentação

- `README.md:120` (EN): trocar "replaces a private icon map in JetBrains Air at IDE start" por "replaces a private icon map in JetBrains Air at IDE start, and also right after the plugin is installed or updated without a restart".
- `README.md:294` (pt-BR): trocar "substitui, ao iniciar a IDE, um mapa privado" por "substitui, ao iniciar a IDE e logo após o plugin ser instalado ou atualizado sem reiniciar, um mapa privado".
- `CHANGELOG.md`, em `## [Unreleased]`: criar `### Fixed` (se não existir) com: "- The Claude icon now also applies when the plugin is installed, updated or enabled without restarting the IDE, so new and existing agents no longer show the generic icon in conversations and thread tabs until a restart."

### 7. Rodar as Validation Commands

Rodar todos os comandos abaixo, incluir a reprodução antes e depois, e revisar o diff.

## Validation Commands

```bash
# Unit tests (includes the new ClaudeIconMapTest case and BundleKeysInCodeTest/BundleParityTest)
./gradlew test --tests '*ClaudeIconMapTest*'
./gradlew test

# Build the zip that is installed dynamically
./gradlew buildPlugin

# Confirm the new listener is registered and no internal API slipped in
grep -n "ClaudeIconPluginListener" src/main/resources/META-INF/plugin.xml
```

Reprodução manual, antes (na branch atual, para confirmar o bug) e depois (com a correção):

1. Com o IntelliJ aberto, com o Air e um projeto abertos, instale o `.zip` de `build/distributions/` **sem reiniciar**.
2. `grep "Claude icon" ~/Library/Logs/JetBrains/IntelliJIdea2026.3/idea.log | tail -3`
   - antes: nenhuma linha nova;
   - depois: `Claude icon: applied=true` segundos após a instalação.
3. Cadastre um perfil em Settings > AI > Air > CC Agents Seats for Air e feche **sem** Apply. Aguarde `ACP catalog generation changed: entries=N+1` no log.
   - antes: o novo agente, as conversas e as abas mostram o ícone genérico;
   - depois: mostram o ícone do Claude.
4. Atualize de novo o plugin sem reiniciar (gere outra build com `pluginVersion` incrementada, ou reinstale). O log deve mostrar `Claude icon: restored` e, em seguida, `Claude icon: applied=true`, sem `could not` entre as duas linhas.
5. Remova o perfil de teste.

Por fim, rode `/codeadvisor-dev:fix-idea-diagnostics` nos arquivos alterados.

## Notes

- **Limite do Air, fora do escopo:** `AcpAgentCatalogContributor.buildFallbackAgentDescriptors` cria descriptors de fallback (`acpCatalogFallbackDescriptor`) com `ToolWindowMessages` fixo, sem consultar `ACP_CATALOG_ICONS`. Conversas de um agente que saiu do catálogo, como um perfil renomeado ou removido, continuam com o ícone genérico. Não dá para corrigir pelo mapa.
- **Snapshots em cache:** o `apply()` limpa só `catalogDescriptors`. O contributor também guarda `lastSnapshot`, `lastDeclaredSnapshot` e `lastBridgedSnapshot`. Logo após uma carga dinâmica, linhas já desenhadas podem manter o ícone genérico até a próxima mudança de catálogo, por exemplo o próprio cadastro de perfil. Mexer nesses campos ampliaria a dependência em internals do Air, então fica de fora.
- **Documentação desatualizada, fora do escopo:** README (linha 61), `specs/claude-chat-multi-account/*` e a notificação `notification.agentsUpdated.content` dizem que o Air só lista agentes novos depois de reiniciar. O log de 2026-12-15 mostra o Air relendo o `acp.json` ao vivo (`entries=45`, `entries=46`). Vale um chore separado.
- **Por que `ProjectActivity` e não `DynamicPluginListener.pluginLoaded`:** a plataforma garante a execução dos `postStartupActivity` de um plugin carregado dinamicamente nos projetos abertos. Já a entrega de `pluginLoaded` ao listener do próprio plugin recém-registrado não é garantida. Sem projeto aberto (tela de boas-vindas), o patch roda ao abrir o primeiro projeto, ou no Apply da tela de Settings.
- **AGENTS.md:** o patch segue como a exceção registrada (reflexão em internals do Air, silencioso em caso de falha, a remover antes de publicar no Marketplace). `DynamicPluginListener` e `IdeaPluginDescriptor` são API pública da plataforma.
- **Nenhuma dependência nova.**

## Implementation Status (2026-12-15)

- Tarefas 1 a 6 aplicadas como planejado, sem desvios. A única adaptação foi reutilizar a constante existente `CcAgentsSeatsForAirEnvironment.PLUGIN_ID` no listener, em vez de criar uma nova.
- Verificado: `./gradlew :test` (64 testes, 0 falhas, 2 ignorados, incluindo `originalMapIsKeptForRestore`) e `./gradlew buildPlugin`, ambos sem avisos do Kotlin. O build precisa de JDK 25; nesta máquina foi usado o JBR do IntelliJ (`JAVA_HOME` e `-Porg.gradle.java.installations.paths` apontando para `/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home`).
- Pendente na tarefa 7: a reprodução manual no IntelliJ (instalar sem reiniciar e ver `Claude icon: applied=true` e `Claude icon: restored` no log) e o `/codeadvisor-dev:fix-idea-diagnostics`. Esse último não foi rodado porque o working tree também tem alterações de outra sessão em `bridge/`, que o comando também teria corrigido.
