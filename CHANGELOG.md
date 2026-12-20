# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

## [0.1.45] - 2026-12-20

### Fixed

- The tab of a chat started from Air's new-chat screen follows the account you pick in the composer: its icon changes to that account's color within about a second, before any message is sent. It kept the color of the previous account before.

## [0.1.44] - 2026-12-19

### Fixed

- The **Icon** column in Settings shows each account's mascot in its color with the color name, and a click opens a drop-down to pick another one. It showed the plain text of the color before.

## [0.1.43] - 2026-12-19

### Added

- Each account can have its own mascot color (Orange, Blue, Green, Purple, Rose or Gray), chosen in Settings in the new **Icon** column. The color shows in Air's agent picker, on the chat tabs and in the usage widget; a chat tab follows the account a chat is switched to right away. The six colors were picked for contrast on light and dark themes and for color blindness. New accounts get the first unused color; existing accounts stay orange.

### Changed

- The orange of the mascot is slightly darker (`#D4704F` instead of `#D97757`) to keep enough contrast on the light status bar.

### Fixed

- Claude Code's next-prompt suggestion now fills the input box of a chat started from Air's new-chat screen, and a suggestion that arrives up to 30 s after the reply is no longer dropped (#2).

## [0.1.42] - 2026-12-19

### Changed

- The plugin vendor and the agent author shown in Air are now KSFREITAS Software.

### Fixed

- Account edits in Settings (add, rename, remove and reorder) are saved only with **OK** or **Apply**, like the other options, and **Cancel** discards them. A new account can sign in once it is saved.
- The usage widget shows the account a new chat was switched to, instead of the account the chat was opened with.

## [0.1.41] - 2026-12-19

### Added

- A per-account **Terminal MCP** column in Settings, on by default, gives the account's chats the MCP servers added in the terminal at user scope. The plugin passes `~/.claude.json` to `claude` without reading it; when `claude` refuses the file, the chat silently restarts without it.

### Removed

- The unused Settings option **IDE MCP tools**.

### Fixed

- An exit of `claude` that dies at launch is no longer lost: the chat shows it, or restarts once without the terminal's servers when the file caused it.
- A `Write` tool call can no longer show the content of `~/.claude.json` in the diff preview, like the credentials file.

## [0.1.40] - 2026-12-18

### Fixed

- The usage widget showed the chat's original account when the account scheduled in its selector had been removed; it now shows the account the chat uses.
- A scheduled account that no longer exists, or that is already in use, is cleared when the chat loads.
- Deleting a chat while an account switch is being scheduled no longer leaves its entry behind.

## [0.1.39] - 2026-12-18

### Changed

- The usage widget has more space on its left and right.

## [0.1.38] - 2026-12-18

### Changed

- The usage widget updates within about half a second when the chat's account is changed in the Account selector or a reply brings new usage, instead of up to 20 seconds later.

## [0.1.37] - 2026-12-18

### Fixed

- An account chosen in a chat's Account selector survives an IDE restart before the next message: it is saved and scheduled again when the chat loads. Before, the chat went on with the old account while the selector showed the new one.

### Changed

- The usage widget shows the account chosen in the chat's Account selector at once, before the switch is applied at the next message.

## [0.1.36] - 2026-12-18

### Fixed

- The usage widget now shows for chats whose agent Air names in its encoded form (`acp.dynamic.` followed by the hex of the agent id); it stayed hidden for them.

## [0.1.35] - 2026-12-18

### Fixed

- The usage widget now also shows for a chat that Air restored after an IDE restart and has not resolved yet: the agent is read from the tab's path. The warning in the log for a chat that matches no account now names the agent id.

## [0.1.34] - 2026-12-18

### Changed

- The usage widget in the status bar shows the plugin icon and two bars, for the 5-hour and weekly limits, each filled by the percent used, instead of a text line. It shows only the account of the selected chat, follows chat changes and account switches, and is hidden when no chat of this plugin is selected.
- The status bar widget menu name is now **Claude Seat Usage**.

### Removed

- The "⚠" text prefix of the old usage widget. A reached limit now turns its bar red.

### Fixed

- After `/compact`, the context counter in Air drops to the compacted size instead of keeping the size from before the compaction.

## [0.1.33] - 2026-12-18

### Added

- The plugin adds `CLAUDE_CODE_ENTRYPOINT` = `claude-vscode` to the `env` block of `~/.claude/settings.json` the first time a project opens in each IDE session, so Claude Code identifies the IDE. An existing value is never changed, and an unreadable file is left alone.

## [0.1.32] - 2026-12-17

### Removed

- The Settings option **Show the accounts as connectors in Air** and the `acp.json` mode. The local catalog is now the only way the accounts reach Air.
- The legacy agents without icon (`Claude Code · <account>` in `acp.json`). The plugin removes them, and its other old entries, from `acp.json`; restart the IDE once after the update so Air drops them. Old chat rows made before catalog mode can again only be archived, not deleted.

### Changed

- When the catalog cannot start, the accounts are no longer moved to `acp.json`: they stay out of Air until a later start works (every 6 hours, or **Refresh Catalog** in Settings), and a notification says why.

### Fixed

- After a plugin update, the account agents showed Air's generic icon until the next IDE restart. On its first start Air still reads the previous catalog, whose icon address names the old version; the local server now serves the icon for any version.

## [0.1.30] - 2026-12-16

### Added

- Settings option **Show Claude Code’s next-prompt suggestions** (off by default, for all accounts). With it on, Claude Code's suggested next prompt fills the chat input shortly after the reply, with the text selected, so typing replaces it and Enter sends it. Any text already in the input, even a space, is kept. It applies to the next Claude Code process, needs Claude Code 2.1.287 or later, and is skipped with an older or unknown version.

## [0.1.28] - 2026-12-16

### Changed

- The Settings option **Keep the agents of chats made before catalog mode** is gone. The legacy agents that let you delete old chat rows are now kept automatically for 14 days from the first time the catalog mode is on after the update, only for accounts that already existed, and then removed.
- The chat toolbar now starts with the model, effort and permission mode from Claude Code's settings, instead of the account default and **Ask before actions**. A custom model id shows as its own value. `permissions.defaultMode` is honoured now: before, a new chat always started with `--permission-mode default`. A project's `.claude/settings.json` or `.claude/settings.local.json` cannot start a chat in **Bypass permissions** or **Auto**; only your own settings files can.

## [0.1.27] - 2026-12-16

### Fixed

- Chats made before catalog mode showed twice in Air's chat list, once with no icon, and that row could not be deleted. Each account now keeps a legacy agent in `acp.json` with its old name, so Air can delete those rows; deleting one removes only the row, and the conversation stays under the account's agent with the icon. The Settings option **Keep the agents of chats made before catalog mode** turns them off.
- A catalog path synced from another operating system (Settings Sync copies the Air registry path key between machines) is now recognized as the plugin's own, so the catalog mode no longer falls back to `acp.json` because of it and the stale value is reset.
- The catalog status line in Settings now wraps instead of widening the page and showing a horizontal scrollbar.

## [0.1.25] - 2026-12-16

### Added

- Catalog mode: each Claude account is an agent in Air's Agents screen, with a card, its own icon and the chat. A Settings option (**Show the accounts as connectors in Air**) shows the status and turns the mode off; when the mode cannot start, the plugin falls back to `acp.json` and says why.

### Removed

- The "Claude icon" option in **Settings** and the experimental icon patch. Agents keep Air's generic icon until Air offers a public way to set one.

### Fixed

- The plugin is compatible with IntelliJ IDEA 2026.2.6 again and no longer uses internal platform APIs.
- Notices from the bridge (for example the one about a setting applied from the next message) now appear as their own paragraph instead of being glued to the text of the reply.

## [0.1.19] - 2026-12-15

### Changed

- The default account uses its own Claude Code folder (`~/.cc-agents-seats-for-air/profiles/default/claude`) and needs one new sign-in; chats in `~/.claude` stay listed and are copied when opened.

### Fixed

- The default account's new chats no longer show twice in Air's chat list.
- After pressing Stop before Claude answers the first prompt of a new chat, the next prompt now works instead of ending with `error_during_execution`.

## [0.1.17] - 2026-12-15

### Fixed

- After a chat moves away from the default account with the Account selector, Air no longer lists a frozen second copy of it: the transcript is removed from `~/.claude` after the copy. Accounts with their own folder keep their copy.
- The chat list and the chat title in Air show the name given with `/rename` (the first prompt stays the fallback), and a `/rename` updates the chat title after the reply.

## [0.1.16] - 2026-12-15

### Added

- The accounts table can be reordered with the Move Up and Move Down buttons. The order is also the order of the agents in Air, after a restart.

### Changed

- Sign In is enabled only for an account that is not signed in and Sign Out only for a signed-in one. Remove is disabled for the default account.
- The selected account stays selected after a refresh.
- The sign-in method column shows a dash instead of `none`.
- The settings page has a note about restarting the IDE.
- The documentation and the plugin change notes now use the same menu path as the settings page.

## [0.1.15] - 2026-12-15

### Added

- The chat has an **Account** selector that moves an open conversation to another account: the bridge copies the conversation's transcript to that account and resumes it there from the next message. The chat stays listed under its original agent.
- The chat lists the saved claude conversations of the project folder, including those started in a terminal. Reopening one replays its history, and deleting one removes its transcript from every account that holds it.

### Changed

- The usage widget shows the percentage left in the 5-hour and weekly windows, not the percentage used: **Claude 5h X% left · week Y% left**.
- Correction to 0.1.5: reopening a saved chat now replays its history (`session/load`), so the note in 0.1.5 that the bridge does not replay history is out of date.

### Removed

- The **Automatic** agent, which chose the account for each project. Its entry in `~/.jetbrains/acp.json` is removed at the next start.
- The project settings page, **Settings > AI > Air > CC Agents Seats for Air (Project)**, and the per-project account pin. The name **Automatic** is no longer reserved.

### Fixed

- The usage widget now reads the plan percentages that claude sends in `rate_limit_info.unifiedWindows`. Before, it showed "?%" while claude was under its warning threshold.
- Accounts keep their sign-in after the data folder moves to `~/.cc-agents-seats-for-air`: the configuration folder of each account is moved to the new path.
- Stopping the sign-in process no longer runs on the UI thread.
- Diff reads are safer: files outside the project, and UNC or Windows device names, are no longer read.
- Partial transcript copies are removed when a copy fails during an account switch.
- Fixed races in the account switch of a chat.
- Pending approvals and tool calls are closed when claude exits.
- The usage widget treats a plan window whose reset time has passed as reset.
- Removed accounts no longer appear in the status bar widget.
- Logs no longer include file paths.
- Accounts other than the default one now list the skills and commands of plugins enabled in `~/.claude/settings.json` in the chat's `/` menu. The command probe now gets the shared settings, like the chat itself.
- The Claude icon now also applies when the plugin is installed, updated or enabled without restarting the IDE, so new and existing agents no longer show the generic icon in conversations and thread tabs until a restart.
- Changing a chat option (model, effort, mode or another setting, or the account) no longer stops Claude Code while a background agent or command is still running; the change applies once that work ends.
- The notice that a setting applies after the current reply is shown once per reply, not once per changed option.
- Choosing the value already in use for a chat option no longer restarts Claude Code.

## [0.1.13] - 2026-12-15

### Changed

- Renamed the project from Air Claude Accounts to CC Agents Seats for Air. The plugin id is now `br.com.ksfreitas.ccagentsseatsforair` (uninstall Air Claude Accounts first, because the id is different).
- The data folder moves from `~/.air-claude-accounts` to `~/.cc-agents-seats-for-air` at the first start. If a file in the old folder is open, the old folder keeps being used and the move is retried at the next start.
- The MCP permission server is now `cc-agents-seats-for-air`, and the bridge jar is `cc-agents-seats-for-air-bridge.jar`.
- The saved value of the experimental Claude icon toggle is reset once, so the setting goes back to its default.
- The build-time environment variable for the IDE path is now `CC_AGENTS_SEATS_FOR_AIR_IDE_PATH` (it was `AIR_CLAUDE_ACCOUNTS_IDE_PATH`).

## [0.1.6] - 2026-12-13

### Added

- The Air chat has selectors for the model (account default, Fable, Opus, Sonnet or Haiku), effort (default, or `low` to `max`), auto-compact (automatic, or 100k to 1M tokens), fallback model, Claude in Chrome, safe mode and spending limit. They are passed to `claude` as `--model`, `--effort`, `--autocompact`, `--fallback-model`, `--chrome` or `--no-chrome`, `--safe-mode` and `--max-budget-usd`. A change applies after the current reply.
- Air's context ring and session cost now update (`usage_update`), and each turn reports its token usage.
- Plan limits are recorded per account from claude's `rate_limit_event`: the 5-hour and weekly limits, plus the weekly Opus and Sonnet limits when claude reports them. They are shown in a new status bar widget, **Claude 5h X% · week Y%**, with a tooltip per account, and the chat shows a warning when a limit is close or reached. Limits are read only from claude's own stream output; the plugin never reads OAuth tokens, so figures appear after the first reply of each account.
- Subagent tool calls now appear in Air, linked to their `Agent` or `Task` call.
- Tool results are sent to Air as `rawOutput`.
- The chat title comes from the first message.
- Permission requests carry Air's presentation metadata.

### Changed

- The experimental Claude icon in the agent picker is now on by default. Turn it off in **Settings > AI > Air > Air Claude Accounts**.

## [0.1.5] - 2026-12-13

### Added

- The permission mode selector now appears in the Air chat; the bridge sends the modes as an ACP `configOptions` entry of category `mode` and handles `session/set_config_option`.

### Fixed

- Reopening a saved chat no longer fails with "This agent cannot resume the saved session"; the bridge now supports `session/load` and `session/resume`, and the next prompt resumes the conversation with `claude --resume` when its transcript exists (otherwise a fresh claude session starts with the same id). History is not replayed by the bridge; Air shows its own saved transcript.

## [0.1.4] - 2026-12-13

### Added

- The chat mode picker offers all Claude Code permission modes: Ask before actions (default), Accept edits, Auto (Claude Code decides what is safe; the account's Claude plan must include auto mode), Don't ask (denies anything your permission rules do not already allow), Plan, and Bypass permissions (runs everything without asking; only for sandboxes or fully trusted projects).
- Experimental, off by default: the **Show the Claude icon for these agents (experimental)** setting in **Settings > AI > Air > Air Claude Accounts**. When it is on, the plugin replaces a private icon map in JetBrains Air at IDE start, so this plugin's agents show Air's own Claude icon in the session picker. Restart the IDE after turning it on. It may stop working after any Air update; on failure the generic icon stays.

### Changed

- The sign-in dialog is redesigned: numbered steps with the account name, a hint about a browser already signed in to another Claude account (sign out, or use a private window), **Open Sign-In Page** and **Copy Link** buttons, Claude Code output in a monospace box, a wide code field (Enter sends), and a **Sign in from a terminal instead** link that copies the command.
- Messages now point to **Settings > AI > Air > Air Claude Accounts**.

## [0.1.3] - 2026-12-13

### Added

- A new plugin icon: two overlapping people in orange, with light and dark variants.
- Builds write `build/distributions/updatePlugins.xml`, so the build folder can be added as a custom plugin repository for local updates.

## [0.1.2] - 2026-12-13

### Changed

- Renamed the plugin from Agent Seats to Air Claude Accounts. The plugin id is now `br.com.ksfreitas.airclaudeaccounts` (uninstall Agent Seats first, because the id is different), the packages are under `br.com.ksfreitas.airclaudeaccounts`, and the bridge jar is `air-claude-accounts-bridge.jar`.
- The data folder is now `~/.air-claude-accounts`, with logs in `~/.air-claude-accounts/logs`. On the first start, `~/.agentseats` is moved to it automatically when the new folder does not exist yet. Its contents are never read.
- The MCP permission server is now `air-claude-accounts`, and its tool is `mcp__air-claude-accounts__approve`.
- Settings are under the Air settings group: **Settings > AI > Air > Air Claude Accounts** and **Air Claude Accounts (Project)**.

### Added

- The **Tools > Manage Claude Accounts** action opens the settings.
- Skills are also listed under "/" in the chat.

### Known limitations

- Agents show Air's generic icon and have no card on Air's Agents page. Air exposes no public API for either, so the plugin cannot change this.

## [0.1.0] - Unreleased

### Added

- One Claude Code agent per Claude account in the JetBrains Air chat, plus an Automatic agent that picks the account for each project.
- Separate sign-in and session history per account, with global configuration (CLAUDE.md, skills, agents, commands and plugins) shared through `~/.claude`.
- Native Air permission prompts, edit diffs and permission modes (ask, accept edits, plan).
- English and Portuguese (Brazil) interface, following the language of the IDE.
