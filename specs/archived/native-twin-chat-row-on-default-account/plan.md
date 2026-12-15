# Bug: Cada chat da conta padrão aparece duas vezes na lista do Air

## Bug Description

Observado em 2026-12-15 com o agente **Claude Code · Codebit** (perfil `default`, pasta `~/.claude`):

- Chat `8bad3210-b6a4-4abd-8fbb-033bba9ed25f` (`~/Codebit/codebit-codebot-ai`, `/ks-codereview SGM 108797`): duas linhas "now" com o mesmo título, uma com o ícone do Claude (✳) e outra com `•••`.
- Chat `7f32541d-d231-49ba-8d43-a8470b8352c1` (`~/GitHub/cc-agents-seats-for-air`, `/codeadvisor-dev:fast:bug começou a duplicar…`): duas linhas `•••` com o mesmo título.
- O usuário apagou a linha extra do `8bad3210` duas vezes, e ela voltou no prompt seguinte (inclusive no de `/ks-conversation-title`).

Esperado: um chat, uma linha, em qualquer conta. Atual: na conta padrão, cada chat ganha uma segunda linha, a "linha nativa". Ela abre o Claude Code em terminal sobre o mesmo transcrito, volta a cada prompt depois de apagada e, quando é apagada, provavelmente leva o histórico do chat junto (ver Root Cause Analysis).

## Problem Statement

A conta padrão roda o `claude` sem `CLAUDE_CONFIG_DIR`, então os transcritos vão para `~/.claude/projects/<cwd>/`. A integração nativa do Claude Code no Air vigia só essa pasta (`ClaudeStoreThreadBackend - Starting Claude threads watcher … bases={home=/Users/cassio/.claude}`) e registra como sessão própria cada transcrito que aparece ali. As contas com pasta própria (`~/.cc-agents-seats-for-air/profiles/<id>/claude`) nunca duplicam.

O ADR-003 conhecia o problema e o deixou só com um aviso no README. O ADR-009 tirou a linha congelada que sobrava depois de uma troca de conta, mas não a linha de um chat que roda na conta padrão.

## Solution Statement

Dar à conta padrão uma pasta de configuração própria, como as outras contas já têm: `~/.cc-agents-seats-for-air/profiles/default/claude`. O `claude` da conta padrão deixa de gravar em `~/.claude/projects` e o Air deixa de criar a linha nativa. Esconder a linha com os internos do Air continua proibido pelo AGENTS.md, e o Claude Code não tem opção para gravar os transcritos em outra pasta sem `CLAUDE_CONFIG_DIR`.

Quase todo o código que trata a conta padrão de forma especial usa `configDir == null`, não o id: `ClaudeLocator.environmentFor`, `ClaudeCommand.userSettingsArgs`, `ClaudeCli` (login, logout e comando manual) e `claudeDirOf`. Preencher `configDir` faz o login, o logout, o `--settings ~/.claude/settings.json` e o ambiente seguirem a pasta nova sem mudar esses pontos. O plano altera:

1. **Perfil.** `ProfileStore` grava `configDir = profiles/default/claude` na conta padrão: nas instalações novas e, uma vez, nas que têm `null`. Um valor editado à mão é mantido.
2. **Pasta preparada.** `ProfileOperations.repairSharing` deixa de pular a conta padrão. Assim, na partida do IDE, `ConfigDirLinker.prepare` cria a pasta, os links `skills`, `agents`, `commands` e `plugins`, e o `CLAUDE.md` com `@~/.claude/CLAUDE.md`, como já faz com as outras contas.
3. **Histórico de `~/.claude`.** O bridge passa a tratar `~/.claude` como pasta legada da conta padrão:
   - **Lista:** os transcritos legados continuam na lista do agente padrão. Quando o mesmo id existe nas duas pastas, vale o da pasta nova.
   - **Abrir:** ao abrir (`session/load`) um chat que só existe na pasta legada, o transcrito é copiado para a pasta nova com `TranscriptTransfer.copy` e retomado ali. A origem em `~/.claude` nunca é apagada nesse passo, porque pode ser uma sessão do terminal ou do Claude Desktop.
   - **Excluir:** `session/delete` também apaga a cópia legada, como faz hoje.
4. **Login uma vez.** No macOS o Claude Code guarda o login no Keychain pela pasta de configuração (ADR-004), e no Linux e no Windows em `.credentials.json` dentro dela. A conta padrão fica deslogada até um **Sign In…** (`claude auth login` com a pasta nova). Nenhuma credencial é lida, copiada nem ligada por link. Uma notificação na primeira partida avisa disso.
5. **Docs.** Um ADR novo substitui a alternativa recusada no ADR-003. Também mudam README (EN e pt-BR), CHANGELOG, `docs/architecture.md`, `docs/api.md` e `docs/manual-test.md`.

## Steps to Reproduce

1. No Air, abra um chat novo em **Claude Code · <conta padrão>** em qualquer projeto.
2. Envie um prompt.
3. Cerca de 1 a 5 s depois, a lista mostra uma segunda linha com o mesmo título, e o `idea.log` registra `session identity registered: … currentAgentIdentity=claude:<id>`.
4. Apague essa linha e envie outro prompt: ela volta com outro `localSessionId`.

Com qualquer conta não padrão, o passo 3 não acontece.

## Root Cause Analysis

Evidências de 2026-12-15 (`bridge-*.log` em UTC, `idea.log` em BRT, UTC-3):

- **O bridge não duplica.** `session/new` e `session/list` mostram uma só sessão por chat. Para o `8bad3210`, o `session/list` às 19:25:57Z deu `count=1`.
- **O Air registra a linha nativa sozinho, segundos depois do primeiro prompt na conta padrão.**
  - `8bad3210`: prompt às 16:25:43, `claude:8bad3210…` registrado às 16:25:47.688 (`local:38ebf589…`).
  - `7f32541d`: prompt às 16:26:47, `claude:7f32541d…` registrado às 16:26:51.525 (`local:8542ac70…`).
- **Não precisa de troca de conta.** Os dois chats acima ganharam a linha sem troca. A troca *para* a conta padrão também cria a linha, porque copia o transcrito para `~/.claude`: `64ea39b0…` (`account switch … from=personal-3d5a to=default copied=1` às 18:26:23Z, linha registrada às 15:26:24 BRT) e `0d6da34e…` (`copied=2`). O ADR-009 já anotava esse caso.
- **Tirar o arquivo de `~/.claude` tira a linha.** No `7f32541d`, a troca para Personal às 19:29:05.697Z removeu a origem (`account switch origin removed … entries=1`). O Air descartou a linha nativa 0,6 s depois (`Agent Sessions frontend state dropped 1 sessions … local:8542ac70…`, 16:29:06.291), e o chat não ganhou mais linha nos prompts seguintes. Isso prova que a correção funciona, e responde ao ponto A13 do `docs/manual-test.md` (ADR-009): a linha some na hora.
- **Apagar a linha não resolve, porque ela volta.** No `8bad3210` o usuário apagou a linha às 16:26:59 (`Session delete completed: agent=claude … local:38ebf589…`) e às 16:30:28 (`local:3ea7108c…`). O prompt das 16:29:49 fez o Air registrar a segunda (`local:3ea7108c…`, 16:29:51).
- **Apagar a linha provavelmente apaga o histórico.** A linha nativa e o chat do plugin usam o mesmo `~/.claude/projects/…/<id>.jsonl`. Depois dos deletes, o `8bad3210….jsonl` ficou com 7 linhas e 2568 bytes, só com o que veio depois das 16:30:40, embora o chat tenha rodado um `/ks-codereview` longo. A pasta `subagents/` ficou. Não há cópia anterior para confirmar o tamanho original.
- **A linha aberta sobe um segundo `claude`.** Às 16:26:02 a linha nativa do `8bad3210` foi aberta pela lista (`Opening Thread View … agent=claude, target=terminal.claude, entryPoint=TREE_ROW`), o que subiu um segundo `claude` sobre o mesmo transcrito.
- **Não é regressão do 0.1.17.** Há identidades `claude:` da conta padrão no `idea.3.log` desde 2026-12-14 13:21.

Cadeia causal: conta padrão sem `CLAUDE_CONFIG_DIR` → transcrito em `~/.claude/projects/<cwd>/` → o watcher do Air registra cada transcrito novo como sessão nativa → duas linhas para o mesmo chat. Apagar a linha apaga o arquivo compartilhado, e o próximo prompt recria o arquivo e a linha.

Por que o ADR-003 recusou a pasta própria, e como este plano trata cada ponto:

- **Perde o login.** Vira um **Sign In…** único, pelo caminho permitido (`claude auth login`), com notificação.
- **Perde o histórico.** A pasta legada fica listada e é copiada ao abrir (passo 3 da solução).
- **Perde as sessões de terminal.** `~/.claude` fica intacta: o terminal e o Claude Desktop continuam usando a pasta como hoje.

## Relevant Files

- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/ProfileStore.kt`: `load` (27-36, condição `complete`), `normalize` (131-137, cria a conta padrão com `null` na linha 134). Recebe a migração do `configDir` da conta padrão.
- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/Profile.kt`: `configDir`, `isDefault`, `DEFAULT_ID`. Só KDoc muda.
- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/CcAgentsSeatsForAirPaths.kt`: `defaultClaudeDir` (43), `profileConfigDir` (46). Não muda.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/profiles/ProfileOperations.kt`: `repairSharing` (108-118, `if (profile.isDefault) continue` na linha 112).
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/startup/CcAgentsSeatsForAirStartup.kt`: `checkSharing` (50-58). Recebe a notificação de novo login.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/notifications/CcAgentsSeatsForAirNotifier.kt`: nova notificação.
- `src/main/resources/messages/CcAgentsSeatsForAirBundle.properties` e `CcAgentsSeatsForAirBundle_pt_BR.properties`: textos da notificação.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/claude/ClaudeCli.kt`: login, logout e `manualLoginCommand` (66-88) já seguem `configDir`. Nada muda, só conferir.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/ClaudeDirs.kt`: recebe `legacyClaudeDirOf(profile, paths)`.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManager.kt`: `listSessions` (116-130), `deleteSession` (184-215), `createSession` (259-290), `transcriptExists` (323-336), `replayTranscript` (342-351).
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/TranscriptTransfer.kt`: `copy` (36-54) e `delete` (70-103), reaproveitados sem mudança.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/Session.kt`: `removeWatchedOrigin` (700-719). Fica como está e continua valendo para um `configDir` que aponte para `~/.claude` à mão.
- Testes: `shared/src/test/…/ProfileStoreTest.kt`, `src/test/…/profiles/ProfileOperationsTest.kt`, `bridge/src/test/…/session/SessionManagerTest.kt` (fixtures da conta padrão, ver tarefa 6).
- Docs: `README.md` (≈110-111 e 132, e os trechos em português), `CHANGELOG.md`, `docs/architecture.md` (≈61), `docs/api.md` (≈26), `docs/manual-test.md`, `docs/adr/003-…`, `docs/adr/004-…`, `docs/adr/009-…`.

### New Files

- `docs/adr/011-default-account-own-config-folder.md`.

## Step by Step Tasks

### [x] 1. Conta padrão com `configDir` próprio (`shared`)

- `ProfileStore.normalize`: a conta padrão criada passa a ter `configDir = CcAgentsSeatsForAirPaths.toPortable(paths.profileConfigDir(Profile.DEFAULT_ID))`.
- Migração: uma entrada `default` com `configDir` ausente ou `null` recebe esse mesmo valor. Um `configDir` não nulo (editado à mão) nunca é trocado.
- `ProfileStore.load`: a condição `complete` também exige que a conta padrão tenha `configDir` não nulo, para a migração ser gravada uma vez com `JsonFiles.update`, que já usa o lock.
- KDoc em inglês em `Profile.configDir` e em `ProfileStore.load`: nenhuma conta usa `~/.claude` como pasta de configuração, e `null` só aparece em arquivos antigos, migrados no `load`.

### [x] 2. Preparar a pasta da conta padrão (plugin)

- `ProfileOperations.repairSharing`: remover `if (profile.isDefault) continue` e manter `val dir = profile.configDir ?: continue`. Atualizar o KDoc ("every profile with its own folder").
- `CcAgentsSeatsForAirStartup.checkSharing`: antes de `repairSharing`, anotar se `paths.profileConfigDir(Profile.DEFAULT_ID)` ainda não existe. Se não existia e passou a existir, mostrar uma vez a notificação `notification.defaultAccount.ownFolder`: a conta padrão agora tem pasta própria para não duplicar chats no Air, entre em **Settings > AI > Air > CC Agents Seats for Air** e clique em **Sign In…**. A notificação tem uma ação que abre essas configurações.
- Bundle (EN e pt-BR): chaves novas nos dois arquivos.

### [x] 3. Pasta legada no bridge (`ClaudeDirs.kt`)

- Criar `internal fun legacyClaudeDirOf(profile: Profile, paths: CcAgentsSeatsForAirPaths): Path?`. Ela devolve `paths.defaultClaudeDir` quando `profile.isDefault` e `claudeDirOf(profile, paths)` é outra pasta (comparar com `toAbsolutePath().normalize()`), e `null` nos outros casos. KDoc: a pasta legada só é lida, ou copiada a partir dela, e nunca recebe escrita.

### [x] 4. Lista, abertura e exclusão com a pasta legada (`SessionManager.kt`)

- **`listSessions`:**
  - Depois de montar `listed` com a pasta própria, quando `legacyClaudeDirOf(bridgeProfile)` não é nulo, acrescentar `TranscriptIndex(legacy).list(cwd)` para os ids que não estão em `listed` nem em `hidden`.
  - No laço origem → conta, quando `account` é a conta padrão e `summary` da pasta própria dá `null`, usar `summary` da pasta legada. Isso cobre as associações antigas com `account=default`, por exemplo `0d6da34e`.
- **`createSession`:**
  - Antes de calcular `resumed`, quando `resumeIfPossible`, `legacyClaudeDirOf(account)` não é nulo, `!transcriptExists(account, sessionId)` e existe `<legacy>/projects/*/<id>.jsonl`, chamar `TranscriptTransfer.copy(legacy, claudeDirOf(account), sessionId)`.
  - Registrar `session/load legacy transcript copied entries=<n>` no log.
  - Se a cópia falhar (`IOException`, `UncheckedIOException` ou `SecurityException`), registrar só a classe da exceção e lançar `AcpError(INTERNAL_ERROR, messages.get("session.legacyCopyFailed"))`. Nunca iniciar com `--session-id` sobre um id que tem histórico: isso criaria um fork silencioso.
  - A origem em `~/.claude` não é apagada.
  - Mensagem nova `session.legacyCopyFailed` em `bridge.properties` e `bridge_pt_BR.properties`.
- **`deleteSession`:** além dos `holders`, quando `legacyClaudeDirOf(bridgeProfile)` (ou o da conta padrão, se ela estiver em `holders`) não é nulo, chamar `deleteTranscript` na pasta legada, com o mesmo log e a mesma contagem parcial. Assim, excluir um chat no agente padrão continua apagando o arquivo de `~/.claude`, como hoje.
- **Fica como está:** `transcriptExists`, `replayTranscript` (lê a pasta própria, que já tem a cópia), `Session.applyPendingAccount` e `removeWatchedOrigin`.

### [x] 5. Documentação

- **ADR-011 (novo), "The default account gets its own config folder":**
  - Contexto, com as evidências desta análise.
  - Decisão: tarefas 1 a 4.
  - Alternativas: esconder a linha com os internos do Air (proibido), `--no-session-persistence` (perde o resume), mover o arquivo depois de cada turno (o Air registra em menos de 1 s).
  - Consequências: um Sign In; `~/.claude.json` deixa de valer para a conta padrão, como já acontece nas outras contas, o que inclui servidores MCP de escopo de usuário e a confiança por projeto; chats antigos abertos no plugin divergem da cópia em `~/.claude`; o Sign Out da conta padrão deixa de deslogar o terminal.
  - Marcar a alternativa recusada do ADR-003 e o ADR-004 (linha 19) como substituídos pelo ADR-011, com uma linha de status em cada um. O ADR-009 continua valendo para `configDir` apontado à mão para `~/.claude`.
- **README (EN e pt-BR):**
  - Trocar "The default account uses `~/.claude` and does not set `CLAUDE_CONFIG_DIR`…" pela regra nova.
  - Acrescentar uma seção "Upgrading to <versão>": Sign In uma vez, o histórico de `~/.claude` continua na lista e é copiado ao abrir, e a linha nativa de chats antigos pode ser apagada sem perder o chat depois que ele for aberto no plugin.
  - Tirar de "Known limitations" o item da linha gêmea.
- **`CHANGELOG.md`, `[Unreleased]`:**
  - `### Fixed`: os chats da conta padrão não aparecem mais duas vezes no Air.
  - `### Changed`: a conta padrão usa a própria pasta e pede um novo Sign In.
- **`docs/architecture.md` (≈61) e `docs/api.md` (≈26):** atualizar a regra de pastas.
- **`docs/manual-test.md`:** acrescentar o teste manual (Validation Commands) e marcar A13 como verificado em 2026-12-15.

### [x] 6. Testes de regressão

**`shared` (JUnit 5), `ProfileStoreTest.kt`:**

- `a new profiles file gives the default profile its own config folder`
- `a default profile with a null configDir is migrated once to its own folder` (a segunda `load` não reescreve o arquivo: comparar o mtime ou o conteúdo)
- `a hand-edited configDir of the default profile is kept`
- Ajustar `ProfileStoreTest.kt:46` (`assertNull(default.configDir)`) e o fixture da linha ≈184, que monta a conta padrão com `"configDir":null`.

**Plugin (JUnit 4), `ProfileOperationsTest.kt`:**

- `repairSharing prepares the default profile folder too` (links e `CLAUDE.md` em `profiles/default/claude`).
- Ajustar os testes que esperam que a conta padrão seja pulada.

**`bridge` (JUnit 5), `SessionManagerTest.kt`:**

- Fixtures: os testes que gravam transcritos da conta padrão em `paths.defaultClaudeDir` passam a gravar em `paths.profileConfigDir(Profile.DEFAULT_ID)` (helper `defaultDir()`). Os testes do ADR-009 (≈1498, ≈1570, ≈1645 e ≈1700) passam a montar a conta padrão com `configDir` apontado à mão para `paths.defaultClaudeDir`, para continuar cobrindo `removeWatchedOrigin`.
- Novos:
  - `the default account starts claude with its own config folder`: `CLAUDE_CONFIG_DIR` é `profiles/default/claude` e `--settings ~/.claude/settings.json` está presente. Antes da correção, falha.
  - `a new chat of the default account writes nothing under the user claude folder`: o fake runner recebe a pasta da sessão; nada em `~/.claude/projects`.
  - `listSessions of the default account shows legacy transcripts from the user claude folder`.
  - `listSessions prefers the own folder when an id exists in both`.
  - `loadSession of a legacy chat copies it to the own folder, resumes it there and keeps the origin`.
  - `loadSession fails when the legacy copy fails and does not start claude`.
  - `deleteSession of the default account also deletes the legacy copy`.
  - `listSessions of the origin falls back to the legacy transcript of an old default association`.
- Conferir que `ClaudeCommandTest` (`settingsOmittedWhenConfigDirNullEvenIfFileExists`, `inheritedConfigDirIsRemovedWhenConfigDirNull`) e `CommandProbeTest` (≈39-56) continuam verdes: eles testam `configDir == null`, que segue válido para arquivos antigos.

### [x] 7. Rodar os Validation Commands

### Status (2026-12-15)

- [x] 1. `ProfileStore`: conta padrão nova e migrada com `configDir = profiles/default/claude`; valor editado à mão é mantido.
- [x] 2. `repairSharing` prepara a pasta da conta padrão; notificação `notification.defaultAccountOwnFolder.*` com ação para abrir as configurações. O título ficou "Sign in to the default account" (sem "again"), porque numa instalação nova a notificação também aparece.
- [x] 3. `legacyClaudeDirOf` em `ClaudeDirs.kt`.
- [x] 4. `listSessions`, `createSession` → `adoptLegacyTranscript`, `deleteTranscript`/`deleteTranscriptIn` e `transcriptExistsIn` em `SessionManager.kt`; mensagem `session.legacyCopyFailed` nos dois idiomas.
- [x] 5. ADR-011 novo; notas em ADR-003, ADR-004 e ADR-009 (A13 marcado como verificado); README (EN e pt-BR, seção "Upgrading to 0.1.18"); CHANGELOG; `architecture.md`, `api.md`, `manual-test.md` (A15).
- [x] 6. Testes: 3 novos em `ProfileStoreTest`, 1 em `ProfileOperationsTest` e 7 em `SessionManagerTest`. 22 testes existentes do bridge foram ajustados: fixtures da conta padrão em `defaultDir()`, `CLAUDE_CONFIG_DIR` esperado = pasta própria, e os testes do ADR-009 com `defaultOnUserClaudeFolder()`. Mudança em relação ao plano: em `switching the account without a turn copies the transcript…` a origem agora é mantida, porque a pasta própria da conta padrão não é vigiada pelo Air; o teste também confere que nada foi gravado em `~/.claude`.
- [x] 7. `:shared:test` 89, `:bridge:test` 392 e `test` do plugin 86, todos sem falhas (com `--rerun-tasks`). `bumpBuild` → 0.1.18; `buildPlugin` gerou `build/distributions/cc-agents-seats-for-air-0.1.18.zip`. O teste manual no Air (A15) fica com o usuário. A reprodução "antes da correção" não foi rodada separadamente: as 21 falhas da primeira rodada do bridge, com o código novo e os testes antigos, mostraram a mudança de comportamento.
- O `gradlew` está sem permissão de execução no repositório; os comandos rodaram com `sh ./gradlew`.
- Outra sessão criou `specs/stop-before-first-reply-breaks-chat.md` ao mesmo tempo; nada dela foi tocado.

## Validation Commands

```bash
# Antes da correção: o teste novo "the default account starts claude with its own config folder" falha.
./gradlew :bridge:test --tests 'br.com.ksfreitas.ccagentsseatsforair.bridge.session.SessionManagerTest'

# Depois: tudo verde.
./gradlew :shared:test :bridge:test test

# Zip para o teste manual (bumpBuild em chamada separada, como manda o AGENTS.md).
./gradlew bumpBuild
./gradlew buildPlugin -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"
```

Teste manual no Air, depois de instalar o zip e reiniciar o IDE:

1. A notificação de novo login aparece uma vez. Em Settings, a conta padrão aparece deslogada; **Sign In…** funciona.
2. `ls ~/.cc-agents-seats-for-air/profiles/default/claude` mostra `skills`, `agents`, `commands` e `plugins` como links, e `CLAUDE.md`.
3. Chat novo em **Claude Code · <conta padrão>**, um prompt. Esperado: uma só linha na lista. `grep "identity registered.*claude:<id>" ~/Library/Logs/JetBrains/IntelliJIdea2026.3/idea.log` não acha nada, e `ls ~/.claude/projects/<cwd>/ | grep <id>` não acha nada.
4. Abrir um chat antigo da conta padrão (listado a partir de `~/.claude`). Esperado: o histórico aparece, o próximo prompt continua a conversa, `<id>.jsonl` passa a existir em `profiles/default/claude/projects/<cwd>/` e o arquivo em `~/.claude` continua lá.
5. `claude` no terminal continua logado e com o histórico de `~/.claude`.

## Notes

- **Decisões tomadas por padrão.** As perguntas ao usuário não foram respondidas, então valem estes padrões; qualquer um pode ser revisto antes do `/codeadvisor-dev:implement`:
  - a pasta legada nunca é apagada ao abrir um chat antigo;
  - não há opção para voltar a usar `~/.claude`.
- **Sem dependência nova.** Nenhum uso de API interna do Air, e as regras de credenciais do AGENTS.md são respeitadas: o login novo é feito só por `claude auth login`.
- **Carregamento sem reinício.** Se o plugin for carregado sem reiniciar o IDE, a pasta e os links só são criados na próxima partida (ou em **Repair Sharing**). Até lá, o `claude` da conta padrão cria a pasta vazia, sem skills. Isso é aceitável porque a atualização pede login de qualquer jeito.
- **Sinal para a revisão.** Uma `Profile.isDefault` que ainda signifique "usa `~/.claude"` é um bug. Hoje o `grep` só acha `isDefault` em regras de remoção (`ProfileStore.remove`, `ProfileOperations.kt:124`, Settings) e em `repairSharing`, que muda na tarefa 2.
- **Cuidado imediato, até a correção sair:** na conta padrão, não apague a linha nativa nem a abra. O `8bad3210` provavelmente já perdeu o histórico anterior às 16:30:40.
