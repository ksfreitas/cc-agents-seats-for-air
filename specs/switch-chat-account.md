# Chore: Trocar a conta de uma conversa já aberta

## Chore Description

Hoje cada agente do Air ("Claude Code · Personal", "Claude Code · Codebit"...) sobe um bridge fixo em uma conta (`--profile <id>`), e cada `Session` guarda essa conta em `private val profile` (`bridge/.../session/Session.kt:130`). O Air não deixa mudar o agente de uma sessão existente, então uma conversa que bate o limite de uma assinatura não pode continuar na outra.

A mudança fica inteira no bridge:

1. **Opção "Conta" (`account`)**: um novo config option `select` na barra do chat, depois de Esforço, com todas as contas de `profiles.json` (valor = id do perfil, nome = nome do perfil). O valor atual é a conta em uso pela sessão (ou a pendente, se houver troca agendada).
2. **Troca agendada, como modelo e esforço**: `session/set_config_option` com `configId = "account"` só agenda a troca. Se houver turno em andamento, ela espera o turno terminar (mesmo mecanismo `restartRequested` de `Session.setOption`); sem turno, o processo vivo é parado na hora. O chat recebe um aviso de que a conta muda a partir da próxima mensagem.
3. **Cópia do histórico na hora da troca efetiva**: no próximo prompt, antes de subir o `claude`, o bridge (a) confere o login da conta nova pelo preflight já existente; (b) copia, da pasta `projects` da conta atual para a da nova, o `<sessionId>.jsonl` e a pasta `<sessionId>/` de cada pasta de projeto que os contenha, mantendo o mesmo nome de pasta de projeto; (c) grava a associação sessão → conta; (d) passa a usar a conta nova. A cópia acontece aqui, e não no `set_config_option`, porque só neste ponto o processo antigo já parou e o transcript está completo. Nada além desses dois caminhos é tocado: nenhuma credencial, `.claude.json`, Keychain ou token é lido ou copiado, e o conteúdo do transcript não é lido nem registrado em log (cópia de bytes com `Files.copy`).
4. **Continuação**: o `claude` sobe com o `CLAUDE_CONFIG_DIR` da conta nova e `--resume <id>`. Rótulo de conta (`_auth/status_update`), cache de login, uso (`UsageStore.recordCost/recordWindow`) e avisos de limite passam para a conta nova.
5. **Persistência**: um arquivo novo `~/.air-claude-accounts/session-accounts.json` registra, por sessão, a conta de origem, a conta atual e as contas que receberam cópia. Com ele, depois de reiniciar a IDE:
   - `session/load` / `session/resume` sob o agente original abrem a sessão na conta atual (replay e `--resume` a partir da pasta dela);
   - `session/list` do agente original mostra a conversa com título e data do transcript da conta atual (inclusive quando ela só existe lá);
   - `session/list` dos outros agentes esconde a cópia, para a conversa não aparecer duplicada;
   - `session/delete` apaga o transcript em todas as contas que o receberam e remove a entrada.
6. **O que não muda**: a linha da conversa na lista do Air continua sob o agente original, com o nome dele. O plugin da IDE, o `acp.json` e os argumentos do bridge não mudam.

Falhas:

- Conta nova sem login: a mensagem `profile.notConnected` sai com o nome da conta nova, o turno termina sem subir o `claude`, nada é copiado e a troca continua pendente (o usuário entra na conta ou volta o seletor).
- Falha na cópia ou ao gravar `session-accounts.json`: a troca é cancelada, a sessão continua na conta atual, o chat recebe `account.switchFailed` e um `config_option_update` com a conta atual; o turno segue na conta atual.
- Conta escolhida que não existe em `profiles.json`: `INVALID_PARAMS` "Unsupported value for account: <id>", como as outras opções.

## Relevant Files

- `bridge/src/main/kotlin/br/com/ksfreitas/airclaudeaccounts/bridge/session/ModeOptions.kt`: `SessionSettings`, ids, `isKnown`/`isValid` e `configOptions(...)`. Ganha `ACCOUNT_CONFIG_ID = "account"`, o campo `account` em `SessionSettings` e o item da opção na lista. Como os valores vêm de `profiles.json`, `isValid` não valida `account`; quem valida é o `SessionManager`.
- `bridge/src/main/kotlin/br/com/ksfreitas/airclaudeaccounts/bridge/session/Session.kt`: `profile` vira estado mutável sob `lock` (mais `pendingProfile`); `setAccount`, `currentSettings`, `profileName`, `runPreflight` (login da conta alvo), `ensureProcess` (cópia + troca antes do `ClaudeCommand.build`), uso por `profile.id` (linhas ~674 e ~689) e `limitStatuses` (zerado na troca).
- `bridge/src/main/kotlin/br/com/ksfreitas/airclaudeaccounts/bridge/session/SessionManager.kt`: `setOption` (validação de `account` contra `profiles.json`), `newSession` (responde `session.currentSettings()`), `loadSession`/`createSession` (conta vinda de `session-accounts.json`), `listSessions` (filtro e título da conta atual), `deleteSession` (apaga em todas as cópias), novo `configOptions(sessionId)`.
- `bridge/src/main/kotlin/br/com/ksfreitas/airclaudeaccounts/bridge/acp/AcpAgent.kt`: linhas 138, 181 e 237 trocam `ModeOptions.configOptions(result.settings, messages)` por `sessions.configOptions(sessionId)`; KDoc de `setConfigOptionRequest` (lista de ids).
- `bridge/src/main/kotlin/br/com/ksfreitas/airclaudeaccounts/bridge/session/AcpClient.kt`: sem mudança de interface (`sendAuthStatus` e `sendUpdate` já bastam); citado porque a troca reenvia `_auth/status_update`.
- `bridge/src/main/kotlin/br/com/ksfreitas/airclaudeaccounts/bridge/claude/TranscriptIndex.kt`: ganha `summary(cwd, sessionId): TranscriptSummary?` público (reusa o `summaryOf` privado) para o `listSessions` ler título e data na conta atual.
- `shared/src/main/kotlin/br/com/ksfreitas/airclaudeaccounts/shared/AirClaudeAccountsPaths.kt`: novo `sessionAccountsFile` (`home/session-accounts.json`).
- `shared/src/main/kotlin/br/com/ksfreitas/airclaudeaccounts/shared/JsonFiles.kt`: `update(...)` e `readObject(...)` para ler e gravar o arquivo novo de forma atômica e com lock (sem mudança).
- `bridge/src/main/resources/i18n/bridge.properties` e `bridge_pt_BR.properties`: chaves novas (ver passo 2). `BridgeMessagesTest` já exige paridade de chaves e de placeholders.
- `bridge/src/test/kotlin/.../session/SessionManagerTest.kt`: testes novos; `FakeEnv` (linha ~1070) precisa responder login por `configDir` para o teste de conta sem login.
- `bridge/src/test/kotlin/.../acp/AcpAgentFlowTest.kt`: o teste "session new answers eight config options with the mode first" (linha ~168) passa a nove; testes novos de `set_config_option` com `account`.
- `shared/src/test/kotlin/.../shared/AirClaudeAccountsPathsTest.kt`: caminho novo.
- `README.md`: listas de seletores (EN 65-73, PT 222-230), "Accounts and sharing"/"Contas e compartilhamento" (EN 108, PT 265: "Chats on a fixed account always use that account" deixa de ser verdade).
- `CHANGELOG.md`: entrada em `## [Unreleased]` / `### Added`.
- `docs/manual-test.md`: roteiro manual da troca.
- `specs/claude-chat-multi-account/spec.md`: FR-005 (linha 61) diz que a sessão fica "presa ao perfil escolhido ao abri-la"; recebe nota de emenda.

### New Files

- `bridge/src/main/kotlin/br/com/ksfreitas/airclaudeaccounts/bridge/claude/TranscriptTransfer.kt`: copia o transcript de uma sessão entre duas pastas de configuração do claude.
- `bridge/src/main/kotlin/br/com/ksfreitas/airclaudeaccounts/bridge/session/SessionAccounts.kt`: leitura e gravação de `session-accounts.json`.
- `bridge/src/test/kotlin/br/com/ksfreitas/airclaudeaccounts/bridge/claude/TranscriptTransferTest.kt`
- `bridge/src/test/kotlin/br/com/ksfreitas/airclaudeaccounts/bridge/session/SessionAccountsTest.kt`

## Step by Step Tasks

Convenções em todos os passos: Kotlin, comentários e KDoc em inglês, JSON só pela API em árvore do `kotlinx-serialization-json` (nunca `@Serializable`), nenhuma chamada de processo nova, logs sem títulos, prompts ou conteúdo de transcript (ids de sessão e de perfil podem ir para o log, como já acontece).

### 1. Caminho do arquivo de associação (shared)

- Em `AirClaudeAccountsPaths`, adicionar depois de `stateFile`:
  `/** Account of each chat whose account was switched in the chat (`session-accounts.json`). */ val sessionAccountsFile: Path = home.resolve("session-accounts.json")`.
- Em `AirClaudeAccountsPathsTest`, conferir que `sessionAccountsFile == home.resolve("session-accounts.json")`.

### 2. Mensagens (os dois bundles do bridge, mesmas chaves e placeholders)

Adicionar junto às chaves `config.*`:

| Chave | en | pt_BR |
|---|---|---|
| `config.account.name` | Account | Conta |
| `config.account.desc` | Claude account for this chat. A change copies the conversation to the new account and applies from the next message. | Conta do Claude neste chat. Uma troca copia a conversa para a nova conta e vale a partir da próxima mensagem. |
| `account.switchScheduled` | From the next message, this chat uses the account "{0}". | A partir da próxima mensagem, este chat usa a conta "{0}". |
| `account.switched` | This chat now uses the account "{0}". | Este chat agora usa a conta "{0}". |
| `account.switchFailed` | The conversation could not be copied to the account "{0}", so this chat stays on the account "{1}". | Não foi possível copiar a conversa para a conta "{0}", então este chat continua na conta "{1}". |

### 3. `TranscriptTransfer` (bridge/claude)

Novo `internal object TranscriptTransfer` com:

```kotlin
/**
 * Copies the saved transcript of [sessionId] from the claude config folder [source] to [target]: for every project
 * folder `<source>/projects/<name>` that holds `<sessionId>.jsonl` or the folder `<sessionId>/`, the same entries are
 * copied to `<target>/projects/<name>`, replacing what is there. Bytes are copied without being read or logged, and
 * nothing outside these entries is touched. Symbolic links are neither followed nor copied. Returns the number of
 * entries copied (0 when there is nothing to copy or [source] and [target] are the same folder).
 * Throws [IOException] when a copy fails; entries already copied are left in place.
 */
fun copy(source: Path, target: Path, sessionId: String): Int
```

Regras:

- `sessionId` precisa ser UUID canônico (`IllegalArgumentException` caso contrário).
- `source` e `target` normalizados e absolutos iguais → retorna 0.
- Listar `source/projects` com `Files.list`, só diretórios com `LinkOption.NOFOLLOW_LINKS`; `source/projects` ausente → 0.
- Arquivo: copiar para `<target>/projects/<name>/<id>.jsonl.tmp` com `REPLACE_EXISTING` e `NOFOLLOW_LINKS`, depois `Files.move` com `ATOMIC_MOVE` + `REPLACE_EXISTING` (fallback sem `ATOMIC_MOVE` em `AtomicMoveNotSupportedException`, como `JsonFiles.moveOver`). Criar a pasta do projeto com `createDirectories`.
- Pasta `<id>/`: apagar a pasta de destino se existir (filhos primeiro, sem seguir links, como `SessionManager.deleteTree`), depois percorrer a origem com `Files.walk` (sem `FOLLOW_LINKS`), recriar diretórios e copiar arquivos regulares com `NOFOLLOW_LINKS`; links simbólicos são pulados.
- Todo caminho de destino deve ficar sob `target/projects` (`startsWith` depois de `normalize()`); outro caso → `IOException`.

### 4. `SessionAccounts` (bridge/session)

Novo `internal class SessionAccounts(private val paths: AirClaudeAccountsPaths)` sobre `paths.sessionAccountsFile`, com `JsonFiles`:

- Formato:
  ```json
  {"version": 1, "sessions": {"<sessionId>": {"origin": "<profileId>", "account": "<profileId>", "copies": ["<profileId>"], "updatedAt": "<ISO-8601>"}}}
  ```
- `data class Entry(val origin: String, val account: String, val copies: Set<String>)`.
- `fun find(sessionId: String): Entry?`, `fun all(): Map<String, Entry>`: leitura com `JsonFiles.readObject(path, quarantine = false) { empty }` (o arquivo corrompido fica no lugar, para que as associações do usuário não se percam; com ele corrompido, uma nova troca falha com `account.switchFailed`); entrada malformada é ignorada. `fun allOrThrow(): Map<String, Entry>` faz a mesma leitura e lança `CorruptJsonException`, para a exclusão saber que não conhece as cópias.
- `fun record(sessionId: String, origin: String, account: String, copiedTo: String?)`: `JsonFiles.update` atômico; mantém o `origin` já gravado se existir; acrescenta `copiedTo` a `copies`; atualiza `updatedAt`. Quando `account == origin` e `copies` está vazio, a entrada é removida.
- `fun remove(sessionId: String)`.
- Falhas de leitura (`CorruptJsonException`) em `find`/`all` retornam vazio e são registradas pelo chamador só com o nome da classe da exceção; `record` propaga `IOException` (a troca depende dela).

### 5. `ModeOptions`: opção `account`

- `const val ACCOUNT_CONFIG_ID = "account"`; incluir em `isKnown`.
- `isValid(ACCOUNT_CONFIG_ID, _)` retorna `false` (documentar no KDoc que `account` é validado pelo `SessionManager` contra `profiles.json`); `SessionManager.setOption` trata `account` antes de chamar `isValid`.
- `SessionSettings` ganha `val account: String = Profile.DEFAULT_ID` no fim (o construtor sem argumentos continua válido).
- Novo `data class AccountChoice(val id: String, val name: String)`.
- `configOptions(settings: SessionSettings, accounts: List<AccountChoice>, messages: BridgeMessages)`: depois de `effort`, adicionar `selectOption(id = ACCOUNT_CONFIG_ID, category = null, name = messages.get("config.account.name"), description = messages.get("config.account.desc"), currentValue = settings.account, values = accounts.map { buildJsonObject { put("value", it.id); put("name", it.name) } })`. Atualizar o KDoc da ordem (mode, model, effort, account, autocompact, fallbackModel, chrome, safeMode, maxBudget).

### 6. `Session`: conta mutável e troca na próxima subida

- Trocar `private val profile: Profile` (construtor) por `initialProfile: Profile` e campos sob `lock`: `private var profile: Profile = initialProfile` e `private var pendingProfile: Profile? = null`. Todo uso de `profile` passa a ler sob `lock` (ou por um getter `currentProfile()` que faz isso). Novo parâmetro de construtor `private val accounts: SessionAccounts`.
- `currentSettings()` preenche `account = (pendingProfile ?: profile).id`; `ensureProcess` não usa `account` de `SessionSettings`.
- `profileName` devolve o nome da conta em uso (`profile`, não a pendente).
- Novo `fun setAccount(target: Profile): Boolean` (retorna `deferred`, como `setOption`):
  - sob `lock`: se `target.id == profile.id`, `pendingProfile = null` e não reinicia nada (volta atrás antes de aplicar); se `target.id == pendingProfile?.id`, nada muda; senão `pendingProfile = target` e o mesmo `when` de `setOption` (turno → `restartRequested = true`, deferred; processo vivo → destacar e parar fora do lock com `settleBackgroundTasks()`).
  - Retorna `true` se um turno está em andamento.
- `runPreflight()`: o login é checado para `pendingProfile ?: profile`, e `profile.notConnected` usa o nome dessa conta. A troca continua pendente nesse caso.
- `ensureProcess(claude)`: depois de parar o processo antigo e antes de `ClaudeCommand.build`, chamar `applyPendingAccount()`:
  - lê `pendingProfile`, `profile` e `claudeStarted` sob `lock`; sem pendência, retorna;
  - se `claudeStarted`, `copied = TranscriptTransfer.copy(claudeDirOf(profile), claudeDirOf(pending), id)`, senão `copied = 0`;
  - `accounts.record(id, origin = profile de origem (a conta inicial da sessão ou a já gravada), account = pending.id, copiedTo = pending.id if copied > 0 else null)`;
  - sucesso: sob `lock`, `profile = pending`, `pendingProfile = null`, `limitStatuses.clear()`, e `claudeStarted = claudeStarted && copied > 0` (sem transcript copiado, a conta nova começa com `--session-id`, porque `--resume` falharia); fora do lock, `client.sendAuthStatus(pending.name)`, `sendText(messages.get("account.switched", pending.name))`, `onAccountChanged(this)`; log `account switch session=<id> from=<old> to=<new> copied=<n>`;
  - falha (`IOException`, `UncheckedIOException`, `SecurityException`): sob `lock`, `pendingProfile = null`; `sendText(messages.get("account.switchFailed", pending.name, profile.name))`; `onAccountChanged(this)`; log só com o nome da classe da exceção. A subida continua na conta atual.
  - `claudeDirOf(profile)` = `profile.configDir?.let(Path::of) ?: paths.userHome.resolve(".claude")` (mesma regra de `SessionManager.claudeDirOf`; mover a função para um `internal fun claudeDirOf(profile, paths)` no pacote `session` e usar nos dois lugares).
- `ClaudeCommand.build(... configDir = profile.configDir ...)` e `checks.login(...)` passam a usar a conta lida sob `lock`; `recordCost`/`recordWindow` usam `currentProfile().id`.
- `onAccountChanged: (Session) -> Unit` é um novo parâmetro do construtor (default `{}`), que o `SessionManager` usa para enviar `config_option_update`.
- Atualizar o KDoc da classe (a conta pode mudar, com cópia do transcript, na próxima subida).

### 7. `SessionManager`

- Novo `private val accounts = SessionAccounts(paths)`, passado a cada `Session`.
- `private fun accountChoices(current: Profile): List<AccountChoice>`: perfis de `ProfileStore(paths).load(messages.get("profile.default.name")).profiles` na ordem do arquivo; se a conta atual da sessão não estiver na lista (removida), ela é acrescentada no fim; `CorruptJsonException` → só a conta atual.
- `fun configOptions(sessionId: String): JsonArray` = `ModeOptions.configOptions(session.currentSettings(), accountChoices(...), messages)`; usado no `config_option_update` de `setOption` e no callback `onAccountChanged`.
- `newSession`: devolver `NewSessionResult(sessionId, session.currentSettings())`.
- `setOption(sessionId, configId, value)`: quando `configId == ModeOptions.ACCOUNT_CONFIG_ID`, carregar `profiles.json` (corrompido → `INTERNAL_ERROR` `profiles.corrupt`), `find(value)` ou `INVALID_PARAMS "Unsupported value for account: $value"`, chamar `session.setAccount(target)`, enviar `config_option_update` com `configOptions(sessionId)` e, se a conta pendente mudou de fato, `session.sendText(messages.get("account.switchScheduled", target.name))` (no lugar de `config.deferred`). Os outros ids seguem o fluxo atual, agora com `configOptions(sessionId)`.
- `loadSession` / `createSession`: antes de criar, `val entry = accounts.find(sessionId)`; a conta da sessão é `entry?.account` resolvida em `profiles.json` quando existir, senão `resolveProfile()`. `transcriptExists`, `replayTranscript` e `submitCommandProbe` usam essa conta. A sessão aberta já existente continua respondendo `open.currentSettings()` e `open.profileName`.
- `listSessions(cwd)`:
  - `own = TranscriptIndex(claudeDirOf(resolveProfile())).list(cwd)`;
  - `entries = accounts.all()`; remover de `own` os ids cuja entrada tem `origin != args.profile`;
  - para cada entrada com `origin == args.profile` e `account != args.profile`, ler `TranscriptIndex(claudeDirOf(conta atual)).summary(cwd, id)`; se existir, substituir (ou acrescentar) o item de `own`;
  - ordenar de novo por `updatedAt` desc e `sessionId`.
- `deleteSession(sessionId)`: além da pasta do próprio perfil, apagar `<id>.jsonl` e `<id>/` nas contas `entry.account` e `entry.copies` (as que ainda existem em `profiles.json`), com a mesma rotina sem seguir links; depois `accounts.remove(sessionId)`. Extrair a rotina atual de apagar por pasta de configuração para uma função privada reutilizável.
- Atualizar KDoc de `setOption`, `settings`, `listSessions`, `loadSession` e `deleteSession`.

### 8. `TranscriptIndex.summary`

- `fun summary(cwd: Path, sessionId: String): TranscriptSummary? = transcriptOf(cwd, sessionId)?.let { summaryOf(it) }`, com KDoc.

### 9. `AcpAgent`

- `newSessionRequest`, `loadSessionRequest` e `setConfigOptionRequest` usam `sessions.configOptions(sessionId)` (no `newSession`, `result.sessionId`).
- KDoc de `setConfigOptionRequest`: incluir `"account"` e dizer que a troca de conta copia a conversa na próxima mensagem.

### 10. Testes

`TranscriptTransferTest` (JUnit 5, `@TempDir`):
- copia `<id>.jsonl` e `<id>/subagents/agent-1.jsonl` para o mesmo nome de pasta de projeto e preserva a origem;
- substitui uma cópia antiga no destino (arquivo e pasta, inclusive arquivos que não existem mais na origem);
- não toca outras sessões, `.credentials.json` nem `.claude.json` da origem ou do destino;
- origem sem `projects` → 0; origem igual ao destino → 0; id não canônico → `IllegalArgumentException`;
- link simbólico dentro de `<id>/` não é copiado (`assumeTrue` quando o SO não deixa criar links).

`SessionAccountsTest`: grava e lê entrada; mantém `origin` na segunda troca; acumula `copies`; volta à origem sem cópias remove a entrada; arquivo corrompido → `find` vazio.

`SessionManagerTest` (reusar `manager()`, `FakeFactory`, `FakeRunner`, `FakeClient`, `ProfileStore(paths).add("Work")`):
- a opção `account` lista todos os perfis, com a conta do bridge como `currentValue`;
- troca sem turno, sessão que já subiu o `claude`: o próximo prompt sobe com `CLAUDE_CONFIG_DIR` da conta nova e `--resume <id>`; `<id>.jsonl` e `<id>/` estão na pasta de projeto de mesmo nome da conta nova; a origem continua lá; `authStatuses` recebe o nome novo; `session-accounts.json` tem a entrada;
- troca durante um turno: `set_config_option` responde na hora, a cópia só acontece no prompt seguinte, e o processo do turno em andamento não é parado;
- sessão nova que nunca subiu: a troca não copia nada e a subida usa `--session-id`;
- conta nova sem login (estender `FakeEnv` para responder por `configDir`): chunk `profile.notConnected` com o nome da conta nova, nenhuma subida, nenhuma cópia, `currentValue` continua a conta pendente;
- falha de cópia (criar um arquivo regular no lugar de `<conta nova>/projects`): chunk `account.switchFailed`, a subida usa a conta antiga, `config_option_update` volta para a conta antiga;
- valor desconhecido → `AcpError` `INVALID_PARAMS`;
- voltar o seletor para a conta atual antes do próximo prompt cancela a troca (nenhuma cópia);
- "reinício da IDE": um segundo `manager()` faz `loadSession` com replay e sobe com a conta nova;
- `listSessions` do perfil de origem mostra o título vindo da conta atual; um `manager` do perfil de destino não lista a sessão;
- `deleteSession` apaga o transcript nas duas contas e a entrada de `session-accounts.json`.

`AcpAgentFlowTest`:
- "session new answers nine config options with the mode first" (renomear o teste atual e conferir `account` logo após `effort`);
- `set_config_option` com `account` de outro perfil responde `configOptions` com o novo `currentValue` e envia `config_option_update`;
- `set_config_option` com `account` inexistente → invalid params.

### 11. Documentação

- `README.md` EN, lista de seletores (depois de **Effort**): `- **Account**: moves the chat to another account. The conversation (`<id>.jsonl` and its `<id>/` folder) is copied to the new account's \`projects\` folder, and the next message resumes it there with that account's sign-in. Credentials are never read or copied. The chat stays listed under its original agent in Air.` Mesma ideia em PT (`**Conta**`).
- `README.md` EN 108 / PT 265: trocar "Chats on a fixed account always use that account." por "A chat uses its agent's account unless you switch it with the **Account** selector." / "Um chat usa a conta do seu agente, a menos que você troque pelo seletor **Conta**."
- `CHANGELOG.md`, `## [Unreleased]`: criar `### Added` com "The chat has an **Account** selector that moves an open conversation to another account: the bridge copies the conversation's transcript to that account and resumes it there from the next message. The chat stays listed under its original agent."
- `docs/manual-test.md`: roteiro "Trocar a conta de um chat": abrir chat em Personal, mandar uma mensagem, trocar para Codebit, mandar outra; conferir o rótulo, a continuidade do contexto, o widget de uso da conta nova; reiniciar a IDE e reabrir o chat pela lista do agente Personal; conferir que ele não aparece na lista do Codebit.
- `specs/claude-chat-multi-account/spec.md` FR-005: acrescentar "(Emenda 2026-12-15: o seletor **Conta** pode mover a sessão para outro perfil; ver `specs/switch-chat-account.md`.)".

### 12. Rodar os Validation Commands

Rodar todos os comandos da seção abaixo e corrigir o que falhar. Se for gerar um zip para o usuário, rodar `.\gradlew.bat bumpBuild` antes, em chamada separada.

## Validation Commands

```powershell
$env:JAVA_HOME = "C:\Program Files\JetBrains\IntelliJ IDEA 2026.2\jbr"

# Testes focados do bridge e do shared
.\gradlew.bat :bridge:test --tests "*TranscriptTransferTest" --tests "*SessionAccountsTest" --tests "*SessionManagerTest" --tests "*AcpAgentFlowTest" --tests "*BridgeMessagesTest" -PplatformLocalPath="C:\Program Files\JetBrains\IntelliJ IDEA 2026.2"
.\gradlew.bat :shared:test --tests "*AirClaudeAccountsPathsTest" -PplatformLocalPath="C:\Program Files\JetBrains\IntelliJ IDEA 2026.2"

# Build completo com todos os testes (plugin, shared, bridge), sem regressões
.\gradlew.bat build -PplatformLocalPath="C:\Program Files\JetBrains\IntelliJ IDEA 2026.2"
```

Depois, com o Grep: nenhuma ocorrência de `credentials`, `.claude.json` ou `Keychain` nos arquivos novos fora de testes que conferem que esses arquivos não foram tocados; nenhuma chamada a `ModeOptions.configOptions(` fora de `SessionManager`; as cinco chaves novas presentes nos dois bundles. Por fim, `/codeadvisor-dev:fix-idea-diagnostics` nos arquivos alterados.

## Notes

- **Rótulo de conta é por conexão**: `_auth/status_update` não leva `sessionId` (`AcpAgent.kt:57-68`). Depois da troca, o rótulo do agente no Air mostra a conta nova; se houver outro chat do mesmo agente aberto, ele recebe o rótulo certo de novo no próximo `session/load`. Conferir no teste manual como o Air exibe isso; não há como enviar por sessão.
- **Cópia, não movimento**: a conta de origem fica com uma cópia parada no momento da troca. É ela que mantém a linha visível na lista do agente original mesmo sem `session-accounts.json`; o arquivo de associação é que garante que o load abre a versão atual. Trocar de volta sobrescreve a cópia antiga.
- **Escopo da cópia**: só `<id>.jsonl` e `<id>/`, como pedido. `file-history/<id>/` (checkpoints de rewind), `todos/` e `session-env/` do claude não são copiados; rewind de checkpoints anteriores à troca pode não funcionar na conta nova. Se for preciso, ampliar depois com a mesma rotina.
- **Conta removida**: se a conta atual de uma sessão for removida em Settings, o load volta para a conta do agente (com a cópia parada da origem) e a entrada antiga é ignorada.
- **Processos em segundo plano**: como nas outras opções, uma troca sem turno para o processo vivo na hora, mesmo com tarefa em segundo plano ou turno autônomo ativo (comportamento existente de `Session.setOption`, `Session.kt:250-259`).
- **Termos de uso**: nenhuma credencial é lida, copiada ou registrada; só o `claude` instalado roda; o login de cada conta continua sendo o dela (`claude auth login`). O bridge copia bytes de transcript sem ler o conteúdo.
- **Fora do escopo, mas visto na pesquisa**: o agente "Claude Code · Automatic" foi retirado do código (`AcpJsonSync.kt:131`, `AcpJsonSyncTest.kt:60`), mas README (linhas 11, 52, 108 e equivalentes em PT) e `specs/claude-chat-multi-account/contracts.md` (`--profile <id|auto>`, contrato do `ClaudeCommand` sem as flags de opção) ainda o descrevem. Vale um chore próprio de documentação.
- O plugin da IDE não muda: o bridge já lê `profiles.json` sozinho.
