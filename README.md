# CC Agents Seats for Air

Chat with Claude Code in the JetBrains Air chat using your own Claude accounts. Each account gets its own agent, and sessions from different accounts run side by side.

**Status: early development (0.1.13), not yet published.**

Read in: English · [Português](#português)

## What it is

CC Agents Seats for Air adds Claude Code to the JetBrains Air chat. It registers one agent per Claude account you set up, such as "Claude Code · Personal" and "Claude Code · Work". Chats for different accounts can stay open at the same time, and each chat shows which account it uses.

## Requirements

- An IntelliJ-based IDE, version 2026.2 or later, with JetBrains Air.
- Claude Code 2.1.318 or later, installed by you and available on your `PATH` (or set its path in the CC Agents Seats for Air settings). The plugin does not install Claude Code.
- A Java runtime: the one bundled with the IDE is used, so you do not need to install Java separately.

## Installation

### From disk

Until the plugin is on the JetBrains Marketplace:

1. Build the plugin (see [Building from source](#building-from-source)). The archive is created in `build/distributions/` as `cc-agents-seats-for-air-<version>.zip`.
2. In the IDE, open **Settings > Plugins**, click the gear icon, choose **Install Plugin from Disk...**, and select the `.zip` file from `build/distributions/`.
3. Restart the IDE.

### Receiving updates

A plugin installed from disk shows "Cannot update plugin". To get each new build as a normal update, add the build folder as a plugin repository once: open **Settings > Plugins**, click the gear icon, choose **Manage Plugin Repositories...**, add `file:///<repo>/build/distributions/updatePlugins.xml` (for example `file:///C:/Users/<you>/GitHub/cc-agents-seats-for-air/build/distributions/updatePlugins.xml`) and click OK. Then, on the plugin, choose this repository where the IDE asks where it was installed from. Every `buildPlugin` rewrites `updatePlugins.xml` with the new version.

### JetBrains Marketplace

A Marketplace listing is planned for later. It is not available yet.

## Upgrading to 0.1.18

The default account now has its own Claude Code folder, `~/.cc-agents-seats-for-air/profiles/default/claude`, instead of `~/.claude`.

1. In **Settings > AI > Air > CC Agents Seats for Air**, click **Sign In…** on the default account, **Personal**, once. A notification on the first start asks for this.
2. Your chats in `~/.claude` stay listed under the default agent. Opening one copies it to the new folder, and the next message continues it there. The copy in `~/.claude` is kept.
3. The terminal’s user-scope MCP servers in `~/.claude.json` now reach the default account while its **Terminal MCP** column is on, which is the default. Servers kept per project in that file, and the per-project trust, are still not shared. See [Terminal MCP servers](#terminal-mcp-servers).
4. The terminal keeps using `~/.claude`, with the sign-in and the history that are there.

## Upgrading from Air Claude Accounts

CC Agents Seats for Air replaces the Air Claude Accounts plugin. The plugin id changed from `br.com.ksfreitas.airclaudeaccounts` to `br.com.ksfreitas.ccagentsseatsforair`, so uninstall Air Claude Accounts first.

1. In **Settings > Plugins**, uninstall **Air Claude Accounts**, then install CC Agents Seats for Air.
2. On the first start, the data folder `~/.air-claude-accounts` is moved to `~/.cc-agents-seats-for-air`. This happens only when `~/.cc-agents-seats-for-air` does not exist yet, and the contents are never read. If a file in the old folder is open, the old folder keeps being used and the move is tried again at the next start, so close the Claude sessions of those profiles first.
3. Settings are now at **Settings > AI > Air > CC Agents Seats for Air**. The **Tools > Manage Claude Accounts** action also opens them.
4. The build-time environment variable `AIR_CLAUDE_ACCOUNTS_IDE_PATH` is now `CC_AGENTS_SEATS_FOR_AIR_IDE_PATH`. If you set it as a Windows user variable, set the new name with the same value and delete the old one.

## Upgrading from Agent Seats

Air Claude Accounts replaces the Agent Seats plugin. The two plugins have different ids, so uninstall Agent Seats first.

1. In **Settings > Plugins**, uninstall **Agent Seats**, then install Air Claude Accounts.
2. On the first start, the data folder `~/.agentseats` is renamed to `~/.air-claude-accounts`. This happens only when `~/.air-claude-accounts` does not exist yet, and the contents are never read. If a file in the old folder is open, the old folder is used and the rename is tried again at the next start.
3. On Windows and Linux, the sign-in moves with the folder, so the accounts stay signed in. On macOS, Claude Code may keep the sign-in in the Keychain under the path of its configuration folder, so each account may need to sign in again with **Sign In…**.
4. The agent names in `~/.jetbrains/acp.json`, such as **Claude Code · Personal**, do not change.
5. Settings are now at **Settings > AI > Air > CC Agents Seats for Air**. The **Tools > Manage Claude Accounts** action also opens them.

## Getting started

1. Open **Settings > AI > Air > CC Agents Seats for Air**, or choose **Tools > Manage Claude Accounts**. The default account, **Personal**, is already there. It has its own Claude Code folder, so click **Sign In…** on it once before its first chat.
2. To add another account, click **Add Account…**, type a name, select the account and click **Sign In…**. The sign-in dialog runs Claude Code's own login (`claude auth login`), and its **Open Sign-In Page** button opens Anthropic's sign-in flow in the browser.
3. Open Air's **Agents** screen, find the new account under **Available** and click **Install** once. Its chat opens after that (see [Catalog mode](#catalog-mode)).
4. In the Air chat, start a new chat and choose **Claude Code · <account>**, for example **Claude Code · Work**.
## Chat modes

The chat mode picker offers all Claude Code permission modes:

- **Ask before actions** (default): Claude Code asks before it acts.
- **Accept edits**: file edits are accepted without asking.
- **Auto**: Claude Code decides what is safe. The account's Claude plan must include auto mode.
- **Don't ask**: anything your permission rules do not already allow is denied.
- **Plan**: Claude Code plans the work before making changes.
- **Bypass permissions**: runs everything without asking. Use it only in sandboxes or fully trusted projects.

The chat also has selectors for these options. Each one is passed to `claude` as the flag shown, and a change applies after the current reply:

- **Model** (`--model`): the account's default, Fable, Opus, Sonnet or Haiku.
- **Effort** (`--effort`): default, or from `low` to `max`.
- **Account**: moves the chat to another account. The conversation (`<id>.jsonl` and its `<id>/` folder) is copied to the new account's `projects` folder, and the next message resumes it there with that account's sign-in. Credentials are never read or copied. The chat stays listed under its original agent in Air.
- **Auto-compact** (`--autocompact`): automatic, or a fixed value from 100k to 1M tokens.
- **Fallback model** (`--fallback-model`).
- **Claude in Chrome** (`--chrome` or `--no-chrome`).
- **Safe mode** (`--safe-mode`).
- **Spending limit** (`--max-budget-usd`), in USD.

When a chat is created or reopened, its selectors start with the model, effort and permission mode from Claude Code's settings, instead of the account default, the default effort and **Ask before actions**. The bridge reads `model`, `effortLevel` and `permissions.defaultMode` from `~/.claude/settings.json`, `<project>/.claude/settings.local.json`, `<project>/.claude/settings.json` and the account's own `settings.json`, in that order for an account with its own config folder (every account the plugin creates), where `~/.claude/settings.json` is read first; an account without its own config folder (only old `profiles.json` files have one) reads `~/.claude/settings.json` last, as its user settings. The first valid value of each key wins, and invalid or unreadable values are skipped. A project's `.claude/settings.json` or `.claude/settings.local.json` cannot start a chat in **Bypass permissions** or **Auto** mode; such a value is ignored (so a cloned repository cannot turn off the permission prompts), and only `~/.claude/settings.json` or the account's own `settings.json` can set those modes. The environment variables `ANTHROPIC_MODEL` and `CLAUDE_CODE_EFFORT_LEVEL` win over every file for the model and the effort, `"manual"` counts as **Ask before actions**, and a model id outside the fixed list, such as `claude-opus-5-5` or `opus[1m]`, appears in the model selector as its own value while it is the chat's model, labelled with the id. A pre-selected value is passed to `claude` explicitly (`--model`, `--effort`, `--permission-mode`), so the chat keeps it when the settings change later, while new chats pick up the change; choosing the account default or the default effort still lets Claude Code decide. Managed settings and the `env` block of the settings files are not read, the files are never changed, and switching the chat's account does not recompute the values.

### Prompt suggestions

Claude Code can suggest the next prompt after a reply. This is off by default. To turn it on, open **Settings > AI > Air > CC Agents Seats for Air** and select **Show Claude Code’s next-prompt suggestions**. The option is global, for all accounts, and applies to the next Claude Code process: a new chat, or a chat after it restarts Claude Code. It needs Claude Code 2.1.287 or later; with an older or unknown version the bridge skips the flag and logs one line. A setting or account change during a turn restarts Claude Code, and that turn's suggestion is lost.

- **What you see.** Observed on 2026-12-16, about 1–2 seconds after the reply ends, the chat input is filled with Claude Code's suggestion, all selected: typing replaces it, and Enter sends it. These timings are observed, not guaranteed. The reply itself ends at once, so Air's message queue is never held. The bridge accepts a suggestion only within 5 seconds after the reply ends, with no new turn running and the option still on, and drops a later one.
- **Cost.** Each suggestion is one extra request to the model, so it uses a little more of your plan's usage. Observed on 2026-12-16, Claude Code gave no suggestion after a conversation with one reply, and it skipped the suggestion in plan mode, with a cold cache, or when the model answered `(silence)`. Claude Code may change these.
- **Limits.** The input is not filled when it already holds any text by the time the suggestion arrives, even a single space; that text is kept. The input is also not filled when the chat shows the terminal (TUI) view, or when the chat is not open in an editor tab. A suggestion is dropped, and the input is left alone, when it arrives after the 5-second window, during a new turn (for example when you send a message right after the reply, before the suggestion arrives), or after the option is turned off. A suggestion whose `createdAt` is more than 10 seconds away from the plugin's clock, in either direction, is also dropped. The plugin never takes focus.
- **Risk.** To fill the input, the plugin uses reflection on public members of Air's internals: it calls `applyPromptText` on Air's `ThreadGuiThreadScreen`, and finds the chat by its session id (or by its thread identity on Air 263.8311.190). This is an exception to the project's rule against internal APIs, and it is confined to one source file. An Air update may stop it from working. If Air's method is missing, the plugin logs one warning and fills nothing. If the method runs but reports failure, the plugin sets the input's text directly.

## Chat list, history and delete

- The chat list in Air shows the saved Claude Code conversations of the project folder for the agent's account, newest first, with the name given with `/rename` as the title, or else the first prompt. A `/rename` in the chat updates the chat's title after the reply. It includes conversations started in a terminal with that same account.
- A conversation moved to another account with the **Account** selector is listed only under its original agent.
- When a conversation moves away from an account with its own folder, its origin copy is kept there (Air does not watch the default account's own folder). Only for an account whose `configDir` was set by hand to `~/.claude`, the transcript is removed from `~/.claude` after the copy, so Air's built-in Claude Code integration does not keep an outdated second row of it.
- Reopening a conversation from the list shows its saved history in the chat, and the next message continues it.
- Deleting a conversation in Air removes its transcript (`<id>.jsonl` and its `<id>/` folder) from every account that holds it, including the copies made by the **Account** selector. The deletion cannot be undone.

## Usage and plan limits

- The status bar shows the plugin icon and two small bars for the Claude plan limits: the 5-hour limit on top and the weekly limit below, each filled by the percentage used. A bar turns orange when its limit is close and red when it is reached.
- The widget follows the chat on screen: it shows the usage of the account that chat uses now (also after you move the chat to another account with the **Account** selector, at once) and changes as soon as you open another chat, and is hidden when no chat of this plugin is selected (Agents page, no chat open, or a chat of another agent). Its tooltip shows that account only: both limits with their reset times, the cost of the last session and the update time. Click it to open the account settings. In the status bar widget menu it is named **Claude Seat Usage**.
- The weekly Opus and Sonnet limits are also recorded per account when claude reports them.
- The chat shows a warning when a limit is close or reached.
- In Air, the context ring and the session cost update while you chat, and each turn reports its token usage.
- The figures come only from claude's own replies. The plugin never reads your OAuth tokens or credentials, so a freshly signed-in account shows empty bars and the tooltip "No usage reported yet" until its first reply.

## How it works

- The accounts reach Air only through the local catalog (see [Catalog mode](#catalog-mode)). The plugin does not write them into `~/.jetbrains/acp.json`; it only removes its own old entries from that file.
- Each agent starts a small bridge that speaks the Agent Client Protocol (ACP) with Air. The bridge ships with the plugin and runs on the IDE's Java runtime.
- For each chat, the bridge runs the official `claude` command in headless mode (`claude -p`, with stream-JSON input and output), using the configuration folder of the chat's account. It does not use the Claude Agent SDK or any third-party adapter.
- Text, thinking, tool calls and edit diffs appear in the Air chat. Tool permission requests appear as Air's own permission prompts.

## Catalog mode

With the plugin installed, each Claude account appears in Air's **Agents** screen as its own agent, with a card, its own icon and the **Chat** line. A new account first shows under **Available**. Click **Install** once on each account, and it moves to **Installed** and its chat opens. The other agents of the official catalog keep appearing in that screen and stay up to date.

How it works:

- The plugin writes a local catalog that adds your accounts to the official catalog. It downloads the official catalog and checks it with JetBrains' OpenPGP signature before using it.
- It points Air's Registry setting `air.acp.registry.path` at that catalog file, so Air reads it instead of its default catalog.
- A small helper that the plugin starts serves a tiny archive and the account icon. It listens only on `127.0.0.1`.
- The catalog is rebuilt when the official catalog changes (checked at start and every 6 hours) and when you add, rename or remove an account.

The first time the catalog becomes active, a notification explains the **Install** step.

When the catalog cannot start, the accounts are not in Air. The plugin shows one notification per IDE session with the reason, and the Settings status line reads "Not active: <reason>". It tries again every 6 hours and when you click **Refresh Catalog**. The reasons are:

- Air has no `air.acp.registry.path` setting, which happens with an Air version that does not support it.
- Another ACP registry source is already set, such as `air.acp.registry.url` or a path to another file. The plugin does not change it.
- There is no verified official catalog yet, for example on the first start without a network.
- The operating system or processor is not supported by the catalog.
- The local helper could not start.
- The bridge file of the plugin is missing. Reinstall the plugin.

The page also shows the state of the catalog and has a **Refresh Catalog** button.

If the IDE closed unexpectedly (for example, it crashed or was killed), the key can keep pointing at the plugin's catalog file. The plugin gives the key back when the IDE closes normally. To clean the key by hand, open **Help > Find Action**, search for **Registry**, find `air.acp.registry.path` and reset it to its default value.

Chats started before catalog mode appear twice in Air's chat list, once with no icon and once with the plugin's icon. The plugin no longer keeps the agent without icon (**Claude Code · <account>**) for them. At every sync, it removes the old entries it created from `~/.jetbrains/acp.json`, and when it removed any, it shows a notice, once, to restart the IDE, because Air reads `acp.json` only at IDE start. If the agent without an icon still appears after the update, restart the IDE once.

JetBrains does not document `air.acp.registry.path`. It may change or disappear in an Air update; then the catalog cannot start, the accounts are not in Air, and the plugin tells you.

## Accounts and sharing

- Each account has its own Claude Code configuration folder, set with `CLAUDE_CONFIG_DIR`, under `~/.cc-agents-seats-for-air/profiles/<id>/claude`. Sign-in, `.claude.json`, projects and session history stay in that folder, so signing in or out of one account does not affect the others.
- The default account has its own folder too, `~/.cc-agents-seats-for-air/profiles/default/claude`, set with `CLAUDE_CONFIG_DIR`. It does not reuse the sign-in in `~/.claude`, so sign in to it once with **Sign In…**. Its chats are not written to `~/.claude`. The chats already in `~/.claude` stay listed under it, and the copy in `~/.claude` is kept.
- To manage accounts, open **Settings > AI > Air > CC Agents Seats for Air**, or choose **Tools > Manage Claude Accounts**. The accounts table has these actions:
  - **Add Account…** creates an account with the name you type.
  - **Rename…** changes the name of an account.
  - **Remove…** removes an account from CC Agents Seats for Air. The dialog has the option **Also delete this account’s data (signs out and deletes its folder)**. The default account, **Personal**, cannot be removed, so **Remove…** is disabled when it is selected. A chat that was moved to this account from the default account also keeps its copy in the default account, which stays listed there, so removing the account, with or without its data, deletes only this account’s copy.
  - **Move Up** and **Move Down** move the selected account in the list. The order also applies to the agents in Air.
  - **Sign In…** opens the sign-in dialog. It shows numbered steps with the account name, and a hint about a browser already signed in to another Claude account (sign out, or use a private window). The **Open Sign-In Page** and **Copy Link** buttons are in the dialog, and Claude Code's output appears in a monospace box. If Claude Code asks for a code, paste it in the wide **Code** field and press Enter to send it. The **Sign in from a terminal instead** link copies the command to run in a terminal. It is enabled only for an account that is not signed in.
  - **Sign Out** signs out that account. The other accounts are not affected. It is enabled only for a signed-in account.
  - **Refresh Status** updates the status shown in the table.
  - **Repair Sharing** links the shared items again and reports any item that could not be shared.
- Shared by every account, with no extra step. Items already in `~/.claude` are shared when the account is added. Items added to `~/.claude` later are linked at the next IDE start, or right away with **Repair Sharing**. The shared items are:
  - your global `CLAUDE.md`, imported from `~/.claude/CLAUDE.md`;
  - the `skills/`, `agents/`, `commands/` and `plugins/` folders, linked from `~/.claude` (junctions on Windows, symlinks on macOS and Linux);
  - the settings in `~/.claude/settings.json`, including enabled plugins. Every account gets them through `--settings ~/.claude/settings.json` each time claude starts for a chat, when that file exists; the account's own folder does not get a copy.
- A chat uses the account of its agent unless you switch it with the **Account** selector.

## Terminal MCP servers

Your accounts can also use the MCP servers you added in the terminal with `claude mcp add`. Each account has a **Terminal MCP** column in the accounts table, at **Settings > AI > Air > CC Agents Seats for Air**. It is on for every account by default. Change it for an account, then click **OK** or **Apply**: new chats use the change, and an open chat uses it the next time its Claude Code process restarts. Adding, renaming, removing and reordering accounts also wait for **OK** or **Apply**, and **Cancel** discards them; **Sign In…**, **Sign Out**, **Refresh Status** and **Repair Sharing** act at once.

- Only user-scope servers are shared, under the names they have in the terminal, so their tools keep names such as `mcp__<server>__…`. Servers kept per project in `~/.claude.json`, and the per-project trust, are not shared.
- A server that signs in with OAuth asks for a sign-in once per account, because its tokens are kept per account.
- If two servers have the same name, the plugin’s and Air’s servers win over the terminal’s, and the terminal’s win over the account’s own servers.
- The IDE’s tools can appear twice if the terminal has an IDE server of its own, for example `rider`. The agent then sees both sets, which uses more context. To keep one set, turn the column off for that account.
- If `claude` refuses the file, for example because it has no `mcpServers` key yet, the same message is sent again without the terminal’s servers, with no notice in the chat. The bridge log in `~/.cc-agents-seats-for-air/logs` gets one line.
- The plugin never opens `~/.claude.json`. It only gives the file’s path to `claude`, so the API keys and tokens in that file are never read.
- **Claude.ai connectors are not shared.** The `claude.ai …` entries in `claude mcp list` (for example a company connector such as an SGM one) belong to the claude.ai sign-in of each account. They are not stored in `~/.claude.json`, so this column cannot carry them: an account sees the connectors of the claude.ai account it is signed in with. To get one on another account, add it in that claude.ai account, or use an account that is already signed in to the account that has it.

## Known limitations

- Chats created before this version may keep an old second row in Air's chat list, from JetBrains Air's built-in Claude Code integration. The row stays until it is deleted. After the chat has been opened in the plugin, deleting that row removes only the old copy in `~/.claude`.
- Old chat rows made before catalog mode, with no icon, can only be archived, not deleted.

## Privacy and security

- CC Agents Seats for Air never reads, copies, stores, logs or transmits your Claude credentials or tokens, such as `.credentials.json`, Keychain entries or OAuth tokens.
- Sign-in happens only through `claude auth login`, Anthropic's own flow. CC Agents Seats for Air does not collect or relay your login.
- The local permission server listens only on `127.0.0.1` and requires a random token.
- In catalog mode, the plugin downloads the official agent catalog from `resources.jetbrains.com` (at start, every 6 hours and on **Refresh Catalog**) and checks its OpenPGP signature. The catalog helper listens only on `127.0.0.1` and answers `GET` requests for two fixed files.
- Log files in `~/.cc-agents-seats-for-air/logs` are written without credentials, and the permission token is redacted.
- The plugin runs only the `claude` binary you installed, unmodified, and does not disable any of its sign-in methods.

## Disclaimer

CC Agents Seats for Air is an independent project. It is not affiliated with, endorsed by or sponsored by Anthropic or JetBrains. Claude and Claude Code are trademarks of Anthropic. Each person uses their own Claude account, and that use is subject to Anthropic's terms for that account.

## Building from source

You need JDK 27: the Gradle toolchain is 27, while the bytecode targets stay 25 (root module) and 21 (`bridge` and `shared`). The JetBrains Runtime (JBR) bundled with the IDE works only when it is version 27. Build against a local IDE installation with `-PplatformLocalPath`. Without it, Gradle downloads the platform set by `platformVersion` in `gradle.properties`.

Windows (PowerShell):

```powershell
$env:JAVA_HOME = "C:\Program Files\JetBrains\IntelliJ IDEA 2026.2\jbr"
.\gradlew.bat buildPlugin -PplatformLocalPath="C:\Program Files\JetBrains\IntelliJ IDEA 2026.2"
```

macOS and Linux:

```bash
export JAVA_HOME="<IDE install dir>/jbr"
./gradlew buildPlugin -PplatformLocalPath="<IDE install dir>"
```

On macOS, use the `jbr` folder and the install folder inside the IDE's `.app` bundle.

Tests (use `.\gradlew.bat` on Windows):

```bash
./gradlew test :shared:test :bridge:test
```

## License

Apache License 2.0. See [LICENSE](LICENSE). Release notes are in [CHANGELOG.md](CHANGELOG.md).

---

# Português

Converse com o Claude Code no chat do JetBrains Air usando suas próprias contas do Claude. Cada conta ganha um agente próprio, e as sessões de contas diferentes funcionam lado a lado.

**Status: desenvolvimento inicial (0.1.13), ainda não publicado.**

Leia em: [English](#cc-agents-seats-for-air) · Português

## O que é

O CC Agents Seats for Air adiciona o Claude Code ao chat do JetBrains Air. Ele registra um agente por conta do Claude que você configurar, como "Claude Code · Pessoal" e "Claude Code · Trabalho". Chats de contas diferentes podem ficar abertos ao mesmo tempo, e cada chat mostra qual conta está usando.

## Requisitos

- Uma IDE baseada em IntelliJ, versão 2026.2 ou posterior, com o JetBrains Air.
- Claude Code 2.1.318 ou posterior, instalado por você e disponível no `PATH` (ou informe o caminho nas configurações do CC Agents Seats for Air). O plugin não instala o Claude Code.
- Um runtime Java: é usado o que vem com a IDE, então você não precisa instalar Java separadamente.

## Instalação

### Pelo disco

Enquanto o plugin não estiver no JetBrains Marketplace:

1. Compile o plugin (veja [Compilação a partir do código-fonte](#compilação-a-partir-do-código-fonte)). O arquivo é gerado em `build/distributions/` como `cc-agents-seats-for-air-<version>.zip`.
2. Na IDE, abra **Configurações > Plugins**, clique no ícone de engrenagem, escolha **Install Plugin from Disk...** (instalar plugin do disco) e selecione o `.zip` de `build/distributions/`.
3. Reinicie a IDE.

### Receber atualizações

Um plugin instalado do disco mostra "Cannot update plugin". Para receber cada build novo como uma atualização normal, cadastre a pasta do build como repositório de plugins uma vez: abra **Configurações > Plugins**, clique no ícone de engrenagem, escolha **Manage Plugin Repositories...**, adicione `file:///<repo>/build/distributions/updatePlugins.xml` (por exemplo `file:///C:/Users/<você>/GitHub/cc-agents-seats-for-air/build/distributions/updatePlugins.xml`) e clique em OK. Depois, no plugin, escolha esse repositório quando a IDE perguntar de onde ele foi instalado. Cada `buildPlugin` regrava o `updatePlugins.xml` com a versão nova.

### JetBrains Marketplace

A publicação no Marketplace está prevista para depois. Ainda não está disponível.

## Atualizando para a 0.1.18

A conta padrão agora tem a própria pasta do Claude Code, `~/.cc-agents-seats-for-air/profiles/default/claude`, em vez de `~/.claude`.

1. Em **Configurações > AI > Air > CC Agents Seats for Air**, clique em **Entrar…** na conta padrão, **Pessoal**, uma vez. Uma notificação na primeira inicialização pede isso.
2. Seus chats em `~/.claude` continuam listados sob o agente padrão. Ao abrir um deles, ele é copiado para a pasta nova, e a próxima mensagem continua ali. A cópia em `~/.claude` é mantida.
3. Os servidores MCP de escopo de usuário definidos no terminal, em `~/.claude.json`, passam a valer para a conta padrão enquanto a coluna **MCP do terminal** estiver marcada, que é o padrão. Os servidores guardados por projeto nesse arquivo, e a confiança por projeto, continuam sem ser compartilhados. Veja [Servidores MCP do terminal](#servidores-mcp-do-terminal).
4. O terminal continua usando `~/.claude`, com o login e o histórico que estão ali.

## Atualizando a partir do Air Claude Accounts

O CC Agents Seats for Air substitui o plugin Air Claude Accounts. O id do plugin mudou de `br.com.ksfreitas.airclaudeaccounts` para `br.com.ksfreitas.ccagentsseatsforair`, então desinstale o Air Claude Accounts primeiro.

1. Em **Configurações > Plugins**, desinstale o **Air Claude Accounts** e instale o CC Agents Seats for Air.
2. No primeiro início, a pasta de dados `~/.air-claude-accounts` é movida para `~/.cc-agents-seats-for-air`. Isso acontece somente quando `~/.cc-agents-seats-for-air` ainda não existe, e o conteúdo nunca é lido. Se algum arquivo da pasta antiga estiver aberto, a pasta antiga continua sendo usada e a movimentação é tentada de novo no próximo início, então feche antes as sessões do Claude que usam esses perfis.
3. As configurações agora ficam em **Configurações > AI > Air > CC Agents Seats for Air**. A ação **Ferramentas > Gerenciar contas do Claude** também as abre.
4. A variável de ambiente usada no build, `AIR_CLAUDE_ACCOUNTS_IDE_PATH`, agora é `CC_AGENTS_SEATS_FOR_AIR_IDE_PATH`. Se você a definiu como variável de usuário do Windows, defina o novo nome com o mesmo valor e apague o antigo.

## Atualizando a partir do Agent Seats

O Air Claude Accounts substitui o plugin Agent Seats. Os dois plugins têm ids diferentes, então desinstale o Agent Seats primeiro.

1. Em **Configurações > Plugins**, desinstale o **Agent Seats** e instale o Air Claude Accounts.
2. No primeiro início, a pasta de dados `~/.agentseats` é renomeada para `~/.air-claude-accounts`. Isso acontece somente quando `~/.air-claude-accounts` ainda não existe, e o conteúdo nunca é lido. Se algum arquivo da pasta antiga estiver aberto, a pasta antiga continua sendo usada e a renomeação é tentada de novo no próximo início.
3. No Windows e no Linux, o login acompanha a pasta, então as contas continuam conectadas. No macOS, o Claude Code pode guardar o login no Keychain, vinculado ao caminho da pasta de configuração, então cada conta pode precisar entrar de novo com **Entrar…**.
4. Os nomes dos agentes em `~/.jetbrains/acp.json`, como **Claude Code · Pessoal**, não mudam.
5. As configurações agora ficam em **Configurações > AI > Air > CC Agents Seats for Air**. A ação **Ferramentas > Gerenciar contas do Claude** também as abre.

## Primeiros passos

1. Abra **Configurações > AI > Air > CC Agents Seats for Air**, ou escolha **Ferramentas > Gerenciar contas do Claude**. A conta padrão, **Pessoal**, já está lá. Ela tem a própria pasta do Claude Code, então clique em **Entrar…** nela uma vez antes do primeiro chat.
2. Para adicionar outra conta, clique em **Adicionar conta…**, digite um nome, selecione a conta e clique em **Entrar…**. A janela de login executa o login oficial do Claude Code (`claude auth login`), e o botão **Abrir página de login** abre no navegador o fluxo de login da Anthropic.
3. Abra a tela **Agents** do Air, encontre a conta nova em **Available** e clique em **Install** uma vez. O chat dela abre depois disso (veja [Modo catálogo](#modo-catálogo)).
4. No chat do Air, abra um novo chat e escolha **Claude Code · <conta>**, por exemplo **Claude Code · Trabalho**.
## Modos do chat

O seletor de modo do chat oferece todos os modos de permissão do Claude Code:

- **Perguntar antes de agir** (padrão): o Claude Code pergunta antes de agir.
- **Aceitar edições**: as edições de arquivos são aceitas sem perguntar.
- **Auto**: o Claude Code decide o que é seguro. O plano do Claude da conta precisa incluir o modo Auto.
- **Não perguntar**: o que as suas regras de permissão não permitirem já é negado.
- **Plano**: o Claude Code planeja o trabalho antes de fazer alterações.
- **Ignorar permissões**: executa tudo sem perguntar. Use somente em sandboxes ou projetos totalmente confiáveis.

O chat também tem seletores para estas opções. Cada uma é passada ao `claude` pela flag indicada, e uma mudança vale depois da resposta atual:

- **Modelo** (`--model`): o padrão da conta, Fable, Opus, Sonnet ou Haiku.
- **Esforço** (`--effort`): padrão, ou de `low` a `max`.
- **Conta**: move o chat para outra conta. A conversa (`<id>.jsonl` e a pasta `<id>/`) é copiada para a pasta `projects` da conta nova, e a próxima mensagem a retoma lá com o login dessa conta. Credenciais nunca são lidas nem copiadas. O chat continua listado sob o agente original no Air.
- **Compactação automática** (`--autocompact`): automática, ou um valor fixo de 100k a 1M tokens.
- **Modelo de fallback** (`--fallback-model`).
- **Claude no Chrome** (`--chrome` ou `--no-chrome`).
- **Modo seguro** (`--safe-mode`).
- **Limite de gasto** (`--max-budget-usd`), em USD.

Ao criar ou reabrir um chat, os seletores começam com o modelo, o esforço e o modo de permissão definidos nas configurações do Claude Code, em vez de começar no padrão da conta, no esforço padrão e em **Perguntar antes de agir**. O bridge lê `model`, `effortLevel` e `permissions.defaultMode` em `~/.claude/settings.json`, `<projeto>/.claude/settings.local.json`, `<projeto>/.claude/settings.json` e no `settings.json` da pasta de configuração da conta, nessa ordem para uma conta com pasta de configuração própria (todas as contas criadas pelo plugin), em que `~/.claude/settings.json` é lido primeiro; uma conta sem pasta de configuração própria (só os `profiles.json` antigos têm uma) lê `~/.claude/settings.json` por último, como configurações do usuário. Vale o primeiro valor válido de cada chave, e valores inválidos ou ilegíveis são ignorados. Os arquivos `.claude/settings.json` e `.claude/settings.local.json` de um projeto não podem iniciar um chat nos modos **Ignorar permissões** ou **Automático**: esse valor é ignorado (assim, um repositório clonado não desliga os pedidos de permissão), e só o `~/.claude/settings.json` ou o `settings.json` da pasta de configuração da conta podem definir esses modos. As variáveis de ambiente `ANTHROPIC_MODEL` e `CLAUDE_CODE_EFFORT_LEVEL` têm prioridade sobre todos os arquivos para o modelo e o esforço, `"manual"` conta como **Perguntar antes de agir**, e um id de modelo fora da lista fixa, como `claude-opus-5-5` ou `opus[1m]`, aparece no seletor de modelo como valor próprio enquanto for o modelo do chat, com o id como rótulo. Um valor pré-selecionado é passado ao `claude` de forma explícita (`--model`, `--effort`, `--permission-mode`), então o chat o mantém quando as configurações mudam depois; chats novos pegam a mudança, e escolher o padrão da conta ou o esforço padrão deixa a decisão para o Claude Code. Configurações gerenciadas e o bloco `env` dos arquivos de configuração não são lidos, os arquivos nunca são alterados, e trocar a conta do chat não recalcula os valores.

### Sugestões de próximo prompt

O Claude Code pode sugerir o próximo prompt depois de uma resposta. A opção vem desligada. Para ligá-la, abra **Configurações > AI > Air > CC Agents Seats for Air** e marque **Mostrar as sugestões de próximo prompt do Claude Code**. A opção é global, vale para todas as contas e começa a valer no próximo processo do Claude Code: um chat novo, ou um chat depois que ele reinicia o Claude Code. Ela precisa do Claude Code 2.1.287 ou mais novo; com uma versão mais antiga ou desconhecida, o bridge deixa de passar a opção e registra uma linha no log. Uma mudança de configuração ou de conta durante um turno reinicia o Claude Code, e a sugestão desse turno se perde.

- **O que aparece.** Observado em 2026-12-16, cerca de 1–2 segundos depois do fim da resposta, o campo de entrada do chat é preenchido com a sugestão do Claude Code, todo selecionado: digitar substitui o texto, e Enter envia. Esses tempos são observados, não garantidos. A própria resposta termina logo, então a fila de mensagens do Air nunca fica presa. O bridge aceita a sugestão só até 5 segundos depois do fim da resposta, sem novo turno em andamento e com a opção ainda ligada, e descarta uma que chegue depois.
- **Custo.** Cada sugestão é uma requisição extra ao modelo, então consome um pouco mais do uso do seu plano. Observado em 2026-12-16: o Claude Code não sugeriu depois de uma conversa com uma única resposta, e pulou a sugestão no modo plano, com o cache frio, ou quando o modelo respondeu `(silence)`. O Claude Code pode mudar isso.
- **Limites.** O campo não é preenchido quando já tem algum texto até a chegada da sugestão, nem um espaço: esse texto é mantido. O campo também não é preenchido quando o chat mostra a visão de terminal (TUI) ou quando o chat não está aberto em uma aba do editor. A sugestão é descartada, e o campo fica como está, quando chega fora da janela de 5 segundos, durante um novo turno (por exemplo quando você envia uma mensagem logo depois da resposta, antes de a sugestão chegar), ou depois que a opção é desligada. Uma sugestão cujo `createdAt` difere do relógio do plugin em mais de 10 segundos, para mais ou para menos, também é descartada. O plugin nunca toma o foco.
- **Risco.** Para preencher o campo, o plugin usa reflexão sobre membros públicos das partes internas do Air: chama `applyPromptText` no `ThreadGuiThreadScreen` do Air e localiza o chat pelo id da sessão (ou pela identidade da thread no Air 263.8311.190). É uma exceção à regra do projeto contra APIs internas, restrita a um único arquivo de código. Uma atualização do Air pode fazer isso deixar de funcionar. Se o método do Air não existir, o plugin registra um aviso uma vez e não preenche nada. Se o método rodar e informar falha, o plugin define o texto do campo diretamente.

## Lista de chats, histórico e exclusão

- A lista de chats do Air mostra as conversas salvas do Claude Code na pasta do projeto, da mais recente para a mais antiga, com o nome dado com `/rename` como título, ou, sem ele, o primeiro prompt. Um `/rename` no chat atualiza o título do chat depois da resposta. Ela lista as conversas da conta do agente, inclusive as iniciadas em um terminal com a mesma conta.
- Uma conversa movida para outra conta pelo seletor **Conta** aparece somente sob o agente original.
- Quando uma conversa sai de uma conta com pasta própria, a cópia de origem é mantida ali (o Air não observa a pasta própria da conta padrão). Só para uma conta cujo `configDir` foi definido à mão como `~/.claude`, o transcrito é removido de `~/.claude` depois da cópia, para que a integração própria do Claude Code no Air não mantenha uma segunda linha desatualizada dela.
- Ao reabrir uma conversa da lista, o histórico salvo aparece de novo no chat, e a próxima mensagem continua a conversa.
- Ao excluir uma conversa no Air, o transcrito (`<id>.jsonl` e a pasta `<id>/`) é removido de todas as contas que o têm, inclusive das cópias feitas pelo seletor **Conta**. A exclusão não pode ser desfeita.

## Consumo e limites do plano

- A barra de status mostra o ícone do plugin e duas barras pequenas com os limites do plano do Claude: o limite de 5 horas em cima e o limite semanal embaixo, cada uma preenchida pela porcentagem usada. Uma barra fica laranja quando o limite está perto de ser atingido e vermelha quando já foi atingido.
- O widget acompanha o chat aberto na tela: mostra o uso da conta que esse chat usa agora (também depois que você muda o chat para outra conta com o seletor **Conta**, na hora) e muda assim que você abre outro chat, e fica oculto quando nenhum chat deste plugin está selecionado (página de Agentes, nenhum chat aberto ou um chat de outro agente). A dica mostra só essa conta: os dois limites com os horários de renovação, o custo da última sessão e a hora da atualização. Clique nele para abrir as configurações da conta. No menu do widget na barra de status ele se chama **Uso do Assento do Claude**.
- Os limites semanais de Opus e Sonnet também são registrados por conta, quando o claude os informa.
- O chat mostra um aviso quando um limite está perto de ser atingido ou já foi atingido.
- No Air, o anel de contexto e o custo da sessão são atualizados enquanto você conversa, e cada resposta informa o uso de tokens.
- Os dados vêm somente das respostas do próprio claude. O plugin nunca lê seus tokens OAuth nem suas credenciais, então uma conta recém-conectada mostra barras vazias e a dica "Nenhum uso informado ainda" até a primeira resposta dela.

## Como funciona

- As contas chegam ao Air só pelo catálogo local (veja [Modo catálogo](#modo-catálogo)). O plugin não as grava em `~/.jetbrains/acp.json`; ele só remove dali as entradas antigas próprias.
- Cada agente inicia uma pequena bridge que fala o Agent Client Protocol (ACP) com o Air. A bridge vem com o plugin e roda no runtime Java da IDE.
- Para cada chat, a bridge executa o comando oficial `claude` em modo programático (`claude -p`, com entrada e saída em stream-JSON), usando a pasta de configuração da conta do chat. Não são usados o Claude Agent SDK nem adaptadores de terceiros.
- Texto, raciocínio, chamadas de ferramentas e diffs de edição aparecem no chat do Air. Os pedidos de permissão de ferramentas aparecem nas próprias janelas de permissão do Air.

## Modo catálogo

Com o plugin instalado, cada conta do Claude aparece na tela **Agents** do Air como um agente próprio, com card, ícone próprio e a linha **Chat**. Uma conta nova aparece primeiro em **Available**. Clique em **Install** uma vez em cada conta, e ela passa para **Installed** e o chat dela abre. Os outros agentes do catálogo oficial continuam aparecendo nessa tela e ficam atualizados.

Como funciona:

- O plugin grava um catálogo local que acrescenta as suas contas ao catálogo oficial. Ele baixa o catálogo oficial e confere a assinatura OpenPGP da JetBrains antes de usá-lo.
- Ele aponta a configuração de Registry do Air `air.acp.registry.path` para esse arquivo de catálogo, então o Air lê esse catálogo em vez do catálogo padrão.
- Um pequeno auxiliar que o plugin inicia entrega um arquivo compactado mínimo e o ícone da conta. Ele escuta somente em `127.0.0.1`.
- O catálogo é recriado quando o catálogo oficial muda (verificado no início e a cada 6 horas) e quando você adiciona, renomeia ou remove uma conta.

Na primeira vez que o catálogo fica ativo, uma notificação explica a etapa **Install**.

Quando o catálogo não consegue iniciar, as contas não ficam no Air. O plugin mostra uma notificação por sessão da IDE com o motivo, e a linha de estado em **Configurações** também o indica. Ele tenta de novo a cada 6 horas e quando você clica em **Atualizar catálogo**. Os motivos são:

- o Air não tem a configuração `air.acp.registry.path`, o que acontece com uma versão do Air que não a suporta;
- outra fonte de registro ACP já está configurada, como `air.acp.registry.url` ou o caminho de outro arquivo. O plugin não altera essa configuração;
- ainda não há um catálogo oficial verificado, por exemplo no primeiro início sem rede;
- o sistema operacional ou o processador não é suportado pelo catálogo;
- o auxiliar local não conseguiu iniciar;
- o arquivo da bridge do plugin não foi encontrado. Reinstale o plugin.

A página também mostra o estado do catálogo e tem o botão **Atualizar catálogo**.

Se a IDE fechou de forma inesperada (por exemplo, travou ou foi encerrada à força), a chave pode continuar apontando para o arquivo de catálogo do plugin. O plugin devolve a chave quando a IDE fecha normalmente. Para limpar a chave à mão, abra **Ajuda > Find Action**, pesquise **Registry**, encontre `air.acp.registry.path` e volte a chave ao valor padrão.

Os chats iniciados antes do modo catálogo aparecem duas vezes na lista de chats do Air, uma delas sem ícone e outra com o ícone do plugin. O plugin não mantém mais o agente sem ícone (**Claude Code · <conta>**) para eles. A cada sincronização, ele remove de `~/.jetbrains/acp.json` as entradas antigas que criou, e, quando remove alguma, mostra uma vez a notificação para reiniciar a IDE, porque o Air só lê o `acp.json` no início da IDE. Se o agente sem ícone ainda aparecer depois da atualização, reinicie a IDE uma vez.

A JetBrains não documenta o `air.acp.registry.path`. Ele pode mudar ou sumir numa atualização do Air; nesse caso o catálogo não inicia, as contas não ficam no Air, e o plugin avisa você.

## Contas e compartilhamento

- Cada conta tem sua própria pasta de configuração do Claude Code, definida por `CLAUDE_CONFIG_DIR`, em `~/.cc-agents-seats-for-air/profiles/<id>/claude`. Login, `.claude.json`, projetos e histórico de sessões ficam nessa pasta, então entrar ou sair de uma conta não afeta as outras.
- A conta padrão também tem pasta própria, `~/.cc-agents-seats-for-air/profiles/default/claude`, definida por `CLAUDE_CONFIG_DIR`. Ela não reaproveita o login que existe em `~/.claude`, então entre nela uma vez com **Entrar…**. Seus chats em `~/.claude` continuam listados nela, e a cópia em `~/.claude` é mantida.
- Para gerenciar as contas, abra **Configurações > AI > Air > CC Agents Seats for Air**, ou escolha **Ferramentas > Gerenciar contas do Claude**. A tabela de contas tem estas ações:
  - **Adicionar conta…** cria uma conta com o nome que você digitar.
  - **Renomear…** muda o nome de uma conta.
  - **Remover…** remove uma conta do CC Agents Seats for Air. A janela tem a opção **Apagar também os dados desta conta (sai da conta e apaga a pasta dela)**. A conta padrão, **Pessoal**, não pode ser removida, então **Remover…** fica desabilitado quando ela está selecionada. Um chat que veio da conta padrão para esta conta também mantém a cópia dele na conta padrão, onde continua listado, então remover a conta, com ou sem os dados, apaga somente a cópia desta conta.
  - **Mover para cima** e **Mover para baixo** movem a conta selecionada na lista. A ordem também vale para os agentes do Air.
  - **Entrar…** abre a janela de login, com etapas numeradas que mostram o nome da conta e uma dica sobre navegador já conectado a outra conta do Claude (saia dela, ou use uma janela privada). Os botões **Abrir página de login** e **Copiar link** ficam na janela, e a saída do Claude Code aparece em uma caixa monoespaçada. Se o Claude Code pedir um código, cole-o no campo **Código**, que é largo, e pressione Enter para enviar. O link **Entrar por um terminal** copia o comando para executar em um terminal. Fica habilitado somente para uma conta que não está conectada.
  - **Sair** desconecta essa conta. As outras contas não são afetadas. Fica habilitado somente para uma conta conectada.
  - **Atualizar estado** atualiza o estado mostrado na tabela.
  - **Reparar compartilhamento** liga novamente os itens compartilhados e mostra os que não puderam ser compartilhados.
- Compartilhados por todas as contas, sem nenhum passo extra. Os itens que já estão em `~/.claude` são compartilhados ao adicionar a conta. Os itens adicionados depois em `~/.claude` são ligados no próximo início da IDE, ou na hora com **Reparar compartilhamento**. Os itens compartilhados são:
  - seu `CLAUDE.md` global, importado de `~/.claude/CLAUDE.md`;
  - as pastas `skills/`, `agents/`, `commands/` e `plugins/`, ligadas a partir de `~/.claude` (junções no Windows, links simbólicos no macOS e no Linux);
  - as configurações de `~/.claude/settings.json`, incluindo os plugins habilitados. Todas as contas as recebem por `--settings ~/.claude/settings.json` sempre que o claude é iniciado para um chat, quando o arquivo existe; a pasta da conta não recebe uma cópia.
- Um chat usa a conta do seu agente, a menos que você troque pelo seletor **Conta**.

## Servidores MCP do terminal

Suas contas também podem usar os servidores MCP que você adicionou no terminal com `claude mcp add`. Cada conta tem uma coluna **MCP do terminal** na tabela de contas, em **Configurações > AI > Air > CC Agents Seats for Air**. Ela vem marcada para todas as contas por padrão. Altere-a para uma conta e clique em **OK** ou **Aplicar**: os chats novos usam a mudança, e um chat aberto a usa na próxima vez que o processo do Claude Code dele reiniciar. Adicionar, renomear, remover e reordenar contas também esperam o **OK** ou o **Aplicar**, e **Cancelar** descarta essas mudanças; **Entrar…**, **Sair**, **Atualizar estado** e **Reparar compartilhamento** agem na hora.

- Só os servidores de escopo de usuário são compartilhados, com os nomes que têm no terminal, então as ferramentas mantêm nomes como `mcp__<servidor>__…`. Os servidores guardados por projeto no `~/.claude.json`, e a confiança por projeto, não são compartilhados.
- Um servidor que faz login por OAuth pede o login uma vez em cada conta, porque os tokens dele ficam guardados por conta.
- Se dois servidores tiverem o mesmo nome, os servidores do plugin e do Air têm prioridade sobre os do terminal, e os do terminal têm prioridade sobre os da própria conta.
- As ferramentas da IDE podem aparecer duas vezes se o terminal tiver um servidor de IDE próprio, por exemplo o `rider`. Assim o agente vê os dois conjuntos, o que consome mais contexto. Para ficar com um só, desmarque a coluna dessa conta.
- Se o `claude` recusar o arquivo, por exemplo porque ele ainda não tem a chave `mcpServers`, a mesma mensagem é enviada de novo sem os servidores do terminal, sem aviso no chat. O log do bridge em `~/.cc-agents-seats-for-air/logs` recebe uma linha.
- O plugin nunca abre o `~/.claude.json`. Ele só passa o caminho do arquivo ao `claude`, então as chaves de API e os tokens que estiverem nele nunca são lidos.
- **Os conectores da claude.ai não são compartilhados.** As entradas `claude.ai …` do `claude mcp list` (por exemplo, um conector da empresa, como o do SGM) pertencem ao login da claude.ai de cada conta. Elas não ficam no `~/.claude.json`, então esta coluna não consegue levá-las: cada conta vê os conectores da conta claude.ai em que está logada. Para ter um conector em outra conta, adicione-o nessa conta da claude.ai, ou use uma conta que já esteja logada na conta que o tem.

## Limitações conhecidas

- Chats criados antes desta versão podem manter uma segunda linha antiga na lista de chats do Air, vinda da integração própria do Claude Code no JetBrains Air. Essa linha fica até ser apagada. Depois que o chat for aberto no plugin, apagar essa linha remove só a cópia antiga em `~/.claude`.
- As linhas antigas de chats feitas antes do modo catálogo, sem ícone, só podem ser arquivadas, não apagadas.

## Privacidade e segurança

- O CC Agents Seats for Air nunca lê, copia, guarda, registra em log nem transmite suas credenciais ou tokens do Claude, como `.credentials.json`, entradas do Keychain ou tokens OAuth.
- O login acontece somente pelo `claude auth login`, o fluxo da própria Anthropic. O CC Agents Seats for Air não coleta nem repassa o seu login.
- O servidor local de permissões escuta somente em `127.0.0.1` e exige um token aleatório.
- No modo catálogo, o plugin baixa o catálogo oficial de agentes de `resources.jetbrains.com` (no início, a cada 6 horas e em **Atualizar catálogo**) e confere a assinatura OpenPGP. O auxiliar local escuta somente em `127.0.0.1` e responde a requisições `GET` para dois arquivos fixos.
- Os logs em `~/.cc-agents-seats-for-air/logs` são gravados sem credenciais, e o token de permissão aparece mascarado.
- O plugin executa somente o binário `claude` que você instalou, sem modificações, e não desativa nenhum dos métodos de login dele.

## Aviso legal

O CC Agents Seats for Air é um projeto independente. Não é afiliado, endossado nem patrocinado pela Anthropic ou pela JetBrains. Claude e Claude Code são marcas registradas da Anthropic. Cada pessoa usa a própria conta do Claude, e esse uso está sujeito aos termos da Anthropic para essa conta.

## Compilação a partir do código-fonte

É preciso JDK 27: o toolchain do Gradle é 27, enquanto os alvos de bytecode continuam 25 (módulo raiz) e 21 (`bridge` e `shared`). O JetBrains Runtime (JBR) que vem com a IDE funciona apenas se for a versão 27. Compile com uma instalação local da IDE usando `-PplatformLocalPath`. Sem essa propriedade, o Gradle baixa a plataforma indicada por `platformVersion` em `gradle.properties`.

Windows (PowerShell):

```powershell
$env:JAVA_HOME = "C:\Program Files\JetBrains\IntelliJ IDEA 2026.2\jbr"
.\gradlew.bat buildPlugin -PplatformLocalPath="C:\Program Files\JetBrains\IntelliJ IDEA 2026.2"
```

macOS e Linux:

```bash
export JAVA_HOME="<pasta de instalação da IDE>/jbr"
./gradlew buildPlugin -PplatformLocalPath="<pasta de instalação da IDE>"
```

No macOS, use a pasta `jbr` e a pasta de instalação dentro do pacote `.app` da IDE.

Testes (use `.\gradlew.bat` no Windows):

```bash
./gradlew test :shared:test :bridge:test
```

## Licença

Apache License 2.0. Veja [LICENSE](LICENSE). As notas de versão estão em [CHANGELOG.md](CHANGELOG.md).
