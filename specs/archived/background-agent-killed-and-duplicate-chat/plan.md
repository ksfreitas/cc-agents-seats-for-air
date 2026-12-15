# Bug: Troca de configuração mata o agente em segundo plano, e o chat da conta padrão aparece duplicado no Air

## Bug Description

Observado em 2026-12-15 no chat `19b8ad0c-e0dc-4127-ab14-2b9e7363152d` ("Resolva esses problemas: …actions/runs/49477043790"), projeto `~/Codebit/codebit-patrimonio`, agente **Claude Code · Codebit** (perfil `default`, pasta `~/.claude`).

Sintomas:

1. **O "erro".** A resposta lançou um agente em segundo plano ("Add unzipper security override") e terminou com "O agente ainda está editando o arquivo. Aguardo a notificação de conclusão…". A notificação nunca chegou. Na mensagem seguinte, o Claude disse que o agente "didn't finish before the previous session ended".
2. **Aviso repetido.** O começo da resposta trouxe "The new setting applies after this reply.The new setting applies after this reply.", com o aviso colado duas vezes.
3. **Conversa duplicada que abre como terminal.** A mesma conversa aparece duas vezes na lista do Air. Uma é o chat ACP do plugin. A outra abre o Claude Code em terminal (TUI v2.1.345, `claude --resume 19b8ad0c…`), e com isso passam a existir dois processos `claude` vivos escrevendo no mesmo transcrito.

Esperado:

- Trocar modelo, esforço, modo ou outra opção durante uma resposta nunca mata um agente ou comando em segundo plano que ainda esteja rodando. A nova configuração entra quando o trabalho em segundo plano acaba.
- Cada resposta mostra o aviso de configuração adiada no máximo uma vez. Uma opção enviada com o valor que já está em uso não muda nada.
- O README avisa que, na conta padrão, o Air também lista cada chat como sessão própria de terminal, e que essa cópia não deve ser aberta enquanto o chat roda.

## Problem Statement

`Session.stopRunnerIfRestartRequested` (chamado ao fim de todo turno em `Session.kt:459`) e os ramos "processo vivo" de `Session.setOption` e `Session.setAccount` param o processo `claude` sem conferir se há tarefa em segundo plano (`mapper.activeBackgroundTaskCount() > 0`) ou turno autônomo (`autonomousId != null`). Quem conhece esse risco é `releaseIfIdle` (`Session.kt:386-403`), que se recusa a parar o processo nesses casos porque "stopping claude would kill it". Os outros três caminhos não têm essa guarda e ainda marcam as tarefas como `failed` em `settleBackgroundTasks()`.

O aviso duplicado vem de `SessionManager.setOption` (`SessionManager.kt:451`): ele manda um `agent_message_chunk` para cada `set_config_option` que chega durante um turno, sem separador nem deduplicação. `Session.setOption` também não compara o valor antigo com o novo, então reenviar o valor atual pede um reinício do mesmo jeito.

A linha duplicada no Air não é cópia de arquivo nem fork. Existe um só `19b8ad0c….jsonl`. Ela vem do próprio Air, conforme a seção Root Cause Analysis.

## Solution Statement

Correção cirúrgica em `Session.kt` e `SessionManager.kt`, mais documentação:

1. **Não parar o `claude` enquanto houver trabalho em segundo plano.** Criar em `Session` um helper `backgroundBusyLocked()` = `autonomousId != null || mapper.activeBackgroundTaskCount() > 0`, chamado sob `lock`. Usar esse helper em quatro lugares:
   - `stopRunnerIfRestartRequested`: com trabalho em segundo plano, retorna sem parar o processo e mantém `restartRequested`.
   - `ensureProcess`: com `restartRequested`, um processo vivo e trabalho em segundo plano, reaproveita o processo atual (retorna cedo, como quando não há reinício pendente) e mantém `restartRequested`. O próximo prompt sem trabalho em segundo plano faz o reinício.
   - `Session.setOption` e `Session.setAccount`, ramo "sem turno, processo vivo": com trabalho em segundo plano, não param o processo. Marcam `restartRequested = true` (com `optionRestart` ou `accountRestart`, como no ramo do turno) e devolvem `deferred = true`, para o chat receber o aviso de configuração adiada.
2. **Valor igual não reinicia.** Em `Session.setOption`, se o campo já tem `value`, retornar `false` sem mexer em `restartRequested` nem no processo.
3. **Um aviso por turno.** `Session` ganha `deferredNoticeSent` (sob `lock`). `startTurn`, onde `turn` é atribuído em `Session.prompt`, zera o campo. O teste-e-marca fica dentro de `Session`, por exemplo `fun takeDeferredNotice(): Boolean`. `SessionManager.setOption` só chama `session.sendText(...)` quando `deferred && session.takeDeferredNotice()`. O aviso de conta (`account.switchScheduled`) não muda.
4. **Documentar a linha gêmea do Air** em "Known limitations" (README em inglês e em português), mais uma entrada no CHANGELOG. Pela decisão padrão adotada (a pergunta ao usuário ficou sem resposta), o plugin não tenta esconder a identidade nativa do Air (ver Notes).

## Steps to Reproduce

Bug 1 (agente em segundo plano morto):

1. No Air, abra um chat novo em qualquer agente do plugin.
2. Peça algo que dispare um agente em segundo plano, por exemplo: "Lance um agente em segundo plano que espere 60 s com `sleep 60` e depois responda ok; não espere por ele".
3. Enquanto a resposta roda, troque o **Esforço** ou o **Modelo** no seletor do chat.
4. A resposta termina, e o log `~/.cc-agents-seats-for-air/logs/bridge-<perfil>.log` mostra `claude exited code=143` logo após o fim do turno. A tarefa aparece como `failed` no Air, e a mensagem seguinte faz o Claude dizer "didn't finish before the previous session ended".

Bug 2 (aviso duplicado): durante uma resposta, troque duas opções, por exemplo Esforço e depois Modelo. A resposta começa com o aviso duas vezes, colado.

Bug 3 (linha gêmea): com o agente da conta padrão (a que usa `~/.claude`), envie qualquer prompt num projeto aberto no Air. Cerca de 0,7 s depois de o `claude` gravar a primeira linha do transcrito, `idea.log` registra `AirIdeConnectionImpl … session identity registered: … currentAgentIdentity=claude:<id>`. A sessão ganha uma identidade nativa "claude", que o Air abre como terminal. Com outra conta isso não acontece.

## Root Cause Analysis

Linha do tempo verificada em `bridge-default.log` e `idea.log` (horários em UTC):

- `12:58:01.867` `session/prompt`, `claude started pid=14054`.
- `12:58:40`, `12:58:45`, `12:59:02` e `12:59:07.267`: quatro `session/set_config_option` com o turno em andamento. O Air registra `applyPromptPreference … foregroundTurn=true` (modo auto, esforço high, modelo sonnet, autocompact 500000). Como `turn != null`, cada pedido marca `restartRequested` e manda um `config.deferred` (`SessionManager.kt:451`), o que explica o aviso repetido.
- `12:59:07.174`: `task background_tasks_changed type=local_agent state=running`, o agente em segundo plano.
- O Claude encerra a resposta com `result`. `runTurn` volta de `current.get()` e chama `stopRunnerIfRestartRequested()` (`Session.kt:459`). Como `restartRequested` estava ligado, ele faz `stale?.stop()` e depois `settleBackgroundTasks()` (`Session.kt:680-689`).
- `12:59:10.405`: `claude exited code=143` (SIGTERM do próprio `ClaudeProcess.stop`), sem nenhum `session/cancel`. O agente em segundo plano morre junto, e o transcrito dele para às `12:59:08`.
- `12:59:32`: próximo prompt, `claude started pid=14307` com `--resume`. O Claude não encontra registro de conclusão e grava "Background agent … didn't finish before the previous session ended".

A linha gêmea foi verificada por experimento em 2026-12-15 neste repositório, com `claude -p … --session-id <uuid>` na conta padrão:

- Com as variáveis `AIR_CLI_ACCESS` e `AIR_CLI_SOCKET` herdadas, o Air registrou a identidade `claude:<uuid>`.
- Sem essas variáveis, o Air também registrou. O ambiente não importa.
- Com `--no-session-persistence` (sem `.jsonl`), o Air não registrou nada.
- Logo, a integração nativa do Claude Code no Air observa `~/.claude/projects/<cwd>/` e adota cada transcrito novo como sessão própria (namespace `claude`, aberta em `terminal.claude`). Isso explica por que `session-identities.json` tem pares `acp.dynamic…` e `claude` para quase todos os chats da conta padrão, e nenhum para as outras contas, que gravam em `~/.cc-agents-seats-for-air/profiles/<id>/claude/projects`.
- No caso relatado, o usuário abriu essa linha às 09:59:57 locais (`Opening Thread View … target=terminal.claude … operation=RESUME`) depois do erro. Isso criou o segundo processo vivo (pid 14363, `entrypoint` `cli`) sobre o mesmo transcrito.
- A duplicação não é causada pelo erro: ela existe desde o primeiro prompt (`09:58:32`). O erro só levou o usuário a abrir a cópia.

## Relevant Files

- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/Session.kt`: `setAccount` (≈279-312), `setOption` (≈322-352), `releaseIfIdle` (≈391-403, referência da guarda certa), `prompt` (onde `turn` é atribuído, ≈221), `runTurn` (≈459), `ensureProcess` (≈512-536), `stopRunnerIfRestartRequested` (≈680-689) e `settleBackgroundTasks` (≈926-939). Recebe o helper `backgroundBusyLocked()`, o campo `deferredNoticeSent` e `takeDeferredNotice()`.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManager.kt`: `setOption` (≈427-452), onde o aviso é enviado.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/StreamJsonMapper.kt`: `activeBackgroundTaskCount()` (≈165). Só é lido, não muda.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManagerTest.kt`: testes de regressão. Já tem a fixture de `task_started` de tarefa em segundo plano (≈1462) e testes de turno autônomo (≈761) para copiar o padrão.
- `README.md`: seção "Known limitations" e a seção equivalente em português ("Limitações conhecidas").
- `CHANGELOG.md`: entrada em `[Unreleased]`, na subseção `### Fixed`.

## Step by Step Tasks

### 1. Guarda de trabalho em segundo plano em `Session`

- Criar `private fun backgroundBusyLocked(): Boolean = autonomousId != null || mapper.activeBackgroundTaskCount() > 0` (chamado só com `lock`). Comentário em inglês.
- `stopRunnerIfRestartRequested`: dentro do `synchronized(lock)`, `if (!restartRequested || backgroundBusyLocked()) return`. Atualizar o KDoc: o reinício espera o fim do trabalho em segundo plano.
- `ensureProcess`: trocar a condição de retorno cedo por `if (current != null && current.isAlive && (!restartRequested || backgroundBusyLocked())) return`. Atualizar o KDoc.
- `setOption` e `setAccount`, ramo `current != null && current.isAlive`: quando `backgroundBusyLocked()`, fazer como no ramo do turno (`optionRestart = true` ou `accountRestart = true`, `restartRequested = true`, devolver `Pair(null, true)`). Sem trabalho em segundo plano, o comportamento continua o mesmo.
- Não mexer em `releaseIfIdle`, `settleBackgroundTasks`, `cancel` nem `close`.

### 2. Valor igual não reinicia

- Em `Session.setOption`, antes de atribuir, ler o valor atual do campo do `configId`. Se for igual a `value`, retornar `false` sem tocar em `restartRequested`, `optionRestart` nem `runner`. Manter o `IllegalArgumentException` para id desconhecido.
- `SessionManager.setOption` continua mandando `current_mode_update` e `config_option_update`, que são inofensivos.

### 3. Um aviso de configuração adiada por turno

- `Session`: campo `private var deferredNoticeSent = false`, zerado sob `lock` no ponto de `prompt` em que `turn` é atribuído. Criar `internal fun takeDeferredNotice(): Boolean = synchronized(lock) { if (deferredNoticeSent) false else { deferredNoticeSent = true; true } }`.
- `SessionManager.setOption`, linha ≈451: `if (deferred && session.takeDeferredNotice()) session.sendText(...)`.
- O ramo novo do passo 1 (adiado por trabalho em segundo plano, sem turno) também usa `takeDeferredNotice()`. Sem turno, o campo só volta a zero no próximo prompt, o que basta para não repetir o aviso.

### 4. Testes de regressão em `SessionManagerTest.kt`

Seguir o padrão dos testes existentes (fake runner, fixture de `task_started` em ≈1462):

- `setting changed during a turn does not stop claude while a background task runs`: prompt; o fake emite `task_started` com `is_backgrounded=true` e depois `result`; `setOption(effort)` durante o turno. Esperado: o runner não foi parado, nenhuma tarefa foi enviada como `failed`, e o próximo prompt reaproveita o processo enquanto a tarefa segue ativa.
- `pending restart applies once the background task ends`: depois de a tarefa terminar (linha de conclusão da tarefa no fake), o próximo prompt sobe um processo novo com `--resume` e o novo `--effort`.
- `setting changed between turns does not stop claude while a background task runs`: sem turno, com tarefa ativa. `setOption` não para o processo e manda o aviso uma vez.
- `setting changed during an autonomous turn does not stop claude`: mesmo cenário com `autonomousId` ativo (reaproveitar o setup do teste ≈761).
- `account switch waits for the background task`: `setAccount` sem turno e com tarefa ativa não para o processo.
- `same value does not request a restart`: `setOption(model, <valor atual>)` com o processo vivo e sem turno. O processo continua o mesmo, e nenhum aviso é enviado durante um turno.
- `deferred notice is sent once per turn`: dois `setOption` diferentes no mesmo turno produzem um só chunk com `config.deferred`. Um terceiro, no turno seguinte, produz outro.
- Conferir que os testes existentes de reinício (`set_mode during a turn sends the deferred notice` ≈327, cancel e resume ≈254, troca de conta ≈824-900) continuam passando sem mudança de expectativa. Se algum depender do aviso por pedido, ajustar só a contagem.

### 5. Documentação

- `README.md`, "Known limitations" (EN), novo item: com a conta padrão (`~/.claude`), a integração nativa do Claude Code no Air também lista cada chat do plugin como sessão própria, que abre em terminal. Não abrir essa cópia enquanto o chat roda, porque dois processos passariam a escrever no mesmo transcrito. As outras contas não são afetadas.
- Mesmo item em português na seção "Limitações conhecidas".
- `CHANGELOG.md`, `[Unreleased]` → `### Fixed`:
  - trocar uma opção do chat não interrompe mais agentes ou comandos em segundo plano;
  - o aviso de configuração adiada aparece uma vez por resposta;
  - reenviar o valor atual não reinicia o Claude.

### 6. Rodar os Validation Commands

### Status (2026-12-15)

- [x] 1. Guarda de trabalho em segundo plano (`Session.kt`)
- [x] 2. Valor igual não reinicia (`Session.kt`)
- [x] 3. Um aviso por turno (`Session.kt`, `SessionManager.kt`)
- [x] 4. Sete testes novos em `SessionManagerTest.kt`. A constante nova `BACKGROUND_TASK_COMPLETED` (`task_notification` com `status` `completed`) encerra a tarefa na fake.
- [x] 5. README (EN e pt-BR) e CHANGELOG. O `[Unreleased]` já tinha `### Fixed`, e as três entradas foram acrescentadas ao fim dessa lista.
- [x] 6. `:bridge:test` passou com 349 testes, 0 falhas. `test` do plugin passou com 64 e `:shared:test` com 80, ambos sem falhas. O teste manual no Air ficou para o usuário.

Nota: outra sessão alterava este repositório ao mesmo tempo (plano `plugin-skills-missing-on-non-default-profiles`: `ClaudeCommand.kt`, `CommandProbe.kt`, a chamada a `commandProbe.commands` em `SessionManager.kt`, `CommandProbeTest.kt`, um teste em `SessionManagerTest.kt`, uma linha do CHANGELOG e `docs/`). Essas mudanças não fazem parte deste plano. Os testes rodaram com elas no working tree.

## Validation Commands

```bash
# Antes da correção (reproduz): o teste novo de tarefa em segundo plano falha (runner parado, tarefa "failed").
./gradlew :bridge:test --tests 'br.com.ksfreitas.ccagentsseatsforair.bridge.session.SessionManagerTest'

# Depois da correção: tudo verde, sem regressões.
./gradlew :bridge:test
./gradlew test :shared:test :bridge:test

# Build do plugin, para o teste manual.
./gradlew buildPlugin -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"
```

Teste manual (Steps to Reproduce, bug 1) com o plugin novo:

- `grep "claude exited code=143" ~/.cc-agents-seats-for-air/logs/bridge-<perfil>.log` não deve mostrar saída logo após o fim do turno em que a opção mudou.
- A tarefa em segundo plano termina e notifica, e o turno autônomo aparece.
- O próximo prompt depois disso sobe o `claude` com o novo `--effort` (`ps -o args= -p <pid>`).
- Trocar duas opções durante uma resposta mostra o aviso uma única vez.

## Notes

- **Decisão sobre a linha gêmea:** perguntei se o plano devia só documentar, esconder a identidade nativa via internals privados do Air (experimental, como o ícone) ou dar à conta padrão uma pasta própria. Não houve resposta, então o plano segue a opção recomendada: documentar. As alternativas ficam para um plano próprio:
  - esconder a identidade nativa quebra em atualizações do Air;
  - uma pasta própria para a conta padrão perde o login, o histórico e as sessões de terminal de `~/.claude`.
- **Variáveis `AIR_CLI_*`:** o experimento mostrou que remover `AIR_CLI_ACCESS` e `AIR_CLI_SOCKET` do ambiente do `claude` não evita o registro. Não vale mexer em `ClaudeLocator.environmentFor` por causa disso.
- **Efeito colateral aceito:** com trabalho em segundo plano ativo, uma troca de modelo ou esforço só passa a valer depois que esse trabalho acaba, mesmo que entrem prompts novos nesse meio-tempo. Isso é preferível a matar o agente.
- **Fora do escopo:**
  - a inconsistência de um `set_config_option` que chega durante o preflight e já vale para a resposta atual, mesmo com o aviso dizendo "depois desta resposta" (`Session.kt:524-536`);
  - o comentário de `Session.kt:571-573`, que afirma que cópias não registradas de troca de conta são inofensivas para a listagem. Os dois foram apontados na pesquisa, mas não causam este bug.
- **Experimento:** os dois transcritos de teste criados em `~/.claude/projects/-Users-cassio-GitHub-cc-agents-seats-for-air/` foram apagados. As identidades `claude:c3b4c66a…` e `claude:51011d20…` continuam em `session-identities.json` do Air, que é gerenciado pelo próprio Air. Se aparecerem na lista dele, dá para removê-las por lá.
- Nenhuma dependência nova.
