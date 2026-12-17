# Bug: Agente sem ícone que não sai do seletor, e o catálogo como único método de registro

## Bug Description

No seletor de agentes do Air aparecem três itens: **Claude Code · Codebit** com o ícone genérico, **Claude Code · Codebit** com o ícone do plugin e **Claude Code · Personal** com o ícone do plugin. O primeiro não some, e o usuário não tem como removê-lo.

Ele é o agente "legado" do `~/.jetbrains/acp.json`, gravado pelo plugin (ADR-015/016):

```json
"Claude Code · Codebit": { "args": [..., "--profile", "default", "--locale", "en", "--legacy"] }
```

e o `~/.cc-agents-seats-for-air/state.json` guarda a janela de 14 dias que o mantém (`legacyAgents.until = 2026-12-30T21:31:12Z`, perfis `default` e `personal-3d5a`). A conta Personal foi recriada hoje (`personal-f1f6`), por isso não tem mais agente legado; a Codebit continua.

Além disso, o dono pede que a opção **Show the accounts as connectors in Air** (Settings) deixe de existir: o catálogo local passa a ser o único método, e o `acp.json` deixa de ser fallback.

- **Esperado:** o seletor mostra só os agentes do catálogo (um por conta, com o ícone do plugin); Settings não tem a caixa do modo catálogo; o plugin nunca grava contas no `acp.json`.
- **Atual:** o agente legado fica até 2026-12-30 sem como sair; a caixa existe e, desligada ou quando o catálogo falha, as contas vão para o `acp.json`.

## Problem Statement

O plugin mantém dois métodos de registro (catálogo e `acp.json`) e um terceiro mecanismo transitório (agentes legados com janela de 14 dias) que escreve no `acp.json` mesmo com o catálogo ativo. O usuário não controla esse mecanismo e quer um único método.

## Solution Statement

1. **Catálogo sempre ligado.** Remover `CatalogSetting`, a caixa e o gate `deps.enabled()` do motor. A chave do IDE `cc-agents-seats-for-air.catalogMode` é apagada na partida.
2. **Sem fallback para o `acp.json`.** Quando o catálogo não inicia, o motor entra em `CatalogState.Failed(reason)` (antes `Fallback`), para o servidor, devolve a chave como hoje, avisa uma vez por sessão e não grava nada no `acp.json`. Os textos passam a dizer que as contas não estão no Air e como tentar de novo (**Refresh Catalog** em Settings, ou o timer de 6 horas). `FallbackReason` vira `FailureReason`.
3. **O `acp.json` vira só limpeza.** `CcAgentsSeatsForAirEnvironment.syncAgents()` sempre chama `clearAcpJson()`, que remove as entradas registradas em `state.json` `acpKeys` (`AcpJsonSync.sync(emptyList())`), mantém as de terceiros e informa o `changed` real. Assim, na primeira partida depois da atualização, o agente legado sai do `acp.json` e o aviso de reinício aparece uma vez (o Air só lê o `acp.json` ao iniciar).
4. **Agentes legados removidos.** Saem `LegacyAgentsPolicy`, `AcpJsonSync.legacyEntries`, `desiredEntries`, `syncForCatalogMode`, `syncAcpJson` e o parâmetro `legacy` de `bridgeArgs`. O `sync` apaga o campo `legacyAgents` do `state.json`.
5. **A bridge mantém o `--legacy`** sem mudança de código, só com o KDoc atualizado. Motivo: na primeira partida depois da atualização, o Air pode ler o `acp.json` antes da limpeza e ainda iniciar o agente legado. Sem o modo, a bridge sairia com código 2 ("Unknown argument") e o Air mostraria erro; com ele, o agente continua só-leitura até o reinício. Remoção numa versão futura.

## Steps to Reproduce

1. Com a 0.1.30 instalada e uma conta que existia antes do modo catálogo, iniciar a IDE.
2. `cat ~/.jetbrains/acp.json`: há `Claude Code · <conta>` com `--legacy`.
3. No Air, abrir o seletor de agentes: aparece `Claude Code · <conta>` com o ícone genérico, além do agente do catálogo.
4. Não há ação em Settings nem no Air que o remova; ele só sai depois de `legacyAgents.until`.
5. Em **Settings > AI > Air > CC Agents Seats for Air** existe a caixa **Show the accounts as connectors in Air**; desligada, as contas voltam para o `acp.json`.

## Root Cause Analysis

- `CcAgentsSeatsForAirEnvironment.clearAcpJson()` (`CcAgentsSeatsForAirEnvironment.kt:98-117`), chamada por `syncAgents()` e por `AgentCatalogEngine.activate()` (`AgentCatalogEngine.kt:238`), pede a `LegacyAgentsPolicy.entriesFor` as entradas legadas e as grava enquanto a janela de 14 dias estiver aberta (`LegacyAgentsPolicy.kt:44-65`, `:111`). A janela foi aberta em 2026-12-16 e vale até 2026-12-30. Nenhuma ação do usuário a fecha; a ADR-016 tirou a opção de propósito.
- O registro duplo vem da ADR-014: `CatalogSetting` (`CatalogSetting.kt`) liga e desliga o modo, `AgentCatalogEngine.enterFallback` (`:285-301`) chama `deps.restoreAcpJson()` → `syncAcpJson()`, e `syncAgents()` escolhe entre `clearAcpJson()` e `syncAcpJson()` pelo estado do catálogo.
- A remoção no `acp.json` é por chave registrada em `state.json` `acpKeys` (`AcpJsonSync.kt:68`, `:105-107`), e a chave legada está registrada (`"acpKeys": ["Claude Code · Codebit"]`). Uma única sincronização vazia a remove.

## Relevant Files

- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/catalog/CatalogSetting.kt`: a preferência; sai.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/catalog/CatalogDeps.kt`: `CatalogState.Fallback`, `FallbackReason`, `enabled()`, `restoreAcpJson()` e `notifyFallback()`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/catalog/AgentCatalogEngine.kt`: gates `deps.enabled()` (`:86`, `:148`), `enterFallback` (`:285-301`), `fallbackNotified` (`:60`) e os KDocs.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/catalog/AgentCatalogService.kt` e `AirRegistryKey.kt` (`:56-57`): KDocs que citam o fallback.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/catalog/CatalogTexts.kt`: `mode()`, `modeComment()`, `statusFallback`, `fallbackReason`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/notifications/CcAgentsSeatsForAirNotifier.kt`: `catalogFallback` (`:125-139`) e `bridgeMissing` (`:55-63`). A partir desta mudança, a falta da bridge é avisada pelo motivo `NO_BRIDGE` do catálogo.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/settings/CcAgentsSeatsForAirConfigurable.kt`: a caixa (`:210-214`), `savedCatalogMode`, `applyCatalogMode` (`:460-481`) e a chamada em `apply()`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/startup/CcAgentsSeatsForAirStartup.kt`: `unsetValue` da chave antiga e o ramo `bridgeMissing` (`:42`).
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/CcAgentsSeatsForAirEnvironment.kt`: `syncAgents`, `clearAcpJson` e `syncAcpJson`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/acp/AcpJsonSync.kt`: `desiredEntries`, `legacyEntries`, `syncForCatalogMode`, `bridgeArgs(legacy)` e o `sync`, que passa a apagar `legacyAgents`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/acp/LegacyAgentsPolicy.kt`: sai.
- `src/main/resources/messages/CcAgentsSeatsForAirBundle.properties` e `_pt_BR`: chaves `settings.catalogMode*`, `settings.catalog.status.off/fallback`, `notification.catalog.fallback.*`, `notification.bridgeMissing.*` e `settings.profiles.comment`.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/acp/AcpAgent.kt` (`:98-102`) e `BridgeArgs.kt` (`:8-11`): KDoc do modo legado transitório.
- Testes: `AgentCatalogServiceTest.kt`, `LinkageFailureTest.kt`, `AcpJsonSyncTest.kt`, `LegacyAgentsPolicyTest.kt` (sai) e `CatalogComposerTest.kt:180`.
- Docs: `README.md` (EN e pt-BR), `docs/architecture.md`, `docs/api.md`, `docs/manual-test.md`, `AGENTS.md:25` e `CHANGELOG.md` (`[Unreleased]`). As ADRs ficam para o `/codeadvisor-dev:finalize`.

## Step by Step Tasks

### [x] 1. Motor do catálogo sem preferência e sem fallback

- `CatalogDeps.kt`:
  - `CatalogState.Fallback(reason: FallbackReason)` vira `Failed(reason: FailureReason)`, com o KDoc "The catalog could not start; the accounts are not in Air until a later start works", e `FallbackReason` vira `FailureReason`;
  - o KDoc de `Off` vira "Not running: not started yet, the IDE is closing or the plugin is unloading";
  - removidos `enabled()` e `restoreAcpJson()` (interface e produção), e `notifyFallback` vira `notifyFailed` (produção: `CcAgentsSeatsForAirNotifier.catalogFailed`).
- `AgentCatalogEngine.kt`:
  - sem `if (!deps.enabled()) return` em `start()`, e em `runRefresh` o ramo `else -> runStart(queuedAt)`;
  - `enterFallback` vira `fail(reason)`: mesmo corpo, sem o bloco `restoreAcpJson`;
  - `fallbackNotified` vira `failureNotified`;
  - KDocs: `start` ("From Off or Failed..."), `refresh` (sem "if the preference is on") e `stop` ("acp.json is not touched").
- `AgentCatalogService.kt` e `AirRegistryKey.kt`: KDocs sem "fall back to acp.json".
- Apagar `CatalogSetting.kt`.

### [x] 2. Textos, aviso, Settings e partida

- `CatalogTexts.kt`: remover `mode()` e `modeComment()`; `statusFallback` vira `statusFailed` (chave `settings.catalog.status.failed`) e `fallbackReason` vira `failureReason` (chaves `notification.catalog.failed.*`). O `when` de `status` usa `CatalogState.Failed`.
- Bundles (EN e pt-BR, mesmas chaves):
  - remover `settings.catalogMode`, `settings.catalogMode.comment`, `notification.bridgeMissing.title` e `.content`;
  - renomear `notification.catalog.fallback.*` para `notification.catalog.failed.*` e `settings.catalog.status.fallback` para `settings.catalog.status.failed`;
  - novos textos: o título diz "CC Agents Seats for Air could not add the accounts to Air", e cada motivo diz que as contas não estão no Air e o que fazer (sem "acp.json");
  - `settings.catalog.status.off` diz "Not running: the accounts are not in Air yet.";
  - `settings.profiles.comment` diz "Changes to the account list reach the Air agents at once.".
- `CcAgentsSeatsForAirNotifier.kt`: `catalogFallback` vira `catalogFailed(reason: FailureReason)`, com o mesmo corpo e o título novo; `bridgeMissing` sai.
- `CcAgentsSeatsForAirConfigurable.kt`: remover a linha da caixa, `savedCatalogMode` (declaração e `reset()`), `applyCatalogMode` e a chamada em `apply()`, e os imports órfãos. O KDoc de `scheduleCatalogStatusUpdates` cita só `refreshCatalog`. A linha de status e o **Refresh Catalog** ficam.
- `CcAgentsSeatsForAirStartup.kt`:
  - `PropertiesComponent.getInstance().unsetValue("cc-agents-seats-for-air.catalogMode")`, com o comentário "Removes the setting of the dropped catalog mode option; the catalog is always on.";
  - o `when` mantém só `result?.changed == true -> agentsUpdated(project)`;
  - o comentário do `start()` perde "or the preference is off".

### [x] 3. `acp.json` só como limpeza e fim dos agentes legados

- `CcAgentsSeatsForAirEnvironment.kt`:
  - `syncAgents()`: `val result = clearAcpJson()`; depois, `catalogService()?.takeIf { it.isCatalogMode() }?.refresh(false)`; devolve `result`;
  - `clearAcpJson()`: `syncWith { AcpJsonSync(paths).sync(emptyList()) }`, sem exigir a bridge e sem carregar perfis;
  - remover `syncAcpJson()`; KDocs novos (o plugin registra as contas só pelo catálogo; o `acp.json` só perde as entradas antigas do plugin; o `changed` real gera o aviso de reinício, porque o Air lê o `acp.json` ao iniciar).
- `AcpJsonSync.kt`:
  - remover `desiredEntries`, `legacyEntries`, `syncForCatalogMode` e o parâmetro `legacy` de `bridgeArgs`;
  - no `sync`, o `state.json` grava `JsonObject(old - LEGACY_WINDOW_FIELD + jsonOf(...))`, com `private const val LEGACY_WINDOW_FIELD = "legacyAgents"` e o comentário "Field of the removed legacy agents window (0.1.28 to 0.1.30); dropped on the next sync";
  - KDoc da classe: "Removes the plugin's old agents from acp.json".
- Apagar `LegacyAgentsPolicy.kt` e `LegacyAgentsPolicyTest.kt`.
- Bridge: o KDoc de `AcpAgent.registerLegacy` e o de `BridgeArgs.legacy` dizem que o modo existe só para as entradas `--legacy` gravadas pelas versões 0.1.27 a 0.1.30, que o Air ainda pode iniciar até o reinício seguinte à atualização; o plugin não as grava mais.

### [x] 4. Testes de regressão

- `AcpJsonSyncTest.kt`:
  - os fixtures que usavam `desiredEntries` passam a usar um helper privado no teste, com o mesmo formato;
  - saem os testes de `legacyEntries`, `syncForCatalogMode` e `bridgeArgs(legacy)`;
  - novo teste: com um `acp.json` que tem a entrada legada registrada em `acpKeys` e uma de terceiros, e um `state.json` com `legacyAgents`, o `sync(emptyList())` remove a legada, mantém a de terceiros, informa `changed = true`, deixa `acpKeys = []` e apaga `legacyAgents`;
  - novo teste: um segundo `sync(emptyList())` informa `changed = false`.
- `CatalogComposerTest.kt:180`: compara os args do catálogo com `AcpJsonSync.bridgeArgs(...)` direto.
- `AgentCatalogServiceTest.kt` e `LinkageFailureTest.kt`:
  - fakes sem `enabled`, `restoreAcpJson` e `restoreCalls`; `notifyFallback` vira `notifyFailed`;
  - sai o teste `preference off makes start do nothing`;
  - os testes de fallback viram "falha": estado `Failed(reason)`, um aviso só, e o `acp.json` não é tocado (o fake registra que `clearAcpJson` não foi chamado na falha antes da ativação).

### [x] 5. Documentação

- `README.md`, EN e pt-BR:
  - o catálogo é o único método;
  - quando ele não inicia, as contas não aparecem no Air até um início que funcione (**Refresh Catalog** ou o timer de 6 horas), com o aviso que explica o motivo;
  - remover a caixa, o modo `acp.json`, o fallback, os agentes legados e a nota de Move Up/Down no modo `acp.json`;
  - em Known limitations: as linhas de chats anteriores ao modo catálogo que restarem no Air podem só ser arquivadas;
  - instrução para quem ainda vê o agente sem ícone: reiniciar a IDE uma vez depois da atualização.
- `docs/architecture.md`, `docs/api.md` e `docs/manual-test.md`: mesmos ajustes. No manual, saem os casos A16, A18 e A21 de fallback para `acp.json` e o A22 legado; entram um caso "falha sem fallback" (offline no primeiro início: aviso, nada no `acp.json`, **Refresh Catalog** depois de voltar a rede ativa) e um caso "limpeza" (`acp.json` com a entrada legada → some depois de um reinício).
- `AGENTS.md:25`: "agents are registered only through the local catalog (`catalog/`, see below); the plugin only removes its own old entries from ~/.jetbrains/acp.json".
- `CHANGELOG.md`, `[Unreleased]`:
  - `### Removed`: a opção **Show the accounts as connectors in Air** e o fallback para `acp.json`; os agentes legados sem ícone;
  - `### Changed`: quando o catálogo não inicia, as contas ficam fora do Air até um novo início, com o aviso do motivo.

### [x] 6. Executar os Validation Commands

## Validation Commands

```bash
export JAVA_HOME="/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home"   # se for JDK 27; senão, o JDK 27 local
./gradlew :shared:test :bridge:test test -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"
./gradlew build -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"

# nada do modo opcional, do fallback ou da política legada pode sobrar no código nem nos bundles
grep -rIn "CatalogSetting\|settings.catalogMode\|LegacyAgentsPolicy\|legacyEntries\|desiredEntries\|syncAcpJson\|restoreAcpJson\|FallbackReason\|CatalogState.Fallback\|notification.catalog.fallback\|bridgeMissing" src shared bridge/src --include=*.kt --include=*.properties --include=*.xml
```

O `grep` não pode devolver nada.

Validação manual, na máquina do dono, depois do build e da instalação:

```bash
python3 -I -c 'import json,os;print(list(json.load(open(os.path.expanduser("~/.jetbrains/acp.json"))).get("agent_servers",{})))'
python3 -I -c 'import json,os;d=json.load(open(os.path.expanduser("~/.cc-agents-seats-for-air/state.json")));print(d.get("acpKeys"), "legacyAgents" in d)'
```

1. **Antes:** o primeiro comando mostra `['Claude Code · Codebit']` e o segundo `['Claude Code · Codebit'] True`.
2. **Primeira partida depois da atualização:** os comandos mostram `[]` e `[] False`, e aparece o aviso de reinício.
3. **Depois de reiniciar:** o seletor do Air mostra só os dois agentes com ícone.
4. **Settings:** não existe mais a caixa **Show the accounts as connectors in Air**, e o status e o **Refresh Catalog** continuam.

## Notes

- **Consequência aceita.** As linhas de chats anteriores ao modo catálogo que ainda estiverem no Air voltam a não ter **Delete** (só **Archive**), porque era o agente legado que as apagava (ADR-015). O dono pediu para tirar o agente legado.
- **Sem fallback.** Quando o catálogo não inicia (Air sem a chave `air.acp.registry.path`, outra fonte de registro configurada, plataforma não suportada, bridge ausente, catálogo oficial indisponível ou falha do servidor local), as contas não aparecem no Air. O aviso diz o motivo, e o timer de 6 horas e o **Refresh Catalog** tentam de novo. É a decisão do dono: um único método.
- **`--legacy` na bridge** fica por uma versão, pelo motivo do item 5 da solução, e pode sair quando nenhuma instalação tiver mais a 0.1.27 a 0.1.30.
- **Não resolvido aqui:** a desinstalação continua sem limpar o `acp.json`, mas a partir desta mudança só sobra alguma entrada se a IDE não tiver iniciado nenhuma vez com esta versão.
- **Nomes renomeados** (`Fallback` → `Failed`, `FallbackReason` → `FailureReason`, chaves `*.fallback.*` → `*.failed.*`), para que o código não fale mais em fallback.
- Nenhuma dependência nova. A ADR nova (o catálogo como único método, substituindo em parte as ADRs 005, 014, 015 e 016) é escrita pelo `/codeadvisor-dev:finalize`.
- Edições com agentes Haiku, conforme a regra global. Os passos 1-2 (catálogo), 3 (acp e bridge, com os testes deles) e 5 (docs) mexem em arquivos disjuntos; os testes do catálogo (passo 4) vêm depois do passo 1.

## Implementation note (2026-12-17)

Passos 1-6 feitos como planejado. `:shared:test :bridge:test test build` passaram, e o `grep` de validação não acha nada em `src/main`, `shared/src` e `bridge/src`; em `src/test` só sobra o helper privado `desiredEntries` do `AcpJsonSyncTest`, um fixture local.

Correções do plano:
- **`acp.json` ausente.** O `AcpJsonSync.sync(emptyList())` criava `{"agent_servers":{}}` e informava `changed = true` quando o `acp.json` não existia, o que mostraria um aviso de reinício sem motivo numa instalação nova. Agora ele não cria o arquivo e informa `changed = false` (teste `emptySyncWithoutAcpJsonWritesNothingAndReportsNoChange`). O `state.json` também não é gravado quando fica igual ao padrão.
- **Manual.** Os casos A6, A7, A9, A12, A17, A19 e A20 e os passos de Settings foram ajustados ao catálogo como único método. Entraram os casos A25 (falha sem fallback) e A26 (entradas antigas saem do `acp.json`).
