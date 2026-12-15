# Bug: `/rename` no chat não muda o título da conversa na lista do Air

## Bug Description

Observado em 2026-12-15, às 13:52, no chat `40ad46c5-d26a-4d51-93fe-c52d398b3f5c` do projeto `~/GitHub/cc-agents-seats-for-air`. O chat é do agente de origem **Claude Code · Codebit** e hoje usa a conta **Personal** (`personal-3d5a`). O usuário digitou `/rename Skill to propose conversation titles in Air` e o chat respondeu `Session renamed to: Skill to propose conversation titles in Air`.

- **Atual:** a lista de chats do Air continua mostrando o título antigo (o primeiro prompt, "Vc consegue renomear as conversas dos projetos…"), tanto na hora quanto depois de reabrir a lista.
- **Esperado:** depois do `/rename`, a linha da conversa mostra o novo título na lista do Air. Isso vale na hora, para o chat aberto, e em toda listagem posterior, inclusive para conversas renomeadas num terminal com a mesma conta.

## Problem Statement

O Claude Code grava o novo nome no transcrito, mas o bridge nunca lê esse registro e só envia título ao Air uma vez.

1. **`session/list` ignora o título personalizado.** `TranscriptIndex.titleOf` (`bridge/.../claude/TranscriptIndex.kt:135-149`) só considera linhas `"type":"user"` das primeiras `MAX_TITLE_LINES = 400` linhas e devolve o primeiro prompt. O registro `{"type":"custom-title","customTitle":"…","sessionId":"…"}` que o `/rename` grava não é lido (não há ocorrência de `custom-title` nem de `customTitle` em `bridge/src`). Além disso, o registro fica no fim do arquivo: no transcrito afetado, ele está na linha 669 de 675, num arquivo de 2,1 MB.
2. **O chat aberto não recebe o novo título.** `Session.announceTitleOnce` (`bridge/.../session/Session.kt:906-919`) envia um único `session_info_update` com o título do primeiro prompt, e nenhum em sessões retomadas (`titlePending = !resumed`, `Session.kt:210`). Depois disso, nada envia outro `session_info_update`.

## Solution Statement

O título personalizado que o Claude Code grava no transcrito passa a ser a fonte do título quando existe. O primeiro prompt continua como reserva.

1. **`TranscriptIndex`:** nova leitura do último `custom-title` nos últimos `CUSTOM_TITLE_TAIL_BYTES = 64 * 1024` bytes do arquivo. `summaryOf` usa esse título, com os espaços colapsados e cortado em `MAX_TITLE`, e cai no título do primeiro prompt quando não há nenhum. Isso corrige `list` e `summary` de uma vez, portanto também a linha do agente de origem de um chat que trocou de conta (`SessionManager.listSessions`, `SessionManager.kt:124-128`). Também ganha a função pública `customTitle(cwd, sessionId): String?`.
2. **`Session`:** a cada `TurnEnd`, o bridge lê `customTitle` do transcrito da conta em uso. Se o título mudou desde o último enviado, envia um `session_info_update` com ele, antes de concluir o prompt. `announceTitleOnce` passa a registrar o título que enviou, para comparar.

Ler só o final do arquivo basta e mantém o custo da listagem baixo: o Claude Code reescreve o registro `custom-title` no fim do transcrito ao longo da conversa. Medido em 15 transcritos reais com título, o último registro ficou no máximo a ~33 KB do fim, abaixo da janela de 64 KB.

## Steps to Reproduce

1. Abra no Air um chat de qualquer agente do plugin no projeto `cc-agents-seats-for-air` e envie um prompt (por exemplo `oi`). A linha aparece na lista com o título `oi`.
2. No mesmo chat, envie `/rename Novo título de teste`. O chat responde `Session renamed to: Novo título de teste`.
3. Confira o transcrito: `grep -n '"custom-title"' <pasta da conta>/projects/-Users-cassio-GitHub-cc-agents-seats-for-air/<id>.jsonl` mostra `"customTitle":"Novo título de teste"`.
4. Veja a lista de chats do Air. A linha continua com o título `oi`. Feche e reabra a lista, ou reinicie o IDE: o título continua `oi`.

Versão em teste unitário, que falha antes da correção: um transcrito com um prompt `hello` seguido de uma linha `{"type":"custom-title","customTitle":"Renamed"}` é listado por `TranscriptIndex.list` com o título `hello` em vez de `Renamed`.

## Root Cause Analysis

- O título da lista foi desenhado como "o primeiro prompt, lido no começo do arquivo" (KDoc de `TranscriptIndex`, `TranscriptIndex.kt:19-24`, e README, "Chat list, history and delete"). O formato do transcrito do Claude Code tem um registro próprio para o nome da conversa, `custom-title`, gravado pelo `/rename` e lido pelo seletor de retomada do próprio Claude Code. O bridge nunca o considerou.
- Esse registro é gravado no fim do arquivo e reescrito no fim ao longo da conversa. A leitura limitada às 400 primeiras linhas não chegaria a ele mesmo que o tipo fosse reconhecido.
- No chat ativo, o título só é anunciado ao Air no primeiro prompt (`announceTitleOnce`). Nenhum caminho reage a uma mudança de nome durante a sessão. O `StreamJsonMapper` também não trata a saída do comando local (`system`/`local_command`), e não precisa tratar: o transcrito é a fonte confiável do nome.

## Relevant Files

- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/TranscriptIndex.kt`: `summaryOf` (115-128) e `titleOf` (135-149) definem o título da lista. Aqui entram a leitura do fim do arquivo, a preferência pelo `custom-title` e o novo `customTitle(cwd, sessionId)`.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/Session.kt`: `announceTitleOnce` (906-919), o tratamento de `MapperOutput.TurnEnd` (815-824), `currentProfile()` (1065) e `claudeDirOf(profile, paths)`, já usado em 617 e 677. Aqui entra o reenvio do título depois de cada turno.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManager.kt`: `listSessions` (116-130). Não muda: herda a correção pelo `TranscriptIndex.summary`/`list`. Está listado para a verificação.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/TranscriptIndexTest.kt`: testes de título (89-205) e helper `writeTranscript` (64). Recebe os testes de regressão da lista.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManagerTest.kt`: testes de `session_info_update` (698-732) e `listSessions` (590, 1174). Recebe os testes do reenvio.
- `README.md`: linhas 87 (EN) e 264 (PT) dizem que o título é o primeiro prompt.
- `docs/manual-test.md`: linha 166, mesmo critério. Recebe o passo de teste manual do `/rename`.

## Step by Step Tasks

### [x] 1. Ler o título personalizado no `TranscriptIndex`

Em `TranscriptIndex.kt`:

- No `companion object`, adicione `const val CUSTOM_TITLE_TAIL_BYTES = 64 * 1024`, com KDoc em inglês: bytes lidos do fim do transcrito para achar o último registro `custom-title`. O Claude Code reescreve esse registro no fim do arquivo.
- Nova função privada `customTitleOf(file: Path): String?`:
  - Abra com `Files.newByteChannel(file)`, posicione em `max(0, size - CUSTOM_TITLE_TAIL_BYTES)`, leia até o fim e decodifique em UTF-8. Quando a posição for maior que 0, descarte o trecho até o primeiro `\n`, porque é uma linha cortada.
  - Percorra as linhas **de trás para frente**. Só faça o parse das linhas que contêm `"custom-title"` (filtro barato). Use o parse JSON existente (o mesmo `parse`/`stringField` usado por `userTextsOf`), exija `type == "custom-title"` e devolva o primeiro `customTitle` não vazio depois de `trim`.
  - Null quando não houver nenhum.
- `summaryOf`: `val title = customTitleOf(file)?.let { cut(WHITESPACE.replace(it, " ").trim()) } ?: titleOf(file) ?: return null`. O tratamento de `IOException`/`UncheckedIOException` continua igual.
- Nova função pública na classe: `fun customTitle(cwd: Path, sessionId: String): String?`. Ela usa `transcriptOf(cwd, sessionId)` e aplica o mesmo colapso de espaços e `cut`. Devolve null em `IOException` ou `UncheckedIOException`.
- Atualize o KDoc da classe (linhas 19-24): o título é o último nome dado com `/rename` (registro `custom-title`, lido do fim do arquivo); sem ele, vale o primeiro prompt.

### [x] 2. Reenviar o título ao Air depois de cada turno

Em `Session.kt`:

- Mantenha `titlePending` como está e adicione ao lado o campo `private var announcedTitle: String? = null`, protegido por `lock`. `announceTitleOnce` grava em `announcedTitle` o título que enviou.
- Novo método privado `announceCustomTitle()`:
  - `val title = TranscriptIndex(claudeDirOf(currentProfile(), paths)).customTitle(cwd, id) ?: return`.
  - Dentro de `synchronized(lock)`: se `title == announcedTitle`, retorne; senão, grave `announcedTitle = title`.
  - Envie `client.sendUpdate(id, buildJsonObject { put("sessionUpdate", "session_info_update"); put("title", title) })`.
- No ramo `is MapperOutput.TurnEnd` (`Session.kt:815-824`), chame `announceCustomTitle()` antes de `current?.complete(...)` e também no ramo autônomo, para que o título chegue antes da resposta do prompt. O `try/catch (RuntimeException)` já existente cobre falhas. Comentários em inglês.
- Não envie título para sessões retomadas sem `custom-title`: o comportamento de `a session that resumed a transcript sends no title` continua.

### [x] 3. Testes de regressão do `TranscriptIndex`

Em `TranscriptIndexTest.kt`, com o helper `writeTranscript`:

- `customTitleOverridesTheFirstPromptAsTitle`: prompt `hello` e depois `{"type":"custom-title","customTitle":"Renamed","sessionId":"…"}`; `list(cwd)` dá o título `Renamed`. Falha antes da correção.
- `theLastCustomTitleWins`: dois registros `custom-title` (`First` e depois `Second`); o título é `Second`.
- `customTitleIsFoundAtTheEndOfALargeTranscript`: prompt `hello`, mais de 400 linhas e mais de 64 KB de linhas `assistant`, e o `custom-title` perto do fim; o título é o personalizado.
- `blankCustomTitleFallsBackToTheFirstPrompt`: `customTitle` em branco; o título é `hello`.
- `customTitleIsCollapsedAndCutTo80Characters`: título com quebras de linha e 100 caracteres; espaços colapsados e corte em 79 caracteres mais `…`.
- `transcriptWithOnlyACustomTitleIsListed`: sem prompt, só com `custom-title`; o transcrito é listado com esse título.
- `summaryUsesTheCustomTitle`: `summary(cwd, id)` devolve o título personalizado (a linha do agente de origem depois de uma troca de conta).

### [x] 4. Testes de regressão do `Session`/`SessionManager`

Em `SessionManagerTest.kt`, no padrão de `session info title is sent on the first prompt only`, com `sessionInfoTitles()`:

- `session info title follows a rename written to the transcript`: sessão nova, prompt `hello`. O turno do script grava, antes do resultado, uma linha `custom-title` `Renamed` em `<claude dir da conta>/projects/<encodeCwd(cwd)>/<id>.jsonl` (se o `factory` fake não permitir, grave o arquivo antes do segundo prompt). Esperado: `["hello", "Renamed"]` depois do turno em que o nome aparece.
- `an unchanged custom title is sent only once`: dois turnos com o mesmo `custom-title`; um só `Renamed` em `sessionInfoTitles()`.
- `a resumed session with a custom title announces it after its first turn`: transcrito existente com `custom-title` `Saved name`, `loadSession` e um prompt; `sessionInfoTitles()` é `["Saved name"]`.
- `listSessions shows the custom title`: no padrão de `listSessions returns the saved conversations of the cwd` (590), com `custom-title` no transcrito.
- Confirme que `a session that resumed a transcript sends no title` (721) continua passando sem mudança.

### [x] 5. Documentação

- `README.md` linha 87 (EN): "…newest first, with the name given with `/rename` as the title, or else the first prompt. A `/rename` in the chat updates the title after the reply." Faça a mesma mudança em português na linha 264.
- `docs/manual-test.md` perto da linha 166: novo passo. No chat, `/rename Novo título`; esperado: a linha da lista mostra `Novo título` depois da resposta e continua com ele depois de reiniciar o IDE.

### [x] 6. Rodar os comandos de validação

Rode todos os comandos de **Validation Commands**: os testes novos e os existentes passam, e a reprodução manual mostra o novo título.

## Validation Commands

```bash
# Before the fix: the new TranscriptIndex test fails (title is "hello", not "Renamed")
./gradlew :bridge:test --tests '*TranscriptIndexTest.customTitleOverridesTheFirstPromptAsTitle'

# After the fix: the title tests, then the whole bridge suite and the full build
./gradlew :bridge:test --tests '*TranscriptIndexTest' --tests '*SessionManagerTest' --tests '*AcpAgentFlowTest'
./gradlew :bridge:test
./gradlew check

# Real-data check: the affected transcript has a custom title near its end
F=~/.cc-agents-seats-for-air/profiles/personal-3d5a/claude/projects/-Users-cassio-GitHub-cc-agents-seats-for-air/40ad46c5-d26a-4d51-93fe-c52d398b3f5c.jsonl
tail -c 65536 "$F" | grep -c '"type":"custom-title"'   # expected: >= 1
```

Validação manual, com o plugin compilado (`./gradlew buildPlugin`) e instalado:

1. Antes da correção: siga **Steps to Reproduce**; a linha continua com o título antigo.
2. Depois da correção: reinicie o IDE. O chat `40ad46c5…` aparece como **Skill to propose conversation titles in Air** sob o agente **Claude Code · Codebit**.
3. Num chat aberto, `/rename Outro nome`: a linha muda para **Outro nome** assim que a resposta termina, sem reiniciar.

## Notes

- **Janela de 64 KB.** Ela vem de uma medição, não de um contrato documentado do Claude Code. Em 15 transcritos com `custom-title`, o último registro ficou no máximo a ~33 KB do fim, porque o Claude Code o reescreve no fim ao longo da conversa. Se uma versão futura deixar de reescrever, um nome antigo pode sair da janela e a lista volta ao primeiro prompt, sem erro. A alternativa, ler o arquivo inteiro, custaria a leitura completa de todos os transcritos em cada `session/list`.
- **Ordem de gravação.** O reenvio no `TurnEnd` supõe que o Claude Code já gravou o `custom-title` no transcrito quando emite o `result` do turno. No transcrito afetado, o `custom-title` (linha 669) vem antes da saída do comando (linha 675). Se em algum caso ele chegar depois, o título aparece no fim do turno seguinte ou na próxima listagem.
- **Título do Air vs. `session/list`.** Não se sabe se o Air guarda o título recebido por `session_info_update` ou se relê o `session/list`. Por isso a correção cobre os dois caminhos. Se o Air ignorar `session_info_update` depois do primeiro, o título novo aparece na próxima listagem (passo 2 da validação manual).
- **Renomear pela interface do Air** (o "renomear" do Air que a skill `ks-conversation-title` cita) não grava `custom-title` no transcrito e fica fora deste bug. Se o Air enviar uma requisição ACP de renomear, ela merece um plano próprio.
- O registro `agent-name`, gravado junto com o `custom-title`, não é usado.
- Nenhuma dependência nova.
- O working tree já tem mudanças não commitadas em `Session.kt`, `SessionManager.kt` e nos testes (do spec `account-switch-duplicate-chat-row`). Aplique este plano por cima delas, sem reverter nada.

## Implementation Notes

Implemented on 2026-12-15 (`/codeadvisor-dev:implement --ff`).

- Passos 1 a 5 aplicados como planejado. Mudanças pequenas em relação ao plano: o teste manual ganhou dois passos (7 ação e 8 resultado esperado) em `docs/manual-test.md` A2, e `SessionManagerTest.kt` ganhou o helper privado `customTitleLine`.
- Passo 6: `bash gradlew :bridge:test check` passou com 374 testes e 0 falhas. Sem a linha do `summaryOf`, 7 dos testes novos falham (`TranscriptIndexTest` e `listSessions shows the custom title`); com ela, passam. O `./gradlew` não tem permissão de execução neste checkout, então os comandos rodam por `bash gradlew`.
- Não verificado: o comportamento real no Air (passos de validação manual 2 e 3), que exige a instalação do plugin e reiniciar o IDE.
