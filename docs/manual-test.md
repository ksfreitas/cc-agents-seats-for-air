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

Cases that expect the plugin's agents in `~/.jetbrains/acp.json` need **Show the accounts as connectors in Air** switched off in **Settings > AI > Air > CC Agents Seats for Air** first (and switched on again afterwards), because catalog mode, on by default, leaves only the legacy entries (`--legacy`) in that file, or none after the 14-day window has ended.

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

Pre-condition: **Show the accounts as connectors in Air** switched off (see Setup).

Steps:

1. On each operating system, run SC-001 to SC-006 on a test machine. Before the run, rename `~/.cc-agents-seats-for-air` and the plugin's entries in `~/.jetbrains/acp.json`, so that the first-run behavior is tested. Do not delete `~/.claude`.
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

Pre-condition for steps 6 and 12: **Show the accounts as connectors in Air** switched off (see Setup).

Steps:

1. Open **Settings > AI > Air > CC Agents Seats for Air** and select an account that is signed in. Only **Sign Out** is enabled.
2. Select an account that is signed out. Only **Sign In…** is enabled.
3. Click **Refresh Status** and check the two buttons right away. Both stay disabled until the check of the selected account ends.
4. Select the default account, **Personal**. **Remove…** is disabled.
5. Select an account, click **Move Up**, then **Move Down**. The account moves and the selection follows it. **Move Up** is disabled on the first row, and **Move Down** on the last row.
6. Restart the IDE. Check that the agents in the Air agent list, and the plugin's entries in `~/.jetbrains/acp.json`, follow the new order.
7. Select an account and click **Refresh Status**. The same account stays selected.
8. For an account that reports no sign-in method, the **Sign-In Method** column shows **—** instead of `none`.
9. Look at the note under the accounts table. It reads "Changes to the account list apply to the Air agents after the IDE restarts." in English, and "As mudanças na lista de contas valem para os agentes do Air depois que a IDE for reiniciada." in Portuguese (Brazil).
10. Close the page and open it again. The first row of the accounts table is selected as soon as the page opens.
11. With four or more accounts, select the first row and click **Move Down** three times quickly. The account ends on the last row, the same order is shown after you close and reopen the page, and only one notice titled "CC Agents Seats for Air agents updated" appears.
12. With two accounts added, put a third-party entry, such as the one from A7, between the entries of two plugin agents in `~/.jetbrains/acp.json`. Move one account with **Move Down**, restart the IDE, and open `~/.jetbrains/acp.json`. The third-party entry stays at the same position in `agent_servers`, and its fields do not change.
13. On macOS or Linux, make the data folder read-only with `chmod a-w ~/.cc-agents-seats-for-air`. Select an account that is not on the last row and click **Move Down**. An error dialog appears, and the table reloads and shows the order from `profiles.json`, not the order you clicked. Then restore the folder with `chmod u+w ~/.cc-agents-seats-for-air`, even if the check failed. On Windows, skip this step.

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

Pre-condition: **Show the accounts as connectors in Air** switched off (see Setup).

1. Install the Portuguese (Brazil) language pack and switch the IDE to Português (Brasil) through the IDE's own language setting. Restart the IDE.
2. Check every screen from SC-005 in Portuguese, including the permission options and the not-signed-in message in a chat.
3. Open `~/.jetbrains/acp.json`. Expected: the `--locale` argument of each agent of this plugin is `pt-BR`. The agent names, such as **Claude Code · Personal**, do not change.
4. Switch the IDE back to English and restart. Expected: the screens are English again, and the `--locale` argument is no longer `pt-BR`.

### A7. `acp.json` keeps third-party agents

Pre-condition: **Show the accounts as connectors in Air** switched off (see Setup).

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

2. Add accounts A and B, sign in to both, and restart the IDE. Rename account B. Remove account B with the option to delete its data turned off.
3. After each step, open `acp.json`.
4. Replace the file with invalid JSON, restart the IDE, and then restore the valid file.

Expected: the third-party entry and its `custom_field` do not change at any step. The plugin's keys follow the accounts (added, renamed and removed). An `acp.json.bak` file exists after the first change. With invalid JSON, the plugin shows the invalid `acp.json` notification and does not overwrite the file.

### A8. Outdated Claude Code

1. Make the plugin use a Claude Code older than 2.1.318, for example through the **Claude Code executable** setting in **Settings > AI > Air > CC Agents Seats for Air**. Do not modify the binary.
2. Start the IDE. Expected: a warning notification says that Claude Code is outdated, and the IDE keeps running.
3. Open a chat and send a prompt. Expected: the chat shows the outdated warning once, with the update instruction, and the prompt still runs.
4. Send a second prompt in the same chat. Expected: the warning is not shown again.

### A9. Upgrade from Agent Seats keeps the data and the sign-in

Pre-condition: **Show the accounts as connectors in Air** switched off (see Setup).

Setup: an Agent Seats installation with accounts A and B signed in, `~/.agentseats` present, and no `~/.air-claude-accounts` folder.

1. In **Settings > Plugins**, uninstall **Agent Seats**. Install Air Claude Accounts from `build/distributions/` and start the IDE.
2. Expected: `~/.agentseats` is renamed to `~/.air-claude-accounts`, with the same contents. If a file in the old folder was open, the old folder stays and the rename runs at the next start.
3. Open **Settings > AI > Air > CC Agents Seats for Air**. Expected: A and B show **Signed in**, and a chat with each account works without a new sign-in. On macOS, each account may need **Sign In…** again (see the upgrade note in the README).
4. Open `~/.jetbrains/acp.json`. Expected: the agent names, such as **Claude Code · A**, are unchanged.

### A10. Settings under Air and the Tools action

1. Open **Settings > AI > Air**. Expected: **CC Agents Seats for Air** is listed there, and no project page is listed.
2. Open **Tools > Manage Claude Accounts**. Expected: the **CC Agents Seats for Air** settings page opens. With the IDE in Portuguese, the action is **Ferramentas > Gerenciar contas do Claude** (see A6).

### A11. Skills under "/" and "$"

Setup: the test skill from SC-007 (`~/.claude/skills/cc-agents-seats-for-air-test/SKILL.md`) exists, and the IDE was restarted after it was added.

1. Open a chat with account A.
2. In an empty message box, type `/`. Expected: the test skill is listed.
3. Clear the box and type `$`. Expected: the test skill is listed there too.

### A12. Upgrade from Air Claude Accounts keeps the data and the sign-in

Pre-condition: **Show the accounts as connectors in Air** switched off (see Setup).

Setup: an Air Claude Accounts installation with accounts A and B signed in, `~/.air-claude-accounts` present, and no `~/.cc-agents-seats-for-air` folder.

1. In **Settings > Plugins**, uninstall **Air Claude Accounts**. Install CC Agents Seats for Air from `build/distributions/` and start the IDE.
2. Expected: `~/.air-claude-accounts` is moved to `~/.cc-agents-seats-for-air`, with the same contents. If a file in the old folder was open, the old folder stays and the move runs at the next start.
3. Open **Settings > AI > Air > CC Agents Seats for Air**. Expected: A and B show **Signed in**, and a chat with each account works without a new sign-in. On macOS, each account may need **Sign In…** again (see the upgrade note in the README).
4. Open `~/.jetbrains/acp.json`. Expected: the agent names, such as **Claude Code · A**, are unchanged, and the entries of this plugin point to `cc-agents-seats-for-air-bridge.jar`, not to `air-claude-accounts-bridge.jar`.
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

### A16. Catalog mode: the accounts appear as agents with a card

Setup: the plugin zip from `build/distributions/` is installed, the IDE was restarted, and accounts A and B are signed in.

1. In **Settings > AI > Air > CC Agents Seats for Air**, clear **Show the accounts as connectors in Air** and apply. Open the **Agents** screen of Air and write down the number of official agents listed, without the accounts.
2. Select **Show the accounts as connectors in Air** again and apply. Expected: the status line reads "Active: the accounts are in Air's agent catalog." The status line changes within a few seconds (or after you reopen the page).
3. Open the **Agents** screen of Air. Expected: **Claude Code · A** and **Claude Code · B** are listed under **Available**, each with a card and its own icon.
4. Click **Install** on **Claude Code · A**. Expected: it moves to **Installed** and shows the **Chat** line. Repeat for **Claude Code · B**.
5. Open a new chat with **Claude Code · A** and send a short prompt. Expected: the chat answers, as in SC-001.
6. Count the official agents on the **Agents** screen again. Expected: the number equals the one written down in step 1.

### A17. Account rename, add and remove update the catalog

Setup: catalog mode is Active and A16 steps 1 to 4 are done.

1. Note the name of the `registry-<hash>.json` file in `~/.cc-agents-seats-for-air/catalog/`.
2. In **Settings**, rename account B. Open the **Agents** screen. Expected: the agent shows the new name, `Claude Code · <new name>`. Write down whether Air needed a restart.
3. Expected: only one `registry-*.json` file remains in the folder, its name differs from step 1, and it contains the new name of B.
4. Add account C and open the **Agents** screen. Expected: C is listed under **Available**.
5. Remove account C, with or without deleting its data. Expected: C leaves the **Agents** screen, and the `registry-*.json` file contains neither the name of C nor its `cc-agents-seats-` id.

### A18. Turning the option off restores acp.json and Air's default catalog

Setup: catalog mode is Active, with A and B listed under **Available** (A16).

1. Clear **Show the accounts as connectors in Air** and apply. Close the page and open it again. Expected: the status line reads "Off: the accounts are listed through acp.json."
2. Open `~/.jetbrains/acp.json`. Expected: **Claude Code · A** and **Claude Code · B** are back, each with its `--profile` argument.
3. Open **Help > Find Action**, search for **Registry**, and check `air.acp.registry.path`. Expected: its value is the default, and it no longer points at a file in `~/.cc-agents-seats-for-air/catalog/`.
4. Open the **Agents** screen. Expected: the official agents are listed, with the same count as in A16 step 1. If the accounts do not appear until the IDE restarts, write it down and restart the IDE.

### A19. Uninstalling the plugin leaves the Registry key at its default

Setup: on a machine without the plugin, note the value of `air.acp.registry.path` in **Help > Find Action > Registry**. This is the default value. Then install the plugin and turn catalog mode on (A16).

1. In **Settings > Plugins**, uninstall CC Agents Seats for Air and close the IDE. The uninstall completes at the restart.
2. Start the IDE. Open **Help > Find Action**, search for **Registry**, and check `air.acp.registry.path`. Expected: its value is the default noted in Setup. The **Agents** screen lists only the official agents.
3. Optional: install the plugin again, turn catalog mode on, then end the IDE process from Task Manager instead of closing it. Start the IDE with the plugin disabled in **Settings > Plugins**. Expected: `air.acp.registry.path` still points at the plugin's file, because the close handler did not run. Reset it by hand as described in the README (Catalog mode), and check that Air's official catalog returns.

### A20. A foreign Air catalog setting: one notice, acp.json mode

Setup: catalog mode is Active. `air.acp.registry.url` has its default (empty) value. The case where Air has no `air.acp.registry.path` setting is covered by the unit tests of `AgentCatalogServiceTest`; this case checks a value that someone else set.

1. Clear **Show the accounts as connectors in Air** and apply.
2. In **Help > Find Action > Registry**, set `air.acp.registry.url` to `https://example.invalid/registry.json`.
3. Select **Show the accounts as connectors in Air** and apply. Expected: one notification titled "CC Agents Seats for Air is using the acp.json mode", with the text "Another ACP registry source is already configured, so the plugin left it alone." The status line starts with "Not active:" (it changes within a few seconds, or after you reopen the page).
4. Check `air.acp.registry.path` in the IDE Registry (**Help > Find Action > Registry**), not in `~/.jetbrains/acp.json`. Expected: it does not point at the plugin's file, and the plugin did not change the foreign setting. Then open `~/.jetbrains/acp.json`. Expected: the accounts are in it.
5. Click **Refresh Catalog** twice. Expected: no second notification in this IDE session.
6. Reset `air.acp.registry.url` to its default value and click **Refresh Catalog**. Expected: the status line reads "Active: the accounts are in Air's agent catalog." (it changes within a few seconds, or after you reopen the page) and the accounts are replaced in `acp.json` by legacy entries (`--legacy`), or removed after the 14-day window.

### A21. Offline first start falls back, and a later retry activates the catalog

Setup: delete the folder `~/.cc-agents-seats-for-air/catalog/official/` so there is no saved copy of the official catalog. Turn the network off, so that `resources.jetbrains.com` cannot be reached.

1. Start the IDE. Expected: one notification titled "CC Agents Seats for Air is using the acp.json mode", with the text "The official agent catalog could not be downloaded and verified yet." The status line reads "Not active:" with the same reason (it changes within a few seconds, or after you reopen the page), and the accounts are in `~/.jetbrains/acp.json`.
2. Turn the network on, open **Settings > AI > Air > CC Agents Seats for Air**, and click **Refresh Catalog**. Expected: the status line reads "Active: the accounts are in Air's agent catalog.", `~/.cc-agents-seats-for-air/catalog/official/registry.zip` exists again, and the accounts are replaced in `acp.json` by legacy entries (`--legacy`), or removed after the 14-day window. The status line changes within a few seconds (or after you reopen the page).
3. Open the **Agents** screen of Air. Expected: the accounts are listed under **Available**, as in A16. If the notification "Your accounts are now connectors in Air" was not shown before, it appears once now.

### A22. Old chats from before catalog mode can be deleted

Setup: an installation of version 0.1.21 or earlier (acp.json mode), account A signed in, and two chats with **Claude Code · A** in the test project, each with one prompt. Keep the chat list of the test project open in Air.

1. Install the new build from `build/distributions/` over the old one, and restart the IDE. If the restart notice appears, restart the IDE once more.
2. Open `~/.jetbrains/acp.json`. Expected: it has the key **Claude Code · A** (one key for each account), with `--legacy` as the last item of its `args`.
3. In Air's chat list, right-click a row with no icon. Expected: **Delete…** is enabled. Choose it, and the row disappears.
4. Check that the transcript `<id>.jsonl` of that chat is still in `~/.cc-agents-seats-for-air/profiles/<id>/claude/projects/<cwd>/`, and that `~/.cc-agents-seats-for-air/logs/bridge-<profile>.log` shows `session/delete legacy ... transcript kept`.
5. Open the row with the plugin's icon for the same conversation. Expected: its history appears, and the next prompt gets an answer.
6. To see the window end, set `"until"` of `legacyAgents` in `~/.cc-agents-seats-for-air/state.json` to a full UTC instant in the past, for example `"until": "2020-01-01T00:00:00Z"` (a value in another format, such as `2026-12-01`, cannot be read and opens the window again), and restart the IDE. Expected: the **Claude Code · A** key is gone from `~/.jetbrains/acp.json`, and Air's agent picker lists only the catalog agents.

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
4. Expected: after a later reply, the reply ends at once, and within about 2 s the chat input holds the suggestion, all selected. The bridge never accepts a suggestion after 5 s, so a later one does not fill the input. The first reply normally has no suggestion: on 2026-12-16, claude gave none after a conversation with one reply. These timings and skips are observed, not guaranteed, and may change with the Claude Code version.
5. Click in the input and type `x`. Expected: the selected suggestion is replaced by `x`. Clear the input.
6. Send a prompt, and type `my draft` in the input while the reply is still streaming. Expected: when the reply ends, the input still holds `my draft`. If claude then sends a suggestion, it does not replace the draft. Repeat with the input holding only one space: the space is kept too, and the suggestion does not replace it.
7. Clear the input. Send a prompt, and as soon as its reply ends, send another prompt, before about 2 s have passed. Expected: the input stays empty, and the suggestion of the first reply never fills it, because the second prompt had started a new turn when that suggestion arrived.
8. Turn the option off in Settings and apply. Open a new chat with **Claude Code · A** and send two prompts. Expected: the input stays empty, and the new `claude` process has no `--prompt-suggestions` argument (check Task Manager on Windows, or `ps` on macOS and Linux).
9. Plugin side alone: open a chat with **Claude Code · A** in an editor tab and send one prompt. In the bridge log `~/.cc-agents-seats-for-air/logs/bridge-<profile>.log`, find the line `session/prompt sessionId=…` and copy the session id.
10. Create `~/.cc-agents-seats-for-air/run/suggestions/<sessionId>.json` by hand (create the `suggestions` folder if it does not exist). Write the whole JSON object in one save, with `"sessionId"` set to that UUID, `"text"` to `Summarise the first file in the list`, and `"createdAt"` as an unquoted number: the current time in epoch milliseconds, for example `echo "$(date +%s)000"` on macOS and Linux, or `[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()` on Windows. Save the file within 10 s of reading that number, because the plugin ignores files whose `createdAt` is more than 10 s away from now, in either direction.
11. Expected: within a few seconds, the input of that chat is filled with the text, all selected, and the file is deleted. The focus stays where it was.

## Before publishing

- [ ] `README.md` and the `plugin.xml` description contain the disclaimer: the plugin is not official and is not endorsed by Anthropic or JetBrains, and each person uses their own account under Anthropic's terms.
- [ ] Written confirmation from Anthropic has been obtained, using the contact on Claude Code's legal and compliance page for authentication methods. Publication depends on it; development does not.
- [ ] `.\gradlew.bat verifyPlugin` runs against IntelliJ IDEA 2026.2.6 and the latest 2026.3 EAP configured in `build.gradle.kts`, and must report no compatibility problems and no internal, deprecated or experimental API usages. It downloads IDEs, so run it in CI or on a machine with network access.
- [ ] The credential-read search is clean. Windows: `Get-ChildItem src,bridge,shared -Recurse -File -Include *.kt,*.java,*.properties,*.json | Where-Object { $_.FullName -notmatch '\\build\\' } | Select-String -Pattern '\.credentials\.json|claudeAiOauth|Keychain|oauth|access_token|refresh_token|CLAUDE_CODE_OAUTH_TOKEN|sk-ant-'`. macOS and Linux: `grep -rIn --include='*.kt' --exclude-dir=build -E '\.credentials\.json|claudeAiOauth|Keychain|oauth|access_token|refresh_token|CLAUDE_CODE_OAUTH_TOKEN|sk-ant-' src bridge shared`. Only matches in comments or documentation that state the prohibition are allowed.
- [ ] The SHA-256 of the `claude` binary is unchanged (SC-004).
- [ ] SC-001 to SC-008 are recorded for Windows, macOS and Linux.
- [ ] `CHANGELOG.md` and the `plugin.xml` change notes match the release.
- [ ] Test accounts, the test project, and the test entries in `acp.json` are removed, and `acp.json` is restored from the backup.
