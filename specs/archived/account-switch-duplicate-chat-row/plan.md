# Bug: Trocar a conta de um chat da conta padrão deixa uma segunda linha congelada na lista do Air

## Bug Description

Observado em 2026-12-15 no chat `40ad46c5-d26a-4d51-93fe-c52d398b3f5c` ("Vc consegue renomear as conversas dos projetos…"), projeto `~/GitHub/cc-agents-seats-for-air`, agente **Claude Code · Codebit** (perfil `default`, pasta `~/.claude`). Com uma resposta em andamento, o usuário trocou a conta do chat para **Personal** (`personal-3d5a`).

Sintoma (captura das 13:17:51): a mesma conversa aparece duas vezes na lista do Air, com o mesmo título.

- Uma linha "now", com o indicador de resposta em andamento (`•••`): é o chat ACP do plugin, que continua na conta Personal.
- Outra linha "2m", com o ícone do Claude: parada no momento da troca e não acompanha mais a conversa.

Esperado: depois da troca, a conversa aparece uma só vez na lista, sob o agente de origem, com o título e a data da cópia que está em uso (ADR-007). Nenhuma linha congelada da conversa fica para trás.

## Problem Statement

Ao trocar de conta, `Session.applyPendingAccount` (`bridge/.../session/Session.kt:607-665`) **copia** `<id>.jsonl` e `<id>/` para a nova conta e mantém o original na conta de origem (`TranscriptTransfer.copy`, `TranscriptTransfer.kt:34-52`). Quando a origem é a conta padrão, esse original fica em `~/.claude/projects/<cwd>/`. Essa pasta é observada pela integração nativa do Claude Code no Air, que registra cada transcrito dela como sessão própria (ADR-003, Non-Obvious Constraints). A cópia não é mais escrita depois da troca, e o Air continua mostrando uma linha dela, com a data congelada e a mesma conversa. Se o usuário abrir essa linha, ela retoma uma versão antiga em um terminal, um fork silencioso da conversa.

Essa cópia não serve para mais nada. O ADR-007 justificou mantê-la ("keeps the conversation row visible under the original agent"), mas `SessionManager.listSessions` (`SessionManager.kt:116-130`) monta a linha do agente de origem a partir de `session-accounts.json` e do transcrito da conta em uso (`TranscriptIndex.summary`, linhas 124-128). A linha continua na lista mesmo sem o arquivo de origem.

## Solution Statement

Mudança cirúrgica no bridge: quando uma troca **aplicada** copiou o transcrito (`copied > 0`) e a pasta de origem é `~/.claude`, a pasta que o Air observa, o transcrito de origem (`<id>.jsonl` e `<id>/` em cada pasta de projeto) é apagado logo depois de gravar a associação. Assim a integração nativa do Air não fica com uma linha congelada. Para as outras contas o comportamento não muda (a cópia de origem fica), porque o Air não as observa.

A remoção reaproveita a rotina que `session/delete` já usa (`SessionManager.deleteTranscript`, linhas 223-252). Ela passa para `TranscriptTransfer.delete`, com as mesmas garantias: não lê bytes, não segue links simbólicos e ignora pastas `<id>` cujo caminho real fica fora de `projects`. Uma falha na remoção não cancela a troca, que já foi aplicada: só registra no log a classe da exceção, e a cópia congelada fica como hoje.

## Steps to Reproduce

1. Em **Settings > AI > Air > CC Agents Seats for Air**, tenha a conta padrão (pasta `~/.claude`) e mais uma conta conectada, por exemplo **Personal**.
2. No Air, abra um chat novo com **Claude Code · <conta padrão>** e envie um prompt longo.
3. Com a resposta ainda em andamento, troque o seletor **Account** (Conta) para **Personal**.
4. Quando a resposta terminar, envie outra mensagem. A troca é aplicada aqui (log `account switch session=<id> from=default to=personal-… copied=1` em `~/.cc-agents-seats-for-air/logs/bridge-default.log`).
5. Espere um ou dois minutos e veja a lista de chats do Air: a conversa aparece duas vezes, uma atualizada ("now") e outra parada no horário da troca.

Também reproduz trocando sem resposta em andamento: o que importa é sair da conta padrão. Com a resposta em andamento, a troca só é aplicada no prompt seguinte.

## Root Cause Analysis

Evidências do caso de 2026-12-15 (UTC no log, BRT na captura):

- `bridge-default.log`: `session/prompt` às 16:14:23, `set_config_option` às 16:14:32 (troca durante o turno), `claude exited code=143` às 16:15:10 (reinício pedido, no fim do turno, como manda o ADR-003), e no prompt seguinte, às 16:15:59, `account switch session=40ad46c5… from=default to=personal-3d5a copied=1`.
- `~/.cc-agents-seats-for-air/session-accounts.json`: `origin=default`, `account=personal-3d5a`, `copies=[personal-3d5a]`.
- As listas do próprio bridge não duplicam: o `session/list` do agente default devolveu `count=2` antes e depois da troca (os chats `eda4205c…` e `40ad46c5…`), e o do agente Personal ficou em `count=8` (a cópia está oculta, `SessionManager.kt:121`).
- Arquivos: `~/.claude/projects/-Users-cassio-GitHub-cc-agents-seats-for-air/40ad46c5….jsonl` tem 412 KB e mtime 13:15 (congelado), enquanto a cópia em `profiles/personal-3d5a/claude/projects/…/40ad46c5….jsonl` tem 938 KB e continua crescendo. A linha "2m" da captura (13:17:51) bate com o mtime congelado, e a linha "now" bate com a cópia em uso, que é a que o plugin lista.
- O Air não guarda essas sessões em disco (nenhum arquivo em `~/Library/Application Support/JetBrains`, nos caches ou em `~/.jetbrains` cita os ids). A linha vem do watcher da integração nativa sobre `~/.claude/projects/<cwd>/` (ADR-003).

Cadeia causal: a troca mantém o transcrito em `~/.claude` (`TranscriptTransfer.copy` nunca apaga a origem, coberto por `copiesTheTranscriptAndTheSubagentFolderToTheSameProjectFolderAndKeepsTheSource`), o Air segue listando o arquivo congelado como sessão nativa, e o plugin lista a conversa viva. Resultado: duas linhas com o mesmo título e datas divergentes.

Observação: pelo ADR-003, enquanto o chat estava na conta padrão, o Air já podia mostrar uma linha nativa com o mesmo título e a mesma data, idêntica à do plugin. Com a troca, essa linha para no tempo e passa a ser uma versão antiga da conversa, o que torna a duplicação visível e perigosa. Esta correção remove essa linha depois da troca. A duplicação genérica de chats que **estão** na conta padrão continua fora de escopo (ADR-003, alternativa recusada).

## Relevant Files

- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/Session.kt`: `applyPendingAccount` (607-665), onde a troca é aplicada. É aqui que entra a remoção da origem em `~/.claude`. O KDoc (596-606) descreve a troca.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/TranscriptTransfer.kt`: recebe `delete(configDir, sessionId)`, irmã de `copy`.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManager.kt`: `deleteTranscript`/`deleteTree` (216-260) passam a delegar para `TranscriptTransfer.delete`, mantendo os logs atuais. `listSessions` (116-130) não muda e prova que a linha não depende do arquivo de origem.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/ClaudeDirs.kt`: `claudeDirOf`, usada para decidir se a origem é `~/.claude`.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManagerTest.kt`: testes de troca e de exclusão que assumem que a origem fica (por volta das linhas 976, 1189 e 1369).
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/TranscriptTransferTest.kt`: testes da nova `delete`.
- `README.md`: seções "Chat list, history and delete" (~85) e "Lista de chats, histórico e exclusão" (~261), e as limitações conhecidas (~131 e ~307).

## Step by Step Tasks

### [x] 1. Mover a remoção de transcrito para `TranscriptTransfer.delete`

- Em `TranscriptTransfer.kt`, crie `fun delete(configDir: Path, sessionId: String): Deleted`, com `data class Deleted(val removed: Int, val outsideSkipped: Int)`. `require(isCanonicalUuid(sessionId))`, como em `copy`. O corpo é o de `SessionManager.deleteTranscript` + `deleteTree`: percorre `configDir/projects/*` sem seguir links, apaga `<id>.jsonl` e a árvore `<id>/` quando o caminho real fica sob `projects`, e conta as pastas ignoradas. Uma `IOException` ou `UncheckedIOException` sobe para quem chamou. O KDoc vai em inglês.
- Em `SessionManager.deleteTranscript`, troque o corpo por uma chamada a `TranscriptTransfer.delete(claudeDirOf(profile, paths), sessionId)`, mantendo os `try/catch`, os textos de log atuais (`session/delete transcript cleanup failed: …`, `session/delete folders outside projects skipped=…`) e o retorno `removed`. Remova `deleteTree` de `SessionManager` se ela ficar sem uso.

### [x] 2. Apagar a origem em `~/.claude` depois de uma troca aplicada

- Em `Session.applyPendingAccount`, depois de `if (!applied) { … return }` e antes de `client.sendAuthStatus(target.name)`, fora do `lock`:
  - a condição é `copied > 0 && watchedByAir(claudeDirOf(scheduled.source, paths))`, com `private fun watchedByAir(dir: Path): Boolean = dir.toAbsolutePath().normalize() == paths.userHome.resolve(".claude").toAbsolutePath().normalize()`;
  - quando ela vale, chame `TranscriptTransfer.delete(claudeDirOf(scheduled.source, paths), id)` e registre `log.info("account switch origin removed session=$id entries=${result.removed}")`. Se `outsideSkipped > 0`, registre também `account switch origin folders outside projects skipped=<n>`;
  - capture `IOException`, `UncheckedIOException` e `SecurityException` e registre só `log.info("account switch origin cleanup failed session=$id error=${e.javaClass.simpleName}")`. A troca segue aplicada, sem `cancelSwitch`.
- Atualize o KDoc de `applyPendingAccount`: quando a origem é `~/.claude`, que a integração nativa do Air observa, o transcrito de origem é removido depois de uma troca aplicada com cópia; nas outras contas ele fica.
- Não mude `TranscriptTransfer.copy`, `SessionAccounts`, `listSessions`, `deleteSession` nem o momento da cópia.

### [x] 3. Testes de regressão (bridge, JUnit 5)

Em `SessionManagerTest.kt`:

- **Novo**: `switching away from the default account removes its transcript from the default claude folder and the chat is still listed once`. Conta padrão com transcrito e pasta `subagents`, troca para Work, prompt. Confere que `<id>.jsonl` e `<id>/` não existem mais em `projectFolderIn(paths.defaultClaudeDir)`, que a cópia existe em Work e que `manager.listSessions(cwd)` devolve uma única entrada, com o título da cópia de Work. Antes da correção este teste falha.
- **Novo**: `switching between two accounts with their own folder keeps the origin transcript`. Contas Work e Home; o chat começa em Work (`manager(work.id)`), troca para Home e confere que o transcrito de Work continua lá.
- **Novo**: `a switch to the default account keeps the transcript of the origin account`. Começa em Work e troca para `Profile.DEFAULT_ID`: o arquivo de Work fica (a origem não é `~/.claude`).
- **Ajuste** em `switching the account without a turn copies the transcript and the next prompt resumes it there` (~976): a asserção `assertTrue(Files.exists(origin), "the origin account lost its transcript")` passa a ser `assertFalse(Files.exists(origin), "the frozen copy stayed in the default claude folder")`. Confira também que a pasta `<id>/` de origem sumiu.
- **Ajuste** em `deleteSession removes the transcript from both accounts and the session accounts entry` (~1189): o retorno esperado vai de `4` para `2`, porque a origem já foi removida na troca. As asserções `assertFalse` continuam valendo.
- **Ajuste** em `deleteSession from another account also deletes the origin transcript` (~1369): o retorno esperado vai de `2` para `1`. Renomeie o teste ou ajuste o comentário para dizer que a origem `~/.claude` já tinha sido removida na troca, mantendo a asserção de que ela não existe.
- Confira que `a failed copy cancels the switch and the process starts on the account in use` (~1075) continua passando e acrescente `assertTrue(Files.exists(<origem>))`: uma troca cancelada não apaga nada.

Em `TranscriptTransferTest.kt`:

- `deleteRemovesTheTranscriptAndTheSubagentFolderInEveryProjectFolder`
- `deleteDoesNotTouchOtherSessions`
- `deleteDoesNotFollowSymbolicLinks` (mesmo padrão de `symbolicLinksInsideTheSessionFolderAreNotCopied`)
- `deleteOfAMissingProjectsFolderRemovesNothing`

### [x] 4. README (inglês e português)

- "Chat list, history and delete", depois do item "A conversation moved to another account…": "When a conversation moves away from the default account, its transcript is removed from `~/.claude` after the copy, so Air's built-in Claude Code integration does not keep an outdated second row of it."
- "Lista de chats, histórico e exclusão", com o mesmo conteúdo: "Quando uma conversa sai da conta padrão, o transcrito dela é removido de `~/.claude` depois da cópia, para que a integração própria do Claude Code no Air não mantenha uma segunda linha desatualizada dela."
- Nas limitações conhecidas (~131 e ~307), acrescente a ressalva de que isso vale enquanto o chat está na conta padrão.

### [x] 5. Rodar os Validation Commands

Rode os comandos abaixo e faça a verificação manual no Air.

> **Nota da implementação (2026-12-15).** Tarefas 1 a 4 feitas como planejado. `TranscriptTransfer.delete` reaproveitou o `deleteTree` privado que `TranscriptTransfer` já tinha, e o de `SessionManager` foi removido. `SessionManager.deleteTranscript` agora devolve 0 numa falha (antes devolvia a contagem parcial), sem efeito nos chamadores. O teste de troca entre contas e o de troca para a conta padrão fazem um primeiro prompt antes da troca, para que exista o que copiar. Reprodução: com a chamada a `removeWatchedOrigin` desligada, o teste novo falhou em `SessionManagerTest.kt:1376` (o original continuava em `~/.claude`); com a correção, `:shared:test :bridge:test build` passou com 442 testes, 0 falhas e 3 ignorados. **Pendente:** a verificação manual no Air (itens 1 a 5 abaixo). Ainda não se sabe se a integração nativa remove a linha assim que o arquivo é apagado. A comparação de `removeWatchedOrigin` usa o caminho normalizado, não o real: uma conta cuja `configDir` seja um link simbólico para `~/.claude` não é limpa (caso improvável, deixado como está).

## Validation Commands

```bash
export JAVA_HOME="/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home"
IDE="/Applications/IntelliJ IDEA.app/Contents"

# Antes da correção: o novo teste reproduz o bug (falha porque o transcrito continua em ~/.claude).
./gradlew :bridge:test --tests '*SessionManagerTest.switching away from the default account*' -PplatformLocalPath="$IDE"

# Depois da correção: os testes afetados e os novos.
./gradlew :bridge:test --tests '*SessionManagerTest*' --tests '*TranscriptTransferTest*' --tests '*SessionAccountsTest*' -PplatformLocalPath="$IDE"

# Sem regressões: todos os testes e o build completo.
./gradlew :shared:test :bridge:test -PplatformLocalPath="$IDE"
./gradlew build -PplatformLocalPath="$IDE"
```

Verificação manual no Air (o watcher da integração nativa não pode ser simulado em teste):

1. `./gradlew bumpBuild`, depois `./gradlew buildPlugin -PplatformLocalPath="$IDE"`, atualize o plugin e reinicie o IDE.
2. Repita os Steps to Reproduce.
3. Confira em `bridge-default.log` as linhas `account switch … copied=1` e `account switch origin removed session=<id> entries=…`, e que `~/.claude/projects/<cwd>/<id>.jsonl` não existe mais.
4. Na lista do Air, a conversa aparece uma só vez, sob **Claude Code · <conta padrão>**, e a data dela acompanha a conta nova. Se a linha nativa só sumir depois de reiniciar o IDE, registre isso em Notes do ADR final: o Air não remove a linha na hora quando o arquivo é apagado.
5. Abra a conversa pela lista: o histórico aparece inteiro e a próxima mensagem continua na conta nova (`--resume <id>` com o `CLAUDE_CONFIG_DIR` dela).

## Notes

- **Mudança de comportamento documentada no ADR-007.** "The origin account keeps a copy frozen at the moment of the switch" deixa de valer quando a origem é a conta padrão. Consequência: se a conta em uso for removida em Settings, o `session/load` cai na conta do agente (`SessionManager.accountOf`) e não encontra mais a cópia congelada, então começa uma conversa nova com o mesmo id. Isso só acontece quando a conta em uso é apagada. Registre no ADR ao rodar `/codeadvisor-dev:finalize`.
- Voltar para a conta padrão (Personal → padrão) copia o transcrito de novo para `~/.claude`, e a integração nativa volta a listá-lo. Esse é o caso genérico do ADR-003 (chat que **está** na conta padrão) e continua fora de escopo.
- `SessionAccounts.copies` pode citar a conta padrão depois que o arquivo dela foi removido (chat que foi para a padrão e saiu de novo). É inofensivo: `session/delete` usa `deleteIfExists`.
- Encontrado na análise e **fora deste plano**: o comentário de `applyPendingAccount` diz que uma cópia não aplicada ("account switch skipped") é inofensiva porque "listings read the recorded associations only". Isso não é verdade. `listSessions` lista os arquivos da própria conta (`SessionManager.kt:119-123`), então essa cópia sem registro aparece como linha normal no agente da conta de destino, e `session/delete` na origem não a remove. Não foi o que aconteceu neste caso (a troca foi aplicada, `copied=1`). Vale um bug próprio.
- Sem novas dependências e sem novos arquivos de produção.
