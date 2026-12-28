# CC Agents Seats for Air

Chat with Claude Code in the JetBrains Air chat using your own Claude accounts. Each account gets its own agent, and sessions from different accounts run side by side.

## What it is

CC Agents Seats for Air adds Claude Code to the JetBrains Air chat. It registers one agent per Claude account you set up, such as "Claude Code · Personal" and "Claude Code · Work". Chats for different accounts can stay open at the same time, and each chat shows which account it uses.

## Requirements

- An IntelliJ-based IDE, version 2026.2 or later, with JetBrains Air.
- Claude Code 2.1.318 or later, installed by you and available on your `PATH` (or set its path in the CC Agents Seats for Air settings). The plugin does not install Claude Code.
- A Java runtime: the one bundled with the IDE is used, so you do not need to install Java separately.

## Installation

### JetBrains Marketplace

The plugin is published on the [JetBrains Marketplace](https://plugins.jetbrains.com/plugin/37394-cc-agents-seats-for-air/). In the IDE, open **Settings > Plugins > Marketplace**, search for **CC Agents Seats for Air**, click **Install** and restart the IDE. The IDE then offers new versions as normal plugin updates.

### From disk

Use this to try a build of your own, for example one made from a branch:

1. Build the plugin (see [Building from source](#building-from-source)). The archive is created in `build/distributions/` as `cc-agents-seats-for-air-<version>.zip`.
2. In the IDE, open **Settings > Plugins**, click the gear icon, choose **Install Plugin from Disk...**, and select the `.zip` file from `build/distributions/`.
3. Restart the IDE.

### Receiving updates

This applies only to a plugin installed from disk; a plugin installed from the Marketplace updates through the Marketplace. A plugin installed from disk shows "Cannot update plugin". To get each new build as a normal update, add the build folder as a plugin repository once: open **Settings > Plugins**, click the gear icon, choose **Manage Plugin Repositories...**, add `file:///<repo>/build/distributions/updatePlugins.xml` (for example `file:///C:/Users/<you>/GitHub/cc-agents-seats-for-air/build/distributions/updatePlugins.xml`) and click OK. Then, on the plugin, choose this repository where the IDE asks where it was installed from. Every `buildPlugin` rewrites `updatePlugins.xml` with the new version.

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

- **What you see.** Observed on 2026-12-16, about 1–2 seconds after the reply ends, the chat input is filled with Claude Code's suggestion, all selected: typing replaces it, and Enter sends it. On 2026-12-19, on Windows, the suggestion came 0.6 to 6.2 seconds after the reply. These timings are observed, not guaranteed. The reply itself ends at once, so Air's message queue is never held. The bridge accepts a suggestion only within 30 seconds after the reply ends, with no new turn running and the option still on, and drops a later one.
- **Cost.** Each suggestion is one extra request to the model, so it uses a little more of your plan's usage. Observed on 2026-12-16, Claude Code gave no suggestion after a conversation with one reply, and it skipped the suggestion in plan mode, with a cold cache, or when the model answered `(silence)`. Claude Code may change these.
- **Limits.** The input is not filled when it already holds any text by the time the suggestion arrives, even a single space; that text is kept. The input is also not filled when the chat shows the terminal (TUI) view, or when the chat is not open in an editor tab. A suggestion is dropped, and the input is left alone, when it arrives after the 30-second window, during a new turn (for example when you send a message right after the reply, before the suggestion arrives), or after the option is turned off. A suggestion whose `createdAt` is more than 10 seconds away from the plugin's clock, in either direction, is also dropped. The plugin never takes focus.
- **Risk.** To fill the input, the plugin uses reflection on public members of Air's internals: it calls `applyPromptText` on Air's `ThreadGuiThreadScreen`, and finds the chat by its session id (or by its thread identity on Air 263.8311.190). This is an exception to the project's rule against internal APIs, and it is confined to one source file. An Air update may stop it from working. If Air's method is missing, the plugin logs one warning and fills nothing. If the method runs but reports failure, the plugin sets the input's text directly. For a chat started from the new-chat screen, which has no session id until Air resolves it, the plugin also reads the id from Air's session catalog (`SessionDiscoveryState`), through public members only; a chat that already has its own session id is never looked up there. If the catalog cannot be read, the plugin logs one warning and fills nothing.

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

**Account colors.** Each account has a mascot color, chosen in the **Icon** column of the accounts table and saved with **OK** or **Apply**. The color shows on the mascot in Air's agent picker, on the tabs of the account's chats and in the usage widget. The six colors (**Orange**, **Blue**, **Green**, **Purple**, **Rose** and **Gray**) are picked to stay visible on light and dark themes and to stay apart for common color blindness. Existing accounts stay orange, a new account gets the first color that no other account uses, and the agent picker may update a changed color only after it is reopened.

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

## Support

If CC Agents Seats for Air is useful to you, you can support its development through [GitHub Sponsors](https://github.com/sponsors/ksfreitas).

## License

Apache License 2.0. See [LICENSE](LICENSE). Release notes are in [CHANGELOG.md](CHANGELOG.md).
