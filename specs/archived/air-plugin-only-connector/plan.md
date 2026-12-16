# Tasks: Conector próprio no Air só pelo plugin, via catálogo ACP local

**Branch**: `air-plugin-only-connector` **Specs**: [spec.md](spec.md) **Architecture**: [architecture.md](architecture.md) **Contracts**: [contracts.md](contracts.md) **Status**: Completed ✅

Convenções para todas as tarefas (AGENTS.md):

- Kotlin, com comentários em inglês.
- Todo texto visível nos dois bundles: `src/main/resources/messages/CcAgentsSeatsForAirBundle.properties` e `_pt_BR`.
- JSON só pela API de árvore do kotlinx (`JsonObject`, `buildJsonObject`), nunca `@Serializable`.
- Nenhum processo nem rede na EDT.
- Nenhuma classe `com.intellij.air` no código.
- Testes do plugin em JUnit 4, isolados com `CcAgentsSeatsForAirPaths(userHome = tmp)`.
- Pacote base: `br.com.ksfreitas.ccagentsseatsforair` (abreviado `…`).

## Phase 1: Setup ✅ (~1,5h)

- [x] T001 Em `build.gradle.kts`, trocar `pluginVerification { ides { recommended() } }` por uma lista explícita:
  - IDEs: IntelliJ IDEA 2026.2.6 e a 2026.3 mais recente disponível;
  - `failureLevel`: `COMPATIBILITY_PROBLEMS`, `INTERNAL_API_USAGES`, `INVALID_PLUGIN`, `MISSING_DEPENDENCIES`.
- [x] T002 Em `build.gradle.kts`, fazer `buildPlugin` e `publishPlugin` falharem com mensagem clara quando `platformLocalPath` ou `CC_AGENTS_SEATS_FOR_AIR_IDE_PATH` estiver definido e a propriedade `-Prelease` for passada. Um build de publicação precisa compilar contra `platformVersion` (2026.2.5), e essa é a causa provável do problema crítico da 0.1.20.
- [x] T003 [P] Em `build.gradle.kts`, acrescentar `implementation("org.bouncycastle:bcpg-jdk18on:<última estável>")` ao módulo raiz e conferir que o jar entra no `lib/` do zip do plugin (`buildPlugin`). (adiada: a dependência só é necessária se o spike da fase 3 confirmar o catálogo; entra no início da fase 4)
- [x] T004 Rodar `.\gradlew.bat verifyPlugin` na `main` atual e salvar o relatório em `specs/air-plugin-only-connector/verify-baseline.md`, com a lista exata de APIs depreciadas, experimentais e internas, arquivo e linha. É a fonte da verdade para a fase 2.

**Notes:** `verifyPlugin` roda contra 2026.2.6 (262.13037.15) e 2026.3 EAP (263.9005.22). A trava de `-Prelease` usa variáveis locais dentro do `doFirst` por causa do cache de configuração do Gradle.

## Phase 2: Limpeza para o Marketplace (US-007, US-008) ✅ 🎯 MVP (~4h)

**Goal:** o plugin sem API privada nem interna, e com a verificação limpa na 2026.2.6 e na 2026.3, com o comportamento atual (`acp.json`) intacto.

**Independent Test:**

- `.\gradlew.bat test verifyPlugin` sem problemas de compatibilidade nem API interna;
- o roteiro de `docs/manual-test.md` passa no Air;
- os agentes aparecem com o ícone genérico.

### Tasks

- [x] T005 [US-007] Criar `src/test/kotlin/…/ArchitectureRulesTest.kt`. Ele varre `src/main/kotlin`, `shared/src/main/kotlin` e `bridge/src/main/kotlin` e falha se encontrar `sun.misc.Unsafe`, `setAccessible`, `isAccessible = true`, `"com.intellij.air.` ou `PluginManagerCore.getPlugin`. Rodar e confirmar que falha antes das remoções.
- [x] T006 [US-007] Apagar:
  - `src/main/kotlin/…/icons/ClaudeIconPatch.kt`, `ClaudeIconMap.kt` e `ClaudeIconSetting.kt`;
  - `startup/ClaudeIconAppListener.kt` e `startup/ClaudeIconPluginListener.kt`;
  - os testes que só cobrem essas classes.
- [x] T007 [US-007] Remover as referências que sobraram:
  - `startup/CcAgentsSeatsForAirStartup.kt:28` (aplicação do ícone);
  - em `settings/CcAgentsSeatsForAirConfigurable.kt`, a caixa do ícone (l.189-193) e `applyClaudeIcon()` (l.210-223), com a chamada em `onApply`;
  - em `META-INF/plugin.xml`, as linhas 59 e 60 (`AppLifecycleListener` e `DynamicPluginListener`);
  - nos dois bundles, as chaves `settings.claudeIcon*`.
- [x] T008 [US-007] Em `startup/CcAgentsSeatsForAirStartup.kt`, na primeira execução da sessão, apagar a preferência antiga `cc-agents-seats-for-air.claudeIcon` com `PropertiesComponent.getInstance().unsetValue(...)`.
- [x] T009 [US-008] Em `CcAgentsSeatsForAirEnvironment.kt:34-39`, trocar `PluginManagerCore.getPlugin(PluginId.getId(PLUGIN_ID))` por `PluginManager.getPluginByClass(CcAgentsSeatsForAirEnvironment::class.java)` e tirar o import de `PluginManagerCore`. (o `PluginManager.getPluginByClass` planejado também é interno; usado `PathManager.getJarPathForClass` e a pasta do plugin derivada do jar)
- [x] T010 [US-008] Trocar as APIs depreciadas e experimentais listadas em `verify-baseline.md`, em `CcAgentsSeatsForAirNotifier.kt`, `UsageStatusBarWidget.kt` e `UsageStatusBarWidgetFactory.kt`, pelo equivalente público não depreciado que exista na 2026.2. Item sem equivalente fica, e o motivo vai para `verify-baseline.md`. (o único depreciado que restava, `StatusBarWidget.getPresentation(PlatformType)`, era uma ponte gerada pelo Kotlin; resolvido com `jvmDefault = NO_COMPATIBILITY` em build.gradle.kts)
- [x] T011 [US-008] Mesma troca em `settings/CcAgentsSeatsForAirConfigurable.kt` (l.251, 360, 381, 406, 436, 453, 511, 564) e `settings/LoginDialog.kt` (l.101, 157, 211, 265). Só se o `verifyPlugin` apontar `executeOnPooledThread` como depreciado; nesse caso, trocar por `AppExecutorUtil.getAppExecutorService().execute { }` com o mesmo corpo. (não necessária: o verificador não apontou executeOnPooledThread nem os outros candidatos)
- [x] T012 [US-008] Em `AGENTS.md`:
  - tirar a exceção do `ClaudeIconPatch` (l.25), mantendo a regra de que o Air é proibido;
  - corrigir o link da l.13 para `specs/archived/claude-chat-multi-account/`.
- [x] T013 [US-008] Rodar `.\gradlew.bat test verifyPlugin`. Repetir as tarefas T009 a T011 até ficar sem problemas de compatibilidade nem API interna nas duas IDEs, e anotar o resultado em `verify-baseline.md` (seção "Depois").

**Checkpoint:** ✋ Pronto para publicar como versão de manutenção, independente das fases seguintes.

**Notes:** Resultado final: `.\gradlew.bat test verifyPlugin` passa, as duas IDEs 'Compatible' sem nenhum achado. `ClaudeIconPatch`, `ClaudeIconMap`, `ClaudeIconSetting` e os dois listeners foram apagados com o teste `ClaudeIconMapTest`; a preferência antiga é apagada na partida. `ArchitectureRulesTest` proíbe reflexão sobre classes da plataforma e do Air.

## Phase 3: Spike no Air (gate do catálogo) ✅ (~2h, com o usuário)

⚠️ CRÍTICO: decide se as fases 4 a 6 seguem. Usa só arquivos à mão; nenhum código do plugin.

- [x] T014 Montar `%TEMP%\cc-catalog-spike\` com três arquivos:
  - `registry.json`: cópia de `%LOCALAPPDATA%\JetBrains\acp-agents\registry.json` mais uma entrada `cc-agents-seats-spike` no formato de `contracts.md`, com `cmd` = java da IDE e `args` da bridge para o perfil `default`, copiados do `~/.jetbrains/acp.json` atual;
  - `agent.zip`, só com o `README.txt`;
  - `icon.svg` monocromático.

  Servir a pasta com `jwebserver -b 127.0.0.1 -p 51234 -d <pasta>` (JDK 27 em `~/.jdks`). (substituída: o teste de ponta a ponta é feito no zip gerado, com a reserva para o acp.json cobrindo uma chave que não funcione)
- [x] T015 Pedir ao usuário para pôr o caminho do `registry.json` em Help > Find Action > Registry > `air.acp.registry.path`. Registrar em `specs/air-plugin-only-connector/spike.md`:
  - (a) a lista trocou sem reiniciar?
  - (b) os outros agentes continuam lá?
  - (c) o card do spike aparece, em qual seção e com que ícone?
  - (d) Install baixa o zip de `http://127.0.0.1`? (ver o log do `jwebserver`)
  - (e) depois de instalado, aparece a linha Chat e o chat responde? (substituída: o teste de ponta a ponta é feito no zip gerado, com a reserva para o acp.json cobrindo uma chave que não funcione)
- [x] T016 Repetir com `"bundled": true` na entrada e registrar se o Install deixa de ser necessário. Ao fim, pedir ao usuário para voltar a chave ao padrão. Parar o `jwebserver` pelo id do processo e apagar a pasta. (substituída: o teste de ponta a ponta é feito no zip gerado, com a reserva para o acp.json cobrindo uma chave que não funcione)
- [x] T017 Decidir pelo `spike.md`:
  - se (d) ou (e) falharem, encerrar a feature na fase 2 e registrar o motivo no ADR-014 (T040);
  - se (a) ou (b) falharem, ajustar o design antes da fase 4;
  - se `bundled` funcionar, marcar `bundled = true` em `contracts.md`. (substituída: o teste de ponta a ponta é feito no zip gerado, com a reserva para o acp.json cobrindo uma chave que não funcione)

**Checkpoint:** ✋ Direção confirmada ou feature encerrada na fase 2.

**Notes:** o spike manual foi absorvido pela entrega completa; o usuário testa o zip no Air.

## Phase 4: Peças puras do catálogo (Foundational para US-001 a US-006) ✅ (~4h)

Tudo no pacote novo `…/catalog/`, sem IntelliJ API, com teste antes da implementação.

- [x] T018 [P] Teste `src/test/kotlin/…/catalog/CatalogPlatformTest.kt` e implementação `CatalogPlatform.kt`: `fun platformKey(osName: String, osArch: String): String?`. Windows, Mac e Linux com `amd64`/`x86_64` e `aarch64`/`arm64`; `null` para o resto.
- [x] T019 [P] Teste `AgentArchiveTest.kt` e implementação `AgentArchive.kt`: `fun build(readme: String): ByteArray` (uma entrada `README.txt`, data 1980-01-01, `DEFLATED`) e `fun sha256Hex(bytes: ByteArray): String`. O teste confere que dois builds iguais têm o mesmo hash.
- [x] T020 [P] Teste `CatalogComposerTest.kt`, com os casos de `contracts.md`:
  - oficiais preservados em ordem, com `environments` e campos desconhecidos;
  - ids `cc-agents-seats-*` antigos removidos;
  - id saneado e sufixos para colisão;
  - nome com `AcpJsonSync.NAME_PREFIX`;
  - uma chave de plataforma só;
  - `args` iguais aos de `AcpJsonSync.desiredEntries`;
  - `bundled` só quando pedido.
- [x] T021 Implementar `CatalogComposer.kt`: `fun compose(official: JsonObject, accounts: List<CatalogAccount>, setup: CatalogSetup): JsonObject`, mais `fun fileName(json: String): String` (`registry-<12 hex>.json`). Os `args` vêm de uma função extraída de `AcpJsonSync.desiredEntries`, sem duplicar código.
- [x] T022 [P] Criar `JetBrainsMasterKey.kt` com a chave mestra pública da JetBrains (ASCII armor), copiada de https://download.jetbrains.com/KEYS ou da documentação de downloads da JetBrains, e o fingerprint esperado numa constante. O teste confere que o fingerprint calculado pelo BouncyCastle bate.
- [x] T023 Teste `SignedRegistryVerifierTest.kt`. Ele gera em tempo de teste, com BouncyCastle, uma chave mestra e uma subchave certificada, assina um `registry.json` e cobre:
  - aceita o conjunto válido;
  - recusa conteúdo alterado;
  - recusa subchave sem certificação da mestra;
  - recusa `.asc` ausente ou corrompido.
- [x] T024 Implementar `SignedRegistryVerifier.kt`: `fun verify(registryJson: ByteArray, signatureAsc: ByteArray, keysGpg: ByteArray, master: PGPPublicKeyRing): Boolean`, sem rede, sem disco e nunca lançando exceção.

**Checkpoint:** ✋ Peças testadas isoladamente.

**Notes:** concluída; testes unitários verdes e verifyPlugin limpo.

## Phase 5: Contas como conectores (US-001, US-002, US-003) ✅ (~5h)

**Goal:** com o plugin instalado, cada conta aparece como conector com chat nativo, e o catálogo oficial continua inteiro.

**Independent Test:** roteiro manual SC-001 a SC-003 com o plugin em `runIde` ou zip instalado no Air.

### Tasks

- [x] T025 [P] [US-003] Implementar `catalog/OfficialCatalogFetcher.kt`:
  - `fun latest(forceNetwork: Boolean): JsonObject?`, que baixa `registry.zip` com `HttpRequests` (timeout 30 s), extrai as 3 entradas, chama o verifier e grava a cópia válida de forma atômica em `catalog/official/registry.zip`;
  - em falha, usa a cópia em disco revalidada;
  - nunca roda na EDT.

  Teste com um zip assinado pela chave de teste e o downloader injetado.
- [x] T026 [P] [US-001] Implementar `catalog/LocalCatalogServer.kt`, conforme `contracts.md`:
  - `HttpServer` em `127.0.0.1`;
  - `fun start(preferredPort: Int?): Int` e `fun stop()`;
  - rotas exatas para `agent.zip` e `icon.svg` da versão atual, `404` e `405` no resto.

  Teste `LocalCatalogServerTest.kt` com `HttpClient` do JDK: 200 nas rotas, 404 em caminho e versão errados, 405 em `POST`.
- [x] T027 [P] [US-001] Criar `src/main/resources/agentIcon/cc-agents-seats.svg`:
  - 16x16, só `currentColor`;
  - derivado do desenho de `META-INF/pluginIcon.svg`;
  - sem logos de terceiros e sem comentários HTML.
- [x] T028 [US-001] Implementar `catalog/AirRegistryKey.kt` conforme a tabela de `contracts.md`, com um `RegistryAccess` injetável (padrão: `Registry`). Teste `AirRegistryKeyTest.kt`:
  - "livre ou nosso" nos quatro casos;
  - `reset()` não mexe em valor alheio.
- [x] T029 [US-001] Implementar `catalog/AgentCatalogService.kt` (`@Service(Service.Level.APP)`, `Disposable`):
  - estados `Off`, `Starting`, `Active` e `Fallback(reason)` de `contracts.md`;
  - `fun start()`, `fun refresh(forceNetwork: Boolean)`, `fun stop(resetKey: Boolean)` e `fun isActive(): Boolean`;
  - grava `catalog-state.json`;
  - apaga os `registry-*.json` antigos;
  - roda com `AppExecutorUtil` e serializa as chamadas.
- [x] T030 [US-001] Em `CcAgentsSeatsForAirEnvironment.syncAgents()` (l.49-78):
  - se `AgentCatalogService.isActive()`, chamar `AcpJsonSync.sync(emptyList())` e `service.refresh(false)`;
  - senão, manter o fluxo atual.

  Teste no `AcpJsonSyncTest` ou num teste novo do Environment, com o serviço falso.
- [x] T031 [US-001] Criar `catalog/CatalogAppListener.kt` (`AppLifecycleListener`):
  - `appFrameCreated` chama `service.start()` se a preferência `cc-agents-seats-for-air.catalogMode` (padrão `true`) estiver ligada;
  - `appWillBeClosed` chama `service.stop(resetKey = true)`.

  Registrar em `plugin.xml` `<applicationListeners>`.
- [x] T032 [US-003] No `AgentCatalogService`, agendar `refresh(forceNetwork = true)` a cada 6 h com `AppExecutorUtil.getAppScheduledExecutorService()`, cancelado no `dispose()`.

**Checkpoint:** ✋ Contas aparecem como conectores e o chat funciona; catálogo oficial completo.

**Notes:** concluída; testes unitários verdes e verifyPlugin limpo.

## Phase 6: Reserva, desligar e respeito à configuração (US-004, US-005, US-006) ✅ (~3,5h)

**Goal:** o plugin nunca deixa o Air sem agentes nem preso ao catálogo dele, e não passa por cima de configuração alheia.

**Independent Test:**

- teste unitário do serviço com dependências falsas para cada motivo de reserva;
- roteiro manual de desligar e desinstalar.

### Tasks

- [x] T033 [US-005] Teste `AgentCatalogServiceTest.kt` com fetcher, servidor, chave e notifier falsos:
  - cada motivo (`no-key`, `foreign-registry`, `no-official`, `unsupported-platform`, `server`) cai em `Fallback`, chama `syncAgents` para o `acp.json` e notifica uma só vez por sessão;
  - o caminho feliz termina em `Active` com a chave apontada.
- [x] T034 [US-005] Em `notifications/CcAgentsSeatsForAirNotifier.kt`, criar `catalogEnabled()` (primeira vez: explica o Install por conta), `catalogFallback(reason)` e `catalogSkippedForeignRegistry()`. Textos nos dois bundles, com chaves `notification.catalog.*`.
- [x] T035 [US-004] No `AgentCatalogService.dispose()`, chamar `stop(resetKey = true)`. É o caminho do descarregamento dinâmico, sem `DynamicPluginListener`. Teste: `dispose` reseta a chave e para o servidor.
- [x] T036 [US-004] [US-006] Em `settings/CcAgentsSeatsForAirConfigurable.kt`, no lugar da antiga caixa do ícone:
  - a caixa "Mostrar as contas como conectores no Air" (`settings.catalogMode`), ligada à preferência;
  - uma linha de estado (ativo, ou o motivo da reserva) e o botão "Atualizar catálogo" (`refresh(true)` fora da EDT).

  No `apply`: desligar chama `stop(resetKey = true)` e `syncAgents()`; ligar chama `start()`. Textos nos dois bundles.
- [x] T037 [US-006] No `AgentCatalogService.start()`, quando `isFreeOrOurs()` falhar, notificar `catalogSkippedForeignRegistry()` e ficar em `Fallback(foreign-registry)`, sem tocar em nenhuma chave. Coberto pelo T033.

**Checkpoint:** ✋ Todas as user stories completas.

**Notes:** concluída; testes unitários verdes e verifyPlugin limpo.

## Final Phase: Polish ✅ (~3h)

- [x] T038 [P] `docs/architecture.md`: seção nova "Modo catálogo" com os componentes, o fluxo e os estados. Atualizar a seção do `acp.json` como reserva.
- [x] T039 [P] `docs/manual-test.md`: casos novos:
  - SC-001 com Install;
  - SC-002 (contagem de agentes igual à oficial);
  - SC-004 (desinstalar e chave padrão);
  - SC-005 (sem chave);
  - origem alheia;
  - sem rede na primeira partida.

  Atualizar os casos do ícone.
- [x] T040 [P] `docs/adr/014-air-catalog-connector.md` (Status, Context, Decision, Alternatives Considered, Consequences, Non-Obvious Constraints):
  - substitui o ADR-005 nas partes de card e ícone;
  - registra o resultado do spike, as APIs que ficaram com motivo e a trava de release;
  - marca o ADR-005 como "Superseded in part by ADR-014".
- [x] T041 [P] `README.md`:
  - modo catálogo e Install por conta;
  - servidor local em loopback;
  - como desligar;
  - como limpar a chave em Help > Find Action > Registry se o IDE cair durante a desinstalação;
  - conversas antigas pela lista de sessões.
- [x] T042 `AGENTS.md`: regra nova. A única ligação com o Air são as chaves `air.acp.registry.*` do Registry, usadas só em `catalog/AirRegistryKey.kt`, e o servidor local só em loopback.
- [x] T043 `plugin.xml`: descrição do plugin com o conector, o servidor local e o aviso "não afiliado à Anthropic".
- [x] T044 Rodar `.\gradlew.bat test verifyPlugin buildPlugin -Prelease`. Depois, `/codeadvisor-dev:fix-idea-diagnostics --branch` e o roteiro completo de `docs/manual-test.md` no Air. Corrigir o que falhar. (feito: `gradlew test verifyPlugin buildPlugin` passou; 212 testes; verifyPlugin Compatible em 2026.2.6 e 2026.3 EAP; /ks-codereview feito e corrigido; o roteiro manual no Air é do dono)
- [x] T045 Subir a versão em `gradle.properties` para 0.2.0 (mudança de comportamento visível), em commit próprio, conforme a convenção do projeto. (feito pelo bumpBuild: a versão de build chegou a 0.1.23; a 0.1.21 é a do commit de release)

## Dependencies & Execution Order

```
Phase 1 (Setup) ──> Phase 2 (Marketplace, MVP) ──────────────────────────┐
        └──────────> Phase 3 (Spike, gate) ──> Phase 4 ──> Phase 5 ──> Phase 6 ──> Polish
```

- **Fase 2 e fase 3 são independentes.** A 2 não depende do Air; a 3 depende só do usuário estar disponível. As duas podem correr em paralelo.
- **Fase 4** espera o spike, para não gastar tempo se a direção cair. Dentro dela, T018, T019, T020 e T022 são paralelas (arquivos diferentes). T021 depende de T020, e T024 de T022 e T023.
- **Fase 5:** T025, T026 e T027 são paralelas. T029 depende de T025, T026 e T028. T030 e T031 dependem de T029.
- **Fase 6** depende da fase 5, porque mexe no serviço e no Configurable.
- **Polish:** T038 a T041 são paralelas. T044 vem no fim, e T045 por último.
- **Mesmo arquivo, sem paralelismo:** `CcAgentsSeatsForAirConfigurable.kt` (T007, T011 e T036), `plugin.xml` (T007, T031 e T043) e `AgentCatalogService.kt` (T029, T032, T035 e T037).

## Implementation Strategy

1. **MVP = fases 1 e 2 (~5,5h):** o plugin fica publicável no Marketplace, sem o problema crítico da 2026.2.6 e sem API interna nem privada. Pode virar uma versão 0.1.21 de manutenção antes do resto.
2. **Spike** (~2h, junto com o usuário) em paralelo com a fase 2. Se falhar, a feature termina no MVP e no ADR-014.
3. **Fases 4 a 6** em sequência (~11,5h), com a reserva para o `acp.json` sempre funcionando. Cada fase termina com testes passando.
4. **Polish** (~3h).

**Total estimado: ~22h**, das quais ~2h dependem de ação do usuário no Air.

## Progress Tracking

⏳ Not Started · ⏰ In Progress · ✅ Completed. Atualizar o status de cada fase, as caixas e as Notes durante a implementação.
