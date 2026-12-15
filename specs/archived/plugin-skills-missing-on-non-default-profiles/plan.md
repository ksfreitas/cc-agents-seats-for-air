# Bug: Skills de plugins não aparecem no menu "/" do chat nas contas que não são a padrão

## Bug Description

As skills e comandos de plugins do Claude Code instalados em `~/.claude` (por exemplo `codeadvisor-dev:*`, `codeadvisor-git:*`, `codeadvisor-security:*`), habilitados em `enabledPlugins` de `~/.claude/settings.json`, não aparecem na lista de comandos "/" do chat do Air quando a conversa usa uma conta que não é a padrão (por exemplo `personal-3d5a`, `codebit-extra-28d8`).

- **Esperado**: todas as contas mostram as mesmas skills de plugins que a conta padrão, sem nada instalado por perfil. O README promete isso: "Shared by every account, with no extra step … the settings in `~/.claude/settings.json`, including enabled plugins" (`README.md:121-124`).
- **Atual**: a conta padrão mostra as skills de plugins, mas as outras contas mostram só as skills de `~/.claude/skills` e os comandos embutidos. Logs da bridge em `~/.cc-agents-seats-for-air/logs/`:
  - `bridge-default.log`: `available commands sent=85 skills=12 namespaced=34`;
  - `bridge-personal-3d5a.log`: `available commands sent=74 skills=4 namespaced=2`.
- O modelo, dentro do chat, recebe as skills normalmente, porque o processo da conversa é iniciado com `--settings ~/.claude/settings.json`. Digitar o comando inteiro à mão (por exemplo `/codeadvisor-dev:fast:bug ...`) funciona. O que falta é só a lista que o Air mostra no menu "/", além da marcação de skill feita pelo `SkillCatalog` para esses nomes (`Session.setSkillNames`).

Não é preciso instalar os plugins em cada perfil. É um bug do plugin.

## Problem Statement

O processo `claude` que a bridge inicia só para descobrir os comandos (`CommandProbe`) não recebe `--settings <userHome>/.claude/settings.json`. Para uma conta que não é a padrão, `CLAUDE_CONFIG_DIR` aponta para `~/.cc-agents-seats-for-air/profiles/<id>/claude`, e essa pasta não tem `settings.json` por projeto (`README.md:124`). Sem `enabledPlugins`, o `claude` do probe não carrega nenhum plugin, e a resposta do `initialize` vem sem os comandos deles. É essa resposta que vira o `available_commands_update` enviado ao Air.

## Solution Statement

O probe passa a usar a mesma regra de `--settings` do processo da conversa: com `configDir` não nulo e `<userHome>/.claude/settings.json` existente como arquivo regular, acrescenta `--settings <caminho>`. A regra é extraída para uma única função em `ClaudeCommand`, usada pelos dois lados, para não divergirem de novo. O `CommandProbe` passa a receber `userHome` (o mesmo `paths.userHome` que a `Session` já passa para `ClaudeCommand.build`), e o argv do probe passa a ser montado por uma função pura e testável.

Nada muda na conta padrão (`configDir == null`), no `SkillCatalog`, nos links compartilhados nem no timeout do probe.

## Steps to Reproduce

1. Ter um plugin instalado e habilitado em `~/.claude` (por exemplo `codeadvisor-dev@codebit-codeadvisor-skills: true` em `enabledPlugins` de `~/.claude/settings.json`) e uma conta não padrão criada pelo plugin (por exemplo `codebit-extra-28d8`).
2. No Air, abrir um chat novo com o agente "Claude Code · Personal" (conta padrão) e digitar `/`: aparecem os `codeadvisor-dev:*`.
3. Abrir um chat novo com o agente da outra conta e digitar `/`: os `codeadvisor-*` não aparecem.
4. Conferir em `~/.cc-agents-seats-for-air/logs/bridge-<id>.log` a linha `available commands sent=… skills=… namespaced=…`: o `namespaced` cai de cerca de 34 para 2.
5. Reprodução fora do Air, com o mesmo pedido que o probe faz (o `initialize` do stream-json não chama o modelo):

   ```bash
   cd /tmp
   P=$HOME/.cc-agents-seats-for-air/profiles/codebit-extra-28d8/claude
   REQ='{"type":"control_request","request_id":"probe_1","request":{"subtype":"initialize"}}'
   # Como o CommandProbe faz hoje (sem --settings): 0 comandos codeadvisor
   (echo "$REQ"; sleep 10) | CLAUDE_CONFIG_DIR=$P claude -p --input-format stream-json --output-format stream-json --verbose 2>/dev/null \
     | grep -m1 '"control_response"' | grep -o '"name":"codeadvisor-[^"]*"' | wc -l
   # Como a conversa faz (com --settings): 35 comandos codeadvisor
   (echo "$REQ"; sleep 10) | CLAUDE_CONFIG_DIR=$P claude -p --input-format stream-json --output-format stream-json --verbose --settings "$HOME/.claude/settings.json" 2>/dev/null \
     | grep -m1 '"control_response"' | grep -o '"name":"codeadvisor-[^"]*"' | wc -l
   ```

   Resultado em 2026-12-15 (claude 2.1.345): 0 sem `--settings` e 35 com `--settings`. A resposta chegou em cerca de 0,1 s nos dois casos, bem abaixo do timeout de 20 s do probe.

## Root Cause Analysis

- `bridge/.../claude/ClaudeCommand.kt:106-109`: o processo da conversa recebe `--settings <userHome>/.claude/settings.json` quando `configDir != null` e o arquivo existe. Por isso o modelo enxerga os plugins.
- `bridge/.../claude/CommandProbe.kt:57-66` (`startClaude`): o probe usa só `-p --input-format stream-json --output-format stream-json --verbose`, com o ambiente de `ClaudeLocator.environmentFor(configDir, …)`. Sem `--settings`, o `claude` lê as configurações de usuário do `CLAUDE_CONFIG_DIR` da conta, onde não há `settings.json`, então `enabledPlugins` fica vazio e nenhum plugin é carregado.
- `bridge/.../session/SessionManager.kt:576-588` (`sendAvailableCommands`): o resultado do probe é a única fonte de `availableCommands`. O `SkillCatalog` só marca, entre os comandos que o `claude` devolveu, os que são skills. Ele não acrescenta comandos, então não compensa a falta.
- Na conta padrão, `configDir == null`: o `claude` lê `~/.claude/settings.json` sozinho, e o bug não aparece. Por isso o problema só surge "quando muda de perfil".
- A regra de `--settings` foi adicionada só em `ClaudeCommand.build` quando o compartilhamento de configurações foi feito, e o probe, que tem o próprio montador de argv, ficou de fora. Nenhum teste cobre o argv do probe: `CommandProbeTest` só testa `parseCommands`, e `SessionManagerTest` injeta um probe falso.

## Relevant Files

- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/ClaudeCommand.kt`: a regra de `--settings` (linhas 106-109) é extraída para `userSettingsArgs(configDir, userHome)`, e `build` passa a chamá-la.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/CommandProbe.kt`: a interface ganha o parâmetro `userHome`, o companion ganha `probeArgs(configDir, userHome)`, e `runProbe`/`startClaude` repassam `userHome`.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManager.kt`: `sendAvailableCommands` (linha 579) passa `paths.userHome` ao probe.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/CommandProbeTest.kt`: testes novos de `probeArgs`.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/ClaudeCommandTest.kt`: os testes de `--settings` existentes (linhas 197-215) continuam valendo e protegem a extração.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManagerTest.kt`: os probes falsos (linhas 452, 472, 486 e 1271) passam a ter quatro parâmetros, e um teste novo confere que o probe recebe o `userHome` da bridge.
- `CHANGELOG.md`: entrada em `## [Unreleased]` / `### Fixed`.

## Step by Step Tasks

Convenções: Kotlin, comentários e KDoc em inglês, sem chamada de processo nova e sem logar nomes de comandos (só contagens, como hoje). Não tocar em `SkillCatalog`, `ConfigDirLinker`, no timeout do probe nem no caminho da conta padrão.

### [x] 1. Extrair a regra de `--settings` em `ClaudeCommand`

- Em `object ClaudeCommand`, adicionar:

  ```kotlin
  /**
   * `--settings <userHome>/.claude/settings.json` for an account with its own config folder, so that it gets the shared
   * user settings (enabled plugins included); empty for the default account or when that file does not exist.
   */
  fun userSettingsArgs(configDir: String?, userHome: Path): List<String> {
      val settings = userHome.resolve(".claude").resolve("settings.json")
      return if (configDir != null && Files.isRegularFile(settings)) listOf("--settings", settings.toString()) else emptyList()
  }
  ```

- Em `build`, trocar as linhas 106-109 por `args += userSettingsArgs(configDir, userHome)`. A posição no argv não muda: o trecho continua logo depois de `--permission-prompt-tool`.

### [x] 2. Passar `--settings` no probe

- Em `CommandProbe.kt`:
  - assinatura: `fun commands(claude: Path, configDir: String?, userHome: Path, cwd: Path): JsonArray?`, com o KDoc dizendo que `userHome` é usado só para a regra de settings compartilhadas;
  - `DEFAULT`: `CommandProbe { claude, configDir, userHome, cwd -> runProbe(claude, configDir, userHome, cwd) }`;
  - no companion:

    ```kotlin
    /** Arguments of the probe: the stream-json flags plus the same shared-settings rule as a chat session. */
    fun probeArgs(configDir: String?, userHome: Path): List<String> =
        listOf("-p", "--input-format", "stream-json", "--output-format", "stream-json", "--verbose") +
            ClaudeCommand.userSettingsArgs(configDir, userHome)
    ```

  - `runProbe(claude, configDir, userHome, cwd)` e `startClaude(claude, configDir, userHome, cwd)` repassam `userHome`. Em `startClaude`, usar `ClaudeLocator.command(claude, *probeArgs(configDir, userHome).toTypedArray())`.
  - Atualizar o KDoc de `startClaude` ("Starts claude with the same command and environment as a session") para mencionar as settings compartilhadas.
- Em `SessionManager.sendAvailableCommands` (linha 579): `commandProbe.commands(claude, profile.configDir, paths.userHome, cwd)`.

### [x] 3. Testes de regressão

- `CommandProbeTest` (com `@TempDir` como home):
  - `probeArgsAddSharedSettingsForAccountWithConfigDir`: cria `<home>/.claude/settings.json`; `probeArgs("/p/claude", home)` contém `--settings` seguido de `home/.claude/settings.json`, e começa com `-p --input-format stream-json --output-format stream-json --verbose`;
  - `probeArgsOmitSettingsForDefaultAccount`: com o arquivo criado, `probeArgs(null, home)` não contém `--settings`;
  - `probeArgsOmitSettingsWhenFileMissing`: sem o arquivo, `probeArgs("/p/claude", home)` não contém `--settings`.
- `SessionManagerTest`:
  - trocar os lambdas `CommandProbe { _, _, _ -> … }` (linhas 452, 472, 486 e 1271) por `CommandProbe { _, _, _, _ -> … }`;
  - teste novo `commandProbeReceivesTheBridgeUserHome`: um probe falso grava o `userHome` recebido e conta um `CountDownLatch`; depois de `newSession` com um perfil não padrão, conferir que o valor é o `paths.userHome` do manager.
- `ClaudeCommandTest`: nada novo. Os três testes de `--settings` (linhas 197-215) precisam continuar passando sem mudança.

### [x] 4. CHANGELOG

- Em `## [Unreleased]`, criar `### Fixed` (se ainda não houver nessa seção) com: "Accounts other than the default one now list the skills and commands of plugins enabled in `~/.claude/settings.json` in the chat's `/` menu. The command probe now gets the shared settings, like the chat itself."

### [x] 5. Rodar os Validation Commands

> Implementado em 2026-12-15 (`/codeadvisor-dev:implement --ff`). Passos 1-4 aplicados como escritos. A entrada do CHANGELOG ficou no fim da lista `### Fixed` de `[Unreleased]`, depois de "Logs no longer include file paths.". Testes focados: `CommandProbeTest` 6, `ClaudeCommandTest` 39 e `SessionManagerTest` 73, todos verdes. Suíte completa (`test :shared:test :bridge:test`, com o JBR da IDE e `-PplatformLocalPath="/Applications/IntelliJ IDEA.app"`): 63 + 80 + 342 testes, sem falhas. Falta a validação manual no Air, que exige um build novo (`bumpBuild` + `buildPlugin`) e reiniciar a IDE.

## Validation Commands

```bash
# Antes da correção: reproduz (0 comandos codeadvisor sem --settings, 35 com) — ver Steps to Reproduce, passo 5.

# Testes focados
./gradlew :bridge:test --tests '*CommandProbeTest' --tests '*ClaudeCommandTest' --tests '*SessionManagerTest'

# Suíte completa, sem regressões
./gradlew test :shared:test :bridge:test

# Depois da correção, no Air (build instalado e IDE reiniciada):
# 1. chat novo no agente de uma conta não padrão, digitar "/" → aparecem os codeadvisor-*;
# 2. a linha mais recente do log da conta mostra namespaced próximo ao da conta padrão:
grep 'available commands' ~/.cc-agents-seats-for-air/logs/bridge-codebit-extra-28d8.log | tail -1
grep 'available commands' ~/.cc-agents-seats-for-air/logs/bridge-default.log | tail -1
```

## Notes

- **Resposta direta à pergunta**: é bug, e não é preciso instalar os plugins em cada perfil. `skills/` e `plugins/` já estão linkados (`~/.cc-agents-seats-for-air/profiles/<id>/claude/{skills,plugins} -> ~/.claude/...`), e o processo da conversa já recebe `--settings`. Até a correção, a skill funciona digitada por inteiro (por exemplo `/codeadvisor-dev:fast:bug …`), mesmo sem aparecer no menu.
- **Fora do escopo (comportamento relacionado)**: quando a conta de um chat aberto é trocada pelo seletor **Conta**, o probe não roda de novo (`SessionManager.kt:317` é o único `submitCommandProbe`, e `Session.applyPendingAccount`, `Session.kt:615`, não reenvia a lista). Com a correção, todas as contas passam a devolver a mesma lista de plugins, porque `~/.claude/settings.json` é compartilhado, e a lista antiga continua certa na prática. Reenviar a lista depois da troca seria uma mudança à parte, se surgir diferença real entre contas (por exemplo, skills de projeto não mudam com a conta).
- **Ponto secundário observado, sem mudança aqui**: `ConfigDirLinker.kt:50` não cria o link quando já existe uma pasta real `skills` ou `plugins` na conta, e não reporta isso em **Repair Sharing**. Nos perfis atuais os links existem, então não é a causa deste bug.
- Nenhuma dependência nova.
