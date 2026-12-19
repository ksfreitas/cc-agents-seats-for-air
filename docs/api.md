# API

Interfaces that Air, the IDE or other modules may depend on. Implementation details stay out.

## claude-chat-multi-account

### Bridge command line

```
java -Dfile.encoding=UTF-8 -jar cc-agents-seats-for-air-bridge.jar --profile <account id> [--locale <BCP 47 tag>] [--home <path>] [--legacy]
```

- `--profile` is required. `--locale` defaults to `en`. `--home` is for tests and defaults to `~/.cc-agents-seats-for-air`.
- `--legacy` is optional and transitional. The plugin no longer passes it. Air may still start an old legacy entry it read from `acp.json` before the plugin's cleanup on the first start after the update, so the bridge accepts the flag for one transition; it will be removed in a later version. It starts the bridge in legacy mode, described under Requests handled.
- stdout carries only ACP. Logs go to `<home>/logs/` and stderr.

### Entry in `~/.jetbrains/acp.json`

- Format written by plugin versions up to 0.1.30: key `Claude Code · <account name>`; fields `command` (the java of the IDE runtime), `args` (the command line above), `use_idea_mcp` (from `profiles.json` `useIdeMcp`) and `use_custom_mcp`.
- The plugin never writes accounts into this file, because Air reads them from the local catalog. At every sync it only removes the entries whose keys are listed in `state.json` `acpKeys`, writing atomically and keeping an `acp.json.bak` backup when it removes something. Third-party keys are kept, and with nothing recorded in `acpKeys` the file is not read.

### Files in the data folder (`~/.cc-agents-seats-for-air/`)

- `profiles.json`: `version`, `claudePath` (`null` means locate `claude` automatically), `promptSuggestions` and `profiles`, a list of `{id, name, configDir, createdAt, useTerminalMcp}`.
  - `id`: `^[a-z0-9-]{1,48}$`, never changes. The profile `default` always exists and cannot be removed.
  - `name`: trimmed, 1 to 40 characters, without `·`, unique ignoring case.
  - `configDir`: the account's config folder, `<data folder>/profiles/<id>/claude`, the default account included (ADR-011). An older file with `null` for the default account is migrated to that folder on load. A `null` on another profile is not migrated and means `~/.claude`. `~/.claude` is the legacy folder of the default account: its chats are listed and copied when opened, and the copy there is deleted with the chat.
  - `useTerminalMcp`: `true` or `false`, `true` when the key is missing or is not a boolean. `true` means that this account's chats also get the MCP servers of the terminal's user scope, which are stored in `~/.claude.json`. The bridge passes that file to `claude` as an MCP config, before its own generated file, and only for an account with a `configDir`. The bridge rereads `profiles.json` on every turn, so a change applies to the account's next `claude` start (a new chat, or a chat that restarts `claude`). The plugin never opens `~/.claude.json`. Example profile object:

    ```json
    {"id": "work-1a2b", "name": "Work", "configDir": "/Users/u/.cc-agents-seats-for-air/profiles/work-1a2b/claude", "createdAt": "2026-12-16T09:00:00Z", "useTerminalMcp": false}
    ```

  - `useIdeMcp` is no longer written or read. A file that still has it loads without error, and the key is left in the file untouched.
- `state.json`: `acpKeys`, the `agent_servers` keys the plugin created.
  - `legacyAgents` (the 14-day window of earlier versions) is no longer written, and it is removed on the next sync.
- Files are written atomically under a `<file>.lock`, and fields the plugin does not know are kept.

### ACP v1 (the bridge is the agent)

- The protocol version in the `initialize` answer is always `1`.
- Capabilities: `loadSession` is true; prompts accept text and embedded context (no image or audio); MCP servers over `http` and `sse`; `sessionCapabilities` has `list` and `delete`. `resume` is not advertised, so Air reopens chats with `session/load`, which replays the saved conversation.
- Requests handled: `initialize`, `session/new`, `session/list`, `session/load`, `session/resume`, `session/delete`, `session/prompt`, `session/set_mode`, `session/set_model`, `session/set_config_option` and `_session/async_task/stop`. The notification `session/cancel` is also handled.
- Legacy mode (`--legacy`) handles only `initialize` (same capabilities), `authenticate`, `session/list` (always an empty list) and `session/delete` (which keeps the transcript), and ignores `session/cancel`. `session/new`, `session/load`, `session/resume` and `session/prompt` are refused with `-32600` and a localized message that points to the agent with the plugin icon. The plugin no longer passes this flag.
- Sent to Air: `session/update` (message and thought chunks, `tool_call`, `tool_call_update`, `plan`, `current_mode_update`, `config_option_update`), `session/request_permission` and `_auth/status_update`.
- Permission options: `allow_once`, `allow_always` and `reject_once`. Any other answer, a cancel or an error denies.
- Modes: `default`, `acceptEdits`, `auto`, `dontAsk`, `plan` and `bypassPermissions`.
- Config options, in this order after the mode: `model`, `effort`, `account`, `autocompact`, `fallbackModel`, `chrome`, `safeMode` and `maxBudget`.
  - Initial values: with `session/new`, and with `session/load` or `session/resume` for a chat that is not open yet, `model`, `effort` and the mode start at the first valid value found in Claude Code's settings. The `currentValue` of each option is that resolved value.
  - Sources, highest priority first: the environment variables `ANTHROPIC_MODEL` (for `model`) and `CLAUDE_CODE_EFFORT_LEVEL` (for `effort`), which win over every file; `~/.claude/settings.json` (for an account with its own config folder, which is every account the plugin creates, the file the bridge also passes with `--settings`); `<project>/.claude/settings.local.json`; `<project>/.claude/settings.json`; and the account's own `settings.json` in its config folder. An account without its own config folder (only old `profiles.json` files have one) reads `~/.claude/settings.json` last, as its user settings. The first valid value of each key wins.
  - Keys: `model`, `effortLevel` and `permissions.defaultMode`. `"manual"` is read as `default`. Invalid or unreadable values are skipped, and reading these keys changes no file. The only entry the plugin writes to `~/.claude/settings.json` is `env.CLAUDE_CODE_ENTRYPOINT`, added at startup if it is missing (ADR-019). A project's `.claude/settings.json` or `.claude/settings.local.json` cannot start a chat in `bypassPermissions` or `auto` mode; such a value is ignored, so a cloned repository cannot turn off the permission prompts, and only `~/.claude/settings.json` or the account's own `settings.json` can set those modes.
  - A model id outside the fixed list, such as `claude-opus-5-5` or `opus[1m]`, is added to the `model` options as its own value while it is the chat's model, with `name` set to the id.
  - A value found this way is passed explicitly to `claude` (`--model`, `--effort`, `--permission-mode`), so the chat keeps it when the files change later; new chats pick up the change. Choosing the account default for `model` or the default for `effort` still lets claude decide. Managed settings and the `env` block of the settings files are not read. Switching the chat's account does not recompute the values.
- Errors use the JSON-RPC codes: `-32700` parse, `-32600` invalid request, `-32601` unknown method, `-32602` invalid params, `-32603` internal error.

## switch-chat-account

- Config option `account`: a `select` whose values are the profile ids of `profiles.json` (value = id, name = profile name). Its current value is the account in use, or the pending one when a switch is scheduled.
- `session/set_config_option` with `configId = "account"` only schedules the switch. It takes effect at the next prompt. An id that is not in `profiles.json` answers `INVALID_PARAMS` with "Unsupported value for account: <id>".
- `session-accounts.json` in the data folder: `{"version": 1, "sessions": {"<sessionId>": {"origin": "<profileId>", "account": "<profileId>", "copies": ["<profileId>"], "pending": "<profileId>", "updatedAt": "<ISO-8601>"}}}`. `origin` is the account of the agent the chat belongs to, `account` the account in use and `copies` the accounts that received a copy of the transcript. `pending`, when present, is the account scheduled for the next prompt. The bridge writes it when an account is scheduled and removes it when the switch is applied, cancelled or switched back, or when on load it names a removed profile or the account in use. The bridge schedules it again when the chat is loaded. The IDE plugin reads this file (read-only) for the usage widget.

## prompt-suggestions

### Bridge flag and environment

With the option on, the bridge starts `claude` with the flag `--prompt-suggestions` and the environment variable `CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=1`, but only when the detected `claude` version is at least 2.1.287, the oldest version known to accept the flag. For an older or unknown version both are skipped and the bridge logs one line. The option is `promptSuggestions` in `profiles.json`, off by default. It applies to the next `claude` process: a new chat, or a chat after it restarts `claude`. A setting or account change during a turn restarts `claude`, and that turn's suggestion is lost.

### Stream message from claude

```json
{"type":"prompt_suggestion","suggestion":"…","uuid":"…","session_id":"…"}
```

- Observed on 2026-12-16, not guaranteed: claude sent at most one per turn, after the `result` line, about 1–2 s later; on 2026-12-19, on Windows, 0.6–6.2 s later.
- Observed on 2026-12-16, not guaranteed: claude sent none after a conversation with one reply, in plan mode, with a cold cache, or when the model answered `(silence)`. Claude Code may change these. Each suggestion is an extra model request.
- The bridge does not keep `session/prompt` open for this message: the reply ends at the `result`. The bridge keeps reading `claude`'s output in the background and accepts the message only within 30 s after the `result`, with no new turn running and the option still on; a later one is dropped. An accepted suggestion is written to the file below. It is dropped when it arrives after the window, during a new turn (the user's next message, or a turn `claude` starts by itself), or after the option is turned off.

### Suggestion file

`<data folder>/run/suggestions/<sessionId>.json`, with this content:

```json
{"sessionId":"<sessionId>","text":"<text>","createdAt":<epoch milliseconds>}
```

- The bridge writes the file only for an accepted suggestion, as described above. It writes the file with owner-only permissions on POSIX, and removes it as soon as a new prompt or autonomous turn starts.
- While the option is on, the plugin polls the folder every 300 ms (it uses no file watch service). It claims each file with an atomic rename, reads it and deletes it. It accepts only a file whose `sessionId` is a UUID and whose `createdAt` is within 10 s of now, in either direction; any other file is dropped. Otherwise it fills the input of the Air chat tab whose ACP session id is `sessionId`, with the text selected, unless the input already holds any text, even a space; that text is kept. It never takes focus. A tab born in Air's new-chat screen has no session id until Air resolves it, so the plugin then reads that id from Air's session catalog (`SessionDiscoveryState`) by the tab's local session identity, through public members only, on a pooled thread, and fills the input on the EDT; if the catalog cannot be read, one warning is logged and nothing is filled, and a tab with its own session id is never looked up there.
- If an Air class or method is missing, or the input is not found, the plugin logs one warning and fills nothing. It uses `setText` on the input's `EditorTextField` only when Air's `applyPromptText` method reports failure.
- The plugin skips the terminal (TUI) view and chats that are not open in an editor tab.

### profiles.json

`promptSuggestions` is a top-level field of `profiles.json`: `true` or `false`, `false` by default. It is global, not per account.

## share-user-mcp-servers

- **Profile key.** `useTerminalMcp` in `profiles.json` (see "Files in the data folder"): `true` by default, per account.
- **Command line of `claude`.** For an account with a `configDir` and `useTerminalMcp` on, the bridge runs `claude … --mcp-config <user home>/.claude.json <run folder>/<session>-mcp.json --permission-prompt-tool mcp__cc-agents-seats-for-air__approve`. Both paths are absolute. The generated file comes last, so on a clash of server names its server wins. Without the value, the file or a `configDir`, the first path is left out.
- **Failure handling.** A `claude` that refuses that file exits 1 before any output. The bridge then restarts the same turn once without it and remembers the rejection until the file's size or mtime changes. The plugin and the bridge never open `~/.claude.json`.

## profile-icon-color

### profiles.json

Field `iconColor` of each object in `profiles`:

| Field | Type | Rule |
|---|---|---|
| `iconColor` | string | One of `orange`, `blue`, `green`, `purple`, `rose`, `gray`. Missing, null, non-string or unknown values read as `orange`; the file is not rewritten just to add it. |

- Default: `orange`. A new account gets the first key that no other account uses, or `orange` when all six are taken. Two accounts may share a key.
- Unknown fields are kept as they are, and plugin 0.1.42 and older ignore `iconColor`. Example profile object:

    ```json
    {"id": "codebit-3fa1", "name": "Codebit", "configDir": "~/.cc-agents-seats-for-air/profiles/codebit-3fa1/claude", "createdAt": "2026-12-14T09:00:00Z", "useTerminalMcp": true, "iconColor": "blue"}
    ```

Palette keys and the hex each one is drawn with:

| Key | Hex |
|---|---|
| `orange` | `#D4704F` |
| `blue` | `#2F80ED` |
| `green` | `#2B8C1A` |
| `purple` | `#B852A8` |
| `rose` | `#D63E6E` |
| `gray` | `#8C8C8C` |

### Local catalog icon routes

Served on 127.0.0.1 by the local catalog server:

- `GET /cc-agents-seats/<version>/icon.svg` returns the orange mascot. `GET /cc-agents-seats/<version>/icon-<key>.svg` returns the mascot with its single fill set to the key's hex. Both answer `200` with `Content-Type: image/svg+xml`.
- `<version>` matches `[0-9A-Za-z][0-9A-Za-z._+-]*`, so any version segment works, including `<pluginVersion>+<key>`.
- An unknown key answers `404`, and so does a request before any icon is published. A method other than GET answers `405`.
- Every variant passes the SVG checks of the server: root `svg`, `xmlns`, `viewBox`, and no comment, script, `onload` or DOCTYPE.

### Catalog entry

Entries of `agents[]` in `registry-<hash>.json`, by account color:

| Account color | `version` | `icon` |
|---|---|---|
| `orange` | `<pluginVersion>` (unchanged) | `http://127.0.0.1:<port>/cc-agents-seats/<pluginVersion>/icon.svg` (unchanged) |
| other `<key>` | `<pluginVersion>+<key>` | `http://127.0.0.1:<port>/cc-agents-seats/<pluginVersion>+<key>/icon-<key>.svg` |

- `distribution.binary.<platform>.archive` keeps the plugin-version URL.
- An all-orange account list produces the same bytes, and so the same file name, as plugin 0.1.42.
- Air compares versions without the part after the first `+`, so the suffix does not count as a new release. This was checked by static analysis of Air's jars on 2026-12-19; it is not yet seen in a running Air.
