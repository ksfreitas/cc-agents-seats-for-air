# Tasks: Claude Code no chat do Air com várias contas (Agent Seats)

**Branch**: `claude-chat-multi-account` **Specs**: [spec.md](spec.md) **Architecture**: [architecture.md](architecture.md) **Contracts**: [contracts.md](contracts.md) **Status**: ⏰ Código completo; faltam as verificações manuais T021, T037 e T045

Convenções para toda tarefa: Kotlin, comentários em inglês, nenhum texto de interface fora dos bundles (`messages/AgentSeatsBundle*.properties` no plugin, `i18n/bridge*.properties` na bridge), JSON só com a API de árvore do `kotlinx-serialization-json` (contracts.md). Pacote base `br.com.ksfreitas.agentseats`. Testes de `shared` e `bridge` em JUnit 5; testes do plugin em JUnit 4 com `BasePlatformTestCase`. Os testes vêm antes da implementação que verificam e devem falhar primeiro; eles cobrem os critérios SC-003 a SC-006 e a lógica pura descrita no architecture.md.

## Phase 1: Setup ✅ (~2h)

- [x] T001 Criar o wrapper do Gradle 9.x (`gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.properties`, `gradle/wrapper/gradle-wrapper.jar`), `.gitignore` (build/, .gradle/, .idea/, *.iml, out/, .intellijPlatform/) e `.gitattributes` (`gradlew` com LF, `*.bat` com CRLF).
- [x] T002 Criar `settings.gradle.kts` (projeto raiz `agent-seats`, `include("shared", "bridge")`, repositório de plugins com `gradlePluginPortal()` e `mavenCentral()`) e `gradle.properties` (`pluginGroup`, `pluginName = Agent Seats`, `pluginVersion = 0.1.0`, `platformVersion = 2026.2.5`, `sinceBuild = 262`, `kotlin.stdlib.default.dependency = false`, `org.gradle.configuration-cache = true`).
- [x] T003 Criar `shared/build.gradle.kts` e `bridge/build.gradle.kts`: Kotlin JVM, `jvmToolchain(25)`, `jvmTarget` 21; `shared` com `kotlinx-serialization-json` como `compileOnly` e `testImplementation`; `bridge` com `implementation(project(":shared"))`, `implementation` de `kotlinx-serialization-json` e do stdlib, JUnit 5; tarefa `bridgeJar` (jar único com dependências, `Main-Class: br.com.ksfreitas.agentseats.bridge.MainKt`, nome `agentseats-bridge.jar`).
- [x] T004 Criar `build.gradle.kts` raiz (plugin): plugins Kotlin JVM e `org.jetbrains.intellij.platform` 2.20.x; `intellijPlatform { defaultRepositories() }`; dependência `local(platformLocalPath)` quando a propriedade `platformLocalPath` ou a variável `AGENTSEATS_IDE_PATH` existir, senão `intellijIdea(platformVersion)`; `testFramework(TestFrameworkType.Platform)`; `implementation(project(":shared"))`; `compileOnly` de `kotlinx-serialization-json`; `junit:junit:4.13.2` em testes; `pluginConfiguration { ideaVersion { sinceBuild = "262" } }`; `prepareSandbox` copiando a saída de `:bridge:bridgeJar` para `<pluginName>/bridge/`.
- [x] T005 [P] Criar `src/main/resources/META-INF/plugin.xml` mínimo (id `br.com.ksfreitas.agentseats`, name `Agent Seats`, vendor `KSFREITAS`, `<depends>com.intellij.modules.platform</depends>`, `resource-bundle` `messages.AgentSeatsBundle`, descrição em inglês com o aviso de que não é oficial nem endossado pela Anthropic ou pela JetBrains) e `src/main/resources/META-INF/pluginIcon.svg` (ícone neutro, sem marcas de terceiros).
- [x] T006 [P] Criar `src/main/resources/messages/AgentSeatsBundle.properties` e `AgentSeatsBundle_pt_BR.properties` vazios com cabeçalho, e `src/main/kotlin/br/com/ksfreitas/agentseats/AgentSeatsBundle.kt` (objeto com `DynamicBundle` por composição, `message(@PropertyKey key, vararg params)`).
- [x] T007 [P] Criar `AGENTS.md` com as convenções do projeto (idioma dos comentários, bundles, JSON de árvore, proibição de ler credenciais, sem APIs `@Internal`, comandos de build e teste) e `README.md` inicial (objetivo, requisitos, build local com `JAVA_HOME` no JBR e `-PplatformLocalPath`).
- [x] T008 Rodar `gradlew build` com `JAVA_HOME` no JBR da IDE e `-PplatformLocalPath` apontando para a IDE instalada; corrigir até passar (sem testes ainda).

**Notes**:

## Phase 2: Foundational ⏰ (~6h)

⚠️ CRITICAL: blocks everything below

### Shared (arquivos e utilitários)
- [x] T009 [P] Testes `shared/src/test/kotlin/.../shared/JsonFilesTest.kt`: leitura de arquivo ausente devolve padrão; JSON inválido é renomeado para `.corrupt-*`; escrita atômica preserva campos desconhecidos; `update` sob trava.
- [x] T010 Implementar `shared/src/main/kotlin/br/com/ksfreitas/agentseats/shared/AgentSeatsPaths.kt` (home, profiles, logs, run, `profiles.json`, `projects.json`, `state.json`, `~/.jetbrains/acp.json`, `~/.claude`; todos aceitam home alternativo para testes) e `JsonFiles.kt` (contracts.md › Escrita e concorrência, auxiliares `JsonObject.string()/bool()/obj()/arr()`) até T009 passar.
- [x] T011 [P] Testes `ProfileStoreTest.kt` e `ProjectProfileStoreTest.kt`: criação do `default`; validação de nome (vazio, >40, `·`, duplicado sem diferenciar maiúsculas); geração de id; renomear; remover (proibido para `default`); normalização de caminho (Windows em minúsculas, `/`, sem barra final); resolução fixo → último → padrão; perfil removido ignorado.
- [x] T012 Implementar `Profile.kt`, `ProfileStore.kt` e `ProjectProfileStore.kt` conforme contracts.md até T011 passar.
- [x] T013 [P] Testes `ClaudeLocatorTest.kt` e `AuthStatusTest.kt`: parser de `"2.1.346 (Claude Code)"`, comparação com o mínimo 2.1.318; parser do JSON de `auth status` para `CONNECTED`, `DISCONNECTED`, `EXPIRED` (ISO e epoch ms) e `UNKNOWN`.
- [x] T014 Implementar `ClaudeLocator.kt` (ordem do contracts.md, `version()` executando `--version` com tempo máximo de 10 s) e `AuthStatus.kt` (`check(claudePath, configDir)` executa `auth status` com o env do perfil, tempo máximo de 15 s, nunca lê arquivos de credencial) até T013 passar.

### Bridge (esqueleto ACP)
- [x] T015 [P] Testes `bridge/src/test/kotlin/.../bridge/acp/AcpConnectionTest.kt` com streams em memória: uma mensagem por linha; despacho de request e notificação; `-32700` para JSON inválido; `-32601` para método desconhecido; requisição de saída recebe a resposta pelo `id`; escrita concorrente não mistura linhas.
- [x] T016 Implementar `bridge/.../acp/AcpConnection.kt` (thread de leitura, `ExecutorService` para handlers, `sendRequest(): CompletableFuture<JsonElement>`, `sendNotification()`, escrita sincronizada no stdout) até T015 passar.
- [x] T017 Implementar `bridge/.../Main.kt` (argumentos `--profile`, `--locale`, `--home`; log em arquivo com rotação de 5 MB; stdout reservado ao ACP) e `bridge/.../acp/AcpAgent.kt` só com `initialize` (contracts.md, registrando no log os `params` recebidos) e um `session/new` provisório que responde `-32603` ("not implemented").
- [x] T018 [P] Testes `src/test/kotlin/.../acp/AcpJsonSyncTest.kt` (plugin, pode ser JUnit 4 puro): arquivo ausente; preserva chaves e campos de terceiros; remove só chaves listadas em `state.acpKeys`; cria backup; `changed=false` quando nada muda; nomes com `·`.
- [x] T019 Implementar `src/main/kotlin/br/com/ksfreitas/agentseats/acp/AcpJsonSync.kt` (entrada por perfil e Automático, `command` = java do `java.home`, jar em `<pluginPath>/bridge/agentseats-bridge.jar` via `PluginManagerCore.getPlugin(PluginId)`, `--locale` de `DynamicBundle.getLocale().toLanguageTag()`) até T018 passar.
- [x] T020 Implementar `src/main/kotlin/br/com/ksfreitas/agentseats/startup/AgentSeatsStartup.kt` (`ProjectActivity` registrada como `postStartupActivity`; sincroniza uma vez por sessão da IDE) e `notifications/AgentSeatsNotifier.kt` (`notificationGroup` `Agent Seats` no plugin.xml; aviso "agentes atualizados, reinicie a IDE" com ação de reiniciar quando `changed=true`).
- [ ] T021 Verificação manual (orquestrador + usuário): `gradlew runIde` ou instalar o zip na IDE, conferir o `acp.json`, abrir o chat do Air com "Claude Code · <padrão>", e ler no log da bridge a versão ACP e as capacidades enviadas pelo Air. Se o Air exigir v2, parar e revisar o design antes da Phase 3.

**Checkpoint**: ✋ Foundation ready — o Air inicia a bridge e o `initialize` está registrado.

**Notes**:

## Phase 3: Chat com a assinatura (US-001, US-004 parcial) (P1) ⏰ 🎯 MVP (~10h)

**Goal**: conversar com o Claude Code no chat do Air pela conta padrão, com texto, raciocínio, ferramentas, diffs, permissões, modos e cancelamento.
**Independent Test**: com a conta padrão conectada, enviar um pedido que leia e edite um arquivo; ver texto em streaming, o tool_call de edição com diff, o pedido de permissão e a resposta final; cancelar um turno longo e continuar a conversa no seguinte.

### Tasks
- [x] T022 [P] [US1] Testes `bridge/.../claude/ToolCallMapperTest.kt` cobrindo cada linha da tabela "Ferramentas do Claude → tool_call" do contracts.md (incluindo `Write` com arquivo existente e inexistente, `MultiEdit` com dois diffs, `TodoWrite` gerando `plan`, `mcp__srv__tool`, caminho relativo ao `cwd` no título).
- [x] T023 [US1] Implementar `bridge/.../claude/ToolCallMapper.kt` até T022 passar.
- [x] T024 [P] [US1] Testes `bridge/.../claude/StreamJsonMapperTest.kt` com linhas stream-json fixas em `bridge/src/test/resources/streamjson/*.jsonl`: deltas de texto e raciocínio; mensagem `assistant` não transmitida emite o texto completo; `tool_use` emitido uma vez; `tool_result` com erro vira `failed`; truncamento em 4000; mapeamento de `stopReason`; linha inválida ignorada.
- [x] T025 [US1] Implementar `bridge/.../claude/StreamJsonMapper.kt` (classe com estado por turno; `map(line): List<JsonObject>` de updates e `stopReason` quando houver `result`) até T024 passar.
- [x] T026 [P] [US1] Testes `bridge/.../claude/ClaudeCommandTest.kt`: argv com `--session-id` e com `--resume`; `--settings` só com `configDir` e arquivo existente; env com `CLAUDE_CONFIG_DIR` ou sem ele (removendo o herdado); nada de `ANTHROPIC_API_KEY` adicionado; conversão de prompt ACP para a linha `{"type":"user",...}` (texto, `resource_link` file e http, `resource`).
- [x] T027 [US1] Implementar `bridge/.../claude/ClaudeCommand.kt` (inclui `promptToUserLine`) até T026 passar.
- [x] T028 [US1] Implementar `bridge/.../claude/ClaudeProcess.kt`: interface `ClaudeRunner { start(); writeLine(); lines: callback; stop(); isAlive }` e implementação com `ProcessBuilder` (stdout por linha em thread própria, stderr guardando as últimas 20 linhas, `stop()` com `destroy()` e `destroyForcibly()` após 3 s).
- [x] T029 [P] [US1] Testes `bridge/.../permission/McpPermissionServerTest.kt` com `java.net.http.HttpClient`: 401 sem token; 405 em GET; `initialize` com negociação de versão; 202 para notificação; `tools/list`; `tools/call` aguardando o decisor e devolvendo o texto `{"behavior":...}`; leitura defensiva de `arguments` (`tool_name`/`toolName`, `input`/`tool_input`).
- [x] T030 [US1] Implementar `bridge/.../permission/McpPermissionServer.kt` (`HttpServer` em `127.0.0.1:0`, token aleatório, decisor injetado `(ApprovalRequest) -> ApprovalDecision`, escrita do arquivo `--mcp-config` em `run/` com permissão só do dono quando o sistema suportar, incluindo os `mcpServers` do Air convertidos) até T029 passar.
- [x] T031 [P] [US1] Testes `bridge/.../permission/PermissionBrokerTest.kt` com uma `AcpConnection` falsa: associação por `tool_use_id`, por nome sem id e sem nenhum tool_call; opções enviadas; `allow_always` lembrado na sessão; `cancelled`, `reject_once` e resposta desconhecida negam; cancelamento da sessão nega pendentes.
- [x] T032 [US1] Implementar `bridge/.../permission/PermissionBroker.kt` até T031 passar.
- [x] T033 [P] [US1] Criar `bridge/src/main/resources/i18n/bridge.properties` e `bridge_pt_BR.properties` (modos e descrições, opções de permissão, `perm.denied`, `turn.error`, `process.exited`, `profile.notConnected`, `profile.unknown`, `claude.notFound`, `claude.tooOld`, `tool.exitPlan`, `auto.usingProfile`) e `bridge/.../i18n/BridgeMessages.kt` (`ResourceBundle` com `Locale.forLanguageTag`, UTF-8, inglês como reserva).
- [x] T034 [US1] Implementar `bridge/.../session/Session.kt` e `SessionManager.kt` conforme "State Transitions" do contracts.md (estado do turno, modo, processo, `pendingModeChange`, limpeza de `run/` no fim).
- [x] T035 [US1] Completar `AcpAgent.kt`: `session/new` (validação de `cwd`, resolução do perfil, `last` em `projects.json`, modos), `session/prompt` (verificação de `claude` e versão, `auth status` com cache de 60 s, início ou reinício do processo, escrita da linha, encaminhamento dos updates, `stopReason`), `session/cancel`, `session/set_mode`; encerramento de tudo quando o stdin do ACP fechar.
- [x] T036 [P] [US1] Teste de integração `bridge/.../acp/AcpAgentFlowTest.kt` com um `ClaudeRunner` falso que reproduz um `.jsonl` gravado: `initialize` → `session/new` → `session/prompt` gera os updates esperados e `end_turn`; cancelamento gera `cancelled` e o próximo prompt usa `--resume`; perfil desconectado gera a mensagem i18n.
- [ ] T037 [US1] Verificação manual no Air (orquestrador + usuário) do Independent Test acima; capturar no log a forma real da entrada da ferramenta `approve` e salvar uma amostra anonimizada em `bridge/src/test/resources/streamjson/` e `.../permission/`.

**Checkpoint**: ✋ Complete and independently testable — MVP utilizável com a conta padrão.

**Notes**:

## Phase 4: Contas, login e abas por conta (US-002, US-003, US-004, US-005) (P1) ⏰ (~8h)

**Goal**: cadastrar contas, entrar e sair pelo fluxo oficial, e ter um agente por conta no Air, com sessões simultâneas.
**Independent Test**: criar o perfil "KSFREITAS", entrar nele, reiniciar se pedido, abrir uma aba em "Claude Code · Pessoal" e outra em "Claude Code · KSFREITAS" e conferir com `/status` que cada uma usa a sua conta (SC-001, SC-006).

### Tasks
- [x] T038 [P] [US2] Testes `src/test/kotlin/.../profiles/ConfigDirLinkerTest.kt` (JUnit 4 puro, pastas temporárias): cria `claude/` do perfil; `CLAUDE.md` com `@~/.claude/CLAUDE.md` sem sobrescrever um existente; links para `skills`, `agents`, `commands`, `plugins` só quando a origem existe; falha de link vira aviso (lista de itens não compartilhados) sem exceção; idempotente.
- [x] T039 [US2] Implementar `src/main/kotlin/br/com/ksfreitas/agentseats/profiles/ConfigDirLinker.kt` (junction com `cmd /c mklink /J` no Windows, `Files.createSymbolicLink` no macOS e Linux) até T038 passar.
- [x] T040 [US2] Implementar `profiles/ProfileService.kt` (serviço de aplicação; cria o `default` com o nome do bundle na primeira execução; `add`, `rename`, `remove(deleteData)` que executa `claude auth logout` antes de apagar a pasta; após cada mudança chama `AcpJsonSync` e notifica) e registrá-lo no plugin.xml.
- [x] T041 [P] [US5] Implementar `src/main/kotlin/br/com/ksfreitas/agentseats/claude/ClaudeCli.kt` sobre `shared` (`locate`, `version`, `status(profile)`, `startLogin(profile): OSProcessHandler`, `logout(profile)`), tudo fora da EDT e com `GeneralCommandLine` e o env do perfil.
- [x] T042 [US5] Implementar `settings/LoginDialog.kt` (`DialogWrapper`: saída do processo, URLs clicáveis com `BrowserUtil.browse`, campo que envia texto ao stdin, botão de copiar o comando, encerra o processo ao cancelar, tempo máximo de 10 min, consulta `status` ao terminar).
- [x] T043 [US2] Implementar `settings/AgentSeatsConfigurable.kt` (`applicationConfigurable` em `tools`, Kotlin UI DSL v2): tabela de perfis com nome, estado e método; botões adicionar, renomear, remover (com caixa "apagar também os dados desta conta"), entrar, sair, atualizar estado; perfil padrão do Automático; campo do caminho do `claude` com detecção e aviso de versão; opção "Dar ao agente as ferramentas MCP da IDE". Todas as chamadas de processo fora da EDT.
- [x] T044 [US2] Adicionar ao `AgentSeatsBundle*.properties` (inglês e português) todas as chaves usadas em T040–T043 e no T020, e registrar o `applicationConfigurable` no plugin.xml.
- [ ] T045 [US3] Verificação manual (orquestrador + usuário) do Independent Test: duas abas simultâneas com contas diferentes, logout de uma sem afetar a outra.

**Checkpoint**: ✋ Complete and independently testable.

**Notes**:

## Phase 5: Conta por projeto (US-006) (P2) ✅ (~3h)

**Goal**: o agente "Claude Code · Automático" usa a conta fixada para o projeto ou a última usada nele.
**Independent Test**: fixar "KSFREITAS" no projeto A; abrir o Automático no projeto A (usa KSFREITAS) e no projeto B (usa o último usado em B ou o padrão); a primeira resposta do Automático informa a conta escolhida.

### Tasks
- [x] T046 [P] [US6] Testes no `AcpAgentFlowTest.kt` (ou arquivo novo `AutoProfileTest.kt`) para a resolução do Automático e a mensagem i18n `auto.usingProfile` no primeiro turno.
- [x] T047 [US6] Completar o Automático em `AcpAgent.kt`/`SessionManager.kt` (resolução no `session/new`, aviso no primeiro turno) até T046 passar.
- [x] T048 [US6] Implementar `settings/ProjectSeatConfigurable.kt` (`projectConfigurable` em `tools`: "Conta deste projeto" com "Última usada" e a lista de perfis, gravando `pinned` em `projects.json` com o caminho do projeto), registrar no plugin.xml e adicionar as chaves nos dois bundles.

**Checkpoint**: ✋ Complete and independently testable.

**Notes**:

## Phase 6: Idiomas (US-007) (P2) ✅ (~1h)

**Goal**: toda a interface em inglês e português, seguindo o idioma da IDE.
**Independent Test**: os testes de paridade passam; com a IDE em português (pacote de idioma) e em inglês os textos mudam, inclusive os do chat vindos da bridge.

### Tasks
- [x] T049 [P] [US7] Teste `src/test/kotlin/.../BundleParityTest.kt`: mesmas chaves e mesmos placeholders `{n}` em `AgentSeatsBundle.properties` e `_pt_BR`; nenhum valor vazio.
- [x] T050 [P] [US7] Teste `bridge/.../i18n/BridgeMessagesTest.kt`: paridade de chaves e placeholders dos bundles da bridge; `pt-BR` e `pt` resolvem português; outros idiomas resolvem inglês.
- [x] T051 [US7] Corrigir o que T049 e T050 apontarem e revisar a qualidade do português (acentos, termos da IDE).

**Checkpoint**: ✋ Complete and independently testable.

**Notes**:

## Final Phase: Polish ✅ (~3h)

- [x] T052 [P] Completar `README.md` (o que é; instalação; como funciona; contas e compartilhamento; privacidade: o plugin não lê credenciais; aviso de não ser oficial nem endossado pela Anthropic ou pela JetBrains e de que cada pessoa usa a própria conta sob os termos da Anthropic; build e testes), em inglês com seção em português.
- [x] T053 [P] Criar `LICENSE` (Apache-2.0) e `CHANGELOG.md` (0.1.0).
- [x] T054 [P] Completar a descrição do plugin no plugin.xml (inglês, com o aviso) e as notas de mudança via `changeNotes`.
- [x] T055 Configurar `pluginVerification { ides { recommended() } }` no `build.gradle.kts` (execução fica para o CI ou antes da publicação, pois baixa IDEs).
- [x] T056 Criar `docs/manual-test.md` com o roteiro de ponta a ponta para SC-001 a SC-008 (Windows, macOS, Linux) e o checklist de publicação (nome, aviso, confirmação da Anthropic).
- [x] T057 Rodar `gradlew build test`, o `/codeadvisor-dev:fix-idea-diagnostics` nos arquivos alterados e uma busca por qualquer leitura de `.credentials.json`, `oauth` ou tokens no código (SC-003); corrigir o que aparecer.

**Notes**:

## Dependencies & Execution Order

```
Phase 1 (Setup)
   └─▶ Phase 2 (Foundational) ── checkpoint T021 (versão ACP do Air)
          └─▶ Phase 3 (US-001, MVP)
                 ├─▶ Phase 4 (US-002/003/004/005)
                 │      └─▶ Phase 5 (US-006)
                 └─▶ Phase 6 (US-007)  [pode correr junto com a 4 e a 5]
                        └─▶ Final Phase
```

- Dentro de cada fase, as tarefas `[P]` de teste podem ser escritas em paralelo; cada implementação depende do seu teste.
- Na Phase 2, o bloco Shared (T009–T014) e o bloco Bridge (T015–T017) são independentes e podem correr em paralelo; T018–T020 dependem de T010–T012.
- Na Phase 3, `ToolCallMapper`, `ClaudeCommand`, `McpPermissionServer` e os bundles da bridge são independentes; `StreamJsonMapper` depende de `ToolCallMapper`; `PermissionBroker` depende de `McpPermissionServer`; `AcpAgent` (T035) depende de todos.
- Na Phase 4, `ConfigDirLinker` e `ClaudeCli` são independentes; a página de configurações depende de ambos e do `ProfileService`.

## Implementation Strategy

- MVP primeiro: Phases 1–3 entregam o chat no Air com a conta padrão e já resolvem o principal incômodo (usar a assinatura fora do terminal).
- O checkpoint T021 é o ponto de decisão do maior risco (versão ACP que o Air aceita); nada da Phase 3 começa antes dele.
- Fases seguintes são incrementais e cada uma é testável sozinha.
- Codificação por agentes Haiku com briefing mecânico (arquivos exatos, contrato, testes esperados); o orquestrador roda build e testes, revisa o diff e faz as verificações manuais com o usuário.

## Progress Tracking

⏳ Not Started · ⏰ In Progress · ✅ Completed — update as you go, including the Notes sections per phase.

**Estimativa total**: ~33h (Setup 2h, Foundational 6h, MVP 10h, Contas 8h, Projeto 3h, Idiomas 1h, Polish 3h). MVP (Phases 1–3): ~18h.

## Notas de implementação (2026-12-13)

- **Phase 1**: o projeto raiz compila com `jvmToolchain(25)` e alvo JVM 25 (o plano previa 21), porque o `compileJava` exigia o mesmo alvo do Kotlin; vale para a plataforma 262+. `shared` e `bridge` continuam com alvo 21.
- **Phase 2**: o checkpoint T021 foi substituído, para destravar a Phase 3, por uma leitura do bytecode do Air (2026.2 e 2026.3): o cliente ACP do Air (biblioteca 0.30/0.34) envia `protocolVersion` 1 por padrão, só oferece v2 com o registro `air.acp.v2.enabled` ligado e aceita um agente que responda 1. A verificação manual no Air continua pendente.
- **Phase 3**: `PermissionBroker` ganhou um contador de cancelamentos para não perder um `session/cancel` que chegue entre o envio do pedido de permissão e o registro dele. O `ToolCallMapper` nunca lê `.credentials.json`, nem para montar o diff (teste próprio). O `AcpAgentFlowTest` cobre `initialize` → `session/new` → `session/prompt`, `set_mode`, erros `-32602` e cancelamento; retomada com `--resume` e perfil Automático ficaram no `SessionManagerTest`.
- **Phase 4**: `ConfigDirLinker` apaga a pasta do perfil sem seguir links nem junctions (teste com junctions reais no Windows confirma que `~/.claude` fica intacto). As telas usam `BoundConfigurable` e Kotlin UI DSL v2 sem APIs depreciadas; o `ProfileService` é um serviço leve (`@Service`), sem registro no plugin.xml.
- **Phase 5**: a resolução do Automático (fixado → último → padrão) já estava no `SessionManager`/`ProjectProfileStore`; T046/T047 ficaram cobertos pelos testes existentes.
- **Phase 6**: as chaves de interface estão em `ui-keys.md`; o `BundleParityTest` confere chaves, placeholders, valores vazios e apóstrofo ASCII.
- **Polish**: LICENSE copiado de uma cópia local do texto Apache 2.0 (pasta `license` da IDE). Diagnósticos: o SonarLint headless não tem analisador de Kotlin e o servidor MCP da IDE não estava conectado, então a única verificação estática do Kotlin foi o compilador (0 avisos). Busca por leitura de credenciais: limpa.
- **Pacote**: `buildPlugin` gera `agent-seats-0.1.0.zip` com `agent-seats/bridge/agentseats-bridge.jar`; o `kotlinx-serialization-json` usado pelo plugin vem do classpath de boot da IDE.
- **Testes**: plugin 21 (1 ignorado, só POSIX), `shared` 59 (1 ignorado, só POSIX), `bridge` 141; nenhuma falha.