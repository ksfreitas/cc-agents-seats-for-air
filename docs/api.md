# API

Interfaces that Air, the IDE or other modules may depend on. Implementation details stay out.

## claude-chat-multi-account

### Bridge command line

```
java -Dfile.encoding=UTF-8 -jar cc-agents-seats-for-air-bridge.jar --profile <account id> [--locale <BCP 47 tag>] [--home <path>] [--legacy]
```

- `--profile` is required. `--locale` defaults to `en`. `--home` is for tests and defaults to `~/.cc-agents-seats-for-air`.
- `--legacy` is optional. The plugin adds it as the last argument of the legacy entries it writes while catalog mode is on: one per account that existed at the update, for 14 days from the first time the catalog mode is on after the update. It starts the bridge in legacy mode, described under Requests handled.
- stdout carries only ACP. Logs go to `<home>/logs/` and stderr.

### Entry in `~/.jetbrains/acp.json`

- Key: `Claude Code · <account name>`. Fields owned by the plugin: `command` (the java of the IDE runtime), `args` (the command line above) and `use_idea_mcp` (from `profiles.json` `useIdeMcp`).
- The plugin changes only the keys listed in `state.json` `acpKeys`, keeps every other key and field, writes atomically and keeps an `acp.json.bak` backup.
- While the catalog mode is Active, the plugin removes its own entries from this file, or replaces them with legacy entries (`--legacy`) that are still within their 14-day window, because Air reads those accounts from the local catalog instead. The entries are written again when the mode falls back or is switched off in Settings. Third-party keys are kept.

### Files in the data folder (`~/.cc-agents-seats-for-air/`)

- `profiles.json`: `version`, `claudePath` (`null` means locate `claude` automatically), `useIdeMcp` and `profiles`, a list of `{id, name, configDir, createdAt}`.
  - `id`: `^[a-z0-9-]{1,48}$`, never changes. The profile `default` always exists and cannot be removed.
  - `name`: trimmed, 1 to 40 characters, without `·`, unique ignoring case.
  - `configDir`: the account's config folder, `<data folder>/profiles/<id>/claude`, the default account included (ADR-011). An older file with `null` for the default account is migrated to that folder on load. A `null` on another profile is not migrated and means `~/.claude`. `~/.claude` is the legacy folder of the default account: its chats are listed and copied when opened, and the copy there is deleted with the chat.
- `state.json`: `acpKeys`, the `agent_servers` keys the plugin created.
  - `legacyAgents`: an object with `until` (ISO-8601 instant) and `profiles` (account ids). It is the 14-day window of the legacy `acp.json` agents, opened once by `LegacyAgentsPolicy`; deleting it and restarting the IDE opens it again.
- Files are written atomically under a `<file>.lock`, and fields the plugin does not know are kept.

### ACP v1 (the bridge is the agent)

- The protocol version in the `initialize` answer is always `1`.
- Capabilities: `loadSession` is true; prompts accept text and embedded context (no image or audio); MCP servers over `http` and `sse`; `sessionCapabilities` has `list` and `delete`. `resume` is not advertised, so Air reopens chats with `session/load`, which replays the saved conversation.
- Requests handled: `initialize`, `session/new`, `session/list`, `session/load`, `session/resume`, `session/delete`, `session/prompt`, `session/set_mode`, `session/set_model`, `session/set_config_option` and `_session/async_task/stop`. The notification `session/cancel` is also handled.
- Legacy mode (`--legacy`) handles only `initialize` (same capabilities), `authenticate`, `session/list` (always an empty list) and `session/delete` (which keeps the transcript), and ignores `session/cancel`. `session/new`, `session/load`, `session/resume` and `session/prompt` are refused with `-32600` and a localized message that points to the agent with the plugin icon. The plugin writes these legacy entries only during the 14-day window after the update, and removes them after it.
- Sent to Air: `session/update` (message and thought chunks, `tool_call`, `tool_call_update`, `plan`, `current_mode_update`, `config_option_update`), `session/request_permission` and `_auth/status_update`.
- Permission options: `allow_once`, `allow_always` and `reject_once`. Any other answer, a cancel or an error denies.
- Modes: `default`, `acceptEdits`, `auto`, `dontAsk`, `plan` and `bypassPermissions`.
- Config options, in this order after the mode: `model`, `effort`, `account`, `autocompact`, `fallbackModel`, `chrome`, `safeMode` and `maxBudget`.
- Errors use the JSON-RPC codes: `-32700` parse, `-32600` invalid request, `-32601` unknown method, `-32602` invalid params, `-32603` internal error.

## switch-chat-account

- Config option `account`: a `select` whose values are the profile ids of `profiles.json` (value = id, name = profile name). Its current value is the account in use, or the pending one when a switch is scheduled.
- `session/set_config_option` with `configId = "account"` only schedules the switch. It takes effect at the next prompt. An id that is not in `profiles.json` answers `INVALID_PARAMS` with "Unsupported value for account: <id>".
- `session-accounts.json` in the data folder: `{"version": 1, "sessions": {"<sessionId>": {"origin": "<profileId>", "account": "<profileId>", "copies": ["<profileId>"], "updatedAt": "<ISO-8601>"}}}`. `origin` is the account of the agent the chat belongs to, `account` the account in use and `copies` the accounts that received a copy of the transcript.
