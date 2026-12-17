# Feature: Valores do settings pré-selecionados na barra e sugestão de próximo prompt no Air

## Status (2026-12-16)

- [x] **Item 3** (passos 2, 3, 4 e a parte do item 3 do passo 14): implementado. `ClaudeSettingsDefaults` e o modelo extra em `ModeOptions` e `ClaudeCommand` (`isCustomModelId`). A pré-seleção fica em `SessionManager.settingsDefaults`, que nunca lança: um `configDir` inválido devolve os padrões. Documentado no README, no CHANGELOG, em `docs/api.md` e em `docs/manual-test.md` (A23). Testes do bridge e do shared passando.
  - Mudança durante a execução: o teste do perfil com caminho inválido falhou, porque o `Path.of` lançava `InvalidPathException`. A leitura foi isolada num try/catch.
  - O resolvedor recebe `env: (String) -> String?` em vez de um `Map`, e o `BridgeEnvironment.variable` foi criado para isso.
- [x] **Item 4** (passos 1, 5 a 13): implementado em 2026-12-16 e lançado na 0.1.30, com mudanças em relação a este plano.
  - **Fase 0 superada.** Nas 5 primeiras tentativas não veio sugestão. Numa conversa de 3 turnos com o `claude` 2.1.347, com `--prompt-suggestions`, `CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=1` e a entrada aberta, veio `{"type":"prompt_suggestion","suggestion":"…","uuid","session_id","written_at"}` logo depois do `result` dos turnos 2 e 3, e nenhuma no turno 1.
  - **Sem espera e sem linha impressa** (decisão do dono). A espera de até 5 s e o `💡 Sugestão:` dos passos 8 e 14 seguravam a fila do Air. Em vez disso, a resposta fecha no `result`, e o bridge aceita a sugestão em segundo plano por até 5 s (`Session.SUGGESTION_WINDOW_MILLIS`). Ele descarta a sugestão se outro turno começou ou se a opção foi desligada, e apaga `run/suggestions/<sessionId>.json` quando começa um turno novo.
  - **Versão mínima.** A flag e a variável só são passadas com o `claude` 2.1.287 ou mais novo.
  - **Plugin.** O `PromptSuggestionWatcher` lê a pasta a cada 300 ms (sem `WatchService`, que no macOS só verifica a cada alguns segundos). O `PromptSuggestionInbox` pega o arquivo por renomeação atômica, aceita só `createdAt` a até 10 s do momento atual e `sessionId` em formato UUID.
  - **Preenchimento.** O `AirPromptInput` acha a aba por `getAgentSessionId` (Air 263.8311.230) ou por `getThreadIdentity` (263.8311.190), chama `applyPromptText` e seleciona o texto todo. Ele nunca escreve sem achar o campo e nunca substitui texto já digitado.
  - **Code review:** `specs/codereview/codereview-prompt-suggestions.md`, com 19 tarefas, todas resolvidas.
  - **Falta:** o teste manual A24 num Air real.

## Feature Description

Duas melhorias no chat do Air:

1. **Valores do settings já selecionados (item 3).** Hoje a barra do chat abre com **Account default** (modelo), **Default** (esforço) e **Ask before actions** (modo), e o bridge não sabe o que o `claude` vai usar. Com a mudança, ao abrir ou carregar um chat o bridge lê os arquivos de settings do Claude Code e as variáveis de ambiente, e deixa selecionado na barra o modelo, o esforço e o modo efetivos. O valor "Default" continua na lista para quem quiser deixar o `claude` decidir.
2. **Sugestão de próximo prompt (item 4).** Uma opção nova nas configurações do plugin, **desligada por padrão**. Quando ligada, o bridge roda o `claude` com `--prompt-suggestions`, lê a mensagem `prompt_suggestion`, imprime a sugestão no fim da resposta com um separador, e o plugin preenche a caixa de entrada daquele chat no Air **por reflection** e seleciona todo o texto. Assim, digitar substitui a sugestão, e Enter a envia.

## User Story

Como usuário do Air com o Claude Code, quero ver na barra o modelo, o esforço e o modo que o meu settings realmente define, e quero que a sugestão de próximo prompt do Claude Code apareça na caixa de entrada como no terminal, para não ter que adivinhar os padrões nem redigitar a próxima pergunta.

## Problem Statement

- **Item 3.** A barra mostra rótulos genéricos ("Account default", "Default") que escondem o valor real. Além disso, o bridge sempre passa `--permission-mode default` (`bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/ClaudeCommand.kt:90`), o que **anula** o `permissions.defaultMode` do settings do usuário.
- **Item 4.** O terminal mostra uma sugestão do próximo prompt depois de cada resposta, e o Air não. O `claude` 2.1.347 tem `--prompt-suggestions`: no modo print com stream-json, ele emite uma mensagem `prompt_suggestion` depois de cada turno. Hoje o bridge não passa a flag, e o `StreamJsonMapper` descartaria a mensagem (`logIgnored`). O ACP não tem como preencher a caixa de entrada do cliente, e o AGENTS.md proíbe reflection nos módulos internos do Air.

## Solution Statement

**Item 3, no bridge.** Um leitor novo, `ClaudeSettingsDefaults`, resolve `model`, `effortLevel` e `permissions.defaultMode` na mesma ordem de prioridade do Claude Code:

1. as variáveis de ambiente `ANTHROPIC_MODEL` e `CLAUDE_CODE_EFFORT_LEVEL`, só para modelo e esforço;
2. `~/.claude/settings.json`, mas só quando o bridge o passa com `--settings`, ou seja, quando `configDir != null` e o arquivo existe (mesma regra de `ClaudeCommand.userSettingsArgs`); passado pela linha de comando, ele vale mais que os arquivos de projeto;
3. `<cwd>/.claude/settings.local.json`;
4. `<cwd>/.claude/settings.json`;
5. `<configDir da conta>/settings.json`.

O primeiro valor válido de cada chave vence.

`SessionManager.createSession` aplica o resultado aos campos `mode`, `model` e `effort` da `Session`, em `session/new` e em `session/load`, porque hoje o load já volta aos padrões. Com o valor selecionado, o bridge passa a enviar `--model` e `--effort` de forma explícita. O resultado é o mesmo, mas o valor fica fixo no chat. Um modelo que não está na lista fixa (por exemplo `claude-opus-5-5` ou `opus[1m]`) entra como **valor extra** da opção, com o próprio id como rótulo.

**Item 4, em quatro partes:**

1. **Opção.** O campo `promptSuggestions` (booleano, padrão `false`) vai para o `profiles.json`, no mesmo molde do `useIdeMcp`: getter e setter no `ProfileStore`, e uma caixa de seleção na tela de configurações. O bridge já relê o `profiles.json` a cada `newSession`/`loadSession` (`SessionManager.kt:47`), então não é preciso regravar o `acp.json`. A mudança vale para os próximos processos `claude`.
2. **Bridge.**
   - Com a opção ligada, `ClaudeCommand.build` acrescenta `--prompt-suggestions`.
   - O `StreamJsonMapper` mapeia `prompt_suggestion` para `MapperOutput.PromptSuggestion(text)`.
   - A `Session`:
     1. imprime `\n\n---\n💡 <rótulo do bundle> <texto>` como `agent_message_chunk` enquanto o turno ainda está aberto;
     2. grava `~/.cc-agents-seats-for-air/run/suggestions/<sessionId>.json` (`{"sessionId","text","createdAt"}`) de forma atômica.
   - Como a sugestão pode chegar **depois** do `result`, com a opção ligada a `Session` espera no máximo `SUGGESTION_WAIT_MILLIS` (5 s) após o `result` antes de fechar o `session/prompt`. Se a sugestão chegar depois desse prazo, ela não é impressa, mas o arquivo ainda é gravado.
3. **Plugin, observador.** O `PromptSuggestionWatcher` (serviço de aplicação, `Disposable`) observa a pasta com `java.nio.file.WatchService` numa thread daemon, fora da EDT. Ele roda só enquanto a opção estiver ligada. Para cada arquivo: lê, apaga, descarta se tiver mais de 60 s e chama `AirPromptInput.fill(sessionId, text)` na EDT.
4. **Plugin, reflection (`AirPromptInput`).** Usa só métodos **públicos**, sem `setAccessible`:
   - Percorre `FileEditorManager.getInstance(project).openFiles` de cada projeto aberto e acha o arquivo cuja classe é `com.intellij.air.thread.view.AgentThreadViewVirtualFile` e cujo `getAgentSessionId().getValue()` é igual ao `sessionId` (fato: o Air cria esse id com `new AgentSessionId(clientSession.getSessionId())`, ou seja, é o id ACP).
   - Pega os componentes dos editores dessa aba e procura na árvore Swing uma instância de `com.intellij.air.frontend.session.view.gui.screen.ThreadGuiThreadScreen` (classe pública, `JPanel`).
   - Pelo class loader dessa instância, monta `com.intellij.air.shared.prompt.AgentPromptSubmittedText(text, AgentPromptTextMode.REPLACE)` (construtor público) e chama `applyPromptText(...)`, que é público e está na interface `AgentThreadViewContent`.
   - Se faltar alguma classe ou método, ou se a chamada devolver `false`, cai para o `com.intellij.ui.EditorTextField` (API pública da plataforma) encontrado dentro da tela, com `setText`.
   - Depois, seleciona tudo: `editor.selectionModel.setSelection(0, document.textLength)` e o cursor no fim.
   - **Não sobrescreve um rascunho:** se a caixa já tiver texto, não faz nada.

A reflection fica isolada num único arquivo, liberado de forma explícita no `ArchitectureRulesTest` e no AGENTS.md, e registrada no ADR-017 com o risco aceito pelo dono em 2026-12-16. Se o Air mudar, o recurso para de preencher: o plugin registra um aviso uma única vez, a sugestão continua impressa na resposta e nada quebra.

## Relevant Files

**Bridge**
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/ModeOptions.kt`:
  - listas fixas `MODE_IDS` (:39), `MODEL_IDS` (:72) e `EFFORT_IDS` (:75);
  - `isValid` (:110-121) e `configOptions(settings, accounts, messages)` (:142);
  - `namedValue` (:278), que hoje exige uma chave de bundle por valor;
  - o modelo extra precisa de uma variante sem chave de bundle.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/ClaudeCommand.kt`:
  - cópias `MODES`, `MODELS` e `EFFORTS` (:25-29) e os `require` (:73-82);
  - argumentos fixos (:83-91) e `userSettingsArgs` (:119-122);
  - o modelo extra precisa passar no `require`, e `--prompt-suggestions` entra aqui.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/Session.kt`:
  - construtor (:142-158), campos de opção (:173-180) e `currentSettings()`;
  - `onLine` (:825-859), que fecha o turno no `TurnEnd`, e `runTurn` (:472-497);
  - `sendText` (:1108-1119) e o caminho do MCP config em `run/` (:1126).
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManager.kt`:
  - `newSession` (:93-106), `loadSession` (:151-169) e `createSession` (:274-302);
  - `setOption` (:448-475) e `configOptions` (:504-514).
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/ClaudeDirs.kt`: `claudeDirOf(profile, paths)`.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/StreamJsonMapper.kt`:
  - `MapperOutput` (:16-48);
  - `mapLocked` (:199-225), com o ramo novo para `prompt_suggestion`;
  - `mapSystem` (:249-268).
- `bridge/src/main/resources/i18n/bridge.properties` e `bridge_pt_BR.properties`: o rótulo da sugestão.

**Shared**
- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/ProfileStore.kt`: o padrão do `useIdeMcp` (:118-119, :197, :217) e `ProfilesConfig`.
- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/Profile.kt`: `ProfilesConfig` (:50-56).
- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/CcAgentsSeatsForAirPaths.kt`: `runDir` (:25), onde entra o `suggestionsDir`.
- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/JsonFiles.kt`:
  - `readObject(path, quarantine = false)`, para nunca renomear um settings do usuário;
  - `writeObject`, que grava de forma atômica.

**Plugin**
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/settings/CcAgentsSeatsForAirConfigurable.kt`: a caixa `useIdeMcp` (:198-200, :113, :598-600, :252-256), como molde da nova.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/profiles/ProfileService.kt` (:63-66) e `ProfileOperations.kt` (:99-102): `setUseIdeMcp`, como molde.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/startup/CcAgentsSeatsForAirStartup.kt`: liga o observador, e `catalog/CatalogAppListener.kt` o desliga em `appWillBeClosed`.
- `src/main/resources/messages/CcAgentsSeatsForAirBundle.properties` e `_pt_BR.properties`: `settings.promptSuggestions` e `settings.promptSuggestions.comment`.
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/ArchitectureRulesTest.kt`: proíbe `com.intellij.air.` (:89-97) e já tem uma exceção por arquivo (:100, `AirRegistryKey.kt`) que serve de molde.
- `AGENTS.md`: o parágrafo sobre os internos do Air ganha a exceção.

**Documentação:** `README.md` (lista dos seletores, em inglês :83-92 e em português :300-305, mais uma seção nova), `CHANGELOG.md` (`[Unreleased]`), `docs/api.md` (opções e tipos stream-json), `docs/architecture.md` (canal de sugestões), `docs/manual-test.md` e `docs/adr/` (o próximo número livre é o 017).

### New Files

- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/ClaudeSettingsDefaults.kt`: resolve modelo, esforço e modo a partir dos settings e do ambiente.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SuggestionOutbox.kt`: grava `run/suggestions/<sessionId>.json`.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/ClaudeSettingsDefaultsTest.kt` (JUnit 5).
- `bridge/src/test/resources/streamjson/prompt-suggestion-turn.jsonl`: fixture capturada na Fase 0.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/air/AirPromptInput.kt`: o **único** arquivo com nomes de classe `com.intellij.air.` e com reflection.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/air/PromptSuggestionWatcher.kt`: serviço de aplicação com o `WatchService`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/air/PromptSuggestionFile.kt`: leitura e validação do arquivo, em função pura e testável.
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/air/PromptSuggestionFileTest.kt` (JUnit 4).
- `docs/adr/017-prompt-suggestions-and-air-input-reflection.md`.

## Implementation Plan

### Phase 1: Foundation

- **Fase 0 (verificação que bloqueia o item 4).** Fazer o `claude` emitir um `prompt_suggestion` no modo `-p` com stream-json, capturar a fixture e anotar o formato e a ordem em relação ao `result`.
  - Se não sair nenhuma sugestão, o item 4 para aqui e volta ao dono; o item 3 segue sozinho.
  - Já foram tentados em 2026-12-16, sem nenhuma sugestão:
    - só a flag;
    - a flag com `CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=1`;
    - `initialize` com `promptSuggestions: true`;
    - a pasta da conta Personal, com `--settings`.
  - O `~/.claude.json` tem `promptSuggestionUnusedStreak: 21`, o que sugere que o `claude` deixa de sugerir depois de muitas sugestões ignoradas.
- Leitor `ClaudeSettingsDefaults` e seus testes.
- `promptSuggestions` no `profiles.json` (shared) e `suggestionsDir` nos caminhos.

### Phase 2: Core Implementation

- **Item 3:**
  - valores pré-selecionados em `createSession`;
  - modelo extra em `ModeOptions` e `ClaudeCommand`;
  - testes no `SessionManagerTest` e no `ClaudeCommandTest`.
- **Item 4 no bridge:**
  - flag `--prompt-suggestions`;
  - `MapperOutput.PromptSuggestion`;
  - espera após o `result`;
  - impressão com separador;
  - `SuggestionOutbox`.

### Phase 3: Integration

- **Plugin:**
  - caixa de seleção;
  - `PromptSuggestionWatcher`;
  - `AirPromptInput` com seleção total;
  - exceção no `ArchitectureRulesTest` e no AGENTS.md.
- **Documentação:** ADR-017, README nas duas línguas, CHANGELOG, `docs/api.md`, `docs/architecture.md` e `docs/manual-test.md`.

## Step by Step Tasks

### 1. Fase 0: capturar a sugestão (bloqueia os passos 7 a 13)

- Numa pasta vazia em `/tmp`, rodar o `claude` com `-p --input-format stream-json --output-format stream-json --verbose --no-session-persistence --prompt-suggestions --model haiku`, com a entrada aberta por cerca de 40 s após o primeiro turno, em conversas de 2 ou 3 turnos com perguntas abertas.
- Testar também com `CLAUDE_CONFIG_DIR` de uma pasta nova e vazia, que só funciona se essa pasta já tiver login. Se não tiver, pedir ao dono uma conta de teste. Isso descobre se o contador `promptSuggestionUnusedStreak` bloqueia a sugestão.
- **Nunca** zerar ou editar o `~/.claude.json` do usuário sem autorização.
- Resultado esperado:
  - a fixture `prompt-suggestion-turn.jsonl`, sem dados pessoais e com o `cwd` trocado por `CWD`;
  - o nome do campo do texto;
  - a posição relativa ao `result`;
  - o tempo entre o `result` e a sugestão.
- Se não houver nenhuma sugestão em 3 tentativas, parar e reportar.

### 2. `ClaudeSettingsDefaults` (bridge)

- `data class SettingsDefaults(val model: String?, val effort: String?, val mode: String?)` e `fun resolve(cwd: Path, configDir: Path?, userHome: Path, env: Map<String, String>): SettingsDefaults`.
- Ordem de prioridade: a da Solution Statement. O `~/.claude/settings.json` só conta quando `configDir != null` e o arquivo existe.
- Leitura com `JsonFiles.readObject(path, quarantine = false) { JsonObject(emptyMap()) }`. Erros de IO ou de JSON são ignorados.
- Validação:
  - **modelo:** se o valor em minúsculas está em `MODEL_IDS` sem o `default`, vira esse id; senão, se casa com `^[A-Za-z0-9._:\[\]-]{1,80}$`, é aceito como extra; senão, é ignorado;
  - **esforço:** precisa estar em `EFFORT_IDS` sem o `default`;
  - **modo:** precisa estar em `MODE_IDS`; `manual` vira `default`.
- Testes em `ClaudeSettingsDefaultsTest`:
  - prioridade entre todas as fontes;
  - o `~/.claude` ignorado quando `configDir` é nulo;
  - JSON corrompido ignorado e **não** renomeado;
  - valores desconhecidos;
  - `manual` vira `default`;
  - id de modelo completo;
  - variáveis de ambiente.

### 3. Modelo extra em `ModeOptions` e `ClaudeCommand`

- `configOptions` recebe `extraModel: String?` (por meio de `SessionSettings`). Quando ele não é nulo e não está em `MODEL_IDS`, entra um valor `{value = id, name = id}` logo após o `default`.
- `isValid(MODEL_CONFIG_ID, v)` aceita `v == extraModel` da sessão. O `SessionManager.setOption` passa o extra atual.
- `ClaudeCommand.build`: o `require` do modelo aceita os `MODELS` ou o padrão seguro do passo 2. O `fallbackModel` continua com as regras atuais.
- Testes no `ClaudeCommandTest`: `--model claude-opus-5-5` é aceito; `--model "a b"` é rejeitado.

### 4. Pré-seleção em `createSession`

- Em `SessionManager.createSession`, calcular `ClaudeSettingsDefaults.resolve(cwd, profile.configDir?.let(Path::of), paths.userHome, System.getenv())` e passar à `Session` como valores iniciais (novo parâmetro `initialSettings`, com padrão de "tudo default").
- Vale para `session/new` e para `session/load` quando a sessão não está aberta. Uma sessão já aberta mantém os seus valores.
- A troca de conta no meio do chat não recalcula os valores.
- Testes no `SessionManagerTest`:
  - com `~/.claude/settings.json` contendo `{"model":"opus","effortLevel":"high","permissions":{"defaultMode":"acceptEdits"}}` (o teste já grava esse arquivo, :154), `session/new` devolve `currentValue` `opus`, `high` e `acceptEdits`, e o `claude` recebe `--model opus --effort high --permission-mode acceptEdits`;
  - `setOption("model","default")` continua funcionando;
  - sem settings, tudo fica como hoje.

### 5. `promptSuggestions` no `profiles.json` (shared)

- `ProfileStore.setPromptSuggestions(Boolean)` e a leitura com padrão `false` (mesmo molde do `useIdeMcp`, :118-119, :197, :217). Campo novo em `ProfilesConfig`.
- `CcAgentsSeatsForAirPaths.suggestionsDir = runDir.resolve("suggestions")`.
- Teste no `ProfileStoreTest`: ida e volta, com padrão `false`.

### 6. Flag no `ClaudeCommand`

- Parâmetro `promptSuggestions: Boolean = false`. Quando `true`, `args += "--prompt-suggestions"` logo depois de `--include-partial-messages`.
- A `Session` recebe o valor do `ProfilesConfig` lido em `createSession`.
- Testes no `ClaudeCommandTest`: com e sem a flag.

### 7. `MapperOutput.PromptSuggestion` (bridge)

- Novo `data class PromptSuggestion(val text: String) : MapperOutput`. Ramo `"prompt_suggestion"` no `when` de `mapLocked`, que lê o campo confirmado na Fase 0. Texto vazio ou só espaços não produz saída.
- Ramo correspondente no `when (output)` de `Session.onLine` (:840), que não tem `else`.
- Teste no `StreamJsonMapperTest` com a fixture.

### 8. Espera após o `result` e impressão

- Com `promptSuggestions` ligado, no `TurnEnd` de um turno de prompt (não autônomo), a `Session` agenda o `complete` para daqui a `SUGGESTION_WAIT_MILLIS = 5000`, em vez de completar na hora.
- Se chegar um `PromptSuggestion` antes do prazo:
  - `sendText(separador + rótulo + texto)`;
  - grava o arquivo;
  - completa na hora.
- `session/cancel`, a saída do processo e um prompt novo completam na hora (sem esperar).
- Sugestão fora de turno: só grava o arquivo.
- Opção desligada: comportamento atual, sem espera.
- Bundle do bridge: `suggestion.label` = `Suggestion:` / `Sugestão:`. O separador é `\n\n---\n💡 **<rótulo>** <texto>`.
- Testes no `SessionManagerTest`, com runner falso:
  - a sugestão é impressa antes da resposta do `session/prompt`;
  - sem sugestão, a resposta sai em até cerca de 5 s;
  - um cancelamento durante a espera devolve `cancelled` na hora;
  - com a opção desligada, a resposta sai sem espera e nada é gravado.

### 9. `SuggestionOutbox` (bridge)

- `write(sessionId, text)`:
  - valida o `sessionId` com `^[A-Za-z0-9-]{1,64}$`;
  - grava `{"sessionId","text","createdAt"}` com `JsonFiles.writeObject` (atômico) em `suggestionsDir/<sessionId>.json`;
  - cria a pasta se faltar;
  - erros de IO só vão para o log.
- Testes: grava, sobrescreve e rejeita um id inválido.

### 10. Opção na tela de configurações (plugin)

- Caixa de seleção `settings.promptSuggestions` com o comentário `settings.promptSuggestions.comment`, nas duas línguas. O comentário avisa que:
  - cada sugestão é uma chamada extra ao modelo;
  - o preenchimento usa partes internas do Air e pode parar de funcionar numa atualização;
  - vale para os próximos chats ou depois de reiniciar o processo.
- Salva numa thread do pool (`ProfileService.setPromptSuggestions`, no molde de `setUseIdeMcp`). Depois de salvar, liga ou desliga o `PromptSuggestionWatcher`.

### 11. `PromptSuggestionFile` e `PromptSuggestionWatcher` (plugin)

- **`PromptSuggestionFile.parse(json: String, now: Long): Suggestion?`** (função pura):
  - recusa JSON inválido, `sessionId` fora do padrão e texto vazio;
  - recusa arquivos com mais de 60 s;
  - corta o texto em 4000 caracteres.
- **Watcher:**
  - serviço `@Service(APP)`, `Disposable`;
  - `start()` cria a pasta, processa os arquivos que já existem e registra `ENTRY_CREATE`/`ENTRY_MODIFY` numa thread daemon;
  - para cada arquivo: lê, apaga, faz o parse e chama `ApplicationManager.getApplication().invokeLater({ AirPromptInput.fill(...) }, ModalityState.any())`;
  - `stop()` fecha o `WatchService`.
- **Quem liga e desliga:** o startup liga se a opção estiver ativa; o `CatalogAppListener.appWillBeClosed` e o desligamento da opção desligam.
- Testes em `PromptSuggestionFileTest`.

### 12. `AirPromptInput` (plugin, reflection)

- **`fill(sessionId, text)`**, chamado na EDT:
  1. Para cada `ProjectManager.getInstance().openProjects`, percorrer `FileEditorManager.getInstance(project).openFiles` e ficar com os arquivos cujo `javaClass.name == "com.intellij.air.thread.view.AgentThreadViewVirtualFile"`. Chamar `getAgentSessionId` e depois `getValue` com `getMethod` (públicos) e comparar com o `sessionId`.
  2. Para cada `FileEditor` da aba, buscar na árvore Swing o componente cuja classe se chama `com.intellij.air.frontend.session.view.gui.screen.ThreadGuiThreadScreen`. A tela de terminal (TUI) fica de fora.
  3. Achar o `EditorTextField` da caixa de entrada dentro da tela (`UIUtil.findComponentsOfType`). Se o texto atual não estiver vazio, parar: é um rascunho do usuário.
  4. Com `screen.javaClass.classLoader`: `Class.forName("com.intellij.air.shared.prompt.AgentPromptTextMode", false, cl)`, pegar a constante `REPLACE`, montar `AgentPromptSubmittedText(String, AgentPromptTextMode)` e chamar `applyPromptText`.
  5. Fallback: se houver `ReflectiveOperationException`, `LinkageError` ou retorno `false`, usar `editorTextField.text = text`.
  6. Selecionar tudo: `editorTextField.editor?.let { it.selectionModel.setSelection(0, it.document.textLength); it.caretModel.moveToOffset(it.document.textLength) }`.
  7. Não pedir foco.
- **Falhas:** um `LOG.warn` por tipo de falha, uma vez por sessão da IDE (flag atômica). Nunca lançar exceção para fora.
- **Proibido:** `setAccessible`, `trySetAccessible`, `isAccessible = true`, ler campos privados (`inputArea`, `ref`), `Unsafe`, declarar dependência do plugin Air ou o namespace `jetbrains`.

### 13. Exceção no `ArchitectureRulesTest` e no AGENTS.md

- **No teste:** permitir `com.intellij.air.` só em `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/air/AirPromptInput.kt`, no molde da exceção do `AirRegistryKey.kt` (:100). Acrescentar um teste que falha se outro arquivo usar o prefixo. As outras regras continuam valendo para todos os arquivos, inclusive este.
- **No AGENTS.md:** no parágrafo dos internos do Air, acrescentar que a única exceção é o `air/AirPromptInput.kt`, que preenche a caixa de entrada do chat por reflection, só com métodos públicos e sem `setAccessible`, atrás de uma opção desligada por padrão; decidido pelo dono em 2026-12-16, com o risco de quebrar aceito (ADR-017).

### 14. Documentação

- **ADR-017** (`docs/adr/017-prompt-suggestions-and-air-input-reflection.md`): contexto, decisão, classes usadas, fallback, risco e como desligar.
- **README**, em inglês e em português:
  - seletores mostrando o valor do settings;
  - a nova opção e o custo extra.
- **`CHANGELOG.md`** (`[Unreleased]`).
- **`docs/api.md`:**
  - opções pré-selecionadas e valor extra de modelo;
  - `prompt_suggestion`;
  - `run/suggestions/`.
- **`docs/architecture.md`:** o canal bridge → plugin por arquivo.
- **`docs/manual-test.md`:** casos novos (ver Testing Strategy).

### 15. Rodar os Validation Commands

## Testing Strategy

### Unit Tests

- **Bridge (JUnit 5):**
  - `ClaudeSettingsDefaultsTest`;
  - `ClaudeCommandTest`: modelo extra, `--prompt-suggestions` e a regra do `--permission-mode` vinda do settings;
  - `StreamJsonMapperTest`: a fixture `prompt-suggestion-turn.jsonl`;
  - `SessionManagerTest`: pré-seleção em new e load, `setOption` com o modelo extra, espera, impressão, cancelamento durante a espera e opção desligada;
  - testes do `SuggestionOutbox`.
- **Shared (JUnit 5):** `ProfileStoreTest`, para o `promptSuggestions`.
- **Plugin (JUnit 4):**
  - `PromptSuggestionFileTest`;
  - `ArchitectureRulesTest`, com a exceção nova;
  - `BundleParityTest` e `BundleKeysInCodeTest`, que cobrem as chaves novas.

### Integration Tests

- `AcpAgentFlowTest`: `session/new` com settings de usuário devolve os `currentValue` pré-selecionados.
- **Manual no Air**, em `docs/manual-test.md`:
  1. Com `"model":"sonnet"` e `"effortLevel":"medium"` no `~/.claude/settings.json`, um chat novo mostra **Sonnet** e **Medium** na barra, e o log do bridge mostra `init model=` com Sonnet.
  2. Com a opção de sugestões ligada, depois de uma resposta, aparece o separador com a sugestão, e a caixa de entrada daquele chat vem preenchida com o texto todo selecionado. Digitar substitui, e Enter envia.
  3. Com dois chats abertos, a sugestão vai só para o chat certo.
  4. Com um rascunho digitado, a sugestão não o substitui.
  5. Com a opção desligada, nenhuma flag nova é passada e nenhum arquivo é criado em `run/suggestions/`.

### Edge Cases

- **Settings:**
  - corrompido ou com tipo errado (`"model": 3`): ignorado, sem renomear o arquivo;
  - modelo com espaço ou caracteres estranhos: ignorado;
  - `defaultMode: "manual"`: vira `default`;
  - o mesmo valor em várias fontes: vale o de maior prioridade.
- **Chats e sessões:**
  - um chat carregado (`session/load`) com a sessão já aberta mantém os valores atuais;
  - a sugestão chega depois dos 5 s: não é impressa, mas preenche a caixa;
  - uma sugestão durante um turno autônomo só grava o arquivo;
  - um cancelamento durante a espera devolve `cancelled` sem atraso.
- **Plugin:**
  - o chat está no tool window Agent Sessions e não numa aba de editor: não preenche (limitação documentada);
  - o Air muda as classes: o fallback `EditorTextField` é usado; sem ele, só o aviso no log;
  - dois projetos abertos: só o projeto cuja aba tem o `sessionId` é alterado;
  - arquivos antigos de sessões fechadas são descartados (mais de 60 s) e apagados.

## Acceptance Criteria

1. **Item 3:**
   - com `~/.claude/settings.json` contendo `model`, `effortLevel` e `permissions.defaultMode` válidos, um chat novo de qualquer conta abre com esses três valores selecionados;
   - o `claude` recebe `--model`, `--effort` e `--permission-mode` iguais a eles;
   - sem settings, a barra e a linha de comando ficam idênticas às de hoje;
   - um id de modelo fora da lista aparece como valor próprio na barra e é aceito no `set_config_option`.
2. **Item 4, opção desligada (padrão):** nenhuma diferença na linha de comando, na resposta nem no disco.
3. **Item 4, opção ligada:**
   - a sugestão aparece no fim da resposta, depois de `---` e do rótulo da língua do bridge;
   - a resposta do `session/prompt` nunca demora mais de 5 s além do `result`;
   - a caixa de entrada do chat certo fica com o texto da sugestão **inteiro selecionado**, sem roubar o foco e sem apagar um rascunho.
4. Nenhum uso de `setAccessible`, `trySetAccessible`, `isAccessible = true` ou `Unsafe`. O prefixo `com.intellij.air.` aparece só em `air/AirPromptInput.kt`, e o `ArchitectureRulesTest` garante isso.
5. Todas as chaves novas existem nos dois bundles do módulo correspondente.
6. O build, os testes dos três módulos e o build de release (`-Prelease`) passam.

## Validation Commands

Executar a partir da raiz do repositório, no macOS:

```bash
export JAVA_HOME=/Users/cassio/Library/Java/JavaVirtualMachines/openjdk-27.0.1.1/Contents/Home
./gradlew :shared:test :bridge:test
./gradlew test -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"
./gradlew build -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"
./gradlew build -Prelease
grep -rn "com.intellij.air\." src/main/kotlin shared/src/main/kotlin bridge/src/main/kotlin   # only air/AirPromptInput.kt
grep -rnE "setAccessible|trySetAccessible|isAccessible\s*=\s*true" src/main/kotlin shared/src/main/kotlin bridge/src/main/kotlin   # nothing
```

Depois, os casos manuais novos do `docs/manual-test.md` no Air, com um zip de versão nova: `./gradlew bumpBuild` numa chamada separada, depois o build.

## Clarification Needed

1. **Tempo máximo de espera pela sugestão depois do `result`.** Padrão: 5 s, numa constante. Mais tempo atrasa o fim de cada resposta quando a opção está ligada.
2. **Rascunho na caixa de entrada.** Padrão: não sobrescrever; a sugestão só fica impressa na resposta.
3. **Foco.** Padrão: não puxar o foco para a caixa de entrada. A seleção total é aplicada, e digitar substitui quando a caixa já tem o foco.
4. **Onde fica a opção.** Padrão: tela de configurações do plugin, global para todas as contas (`profiles.json`), e não como seletor por chat na barra.
5. **Troca de conta no meio do chat.** Padrão: mantém os valores atuais, sem recalcular pelo settings da conta nova.
6. **Fontes ignoradas.** Padrão: managed settings (`/Library/Application Support/ClaudeCode/managed-settings.json`) e o bloco `env` dentro dos settings ficam de fora da resolução.
7. **Item 4 se a Fase 0 falhar.** Padrão: parar o item 4, entregar só o item 3 e reportar ao dono, sem tentar contornar o contador `promptSuggestionUnusedStreak` no `~/.claude.json` do usuário.

## Notes

- **Reflection.** É uma exceção explícita ao AGENTS.md, pedida pelo dono em 2026-12-16 com o risco aceito. O `ArchitectureRulesTest` só pega padrões literais, por isso o passo 13 cria a lista de arquivos permitidos.
- **Classes verificadas com `javap`** no Air 263.8311.230, instalado em `~/Library/Application Support/JetBrains/IntelliJIdea2026.3/plugins/air-plugin`; o IDE ainda traz o 263.8311.190:
  - `ThreadGuiThreadScreen extends JPanel implements AgentThreadViewContent`, com `public boolean applyPromptText(AgentPromptSubmittedText)`;
  - `AgentThreadViewVirtualFile extends LightVirtualFile`, com `public AgentSessionId getAgentSessionId()`;
  - `AgentPromptSubmittedText` está em `intellij.air.shared.prompt.jar`.
  - Todos esses módulos são `visibility="internal"`.
- **Marketplace.** O Plugin Verifier não vê strings de reflection, então o build de release não deve acusar nada. Mesmo assim, a descrição do plugin não deve prometer o preenchimento.
- **`--permission-mode default`.** A ajuda do 2.1.347 não lista mais o `default` (agora é `manual`), mas a CLI ainda o aceita; testei em 2026-12-16. Fica fora deste escopo, mas vale um item próprio.
- **Sem dependências novas.**
