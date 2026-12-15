# Bug: Stop logo no primeiro prompt deixa o chat sempre com erro

## Bug Description

Observado em 2026-12-15 com o agente **Claude Code · Codebit** (perfil `default`, pasta `~/.claude`), chat novo `9b641e9f-dc1e-49f9-a868-49d352285e55`:

1. Prompt "Inicie um processo e espere 20s"; o Stop veio 2 s depois ("You stopped after 2s").
2. Prompt seguinte, "Oi": `Claude Code ended the turn with an error (error_during_execution).`
3. Todo prompt seguinte do mesmo chat termina com o mesmo erro.

Log `~/.cc-agents-seats-for-air/logs/bridge-default.log` (UTC):

```
19:36:35.391 session/prompt sessionId=9b641e9f…
19:36:35.468 claude started pid=92177
19:36:37.416 session/cancel sessionId=9b641e9f…      ← antes de qualquer linha do claude (nem init)
19:36:37.783 claude exited code=143
19:36:39.579 session/prompt sessionId=9b641e9f…
19:36:39.649 claude started pid=92224
19:36:39.790 stderr line count=1 / claude exited code=1
19:37:29.665 session/prompt … claude started pid=92369 … claude exited code=1
```

Não existe `9b641e9f….jsonl` em nenhuma pasta `~/.claude/projects/*/`.

Esperado: depois do Stop, o próximo prompt funciona. Se o `claude` não chegou a gravar a conversa, ele começa uma conversa nova com o mesmo id; se gravou, continua de onde parou. Atual: o chat fica inutilizável até o IDE reiniciar.

## Problem Statement

Na próxima partida, o bridge escolhe `--resume <id>` sempre que já lançou um `claude` para a sessão, mesmo quando esse processo morreu antes de gravar o transcrito. O `claude` recusa retomar um id sem conversa gravada, e o bridge repete a mesma escolha a cada prompt.

## Solution Statement

A escolha entre `--resume` e `--session-id` passa a seguir o próprio critério do `claude`: `--resume` só quando o transcrito da sessão, na pasta da conta em uso, tem ao menos uma linha de conversa (`"type":"user"` ou `"type":"assistant"`). Caso contrário vai `--session-id`.

- `TranscriptIndex` ganha `hasConversation(sessionId)`, que procura `<claudeDir>/projects/*/<id>.jsonl`. Procura em todas as pastas de projeto, como `SessionManager.transcriptExists`, para não depender de `encodeCwd` bater com o nome que o `claude` deu à pasta.
- `Session.ensureProcess` calcula `resume = claudeStarted && TranscriptIndex(claudeDirOf(account, paths)).hasConversation(id)`.
- `claudeStarted` continua como está (marcado na partida, zerado na troca de conta sem cópia). Ele só deixa de bastar sozinho.

Não serve marcar `claudeStarted` só no evento `init`: o teste abaixo mostrou que o `claude` emite `init` cerca de 0,2 s depois de partir, antes de gravar qualquer coisa.

## Steps to Reproduce

1. No Air, abra um chat novo com qualquer agente **Claude Code · …**.
2. Envie um prompt longo, como "Inicie um processo e espere 20s", e aperte Stop em até ~2 s, antes da primeira resposta aparecer.
3. Envie "Oi". Aparece `Claude Code ended the turn with an error (error_during_execution).`, e assim em todo prompt seguinte.

Reprodução direta no CLI (feita em 2026-12-15, `claude` 2.1.347):

```bash
cd "$(mktemp -d)"
echo '{"type":"user","message":{"role":"user","content":"hi"}}' \
  | claude -p --input-format stream-json --output-format stream-json --verbose \
      --resume 00000000-0000-4000-8000-000000000001
# → {"type":"result","subtype":"error_during_execution", ...,
#    "errors":["No conversation found with session ID: 0000…0001"],
#    "startup_failure_reason":"resume_target_not_found"}   exit=1
```

## Root Cause Analysis

- `bridge/.../session/Session.kt:187`: `private var claudeStarted = resumed` é o único dado que escolhe a flag.
- `Session.kt:587-594`: `ensureProcess` passa `claudeStarted` como `resume` para `ClaudeCommand.build`, e `ClaudeCommand.kt:89` faz `if (resume) "--resume" else "--session-id"`.
- `Session.kt:612-615`: `claudeStarted = true` logo depois de `started.start(...)`, antes de o processo escrever qualquer coisa. Fica `true` para sempre; só a troca de conta sem cópia o zera (`Session.kt:676`).
- `Session.cancel()` (`Session.kt:254-262`) e `onExit` (`Session.kt:920-938`) não mexem nele.

Sequência: o 1º prompt lança `claude --session-id X` e marca `claudeStarted = true`. O Stop mata o processo com SIGTERM (`ClaudeProcess.kt:119`, exit 143) antes de ele gravar `X.jsonl`. O 2º prompt lança `claude --resume X`, que responde `result/error_during_execution` com `resume_target_not_found` e sai com 1. `StreamJsonMapper.mapResult` (`StreamJsonMapper.kt:582-587`) mostra `turn.error` com o subtipo, que é exatamente a mensagem da captura. Como `claudeStarted` continua `true`, todo prompt seguinte repete o erro.

Comportamento do `claude` verificado em 2026-12-15 (pasta temporária, depois apagada):

| Situação | Resultado |
|---|---|
| `--resume` de id sem `.jsonl` | `resume_target_not_found`, exit 1 |
| `--resume` de `.jsonl` só com linha `{"type":"summary"}` | `resume_target_not_found` |
| `--session-id` com `.jsonl` já existente | parte normalmente (exit 0) |
| `--session-id`, morto logo após o `init` (≈0,2 s) | nenhum `.jsonl` gravado |

Por isso a única fonte confiável é o disco, com uma linha de conversa. Nem a partida do processo nem o `init` servem.

O teste `SessionManagerTest.cancel ends the turn as cancelled and the next prompt resumes` (`SessionManagerTest.kt:259`) consagrou o comportamento errado: ele espera `--resume` depois de um cancel sem transcrito no disco. Só passa porque o `FakeRunner` nunca grava transcritos.

## Relevant Files

- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/TranscriptIndex.kt`: recebe `hasConversation(sessionId)`. Já lê transcritos (títulos) e tem `parse`, `stringField`, `isCanonicalUuid` e `TRANSCRIPT_SUFFIX`.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/Session.kt`: `ensureProcess` (linhas ~587-615) passa a usar o disco na escolha da flag. `TranscriptIndex` e `claudeDirOf` já estão importados ou no mesmo pacote.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/TranscriptIndexTest.kt`: testes de `hasConversation`.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManagerTest.kt`: o `FakeRunner` passa a poder gravar o prompt como o `claude` faz, entra o teste de regressão e são ajustados os testes que esperam `--resume`.

## Step by Step Tasks

### 1. `TranscriptIndex.hasConversation`

Em `TranscriptIndex.kt`, logo depois de `customTitle`, adicionar:

```kotlin
/**
 * True when a saved transcript of [sessionId], in any project folder of [claudeDir], holds at least one conversation
 * line (type "user" or "assistant"). claude resumes only such a transcript: an id with no file, or a file with only
 * metadata lines, fails with "No conversation found". Unreadable files and non-canonical ids yield false.
 */
fun hasConversation(sessionId: String): Boolean
```

- Retorna `false` se `!isCanonicalUuid(sessionId)` ou se `claudeDir/projects` não for diretório.
- Lista as subpastas de `projects` (`Files.list(...).use { }`). Para cada `<pasta>/<id>.jsonl` regular, lê as linhas com `Files.newBufferedReader(file).useLines { lines -> lines.any { ... } }` e para na primeira linha em que `parse(line)?.stringField("type")` seja `"user"` ou `"assistant"`. Linhas que não são JSON são ignoradas.
- Captura `IOException` e `UncheckedIOException` → `false`, no mesmo estilo de `customTitle`.
- Nunca registra no log nem devolve o conteúdo das linhas.

### 2. `Session.ensureProcess` consulta o disco

Em `Session.kt`, no `synchronized(lock)` que monta o `Triple(settings, resume, account)` (~linha 587), renomear o segundo campo para `started` (ele continua lendo `claudeStarted`). Logo depois, fora do lock, porque é IO:

```kotlin
// claude resumes only a transcript that holds a conversation. A process stopped before it recorded the first
// prompt (a Stop right after sending it) leaves none, and --resume would then fail on every later prompt.
val resume = started && TranscriptIndex(claudeDirOf(account, paths)).hasConversation(id)
```

Passar esse `resume` a `ClaudeCommand.build`. Não mexer em `claudeStarted = true` (linha ~615), em `applyPendingAccount` nem em `cancel()`/`onExit`.

### 3. `FakeRunner` grava o prompt quando o roteiro pede

Em `SessionManagerTest.kt`:

- `TurnScript` ganha `val records: Boolean = false`, documentado no KDoc: "when true, the fake claude appends a user line to the session transcript as soon as it receives the prompt, as the real claude does".
- `FakeFactory` ganha `@Volatile var defaultClaudeDir: Path? = null`, preenchido com `paths.defaultClaudeDir` onde `paths` é criado (setup ou `manager()`).
- `FakeFactory.create(launch)` passa `launch` ao `FakeRunner` (`FakeRunner(this, launch)`).
- Em `FakeRunner.writeLine`, quando `turn?.records == true` e antes de `factory.writeSignal.release()`, acrescentar `USER_PROMPT_LINE + "\n"` em `<configDir>/projects/<TranscriptIndex.encodeCwd(launch.workDir)>/<id>.jsonl`. `configDir` é `launch.env[ClaudeLocator.CONFIG_DIR_ENV]` ou, sem ele, `factory.defaultClaudeDir`. `id` é `launch.command.valueAfter("--session-id") ?: launch.command.valueAfter("--resume")`. Usar `Files.createDirectories` e `Files.writeString(..., CREATE, APPEND)`.
- Helper `private fun recorded(script: TurnScript) = script.copy(records = true)`.

### 4. Ajustar os testes que esperam `--resume`

Todo teste em que o 1º processo recebeu um turno e o seguinte deve usar `--resume` passa a usar `recorded(...)` no turno que o `claude` real teria gravado. Linhas atuais com `valueAfter("--resume")`: 271, 328, 363, 410, 953, 1007, 1101, 1146, 1208, 1246, 1279, 1347 e 1682. As que já escrevem o transcrito à mão (como 1101) podem não precisar de mudança: rodar e ajustar só as que falharem.

- `cancel ends the turn as cancelled and the next prompt resumes` (259): usar `recorded(TurnScript(listOf(MESSAGE_START, textDelta("partial"))))`. O nome continua certo: o `claude` gravou o prompt antes do cancel.
- `loadSession with a saved transcript starts claude with resume` (514): o arquivo vazio (`""`) passa a gerar `--session-id`, que é o certo, porque o `claude` real também recusa retomar um arquivo vazio. Gravar `USER_PROMPT_LINE` no transcrito em vez de `""`.
- Não enfraquecer nenhuma asserção. Se um teste de troca de conta mudar de comportamento por causa do transcrito gravado, use `records = false` (o padrão) e anote o motivo.

### 5. Teste de regressão

Em `SessionManagerTest.kt`, perto do teste da linha 259:

```kotlin
@Test
fun `cancel before claude records the prompt starts the next prompt with the session id`() {
    // The first claude never prints a line nor records the prompt, as when Stop comes before claude has started.
    factory.script(TurnScript(emptyList()), turn("next"))
    val manager = manager()
    val sessionId = newSessionId(manager)
    val running = CompletableFuture.supplyAsync { manager.prompt(sessionId, textPrompt("long")).stopReason }
    assertTrue(factory.writeSignal.tryAcquire(5, TimeUnit.SECONDS), "turn did not start")

    manager.cancel(sessionId)

    assertEquals("cancelled", running.get(5, TimeUnit.SECONDS))
    assertEquals("end_turn", manager.prompt(sessionId, textPrompt("again")).stopReason)
    assertEquals(2, factory.launches.size)
    assertEquals(sessionId, factory.launches[1].command.valueAfter("--session-id"))
    assertFalse(factory.launches[1].command.contains("--resume"))
}
```

Em `TranscriptIndexTest.kt`, testes de `hasConversation`:

- id sem arquivo → `false`;
- id não canônico (`"not-a-uuid"`) → `false`;
- arquivo vazio → `false`;
- arquivo só com `{"type":"summary","summary":"x"}` e uma linha não-JSON → `false`;
- arquivo com uma linha `"type":"user"` → `true`;
- arquivo com uma linha `"type":"assistant"` numa pasta de projeto diferente da do `cwd` → `true`.

### 6. Validação

Rodar os comandos de Validation Commands e reproduzir o bug no Air, antes e depois.

## Validation Commands

```bash
export JAVA_HOME="<JDK 27>"   # ver AGENTS.md
./gradlew :bridge:test --tests '*SessionManagerTest*' --tests '*TranscriptIndexTest*'
./gradlew :bridge:test :shared:test
./gradlew build -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"
```

- Antes da correção, o novo teste `cancel before claude records the prompt…` falha: `launches[1]` traz `--resume`.
- Depois da correção, toda a suíte passa.
- No Air (`./gradlew bumpBuild` numa chamada separada, depois `buildPlugin`, instalar e reiniciar), repetir os Steps to Reproduce. O "Oi" depois do Stop precisa responder normalmente. No `bridge-*.log`, o `claude started` do 2º prompt não pode ser seguido de `claude exited code=1`.
- Também no Air: enviar um prompt, esperar o texto começar a aparecer, apertar Stop e mandar outro prompt. Ele precisa continuar a conversa (`--resume`), porque o transcrito já tem a linha `user`.

## Notes

- **Chats já quebrados:** nesta sessão do bridge, eles voltam a funcionar no próximo prompt depois da correção. Hoje, reiniciar o IDE já os recupera, porque `session/load` usa `transcriptExists`, que devolve `false` sem arquivo.
- **Mesma raiz em `session/load`:** `SessionManager.transcriptExists` aceita um `.jsonl` sem conversa e devolve `resumed = true`. A verificação do passo 2 já cobre a partida do processo. `resumed` continua controlando o replay e o título, o que está fora deste plano.
- **Diagnóstico melhor (fora do escopo):** o `result` de erro do `claude` traz `errors` e `startup_failure_reason`, mas o bridge mostra só o subtipo (`turn.error`) e registra só a contagem de linhas do stderr. Exibir `errors` (com `BridgeLog.redact`) e registrar `startup_failure_reason` teria tornado este bug visível na hora. Vale um plano próprio.
- **Custo:** `hasConversation` roda só quando um processo parte, não a cada turno, e para na primeira linha de conversa, que num transcrito real fica nas primeiras linhas.
- **Termos de uso:** só se lê o tipo das linhas do transcrito, como `TranscriptIndex` já faz para os títulos. Nenhuma credencial é tocada e nenhum conteúdo vai para o log.
- Nenhuma dependência nova.
