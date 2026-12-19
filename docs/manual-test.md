# Manual end-to-end test

Run this checklist before each release candidate, on Windows, macOS and Linux. It covers the success criteria SC-001 to SC-008 from [spec.md](../specs/archived/claude-chat-multi-account/spec.md), the behavior that is not automated, and the checks to finish before publishing.

Do not write credentials, tokens, cookies or account e-mail addresses in the test notes or in screenshots.

## Setup

Record for each run: operating system and version, IDE and Air versions, plugin build, `claude --version`, and pass, fail or notes for each check.

Test data:

- Two Claude accounts, **A** and **B**, that you can sign in to.
- A test project folder with a small text file and a git repository.
- Global configuration under `~/.claude` for SC-007 (added after the accounts exist, see SC-007).

Preparation, once per operating system:

1. Install the official Claude Code CLI 2.1.318 or newer, following Anthropic's instructions. Do not modify the binary.
2. Before installing the plugin, record the SHA-256 hash of the `claude` binary (needed for SC-004). Resolve the real path first, then hash it:
   - Windows: `(Get-Command claude).Source`, then `Get-FileHash -Algorithm SHA256 "<path>"`
   - macOS: `realpath "$(which claude)"`, then `shasum -a 256 "<path>"`
   - Linux: `realpath "$(which claude)"`, then `sha256sum "<path>"`
3. Build the plugin with `./gradlew buildPlugin -PplatformLocalPath="<IDE install dir>"` (`.\gradlew.bat` on Windows), then install `build/distributions/*.zip` through **Settings > Plugins > gear icon > Install Plugin from Disk...**.
4. Back up `~/.jetbrains/acp.json` if it exists, and keep the backup outside the project.

## SC-001: Two sessions with different accounts in the same window

Steps:

1. Open **Settings > AI > Air > CC Agents Seats for Air**. Click **Add Account…**, name it, select it and click **Sign In…**. Repeat for account B. Both accounts show **Signed in**.
2. Restart the IDE. Confirm that the Air agent list has **Claude Code · A** and **Claude Code · B**.
3. Open a chat with **Claude Code · A** and a second chat with **Claude Code · B** in the same window. Keep both open.
4. In each chat, ask Claude which account it is using (for example `/status`, or any equivalent account indicator).
5. Send a short prompt in each chat. Check the usage of each account on its own usage page.

Expected: each chat reports its own account; both chats can run turns at the same time; usage increases only for the matching account.

## SC-002: New chat in a connected account in two actions and under five seconds

Steps:

1. Make sure account A is signed in and the IDE is running.
2. Start a timer. Action 1: start a new chat in Air. Action 2: select **Claude Code · A**.
3. Type `hello` and press Enter. Stop the timer when the message appears in the transcript and Claude starts responding.
4. Repeat on a second new chat and record both times. Do one run right after restarting the IDE, which includes the cold start of the bridge.

Expected: at most two actions before the first message (typing the message is not counted); the time from selecting the agent to the message being accepted is under five seconds in each run.

## SC-003: No Claude credential in storage, settings or logs

Steps:

1. Sign in to A and B, then send one prompt in each chat.
2. Inspect `~/.cc-agents-seats-for-air/` (`profiles.json`, `state.json`, `session-accounts.json`, `usage/`, `logs/`, `run/` and `profiles/`), `~/.jetbrains/acp.json`, and the plugin's settings files in the IDE configuration folder.
3. Search these files for credential material:
   - Windows: `Get-ChildItem "$HOME\.cc-agents-seats-for-air" -Recurse -File | Select-String -Pattern 'sk-ant-|claudeAiOauth|access_token|refresh_token|sessionKey|cookie' -List`
   - macOS and Linux: `grep -rIlE 'sk-ant-|claudeAiOauth|access_token|refresh_token|sessionKey|cookie' ~/.cc-agents-seats-for-air ~/.jetbrains`
4. Confirm that no `.credentials.json` exists under `~/.cc-agents-seats-for-air/`. Such files may exist only inside the Claude Code configuration folders that Claude Code itself writes (`~/.claude` and `~/.cc-agents-seats-for-air/profiles/<id>/claude`).
5. Close the chats. The MCP configuration files in `~/.cc-agents-seats-for-air/run/` are deleted when the bridge process ends, not when a single chat closes. Close the IDE so that the bridge processes end, then check that `~/.cc-agents-seats-for-air/run/` no longer contains MCP configuration files.

Expected: no matches for Claude credentials, tokens or cookies. The only `Bearer` value allowed is the local permission token in a per-session file under `run/`; it is not in the logs and is deleted when the bridge process ends. On macOS, the login may be in the Keychain; nothing from the Keychain may be exported to these files.

## SC-004: The `claude` binary hash does not change

Steps:

1. Compare the hash of the resolved `claude` binary with the baseline recorded in Setup.
2. Install the plugin, sign in, and run the chats from SC-001 and SC-002.
3. Hash the same resolved path again.

Expected: the hashes are identical. If Claude Code updated itself during the test, record the new version and repeat the baseline and the comparison.

## SC-005: 100 percent of the UI strings exist in English and Portuguese (Brazil)

Steps:

1. With the IDE in English, open every CC Agents Seats for Air screen: **Settings > AI > Air > CC Agents Seats for Air** (the table and every button, Add Account, Rename, Remove confirmation, Sign In dialog, Sign Out, Refresh Status, Repair Sharing), the Claude Code executable field, and the notifications (restart prompt, invalid `acp.json`, incomplete installation).
2. In a chat, check the mode selector (Ask before actions, Accept edits, Plan), a permission prompt, and the message shown when an account is not signed in.
3. Repeat steps 1 and 2 with the IDE in Portuguese (Brazil), as described in Additional checks, A6.
4. Look for raw keys (such as `settings.action.login`), empty labels, and English text on the Portuguese screens. Product names and the term Claude Code are allowed in English.
5. Check the note under the accounts table in both languages, as in the [Settings screen](#settings-screen) section.

Expected: every string is shown in both languages, with no raw keys or empty labels. The bundle parity tests also check that both bundles have the same keys and placeholders.

## SC-006: Signing out of one account does not affect the others

Steps:

1. Sign in to A and B. Open a chat with B and send a prompt. Leave that chat open.
2. In **Settings > AI > Air > CC Agents Seats for Air**, select account A and click **Sign Out**.
3. Check the table: A shows **Signed out**, and B still shows **Signed in**.
4. Send another prompt in the open B chat. Start a new chat with B and send a prompt.
5. Send a prompt in an open chat with A. Optionally, run `claude auth status` with `CLAUDE_CONFIG_DIR` set to B's folder and confirm it reports signed in.
6. Check that only **Sign In…** is enabled for A and only **Sign Out** for B, as in the [Settings screen](#settings-screen) section.

Expected: A is signed out and its chats show the not-signed-in message with the path to the settings. B stays signed in, and its chats keep working without a new sign-in.

## SC-007: Global CLAUDE.md, skills and plugins reach every account without extra steps

Steps:

1. After accounts A and B exist, add a marker to `~/.claude/CLAUDE.md`, for example `When asked for the test marker, answer MARKER-GLOBAL.`
2. Add a test skill at `~/.claude/skills/cc-agents-seats-for-air-test/SKILL.md` with a name and a description.
3. Make sure one plugin is enabled in `~/.claude/settings.json`.
4. Restart the IDE, so that the startup links the new items into each account folder. Do not run Repair Sharing for this check. Open a chat with A and a chat with B. In each, ask for the test marker, the name of the test skill, and the enabled plugin.
5. Check the links in each account folder, `~/.cc-agents-seats-for-air/profiles/<id>/claude`:
   - `CLAUDE.md` imports `~/.claude/CLAUDE.md`;
   - `skills/`, `agents/`, `commands/` and `plugins/` are links to `~/.claude`. On Windows, use `Get-Item "<folder>" | Format-List LinkType,Target` (junctions). On macOS and Linux, use `ls -l` (symlinks).

Expected: both chats report the marker, the skill and the plugin, and all links are present.

## SC-008: SC-001 to SC-006 pass on Windows, macOS and Linux

Steps:

1. On each operating system, run SC-001 to SC-006 on a test machine. Before the run, rename `~/.cc-agents-seats-for-air`, so that the first-run behavior is tested. Do not delete `~/.claude`.
2. Record the result of each criterion:

| Criterion | Windows | macOS | Linux |
|---|---|---|---|
| SC-001 | | | |
| SC-002 | | | |
| SC-003 | | | |
| SC-004 | | | |
| SC-005 | | | |
| SC-006 | | | |

Expected: every cell is pass on all three operating systems.

## Settings screen

Steps:

1. Open **Settings > AI > Air > CC Agents Seats for Air** and select an account that is signed in. Only **Sign Out** is enabled.
2. Select an account that is signed out. Only **Sign In…** is enabled.
3. Click **Refresh Status** and check the two buttons right away. Both stay disabled until the check of the selected account ends.
4. Select the default account, **Personal**. **Remove…** is disabled.
5. Select an account, click **Move Up**, then **Move Down**. The account moves and the selection follows it. **Move Up** is disabled on the first row, and **Move Down** on the last row.
6. Without restarting the IDE, check that the agents in the Air agent picker follow the new order at once, and that `~/.jetbrains/acp.json` has no `Claude Code · ` entry from the plugin.
7. Select an account and click **Refresh Status**. The same account stays selected.
8. For an account that reports no sign-in method, the **Sign-In Method** column shows **—** instead of `none`.
9. Look at the note under the accounts table. It reads "Changes to the account list reach the Air agents at once while the catalog is active (see the status below)." in English, and "As mudanças na lista de contas valem para os agentes do Air imediatamente enquanto o catálogo estiver ativo (veja o status abaixo)." in Portuguese (Brazil).
10. Close the page and open it again. The first row of the accounts table is selected as soon as the page opens.
11. With four or more accounts, select the first row and click **Move Down** three times quickly. The account ends on the last row, the same order is shown after you close and reopen the page, no "agents updated" notice appears, and the new order shows in Air's agent list at once.
12. On macOS or Linux, make the data folder read-only with `chmod a-w ~/.cc-agents-seats-for-air`. Select an account that is not on the last row and click **Move Down**. An error dialog appears, and the table reloads and shows the order from `profiles.json`, not the order you clicked. Then restore the folder with `chmod u+w ~/.cc-agents-seats-for-air`, even if the check failed. On Windows, skip this step.
13. Check that the **Icon** column sits right after the account name. Each row shows the account's mascot in its color, with the color name: **Orange**, **Blue**, **Green**, **Purple**, **Rose** or **Gray**.
14. Check that every account that existed before the upgrade, including **Personal**, shows **Orange**. Click **Add Account…** and type a name. Before you click **OK** or **Apply**, the new row shows the first color that no other account uses, which is **Blue** while only **Orange** is in use. Then click **Cancel** to discard the new account.
15. Note the SHA-256 of `~/.cc-agents-seats-for-air/profiles.json`. Select an account and pick another color in its **Icon** cell: **Apply** becomes enabled. Click **Cancel**, then reopen the page. The account shows its old color, and the SHA-256 of the file is unchanged.
16. Select the same account, pick a color again and click **OK**. Expected: its entry in `profiles.json` has an `"iconColor"` key with the lowercase key of that color (`orange`, `blue`, `green`, `purple`, `rose` or `gray`), for example `"blue"`.
17. After you click **Apply** on a color change, open the Air agent picker. The account's mascot shows the new color, or the picker may need to be reopened, or the IDE restarted, before it does. No **Install** or **Update** prompt appears for the agent.
18. Keep two chats of that account open as editor tabs, one of them opened before the color change. Change the account's color and click **Apply**. Expected: the mascot on every open chat tab of that account turns to the new color at once, without reopening the chats.
19. In a chat, choose another account in the **Account** selector, without sending a message. Expected: within about one second, the tab shows the mascot in that account's color. Then send a message and, while the reply streams, check that Air's activity dot still shows on the tab.
20. Open a new chat from Air's new-chat screen and, before sending anything, pick another account in the agent picker of the composer. Expected: within about one second the tab icon of that new chat changes to that account's color.
21. In a chat, choose an account that is not signed in, in the **Account** selector, and send a message. Expected: if the switch fails, so that the chat shows the not-signed-in message, the tab returns to its old color within about one second.
22. Open a chat of Air's own Claude Code agent and a chat of Junie. Their tab icons keep their own icons, and changing an account color does not change them.
23. Select a chat of an account whose color is not **Orange**. Expected: the usage widget logo in the status bar shows that account's color, and it changes at once when you select a chat of another account. After you change that account's color and click **Apply**, the logo updates right away.
24. Repeat steps 13 to 23 with the light theme, then with the dark theme (**Settings > Appearance & Behavior > Appearance > Theme**). In both themes, each of the six colors is easy to tell from the background in the column, the picker, the chat tabs and the widget.
25. Open the **Icon** list of an account without changing the value. With a color-vision filter of the OS or the IDE turned on (protanopia, deuteranopia, then tritanopia), check that the six colors **Orange**, **Blue**, **Green**, **Purple**, **Rose** and **Gray** still look distinct from each other. Then turn the filter off and click **Cancel**.

Expected: each step behaves as written, and the note in step 9 appears in both languages.

## Additional checks

### A1. Two simultaneous chats with different accounts

1. Open a chat with A and a chat with B in the same project.
2. In A, ask for a task that needs a tool permission. Start a long task in B while A is waiting.
3. Answer the permission prompt in A only.

Expected: each chat streams only its own output; the permission prompt appears only in chat A; the answer in A does not affect B.

### A2. Chat list and reopen with history

Setup: account A signed in and the test project folder. Send one prompt in a new chat with **Claude Code · A**. In a terminal, start `claude` in the same project folder with the same account (for A, with `CLAUDE_CONFIG_DIR` set to A's folder) and send one prompt there.

1. Restart the IDE. Open the chat list of **Claude Code · A** for the test project.
2. Expected: both conversations are listed, newest first, each with its first prompt as the title.
3. Open the chat from the list.
4. Expected: its earlier messages are shown again in the chat. Ask what your first message was, and claude answers with the earlier context.
5. Open the chat list of **Claude Code · A** for another, empty project folder.
6. Expected: neither conversation is listed there.
7. In a chat with **Claude Code · A** in the test project, send `/rename New title`, wait for the reply, then restart the IDE and open the chat list of **Claude Code · A** for the test project.
8. Expected: the title of the chat changes to `New title` after the reply. The row of that chat in the chat list shows `New title` after the list is reopened, and again after the restart. The other conversation keeps its first prompt as the title.

### A3. Plan mode and accept-edits mode

1. In the test project, open a chat with account A and set the mode to **Plan**. Ask Claude to change the text file.
2. Expected: Claude presents a plan (the plan appears as a mode-switch tool call), and the file does not change.
3. Set the mode to **Accept edits**. Ask Claude to edit the file again.
4. Expected: the edit shows a diff and is applied without a permission prompt. A shell command in the same chat still asks for permission.
5. Set the mode back to **Ask before actions** and ask for another edit.
6. Expected: the edit asks for permission.

Mode changes in an idle chat apply to the next prompt.

### A4. Permission prompt: allow once, allow always and reject

1. In **Ask before actions** mode, ask Claude to run a harmless command, such as `echo test`. Choose the option that allows once.
2. Expected: the command runs once. The next command of the same tool asks again.
3. Ask for another command and choose the option that allows always.
4. Expected: the command runs, and later uses of the same tool in this session do not ask again.
5. In a new chat, ask for a command and choose reject.
6. Expected: the command does not run, Claude receives the refusal, and the turn finishes without hanging.

Use the option names shown by Air.

### A5. Cancel during a turn

1. Ask Claude for a long task, such as listing and summarizing every file in the project.
2. While it streams, stop the turn in the Air chat.
3. Expected: the turn ends as cancelled within a few seconds, pending permission prompts are rejected, and no `claude` process from that chat remains (check Task Manager on Windows, or `ps` on macOS and Linux).
4. Send a new message in the same chat and ask about something from before the cancel.
5. Expected: the chat accepts the message and keeps the earlier context.

### A5b. Stop right after the first prompt

1. Start a new chat and send a prompt, such as "Start a process and wait 20 s".
2. Press Stop at once, before any answer appears.
3. Send a second prompt, such as "Hi".
4. Expected: the second prompt is answered normally and every later prompt works. In the bridge log (`~/.cc-agents-seats-for-air/logs/bridge-<account>.log`) there is no `claude exited code=1` after the second `claude started`.

### A6. Portuguese UI with the IDE in Portuguese

1. Install the Portuguese (Brazil) language pack and switch the IDE to Português (Brasil) through the IDE's own language setting. Restart the IDE.
2. Check every screen from SC-005 in Portuguese, including the permission options and the not-signed-in message in a chat.
3. Open the newest `registry-*.json` in `~/.cc-agents-seats-for-air/catalog/`. Expected: the `--locale` argument of each agent of this plugin is `pt-BR`. The agent names, such as **Claude Code · Personal**, do not change.
4. Switch the IDE back to English and restart. Expected: the screens are English again, and the `--locale` argument in the newest `registry-*.json` is no longer `pt-BR`.

### A7. `acp.json` keeps third-party agents

1. Before installing the plugin, add a third-party entry to `~/.jetbrains/acp.json` (create the file if it does not exist):

   ```json
   {
     "agent_servers": {
       "Third-party test agent": {
         "command": "dummy-agent",
         "args": ["--check"],
         "custom_field": true
       }
     }
   }
   ```

2. Add accounts A and B, and sign in to both. Rename account B. Remove account B with the option to delete its data turned off.
3. After each step, open `acp.json`, and check the **Agents** screen of Air. Each change shows there at once, with no restart.
4. Replace the file with invalid JSON, restart the IDE, and then restore the valid file.

Expected: the third-party entry and its `custom_field` do not change at any step. The plugin writes no `Claude Code · ` entry into `acp.json`; the accounts are added, renamed and removed through the catalog, at once, with no restart. With invalid JSON, the plugin shows the invalid `acp.json` notification and does not overwrite the file.

### A8. Outdated Claude Code

1. Make the plugin use a Claude Code older than 2.1.318, for example through the **Claude Code executable** setting in **Settings > AI > Air > CC Agents Seats for Air**. Do not modify the binary.
2. Start the IDE. Expected: a warning notification says that Claude Code is outdated, and the IDE keeps running.
3. Open a chat and send a prompt. Expected: the chat shows the outdated warning once, with the update instruction, and the prompt still runs.
4. Send a second prompt in the same chat. Expected: the warning is not shown again.

### A9. Upgrade from Agent Seats keeps the data and the sign-in

Setup: an Agent Seats installation with accounts A and B signed in, `~/.agentseats` present, and no `~/.air-claude-accounts` folder.

1. In **Settings > Plugins**, uninstall **Agent Seats**. Install Air Claude Accounts from `build/distributions/` and start the IDE.
2. Expected: `~/.agentseats` is renamed to `~/.air-claude-accounts`, with the same contents. If a file in the old folder was open, the old folder stays and the rename runs at the next start.
3. Open **Settings > AI > Air > CC Agents Seats for Air**. Expected: A and B show **Signed in**, and a chat with each account works without a new sign-in. On macOS, each account may need **Sign In…** again (see the upgrade note in the README).
4. Open the **Agents** screen of Air. Expected: the agent names, such as **Claude Code · A**, are unchanged, and `~/.jetbrains/acp.json` has no `Claude Code · ` entry from the plugin.

### A10. Settings under Air and the Tools action

1. Open **Settings > AI > Air**. Expected: **CC Agents Seats for Air** is listed there, and no project page is listed.
2. Open **Tools > Manage Claude Accounts**. Expected: the **CC Agents Seats for Air** settings page opens. With the IDE in Portuguese, the action is **Ferramentas > Gerenciar contas do Claude** (see A6).

### A11. Skills under "/" and "$"

Setup: the test skill from SC-007 (`~/.claude/skills/cc-agents-seats-for-air-test/SKILL.md`) exists, and the IDE was restarted after it was added.

1. Open a chat with account A.
2. In an empty message box, type `/`. Expected: the test skill is listed.
3. Clear the box and type `$`. Expected: the test skill is listed there too.

### A12. Upgrade from Air Claude Accounts keeps the data and the sign-in

Setup: an Air Claude Accounts installation with accounts A and B signed in, `~/.air-claude-accounts` present, and no `~/.cc-agents-seats-for-air` folder.

1. In **Settings > Plugins**, uninstall **Air Claude Accounts**. Install CC Agents Seats for Air from `build/distributions/` and start the IDE.
2. Expected: `~/.air-claude-accounts` is moved to `~/.cc-agents-seats-for-air`, with the same contents. If a file in the old folder was open, the old folder stays and the move runs at the next start.
3. Open **Settings > AI > Air > CC Agents Seats for Air**. Expected: A and B show **Signed in**, and a chat with each account works without a new sign-in. On macOS, each account may need **Sign In…** again (see the upgrade note in the README).
4. Open the **Agents** screen of Air. Expected: the agent names, such as **Claude Code · A**, are unchanged, and `~/.jetbrains/acp.json` has no `Claude Code · ` entry from the plugin, not even one that points to `air-claude-accounts-bridge.jar`.
5. Restart the IDE and start a new chat. Expected: the agents are listed in the Air chat, and a chat with **Claude Code · A** works.
6. Open **Tools > Manage Claude Accounts**. Expected: the **CC Agents Seats for Air** settings page opens.

### A13. Switch the account of a chat

Setup: two accounts signed in, **Personal** and **Codebit**, with the agents **Claude Code · Personal** and **Claude Code · Codebit**.

1. Open a new chat with **Claude Code · Personal** and send a message.
2. Open the **Account** selector in the chat bar, after **Effort**, and choose **Codebit**. Expected: the chat says the account "Codebit" applies from the next message, and nothing else changes yet.
3. Send another message. Expected: the chat says it now uses the account "Codebit", the account label shows Codebit, the reply keeps the context of the first message, and the usage widget shows the usage of Codebit.
4. Check the original in the default account after the switch. Expected: `<id>.jsonl` and the `<id>` folder of the chat still exist in `~/.cc-agents-seats-for-air/profiles/default/claude/projects/<cwd>/` (the own folder of the default account, **Personal**), nothing was written to `~/.claude/projects/<cwd>/`, the log `~/.cc-agents-seats-for-air/logs/bridge-<profile>.log` has no `account switch origin removed` line, and Air's chat list shows the chat once.
5. Restart the IDE and open the chat from the list of **Claude Code · Personal**. Expected: the conversation is shown, and it resumes in Codebit.
6. Open the list of **Claude Code · Codebit**. Expected: the chat does not appear there.

Verified on 2026-12-15 (ADR-009): Air dropped the native row 0.6 s after the origin was removed.

The ADR-009 cleanup now applies only to an account whose `configDir` is set by hand to `~/.claude` (ADR-011).

### A14. Delete a chat

Setup: the chat from A13, which was moved to **Codebit**. Its transcript exists in **Codebit** and in the own folder of **Personal**, the default account (`~/.cc-agents-seats-for-air/profiles/default/claude`), because the switch keeps the copy there (the ADR-009 cleanup does not apply to the default account, ADR-011). Use a test chat only, because the deletion cannot be undone.

1. Note the session id, which is the name of the transcript file without `.jsonl`. Check that `<id>.jsonl` exists in a project folder under `projects` in **Codebit** (`~/.cc-agents-seats-for-air/profiles/<id>/claude`), and that `<id>.jsonl` still exists in **Personal**, in its own folder (`~/.cc-agents-seats-for-air/profiles/default/claude/projects/<cwd>/`).
2. In Air, delete the chat from the list of **Claude Code · Personal**.
3. Expected: the chat leaves the list. `<id>.jsonl` and the `<id>` folder are gone from the `projects` folders of both accounts, and the other conversations in those folders are unchanged.

### A15. The default account has its own config folder

Setup: the plugin zip from `build/distributions/` is installed and the IDE was restarted. The default account, **Personal**, has an old chat in `~/.claude`, created before this version. `~/.claude` also holds a `CLAUDE.md` and the `skills`, `agents`, `commands` and `plugins` folders, so that step 2 has something to check.

1. The sign-in notification appears once. In **Settings**, the default account shows as signed out, and **Sign In…** works.
2. Run `ls ~/.cc-agents-seats-for-air/profiles/default/claude`. Expected: `skills`, `agents`, `commands` and `plugins` are listed as links, and `CLAUDE.md` is listed.
3. Start a new chat in **Claude Code · Personal** and send one prompt. Expected: the chat is listed once. `grep "identity registered.*claude:<id>" ~/Library/Logs/JetBrains/IntelliJIdea2026.3/idea.log` finds nothing, and `ls ~/.claude/projects/<cwd>/ | grep <id>` finds nothing.
4. Open the old chat of the default account, which is listed from `~/.claude`. Expected: its history appears, the next prompt continues the conversation, `<id>.jsonl` exists in `~/.cc-agents-seats-for-air/profiles/default/claude/projects/<cwd>/`, and the file in `~/.claude` is still there.
5. Run `claude` in a terminal. Expected: it is still signed in, and it keeps the history in `~/.claude`.

### A17. Account rename, add and remove update the catalog

Setup: the catalog is Active (the status line in **Settings** reads "Active: the accounts are in Air's agent catalog."), and accounts A and B exist.

1. Note the name of the `registry-<hash>.json` file in `~/.cc-agents-seats-for-air/catalog/`.
2. In **Settings**, rename account B. Open the **Agents** screen. Expected: the agent shows the new name, `Claude Code · <new name>`. Write down whether Air needed a restart.
3. Expected: only one `registry-*.json` file remains in the folder, its name differs from step 1, and it contains the new name of B.
4. Add account C and open the **Agents** screen. Expected: C is listed under **Available**.
5. Remove account C, with or without deleting its data. Expected: C leaves the **Agents** screen, and the `registry-*.json` file contains neither the name of C nor its `cc-agents-seats-` id.

### A19. Uninstalling the plugin leaves the Registry key at its default

Setup: on a machine without the plugin, note the value of `air.acp.registry.path` in **Help > Find Action > Registry**. This is the default value. Then install the plugin, and check that the catalog is Active (the status line in **Settings** reads "Active: the accounts are in Air's agent catalog.").

1. In **Settings > Plugins**, uninstall CC Agents Seats for Air and close the IDE. The uninstall completes at the restart.
2. Start the IDE. Open **Help > Find Action**, search for **Registry**, and check `air.acp.registry.path`. Expected: its value is the default noted in Setup. The **Agents** screen lists only the official agents.
3. Optional: install the plugin again, wait until the catalog is Active, then end the IDE process from Task Manager instead of closing it. Start the IDE with the plugin disabled in **Settings > Plugins**. Expected: `air.acp.registry.path` still points at the plugin's file, because the close handler did not run. Reset it by hand as described in the README (Catalog mode), and check that Air's official catalog returns.

### A20. Another registry source is configured

Setup: the catalog is Active, and `air.acp.registry.url` has its default (empty) value. The case where Air has no `air.acp.registry.path` setting is covered by the unit tests of `AgentCatalogServiceTest`; this case checks a value that someone else set.

1. In **Help > Find Action > Registry**, set `air.acp.registry.url` to `https://example.invalid/registry.json` and restart the IDE. Expected: one notification says "CC Agents Seats for Air could not add the accounts to Air", with the reason "Another ACP registry source is already configured, so the plugin left it alone."
2. Open **Settings > AI > Air > CC Agents Seats for Air**. Expected: the status line starts with "Not active:" (it changes within a few seconds, or after you reopen the page).
3. Check `air.acp.registry.path` in the IDE Registry (**Help > Find Action > Registry**). Expected: it is untouched, and it does not point at the plugin's file.
4. Open `~/.jetbrains/acp.json`. Expected: no account is in it, so there is no `Claude Code · ` entry from the plugin.
5. Click **Refresh Catalog** twice. Expected: no second notification in this IDE session.
6. Clear `air.acp.registry.url` (reset it to its default value) and click **Refresh Catalog**. Expected: the status line reads "Active: the accounts are in Air's agent catalog." (it changes within a few seconds, or after you reopen the page), and **Claude Code · A** and **Claude Code · B** are listed under **Available** in the **Agents** screen of Air.

### A23. Settings defaults in a new chat

Setup: account A is signed in. No `ANTHROPIC_MODEL` or `CLAUDE_CODE_EFFORT_LEVEL` environment variable is set, and no `model`, `effortLevel` or `permissions.defaultMode` is set in `.claude/settings.json` or `.claude/settings.local.json` of the test project, or in `~/.cc-agents-seats-for-air/profiles/<id>/claude/settings.json` of account A. Back up `~/.claude/settings.json` if it exists, and keep the backup outside the project. The IDE runs in English (in Portuguese the labels are **Médio** and **Aceitar edições**).

1. Add these keys to `~/.claude/settings.json`, keeping its other keys (create the file if it does not exist):

   ```json
   {
     "model": "sonnet",
     "effortLevel": "medium",
     "permissions": {
       "defaultMode": "acceptEdits"
     }
   }
   ```

2. Start a new chat with **Claude Code · A**, before sending any prompt. Expected: the toolbar shows **Sonnet**, **Medium** and **Accept edits**.
3. Send a short prompt. Expected: the reply arrives, `~/.cc-agents-seats-for-air/logs/bridge-<profile>.log` has the line `settings defaults model=sonnet effort=medium mode=acceptEdits`, and a later `init model=` line names a Sonnet model.
4. Remove the `model`, `effortLevel` and `permissions` keys from `~/.claude/settings.json`, or restore the backup (delete the file if it did not exist before). Start a new chat. Expected: the toolbar shows the defaults again: **Account default**, **Default** and **Ask before actions**.

### A24. Prompt suggestions

Setup: account A is signed in and the test project folder is open. The IDE runs in English (in Portuguese, the option is **Mostrar as sugestões de próximo prompt do Claude Code**).

1. Open **Settings > AI > Air > CC Agents Seats for Air**, select **Show Claude Code’s next-prompt suggestions** and apply.
2. Open a new chat with **Claude Code · A**.
3. Send two or three related prompts, for example ask for the files of the test project folder, then ask for a summary of one of them. Claude Code skips some turns (see the README), so if no suggestion appears after the third prompt, send another related prompt.
4. Expected: after a later reply, the reply ends at once, and usually within a few seconds the chat input holds the suggestion, all selected. The bridge never accepts a suggestion after 30 s, so a later one does not fill the input. The first reply normally has no suggestion: on 2026-12-16, claude gave none after a conversation with one reply. These timings and skips are observed, not guaranteed, and may change with the Claude Code version.
5. Click in the input and type `x`. Expected: the selected suggestion is replaced by `x`. Clear the input.
6. Send a prompt, and type `my draft` in the input while the reply is still streaming. Expected: when the reply ends, the input still holds `my draft`. If claude then sends a suggestion, it does not replace the draft. Repeat with the input holding only one space: the space is kept too, and the suggestion does not replace it.
7. Clear the input. Send a prompt, and as soon as its reply ends, send another prompt. Expected: the bridge log (`~/.cc-agents-seats-for-air/logs/bridge-<profile>.log`) shows `suggestion dropped: a turn is running` or `suggestion withdrawn: a turn started`, and the input is not filled with the first reply's suggestion.
8. Turn the option off in Settings and apply. Open a new chat with **Claude Code · A** and send two prompts. Expected: the input stays empty, and the new `claude` process has no `--prompt-suggestions` argument (check Task Manager on Windows, or `ps` on macOS and Linux).
9. Plugin side alone: open a chat with **Claude Code · A** in an editor tab and send one prompt. In the bridge log `~/.cc-agents-seats-for-air/logs/bridge-<profile>.log`, find the line `session/prompt sessionId=…` and copy the session id.
10. Create `~/.cc-agents-seats-for-air/run/suggestions/<sessionId>.json` by hand (create the `suggestions` folder if it does not exist). Write the whole JSON object in one save, with `"sessionId"` set to that UUID, `"text"` to `Summarise the first file in the list`, and `"createdAt"` as an unquoted number: the current time in epoch milliseconds, for example `echo "$(date +%s)000"` on macOS and Linux, or `[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()` on Windows. Save the file within 10 s of reading that number, because the plugin ignores files whose `createdAt` is more than 10 s away from now, in either direction.
11. Expected: within a few seconds, the input of that chat is filled with the text, all selected, and the file is deleted. The focus stays where it was.
12. Start a new chat from Air's new-chat screen and send two messages, without reopening the chat. Expected: after the second reply, the input box shows the suggestion, all selected (issue #2). claude sends no suggestion after the first reply of a conversation.

### A25. Catalog fails without fallback

Setup: the plugin zip from `build/distributions/` is installed, and accounts A and B are signed in. Delete the folder `~/.cc-agents-seats-for-air/catalog/official/`, so there is no saved copy of the official catalog. Turn the network off, so that `resources.jetbrains.com` cannot be reached.

1. Start the IDE. Expected: one notification says that the accounts could not be added to Air ("could not add the accounts to Air") and gives the reason.
2. Open **Settings > AI > Air > CC Agents Seats for Air**. Expected: the status line reads "Not active:" followed by the same reason.
3. Open `~/.jetbrains/acp.json`. Expected: no account is in it.
4. Turn the network on, and click **Refresh Catalog**. Expected: the status line reads "Active: the accounts are in Air's agent catalog." (it changes within a few seconds, or after you reopen the page). Open the **Agents** screen of Air: **Claude Code · A** and **Claude Code · B** are listed under **Available**.

### A26. Old entries leave acp.json

Setup: close the IDE. In `~/.jetbrains/acp.json`, add an entry `Claude Code · A` to `agent_servers`, as an earlier version wrote it, and check that `acpKeys` in `~/.cc-agents-seats-for-air/state.json` lists `Claude Code · A`.

1. Start the IDE. Expected: the `Claude Code · A` entry is gone from `~/.jetbrains/acp.json`, the `legacyAgents` field is gone from `state.json`, and the restart notice appears once.
2. Restart the IDE. Expected: the restart notice does not appear again.
3. Open Air's agent picker. Expected: it lists only the agents with the plugin's icon, and no agent without an icon.

### A27. Icon after a plugin update

Setup: version N of the plugin is installed, the catalog is Active, and accounts A and B are signed in. **Claude Code · A** and **Claude Code · B** show the plugin icon in Air. Version N+1 is built into `build/distributions/` (run `bumpBuild` first, as the project requires).

1. Install version N+1 from disk through **Settings > Plugins > gear icon > Install Plugin from Disk...**, and restart the IDE. Expected: on this first start, **Claude Code · A** and **Claude Code · B** show the plugin icon in Air's agent picker and on the **Agents** screen, not Air's generic icon, and no second restart is needed.
2. With the IDE running, check the icon of version N: `curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:<port>/cc-agents-seats/<N>/icon.svg`, where `<port>` is the `port` value in `~/.cc-agents-seats-for-air/catalog/catalog-state.json`. Expected: `200`.

### A28. IDE entrypoint in settings.json

Setup: the plugin is installed, the IDE is closed, `~/.claude/settings.json` exists and its `env` block has no `CLAUDE_CODE_ENTRYPOINT` key, and at least one older chat exists (it records `sdk-cli`). The plugin acts the first time a project opens in an IDE session, not at the IDE start.

1. Back up `~/.claude/settings.json` and record its checksum: `cp ~/.claude/settings.json /tmp/settings.json.bak` and `shasum -a 256 ~/.claude/settings.json`. Expected: the backup exists, and the checksum is noted for step 5.
2. Open the IDE with the plugin and a project. Expected: `env.CLAUDE_CODE_ENTRYPOINT` is `claude-vscode` in `~/.claude/settings.json`, and no other key changed: a diff against the backup (`diff /tmp/settings.json.bak ~/.claude/settings.json`) shows only the 4-space indentation and the new block.
3. Open a new chat, send a prompt, and run `grep -oh '"entrypoint":"[^"]*"' ~/.cc-agents-seats-for-air/profiles/default/claude/projects/*/*.jsonl | sort | uniq -c`. Expected: the new chat records `claude-vscode`, and the older chats stay `sdk-cli`.
4. If the new chat still records `sdk-cli`, Claude Code does not apply the variable from `env`. Stop and tell the owner; do not change the approach (see ADR-019). Expected: the owner decides the next step.
5. Restore the file: `cp /tmp/settings.json.bak ~/.claude/settings.json`. Check that `shasum -a 256 ~/.claude/settings.json` matches step 1, then delete `/tmp/settings.json.bak` and `~/.claude/settings.json.lock`. Expected: the checksum matches, and neither the backup nor the lock file remains.

### A29. Context counter after /compact

Setup: the plugin is installed, and a chat with several messages is open, so that the context counter shows a size.

1. Note the value of the context counter. Expected: the counter shows a size, to compare with in step 2.
2. Send `/compact` and wait for "Compacted". Expected: the counter drops to the compacted size (a small fraction of the earlier value), not the earlier one.
3. Send a normal prompt. Expected: the counter then follows the new request as usual.

A Claude Code version that does not report `post_tokens` shows 0 after `/compact` until the next prompt; if the counter keeps the old value instead, tell the owner.

### A30. Usage widget follows the selected chat

Setup: two accounts signed in, **Personal** and **Codebit**, each with at least one reply (so each has a usage file), and a second chat with each agent.

1. Open a chat with **Claude Code · Personal**. Expected: the status bar shows the plugin icon and two bars (5-hour on top, weekly below), and the tooltip lists only **Personal**.
2. Open a chat with **Claude Code · Codebit**. Expected: the bars and the tooltip change to **Codebit** at once, without waiting.
3. Switch between the two chats a few times. Expected: the bars always match the account of the chat on screen.
4. Open the **Agents** screen, or close every chat. Expected: the widget is hidden and leaves no gap in the status bar. Select a chat again: it comes back.
5. Restart the IDE with a chat of **Personal** and a chat of **Codebit** open, and select each restored chat without sending a message. Expected: the bars show the account of the selected chat, also before the chat has been resolved (0.1.35).
6. Open a chat of another agent (for example Air's own Claude Code). Expected: the widget is hidden, and the log has no warning from the widget.
7. In the **Personal** chat, move it to **Codebit** with the **Account** selector and send a message. Expected: the bars and the tooltip show **Codebit** within about a second of choosing it, before the message is sent.
8. With an account that has no usage yet (just signed in), select its chat. Expected: empty bars and the tooltip "No usage reported yet".
9. Check the bars in light and dark themes, and that an account close to its limit shows an orange bar and one at its limit a red bar (a test usage file can be edited by hand).
10. If the widget stays hidden for a chat of this plugin, open `idea.log` and look for "Could not match the selected Air chat (agent id:" or "did not expose its session id or agent id": the real `getAgentId` value of a catalog agent, or a tool-window chat, may not match what ADR-021 assumes. From 0.1.35, the warning for a chat that matches no account includes the raw agent id, and it is logged once per agent id.
11. In a chat, choose another account in the **Account** selector and restart the IDE before sending a message. Then open the chat. Expected: the selector and the widget show the chosen account, and the next message runs on it.
12. Start a new chat from the new-chat screen on **Personal**, send a message, then switch the **Account** chip to **Codebit**. Expected: the widget shows **Codebit** within a second of the switch, before any further message is sent and without reopening the chat. Then send again, close and reopen the chat. Expected: it still shows **Codebit**, and no stale **Personal** is shown. If the widget still shows **Personal** right after the switch, search `idea.log` for "Air's session catalog could not be read" and report the Air version. No such warning means the catalog has no session id yet for that chat.

### A31. Terminal MCP servers reach each account

Setup: accounts A and B are signed in. The server is added with the `claude` of the terminal, not with the plugin.

1. In a terminal, run `claude mcp add --scope user <name> -- <command> [args]` with a harmless stdio server. Use `--scope user`, because only user-scope servers are shared. Expected: `claude mcp list` in the terminal shows `<name>`.
2. Start a new chat with **Claude Code · A** and another new chat with **Claude Code · B**. In each, ask Claude which MCP servers are connected. Expected: both chats list the server under the name given in step 1.

### A32. Terminal MCP servers turned off for one account

Setup: the server of A31 is listed in the chats of A and B.

1. In **Settings > AI > Air > CC Agents Seats for Air**, clear the **Terminal MCP** checkbox of account A. Expected: **Apply** becomes enabled, and the checkbox of account B stays checked.
2. Click **Apply**, then close the page and open it again. Expected: the checkbox of account A is still cleared.
3. Start a new chat with **Claude Code · A** and ask Claude which MCP servers are connected. Expected: the server from the terminal is absent.
4. Start a new chat with **Claude Code · B** and ask the same question. Expected: the server is listed under its name.
5. Set the checkbox of account A back on, and click **Apply**. Expected: the setting is saved.

### A33. Chats without an mcpServers key in ~/.claude.json

Setup: the bridge does not use the home that the IDE uses. Air starts each bridge with only `-Dfile.encoding=UTF-8`, and the bridge reads `user.home`, which the JVM takes from the account database, not from `HOME` or `USERPROFILE`. So `-Duser.home`, `HOME` and `USERPROFILE` in the IDE's VM options do not isolate the bridge. Unless one of the methods below is used, the bridge's home is the real home: it reads the real `~/.claude.json` (which may hold `mcpServers`, so nothing is rejected) and the real `~/.cc-agents-seats-for-air`. Choose one method, and in the home it gives the bridge, create `~/.claude.json` with the contents `{}`, so that the terminal config is passed and rejected.

- **(a) A separate throwaway OS user account.** Log in as that account, run the IDE there with the plugin installed, and make the same user-installed `claude` reachable from it. Add accounts A and B and sign in to both there, as in SC-001 step 1. The bridge's home is that account's home. The real `~/.claude.json` is not touched.
- **(b) The real home, with the owner's consent.** With no other `claude` running in a terminal, record the SHA-256 of the real `~/.claude.json`, move the file aside to `~/.claude.json.a33-backup`, and create `~/.claude.json` with `{}`. Use accounts A and B from A31, which are already signed in. After the case, delete the `{}` file, move the backup back, and check that the SHA-256 matches the recorded one. The bridge's home is the real home.
- **(c) A shell with a throwaway folder.** Create a folder with `{}` in its `.claude.json`, and list the account `<id>` in `<folder>/.cc-agents-seats-for-air/profiles.json`. Sign that account in with `claude auth login` under `CLAUDE_CONFIG_DIR=<folder>/.cc-agents-seats-for-air/profiles/<id>/claude`. Then run `java -Duser.home=<folder> -jar cc-agents-seats-for-air-bridge.jar --profile <id>` from a shell, and send the prompts of steps 1 and 3 with an ACP client (`session/new`, then `session/prompt`) instead of chats. Never copy credential files from the real home. The bridge's home is `<folder>`.

1. Start a new chat with **Claude Code · A**, and send a short prompt such as `hello`. Expected: the reply arrives. Note the time from sending the prompt to the first reply, because the rejected start adds a short extra start, measured in the manual run.
2. Open `<home>/.cc-agents-seats-for-air/logs/bridge-<profile>.log`, where `<home>` is the bridge's home of the method you chose. Expected: among the lines written during this run, exactly one has `terminal MCP config rejected`, and that line holds only the exit code and the path of `.claude.json`.
3. Start another new chat with **Claude Code · A** and send a prompt. Expected: the reply arrives, and no second `terminal MCP config rejected` line appears, because the file has not changed.

### A34. Terminal MCP column tooltip in English and Portuguese

1. With the IDE in English, open **Settings > AI > Air > CC Agents Seats for Air** and hover over the **Terminal MCP** column header. Expected: a tooltip says that the account's chats also get the MCP servers added in the terminal (user scope, `~/.claude.json`), that project servers are always loaded, that a server with OAuth asks for a sign-in once per account, and that Apply saves the value.
2. Switch the IDE to Português (Brasil) as in A6, and restart it. Open the same page and hover over the header **MCP do terminal**. Expected: the same points in Portuguese, and the last one says the value is saved with **Aplicar**.
3. Expected: neither language shows a raw key such as `settings.column.terminalMcp.tooltip`, and no tooltip is empty.

### A35. A profiles.json from 0.1.40 loads with every account on

Setup: close the IDE and back up `~/.cc-agents-seats-for-air/profiles.json` outside the project. Replace it with a copy of a 0.1.40 file, or delete the `useTerminalMcp` key from every profile object by hand. A 0.1.40 file may still have `useIdeMcp`; leave that key as it is.

1. Start the IDE. Expected: no error notification about `profiles.json`, and the **Settings** page lists every account with **Terminal MCP** checked.
2. Start a new chat with **Claude Code · A** and another with **Claude Code · B**, and ask which MCP servers are connected. Expected: both chats list the terminal's server, as in A31.
3. Close the IDE and restore the backup of `profiles.json`. Expected: the restored file is the one you backed up.

### A36. The bridge log holds no content of ~/.claude.json

Setup: the chats of A31 to A35 have run, so the bridge logs exist. Do not copy any match that shows a secret into the test notes. If a match shows one, stop and tell the owner.

1. Search the bridge logs for `primaryApiKey`, for `sk-ant-` and for the command of the test server of A31: `grep -n -F -e primaryApiKey -e sk-ant- -e '<command>' ~/.cc-agents-seats-for-air/logs/bridge-*.log`. Expected: no line matches.
2. Search the bridge logs for the path: `grep -n -F '.claude.json' ~/.cc-agents-seats-for-air/logs/bridge-*.log`. Expected: each match shows only the path of `~/.claude.json`, for example in the `terminal MCP config rejected` line, and never its content.
3. In the terminal, remove the test server with `claude mcp remove --scope user <name>`. Expected: `claude mcp list` no longer shows `<name>`.

## Before publishing

- [ ] `README.md` and the `plugin.xml` description contain the disclaimer: the plugin is not official and is not endorsed by Anthropic or JetBrains, and each person uses their own account under Anthropic's terms.
- [ ] Written confirmation from Anthropic has been obtained, using the contact on Claude Code's legal and compliance page for authentication methods. Publication depends on it; development does not.
- [ ] `.\gradlew.bat verifyPlugin` runs against IntelliJ IDEA 2026.2.6 and the latest 2026.3 EAP configured in `build.gradle.kts`, and must report no compatibility problems and no internal, deprecated or experimental API usages. It downloads IDEs, so run it in CI or on a machine with network access.
- [ ] The credential-read search is clean. Windows: `Get-ChildItem src,bridge,shared -Recurse -File -Include *.kt,*.java,*.properties,*.json | Where-Object { $_.FullName -notmatch '\\build\\' } | Select-String -Pattern '\.credentials\.json|claudeAiOauth|Keychain|oauth|access_token|refresh_token|CLAUDE_CODE_OAUTH_TOKEN|sk-ant-'`. macOS and Linux: `grep -rIn --include='*.kt' --exclude-dir=build -E '\.credentials\.json|claudeAiOauth|Keychain|oauth|access_token|refresh_token|CLAUDE_CODE_OAUTH_TOKEN|sk-ant-' src bridge shared`. Only matches in comments or documentation that state the prohibition are allowed.
- [ ] The SHA-256 of the `claude` binary is unchanged (SC-004).
- [ ] SC-001 to SC-008 are recorded for Windows, macOS and Linux.
- [ ] `CHANGELOG.md` and the `plugin.xml` change notes match the release.
- [ ] Test accounts, the test project, and the test entries in `acp.json` are removed, and `acp.json` is restored from the backup.
