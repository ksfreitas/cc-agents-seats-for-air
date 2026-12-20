# Architecture

## Overview

CC Agents Seats for Air is an IntelliJ Platform plugin plus a standalone ACP bridge. It lets the JetBrains Air chat drive the official Claude Code CLI, with one agent per Claude account and a separate claude config folder for each account (see `AGENTS.md` and `README.md`).

## Stack

- Kotlin, JUnit 5 (`shared`, `bridge`) and JUnit 4 (plugin).
- IntelliJ Platform plugin built with Gradle; JDK 27 toolchain (bytecode targets 25 for the root module and 21 for `bridge` and `shared`; the IDE's bundled JBR works only if it is version 27).
- JSON through the `kotlinx-serialization-json` tree API only.
- The user-installed `claude` binary, run unmodified, speaking stream-json.

## Modules / Domains

- `root`: the IDE plugin (accounts, settings, the local catalog, removal of old `~/.jetbrains/acp.json` entries, shared-folder links).
- `shared`: pure Kotlin used by both sides (paths, profiles, claude location, JSON files, usage).
- `bridge`: standalone JVM process (`cc-agents-seats-for-air-bridge.jar`) that speaks the Agent Client Protocol with Air and runs claude per chat.

## Architectural Decisions

Decision records live in [`docs/adr/`](adr/).

## Main Flows

Only the flows documented by finalized specs are described here; see the per-feature sections below.

## plugin-skills-missing-on-non-default-profiles — 2026-12-15

- **Two claude processes per chat.** The bridge starts claude in two ways:
  - the chat session itself (`ClaudeCommand.build`);
  - a short-lived command probe (`CommandProbe`). It sends the stream-json `initialize` request, without a model call, and its `commands` answer becomes the chat's `/` menu (`available_commands_update`, built in `SessionManager.sendAvailableCommands` with `SkillCatalog` marking skills).
- **One rule for shared settings.** Both processes now apply `ClaudeCommand.userSettingsArgs(configDir, userHome)`. An account with its own config folder gets `--settings ~/.claude/settings.json`, so plugins enabled there load in both the chat and the probe. The default account has its own config folder too (ADR-011), so it gets the flag as well.
- **The menu is built once.** The probe runs once, when a session is created or loaded. An account switch in an open chat does not run it again.
- Decision: [ADR-001](adr/001-plugin-skills-missing-on-non-default-profiles.md).

## background-agent-killed-and-duplicate-chat — 2026-12-15

- **A setting change is a process restart.** Options reach claude as flags, so `Session.setOption` and `Session.setAccount` request a restart (`restartRequested`) that is carried out at the end of a turn or before the next start (`ensureProcess`), with `--resume <same id>` when the transcript already holds a conversation line, and with `--session-id` otherwise (see "One claude process per chat").
- **Work outside a turn blocks the restart.** `Session.backgroundBusyLocked()` is true while an autonomous turn runs or a background task is active. In that state the live process is kept, the restart stays pending, and it happens at the first prompt after the work ends. `releaseIfIdle` follows the same rule.
- **Equal values and notices.** Setting the value already in use changes nothing. The "applies after this reply" notice is sent once per turn (`Session.takeDeferredNotice()`).
- **Known gap, closed for new chats (ADR-011).** Before this version the default account used `~/.claude`, and Air's own Claude Code integration registered every transcript there as a second, terminal-type session of the same chat. The default account now has its own folder, so new chats get no second row. A chat created before this version keeps its old native row until it is deleted.
- Decision: [ADR-003](adr/003-background-agent-killed-and-duplicate-chat.md).

## claude-chat-multi-account — 2026-12-15

- **One bridge per account.** Each account runs `java -jar cc-agents-seats-for-air-bridge.jar --profile <id> --locale <tag>`, which Air starts through the local catalog (see below) and speaks ACP v1 over stdio.
- **Transitional `--legacy` flag.** The bridge still accepts `--legacy` for one transition, because Air may start an old legacy entry it read from `acp.json` before the plugin's cleanup on the first start after the update. With it, the bridge answers `initialize` (same capabilities), `authenticate`, an empty `session/list` and `session/delete` (which keeps the transcript), ignores `session/cancel`, and refuses `session/new`, `session/load`, `session/resume` and `session/prompt` with `-32600` and a message that points to the agent with the plugin icon. The plugin no longer passes it; the flag will be removed in a later version.
- **One claude process per chat.** The bridge runs `claude -p` with stream-json in and out, `--session-id` on the first start, and `--resume` on a later start only when the session's transcript in the account's folder holds a `user` or `assistant` line (a Stop before claude recorded the first prompt leaves none, so the next start uses `--session-id` again), with the account's `CLAUDE_CONFIG_DIR`. The default account uses `<data folder>/profiles/default/claude`, like the other accounts (ADR-011).
- **Permissions.** A small MCP HTTP server inside the bridge (127.0.0.1, random port and token) offers the `approve` tool, passed as `--permission-prompt-tool`. Each call becomes a `session/request_permission` in Air.
- **What is shared between accounts.** Every account, the default one included, has `<data folder>/profiles/<id>/claude` with a `CLAUDE.md` that imports `@~/.claude/CLAUDE.md`, links to `skills`, `agents`, `commands` and `plugins`, and `--settings ~/.claude/settings.json`. Login, `.claude.json` and history stay per account. `~/.claude` is the legacy folder of the default account: its chats are listed and copied when opened (ADR-011).
- **Login.** `claude auth login|logout|status` run with the account's environment. The plugin never sees credentials.
- **Data folder.** `~/.cc-agents-seats-for-air/` holds `profiles.json`, `state.json`, `session-accounts.json`, `usage/`, `logs/` and `run/`.
- **Changed since the spec.** The "Automatic" agent and the per-project account pin were removed. The bridge now advertises `loadSession`, `session/list` and `session/delete`, and replays saved chats.
- Decision: [ADR-004](adr/004-claude-chat-multi-account.md).

## air-agent-connector — 2026-12-15

- **Native card through the catalog.** A third-party plugin cannot register an Air agent (the needed modules are internal to the `jetbrains` namespace), so the accounts reach Air through the local catalog, which gives each one its own card (see below).
- **Settings.** The application and project settings pages sit under Air's settings group (`parentId="com.intellij.air.settings"`, a string reference only). `ManageAccountsAction` (Tools menu and Find Action) opens them from anywhere.
- **Icon.** The plugin does not change Air's icon map. Catalog entries have their own icon, served locally (see below).
- **Data folder move.** `resolveHome` moves an old data folder to the current one with a plain rename, so no credential file is opened. It retries at the next start if a file is open.
- Decision: [ADR-005](adr/005-air-agent-connector.md).

## rename-to-cc-agents-seats-for-air — 2026-12-15

- **One name everywhere.** Display name "CC Agents Seats for Air", kebab name `cc-agents-seats-for-air`, plugin id and package root `br.com.ksfreitas.ccagentsseatsforair`, class prefix `CcAgentsSeatsForAir`, environment variable prefix `CC_AGENTS_SEATS_FOR_AIR`, data folder `~/.cc-agents-seats-for-air`.
- **Data folder chain.** At the first start `~/.cc-agents-seats-for-air` is created by moving `~/.air-claude-accounts`, or else `~/.agentseats`. If a file is open, the old folder keeps being used and the move is retried at the next start.
- **Names that stay.** `Claude*` classes and files, the agent names in `acp.json` and the status bar text describe the official `claude` binary, not the product, and keep their names.
- Decision: [ADR-006](adr/006-rename-to-cc-agents-seats-for-air.md).

## switch-chat-account — 2026-12-15

- **An `account` option in the chat bar.** It lists the accounts of `profiles.json`. Choosing one only schedules the switch (same `restartRequested` mechanism as model and effort).
- **The copy happens at the next start.** In `Session.ensureProcess`, after the old process has stopped, `TranscriptTransfer.copy` copies `<sessionId>.jsonl` and the `<sessionId>/` folder from the current account's `projects` folder to the new one. Then `Session` records the new account, uses it for the login check, usage and limit warnings, and starts `claude` with `--resume`. A scheduled switch is stored as `pending` in `session-accounts.json` and is restored after a bridge restart.
- **Persistence.** `SessionAccounts` keeps `session-accounts.json` (origin, current account and copies per session). `session/load`, `session/list` and `session/delete` in `SessionManager` read it, so the chat stays listed under its original agent, opens on the current account, is hidden from other agents' lists, and is deleted from every account that holds it.
- **Known gaps.** Rewind checkpoints (`file-history`), `todos` and `session-env` are not copied. The `_auth/status_update` label is per connection, not per session.
- Decision: [ADR-007](adr/007-switch-chat-account.md).

## settings-screen-polish — 2026-12-15

- **Account order is a setting.** The order of `profiles.json` is the order of the agents in Air and of the chat's **Account** selector. The usage widget shows one account, the one of the selected chat (see the usage-widget-per-chat-graph section). The settings table has Move Up and Move Down; `ProfileStore.reorder(ids)` saves the whole id list (`ProfileOperations.reorder` then syncs the Air agents).
- **Saves and reloads share one serial executor** on the settings page, so quick moves are written in order and a reload never reads the file before a queued save. A `moveEpoch` makes a reload keep a move made while it was loading.
- **Toolbar by state.** `Row` keeps the `AuthState` and whether the check answered; Sign In, Sign Out and Remove are enabled from the selected row, and `ActivityTracker` makes the toolbar re-evaluate when a status arrives.
- Decision: [ADR-008](adr/008-settings-screen-polish.md).

## account-switch-duplicate-chat-row — 2026-12-15

- **The `~/.claude` copy is removed after a switch, only for an account whose `configDir` is set by hand to `~/.claude`.** When `Session.applyPendingAccount` applies a switch that copied the transcript and the old account uses `~/.claude`, `Session.removeWatchedOrigin` calls `TranscriptTransfer.delete`, so Air's own Claude Code integration, which watches that folder, does not keep a frozen second row. Accounts with their own folder keep their copy, and a project folder that the target shares with `~/.claude` through a link is left alone.
- **One delete routine.** `TranscriptTransfer.delete(configDir, sessionId, keepSharedWith)` serves the switch and `SessionManager.deleteTranscript` (`session/delete`). It returns `Deleted(removed, outsideSkipped, failure)` instead of throwing.
- **A stopping runner is awaited.** `Session.setAccount` publishes a latch while it stops a detached runner outside the lock, and `ensureProcess` waits for it (up to 10 s) before copying.
- **Going back to the default account.** The transcript is copied into the account's own folder (ADR-011), so `~/.claude` is not written. Verified on 2026-12-15 in a running Air: the native row of a chat that left `~/.claude` disappears 0.6 s after its transcript is removed.
- Decision: [ADR-009](adr/009-account-switch-duplicate-chat-row.md).

## rename-not-reflected-in-chat-list — 2026-12-15

- **The name given with `/rename` is the title.** Claude Code saves it as the last `custom-title` record near the end of the transcript. `TranscriptIndex.summaryOf` reads it from the last 64 KiB of the file (`customTitleOf`) and falls back to the first prompt, so `session/list` and `TranscriptIndex.summary` (the origin agent's row after an account switch) show the name.
- **The open chat is told after each turn.** At every `TurnEnd` (also of an autonomous turn) `Session.announceCustomTitle` reads `TranscriptIndex.customTitle` from the account in use and sends a `session_info_update` when the title changed since the last one sent (`announcedTitle`). A failure is logged by class and does not keep the prompt from settling.
- **A shared project folder counts as copied.** `TranscriptTransfer.copy` writes nothing for a project folder that the target account shares with the source through a link, but counts its entries, so the chat is resumed after the switch (ADR-009).
- **Known gap.** The 64 KiB window comes from a measurement, not from a contract of Claude Code. Not checked in a running Air: whether a second `session_info_update` updates the chat and whether the list row refreshes without reopening the list (see `docs/manual-test.md`, A2 steps 7 and 8).
- Decision: [ADR-010](adr/010-rename-not-reflected-in-chat-list.md).

## stop-before-first-reply-breaks-chat — 2026-12-15

- **`--resume` follows the disk.** `Session.ensureProcess` passes `--resume` only when the session was started before and `TranscriptIndex.hasConversation(id)` is true for the claude folder of the account in use; otherwise it passes `--session-id` again. A Stop before `claude` recorded the first prompt leaves no conversation, so the next prompt starts a new conversation with the same id instead of failing with `resume_target_not_found`.
- **What counts as a conversation.** `hasConversation` scans every `projects/*/<id>.jsonl` for a line of type `user` or `assistant`. The read is lenient (an invalid UTF-8 byte is replaced, and an unreadable file counts only as "no conversation" for that file), and it never logs or returns line content. It runs when a process starts, outside the session lock.
- **Test fake.** `FakeRunner` appends the prompt to the transcript when its `TurnScript` has `records = true`, as the real `claude` does; tests that expect `--resume` after a turn use `recorded(...)`.
- Decision: [ADR-012](adr/012-stop-before-first-reply-breaks-chat.md).

## native-twin-chat-row-on-default-account — 2026-12-15

- **The default account has its own config folder.** `ProfileStore` gives the default profile `configDir = <data folder>/profiles/default/claude` on a new file and migrates an old `null` once, on load. A `configDir` edited by hand is kept. Every account therefore runs claude with `CLAUDE_CONFIG_DIR` and `--settings ~/.claude/settings.json`, and Air's built-in Claude Code integration, which watches only `~/.claude/projects`, no longer registers a second row for new chats.
- **Shared items.** `ProfileOperations.repairSharing` no longer skips the default profile, so `CcAgentsSeatsForAirStartup` prepares its folder (the `CLAUDE.md` import and the `skills`, `agents`, `commands` and `plugins` links) at IDE start. The first start after that folder is created shows a notification that asks for one **Sign In…**.
- **`~/.claude` is the legacy folder.** `legacyClaudeDirOf` returns it for the default profile. `SessionManager.listSessions` also lists its chats (the own folder wins on the same id). `session/load` of a chat found only there copies it to the own folder with `TranscriptTransfer.copy` and resumes it there, keeps the original, and fails the load with `session.legacyCopyFailed` when the copy fails or leaves no transcript. `session/delete` also deletes the legacy copy.
- **Account switch.** The own folder is not watched by Air, so a switch away from the default account keeps its copy. The ADR-009 cleanup (`Session.removeWatchedOrigin`) now applies only to an account whose `configDir` is set by hand to `~/.claude`.
- **Known gaps.** A chat created before the upgrade keeps its old native row until it is deleted. A symbolic-linked project folder in `~/.claude` is not deleted by `session/delete` (unchanged from before). Two concurrent loads of one legacy chat share one temporary file name; not reproduced.
- Decision: [ADR-011](adr/011-default-account-own-config-folder.md).

## air-plugin-only-connector (Marketplace-clean build) — 2026-12-15

- **No private or internal API.** The experimental icon patch (reflection on Air's icon map) and its listeners and setting were removed. Air agents keep the generic icon. `bridgeJar()` finds the bridge from the jar of its own class (`PathManager.getJarPathForClass`) through the pure functions `pluginDirOf` and `bridgeJarIn`.
- **Verification.** `verifyPlugin` runs against IntelliJ IDEA 2026.2.6 and the latest 2026.3 EAP, and fails on compatibility problems and internal API usage. `jvmDefault = NO_COMPATIBILITY` avoids Kotlin bridges to deprecated default methods of platform interfaces.
- **Release guard.** `-Prelease` with a local IDE fails the build at task-graph time. `ArchitectureRulesTest` bans `sun.misc.Unsafe`, `setAccessible`, `trySetAccessible`, `isAccessible = true`, `PluginManagerCore.getPlugin`, `PluginManager.getPluginByClass`, `getDeclaredMethod`, `getDeclaredField` and `getDeclaredConstructor`. It confines the `com.intellij.air.` package to `air/AirPromptInput.kt` and the Air registry keys to `catalog/AirRegistryKey.kt`.
- Decision: [ADR-013](adr/013-marketplace-clean-build.md).

## air-plugin-only-connector (catalog mode) — 2026-12-15

- **Components** (package `br.com.ksfreitas.ccagentsseatsforair.catalog`):
  - `AgentCatalogService` is the application service that owns the mode and disposes it on unload. `AgentCatalogEngine` is its state machine, run on one serial background executor, with a 6 h timer from the application scheduler. `CatalogDeps` holds the interfaces and `ProductionCatalogDeps` wires them to the plugin; `CcAgentsSeatsForAirStartup` clears the old `catalogMode` preference at startup, and `CatalogTexts` holds the status and failure texts.
  - `OfficialCatalogFetcher` downloads `registry.zip` from JetBrains and keeps the last valid copy in `catalog/official/`. `SignedRegistryVerifier` checks it with BouncyCastle, and `JetBrainsMasterKey` holds the embedded master key and checks its fingerprint on load. Each of the three required entries (`registry.json`, `registry.json.asc`, `keys.gpg`) is read up to 10 MB; a larger, missing or repeated one makes the copy invalid, and the other entries of the zip are not read. The download has a 30 s connect timeout and a 30 s read timeout, with no limit on its total time or size.
  - `CatalogComposer` is pure: it merges the official `agents` with one entry per account, drops old `cc-agents-seats-` entries, and names the file `registry-<12 hex digits of the content SHA-256>.json`. `CatalogPlatform` maps the OS and CPU to a catalog platform key.
  - `LocalCatalogServer` is the `HttpServer` on `127.0.0.1` that answers `GET` for `agent.zip` only at the published version's path (`/cc-agents-seats/<version>/agent.zip`), and for `icon.svg` at any single version segment (`/cc-agents-seats/<version>/icon.svg`; letters, digits, `.`, `_`, `+`, `-`, starting with a letter or digit). `AgentArchive` builds the deterministic zip with one `README.txt`, and `AgentAssets` provides that text and the icon from `agentIcon/`.
  - `AirRegistryKey` is the only code that reads or writes `air.acp.registry.path` and `air.acp.registry.url`, through the public `Registry` API.
  - `CatalogAppListener` (`AppLifecycleListener`) starts the mode on `appFrameCreated` and hands the key back on `appWillBeClosed`. `CcAgentsSeatsForAirStartup` also calls `start()`, for a plugin loaded without a restart.
- **States.** `Off`, `Starting`, `Active` and `Failed(FailureReason)`. The reasons are `NO_KEY` (Air has no path key), `FOREIGN_REGISTRY` (the URL key or another path is set), `NO_OFFICIAL` (no valid official copy, for example an offline first start), `UNSUPPORTED_PLATFORM`, `SERVER` (the helper did not start) and `NO_BRIDGE`. In `Off` and `Failed` the accounts are not in Air; in `Active` they are served by the catalog.
- **Start.** `start()` moves to `Starting` and queues the work. `prepare()` checks, in order, the key, the foreign setting, the platform, the bridge jar and the official catalog (network first, cached copy as fallback). `activate()` starts the server, publishes the archive and icon, writes `registry-<hash>.json`, points the key at it, deletes the older `registry-*.json` files, saves `catalog-state.json` and enters `Active`. The first activation shows the one-time notice. Before every change of the key, at the start and at each refresh, the plugin checks again that the key is free or ours: when the URL key is set, or the path points outside `catalog/` and is not a catalog file the plugin wrote on another machine or OS (Settings Sync copies the key), the catalog fails with `FOREIGN_REGISTRY`.
- **Failed.** When the catalog cannot start, the server stops, the key is handed back except for `NO_KEY` and `FOREIGN_REGISTRY` (where the key is not the plugin's), and the plugin notifies once per IDE session. The accounts are not written into `acp.json`.
- **Account change.** `CcAgentsSeatsForAirEnvironment.syncAgents()` always runs `clearAcpJson()`, which removes the plugin's own old `acp.json` entries (the keys in `state.json` `acpKeys`) and shows the restart notice once when it removed one. While the mode is active, it then calls `refresh(false)`. That recomposes the catalog from the cached official copy and the current accounts, and it changes the key only when the content hash changes.
- **6-hour refresh and button.** The timer and **Refresh Catalog** call `refresh(true)`. In `Active` the official catalog is read again from the network, then the catalog is recomposed. In `Off` or `Failed` the start runs again.
- **Stop.** `stop(resetKey = true)` runs on `appWillBeClosed`, and in `dispose()` on unload, which also cancels the timer. `stop` stops the server and resets the key only when its value is inside the plugin's `catalog/` folder, or is a catalog file the plugin wrote on another machine or OS (Settings Sync copies the key).
- **Settings status line.** It has its own text for `Starting`. It is read again 1 and 6 seconds after **Refresh Catalog**, so it changes by itself within a few seconds. A start still running after that shows its state when the page is reopened.
- Decision: [ADR-014](adr/014-air-catalog-connector.md). The `acp.json` fallback of ADR-005 is no longer used.

## old-chats-orphaned-after-catalog-mode — 2026-12-16

- **Legacy agents removed.** The plugin no longer writes the legacy agents (`Claude Code · <name>` without icon, run with `--legacy`). `CcAgentsSeatsForAirEnvironment.clearAcpJson()` removes the plugin's old `acp.json` entries at every sync, and the `legacyAgents` field of `state.json` (the 14-day window) is dropped.
- **Legacy bridge (transitional).** `BridgeArgs.legacy` makes `AcpAgent.register()` call `registerLegacy()`: `initialize` and `authenticate` as usual, an empty `session/list`, a `session/delete` that keeps the transcript, and a localized -32600 error for `session/new`, `session/load`, `session/resume` and `session/prompt`. It exists so Air can delete the chat rows it saved under the old agent ids, which the catalog agent does not own. The plugin no longer passes `--legacy`.
- Decision: [ADR-015](adr/015-legacy-agents-for-pre-catalog-chats.md).

## remove-legacy-agents-option — 2026-12-16

- **Legacy window removed.** The Settings option, `LegacyAgentsSetting` and `LegacyAgentsPolicy` are gone, with the 14-day window stored in `state.json` under `legacyAgents`. `clearAcpJson()` removes the plugin's old `acp.json` entries at every sync, and the field is dropped from `state.json`.
- Decision: [ADR-016](adr/016-legacy-agents-automatic-window.md).

## settings-defaults-and-prompt-suggestions — 2026-12-16

- **Toolbar defaults from settings.** `SessionManager.settingsDefaults` calls `ClaudeSettingsDefaults.resolve(cwd, configDir, userHome, env::variable)` in `createSession` and passes the result to `Session(initialDefaults = ...)`, so `session/new`, and `session/load` or `session/resume` of a chat not yet open, start with the settings' model, effort and permission mode.
- **Priority.** The environment comes first, and only for model and effort (`ANTHROPIC_MODEL`, `CLAUDE_CODE_EFFORT_LEVEL`). Then the files: `~/.claude/settings.json` when the account has a config folder (it is also the `--settings` file), then `<cwd>/.claude/settings.local.json`, `<cwd>/.claude/settings.json` and the account's `settings.json`.
- **Project files are less trusted.** Their `defaultMode` may only be `default`, `acceptEdits`, `plan` or `dontAsk`, and a project file that is a symbolic link is never read.
- **Reading never fails a chat.** A file over 1 MiB, with a BOM, corrupt or too deeply nested gives no value, and any error gives the built-in defaults. Reading the toolbar defaults never writes. The only write the plugin makes to `~/.claude/settings.json` is the `env.CLAUDE_CODE_ENTRYPOINT` entry from `IdeEntrypointSetting`, called by the startup activity (ADR-019).
- **Custom model ids.** `ClaudeCommand.isCustomModelId` accepts ids outside the fixed aliases, starting with an alphanumeric character. `ModeOptions.isValid` and `configOptions` accept and list such an id as its own value while it is the chat's model.
- **Environment access.** `BridgeEnvironment.variable` is the bridge's only environment read for this; the test fakes return their own map.
- **Prompt suggestions (item 4): implemented.** The flow is bridge → file → plugin watcher → Air's chat input:
  - **Bridge.** With `promptSuggestions` on in `profiles.json` and the detected claude version at least 2.1.287, the bridge starts claude with `--prompt-suggestions` and `CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=1`. An older or unknown version skips both and logs one line. `session/prompt` ends at the `result`. The bridge keeps reading claude's output in the background and accepts the `prompt_suggestion` message only within 30 s after the `result`, with no new turn running and the option still on. `SuggestionOutbox` writes `run/suggestions/<sessionId>.json` with owner-only permissions on POSIX, and removes it as soon as a new prompt or autonomous turn starts. A setting or account change during a turn restarts claude, and that turn's suggestion is lost.
  - **File.** `PromptSuggestionFile` defines the format `{sessionId, text, createdAt}`, with `createdAt` in epoch milliseconds.
  - **Plugin watcher.** `PromptSuggestionWatcher` polls `run/suggestions/` every 300 ms while the option is on (no WatchService). It claims each file with an atomic rename, reads it, deletes it, and drops files whose `createdAt` is more than 10 s away from now in either direction, or whose sessionId is not a UUID. It hands the text to the Air chat tab whose ACP session id matches. A tab born in Air's new-chat screen has no session id until Air resolves it; `AirPromptInput.fill` then reads it from Air's session catalog (`SessionDiscoveryState`) by local session identity, on a pooled thread, and fills the input back on the EDT.
  - **Input.** `AirPromptInput` (`air/AirPromptInput.kt`) fills that tab's input, selects all the text, never takes focus, and keeps any text already in the input (even a space). It skips the TUI view and chats not open in an editor tab. It is the only code that reflects on Air's internals (public members only, no `setAccessible`), under the owner's exception to AGENTS.md of 2026-12-16. The chat is matched by `AgentThreadViewVirtualFile.getAgentSessionId().getValue()` on Air 263.8311.230, or by `getThreadIdentity()` containing the id on 263.8311.190. The text is set by `ThreadGuiThreadScreen.applyPromptText(AgentPromptSubmittedText(text, REPLACE))`, and `EditorTextField.setText` is used only when that call returns false. When an Air class or method is missing, or the input is not found, it logs one warning and fills nothing. ArchitectureRulesTest enforces the confinement of `com.intellij.air.` and the absence of `setAccessible`; "public members only" is a code-review rule.
- Decision: [ADR-017](adr/017-settings-defaults-and-prompt-suggestions.md).

## catalog-only-connector — 2026-12-17

- **One registration method.** The accounts reach Air only through the local catalog (ADR-014). The Settings option, `CatalogSetting` and the `acp.json` mode and fallback are removed. The startup activity clears the old `cc-agents-seats-for-air.catalogMode` preference in `clearObsoletePreferences`.
- **Failure state.** `CatalogState.Failed(FailureReason)` replaces `Fallback`. A failed start stops the server, hands the key back when it is ours, notifies once per session (`CcAgentsSeatsForAirNotifier.catalogFailed`) and writes nothing to `acp.json`. `refresh()` from `Off` or `Failed` runs the start again (6-hour timer, **Refresh Catalog**).
- **acp.json cleanup.** `CcAgentsSeatsForAirEnvironment.syncAgents()` always runs `clearAcpJson()` = `AcpJsonSync.sync(emptyList())`, then asks the catalog to recompose when it is serving or starting. The cleanup:
  - removes the keys in `state.json` `acpKeys`, keeps third-party keys, and drops `legacyAgents`;
  - reports the real `changed`, which drives the one-time restart notice ("removed its old agents");
  - with nothing recorded, does not read `acp.json`;
  - with nothing to write and no `agent_servers`, does not write it.
  The catalog engine no longer touches `acp.json` (`CatalogDeps.clearAcpJson` is gone), so the startup sync is the one that reports the removal.
- **Legacy agents.** `LegacyAgentsPolicy` and the legacy entries are removed from the plugin. The bridge still accepts `--legacy` for one transition.
- Decision: [ADR-018](adr/018-catalog-only-connector.md).
- **Icon after an update.** `LocalCatalogServer` serves the icon for any version segment and the archive only for the published version. On the first start after an update Air reads the previous catalog (its icon URL names the old version) before the plugin points the key at the new file, and it does not fetch an icon again after a 404.
- **Entrypoint entry.** Once per IDE session, when the first project opens, the startup activity (`CcAgentsSeatsForAirStartup`) calls `IdeEntrypointSetting.ensure` (ADR-019), outside the EDT and in its own `try`, so a failure never blocks the steps after it. It adds only `env.CLAUDE_CODE_ENTRYPOINT` to `~/.claude/settings.json`, and only when that key is missing.

## context-stale-after-compact — 2026-12-18

- **Context after /compact.** `StreamJsonMapper` maps `system/compact_boundary`: it keeps `compact_metadata.post_tokens` as the context used by the next result and clears the usage of the last assistant message. `resultUsage` reports the last top-level assistant usage when present, else the post-compact size, else 0; a later top-level assistant message takes over and clears it. The boundary sends no update of its own and is logged by trigger only.
- Decision: [ADR-020](adr/020-context-after-compact-from-compact-boundary.md).

## usage-widget-per-chat-graph — 2026-12-18

- **Widget.** `UsageStatusBarWidget` is a custom status bar widget painted by `UsageBarsComponent`: the agent icon and two bars (5-hour on top, weekly below) filled by percent used, orange or red by window status. `UsageBars` (pure) turns a `UsageSnapshot` into the bar model; `UsageText.tooltipHtml` builds the tooltip of one account.
- **Selected chat to account.** The widget re-reads the selected editor on every `FileEditorManagerListener.selectionChanged` and every 20 seconds. `AirPromptInput.chatTabOf` gives the session id and agent id of an Air chat tab (null for any other file). `ChatUsageResolver` picks the account: the `session-accounts.json` entry (`shared.SessionAccountLookup`) when valid and the profile exists, else the profile of the agent id (`ChatAccountResolver.agentProfiles`, built with `CatalogComposer.agentId` in `profiles.json` order). No chat of this plugin, or a failure, hides the widget.
- **Threads.** The editor is read on the EDT; file reads run on a pooled thread; a sequence number drops stale results.
- Decision: [ADR-021](adr/021-usage-widget-per-chat-graph.md).
- **Restored tabs.** When Air restores a chat tab and its agent getter returns null, the widget reads the agent id from the tab path (`4/<agentId>/<hash or single>/<tabKey>`).
- **Air agent ids.** Air's `acp.dynamic.<hex>` agent ids are decoded to the real agent id.
- **Pending account.** The bridge keeps a scheduled account switch as `pending` in `session-accounts.json`. It is written when the switch is scheduled and cleared when it is applied, cancelled, switched back, or stale on load. When a chat loads, the bridge schedules the stored `pending` again.
- **Widget account.** The widget shows `pending` first, then `account`, whichever names a known profile.
- **Session id of a chat from the new-chat screen (2026-12-19).** When the selected tab has no session id, the session id is read from Air's session catalog by local session identity (`AirPromptInput.withCatalogSessionId`, on a pooled thread), then `session-accounts.json` decides as before; whether the catalog fills the id early is still to be confirmed in runIde (ADR-021).
- **Fast refresh.** A 500 ms check of `session-accounts.json`, `profiles.json` and the files under `usage/` refreshes the widget at once when one of them changed.

## share-user-mcp-servers — 2026-12-18

- **The terminal's user-scope servers.** When the account has a `configDir` and `useTerminalMcp` is on in `profiles.json`, the bridge adds `<user home>/.claude.json` as one more value of `--mcp-config`, placed before its generated file so that the plugin's permission server and Air's servers win a name clash. The bridge never opens that file: it only checks its existence, size and mtime. If `claude` exits with a non-zero code before writing any stdout line while that path was passed, and a prompt turn is open and not cancelled, the same turn restarts once without it; a Stop never retries. The rejection is remembered per bridge process until the file's size or mtime changes. When the restart also exits early with no output, the rejection is cleared and the usual "Claude Code exited unexpectedly" message is shown.
- **Per-account value.** `Profile.useTerminalMcp` (default `true`) is read by `Session.runPreflight` from the `profiles.json` it reads on every turn, so the bridge needs no restart. `TerminalMcp.choose` decides the path: no path when the value is off, when the account has no `configDir`, when the file is not a regular file, or when `TerminalMcpGate` holds a rejection with the same size and mtime. `ClaudeCommand.build` emits `--mcp-config [terminal] generated --permission-prompt-tool …`.
- **Retry.** `Session.onExit` completes the turn with an internal outcome instead of sending `process.exited`; `runTurn` records the fingerprint taken at launch in the gate, logs one line (exit code and path, never the stderr tail) and runs `startAndAwait` again with no terminal path. The retry is skipped when the turn is cancelled.
- **Launch race.** `ensureProcess` assigns `runner` and its `LaunchInfo` before `start()` returns, and resets them if it throws, so a `claude` that dies at launch is seen by `onExit`.
- **Settings.** The accounts table has a fourth, narrow `ColumnInfo<Row, Boolean>` ("Terminal MCP"). Saved and pending values are kept in maps keyed by profile id (`AccountTableRules.reconcileTerminalMcp`, `terminalMcpAfterSave`, `terminalMcpValue`), not in `Row`, so a login check that replaces the rows does not lose an edit. Apply saves the changes in one `ProfileStore.setUseTerminalMcp` write and syncs no agents.
- **Removed.** The global `useIdeMcp` option (Settings, `ProfilesConfig`, `ProfileStore`, `AcpAgentEntry.use_idea_mcp`).
- **Diff preview.** `ToolCallMapper.existingText` refuses a file named `.claude.json` as it does the credentials file.
- Decision: [ADR-022](adr/022-terminal-mcp-servers-per-account.md).

## settings-changes-only-on-ok-apply — 2026-12-19

- **One saving rule on the settings page.** Add, rename, remove and reorder of accounts no longer write at once: `AccountDraft` (pure, in `AccountTableRules.kt`) holds them, `CcAgentsSeatsForAirConfigurable` shows `draft.view(savedProfiles)`, `isModified()` reports the draft and `apply()` writes it. Cancel and `reset()` drop it. This supersedes the per-click save and the `moveEpoch` of the settings-screen-polish section above.
- **Write order of `apply()`**, on the one-thread `reorderExecutor`: removals, renames, additions, the account order (only if every removal and addition succeeded), Terminal MCP values (draft ids re-keyed to the real id), claude path, prompt suggestions. Failed items stay in the draft. Then the table reloads from the file if the page is still showing.
- **Draft accounts** have ids `new:N`, show "Not saved yet" and are never `checked` (Sign In and Sign Out off). The name check runs against the draft view.
- Sign In, Sign Out, Refresh Status, Repair Sharing, Detect and the catalog refresh stay immediate.
- Decision: [ADR-023](adr/023-settings-changes-only-on-ok-apply.md).

## prompt-suggestions-new-chat-and-window — 2026-12-19

- **Suggestion for a chat born in Air's new-chat screen.** `AirPromptInput.fill` first matches tabs by their own ACP session id. When none matches, it takes the open chat tabs with no session id (`unresolvedChatTabs`, on the EDT), resolves them through Air's session catalog on a pooled thread (`catalogMatches` with `withCatalogSessionId`), and fills the match on the EDT (`fillResolved`). A tab with its own id is never looked up in the catalog, and a blank id counts as missing.
- **Bridge window.** `Session` accepts a `prompt_suggestion` up to 30 s after the `result` (was 5 s), because on Windows one came 6.2 s after it.
- Decision: [ADR-017 Update 2026-12-19](adr/017-settings-defaults-and-prompt-suggestions.md). Bug write-up: [specs/archived/prompt-suggestions-new-chat-and-window](../specs/archived/prompt-suggestions-new-chat-and-window/plan.md).

## profile-icon-color — 2026-12-19

- **Color on the profile.** `Profile.iconColor` (in `shared`) holds a key of `MascotColor`, a six-color palette with a hex and a bundle name for each color, and it is saved in `profiles.json`. `ProfileStore.add` gives a new account the first unused key, and `ProfileStore.setIconColors` writes the values. `ProfileOperations.setIconColors` also syncs the Air agents, because the catalog depends on the color.
- **Catalog.** `CatalogAccount` carries the color. `CatalogComposer` gives an orange account the plugin version and `icon.svg`, and every other color `<pluginVersion>+<key>` and `icon-<key>.svg`. Air caches icons by agent id and version, so each color adds a folder to Air's own cache. `AgentCatalogEngine` publishes one SVG per color (`MascotIcons.svgFor`) to `LocalCatalogServer`, which serves them under the `icon-<key>.svg` route, and `AgentAssets` delegates to `MascotIcons`.
- **`icons/` package.** `MascotIcons` (the one resource path, the recolored SVG and cached icons), `MascotRecolorFilter` (palette pixels mapped to the target color, alpha kept), `AccountColorIndex` (app service, in memory, `colorOf(agentId, sessionId)`), `ChatTabIconPatcher` (a `FileIconPatcher` on Air's tab icon) and `ChatTabIconRefresher` (project service: 500 ms stamp poll, index reload, `updateFilePresentation` for open plugin chats).
- **Chat tab.** The index answers with the pending account of the session when there is one, then the session's account, then the profile of the chat's agent. The Air contact stays in `AirPromptInput.kt`: the read-only `chatTabOf`, and `withCatalogSessionId` for tabs born in the new-chat screen.
- **Widget.** `ChatUsage.Shown` carries the color, and `UsageBarsComponent` paints `MascotIcons.of(color)`. The duplicated icon constant in `AgentAssets` and `UsageBarsComponent` becomes one `MascotIcons.RESOURCE`.
- **Settings.** The accounts table has a color column, with its saved and pending values kept in maps next to the Terminal MCP ones. Its rules are in `AccountTableRules.kt`, and it is saved with OK or Apply.
- Decision: [ADR-024](adr/024-account-mascot-color.md).
- Update 2026-12-20: `ChatTabIconRefresher` also compares the agent id and session id of the open plugin chats every 500 ms, so an agent change in the new-chat composer recolors the tab.
