# ADR-017: The chat toolbar starts from Claude Code's settings; prompt suggestions fill Air's input

**Status:** Accepted
**Date:** 2026-12-16
**Feature:** settings-defaults-and-prompt-suggestions
**Spec:** [Archived spec](../../specs/archived/settings-defaults-and-prompt-suggestions/plan.md)

## Context

The Air toolbar of a chat opened at the generic placeholders **Account default** (model), **Default** (effort) and **Ask before actions** (mode), and the bridge did not know what `claude` would really use. On top of that, the bridge always passed `--permission-mode default` on a new chat, which overrode the user's `permissions.defaultMode`. The owner asked whether the toolbar could read the settings and show the real values already selected (item 3).

The owner also asked for Claude Code's next-prompt suggestion in Air (item 4): an option, off by default, that fills Air's chat input with the suggestion after the reply, by reflection, selecting the whole text. `claude` 2.1.347 accepts `--prompt-suggestions` and, in print mode with stream-json, should emit a `prompt_suggestion` message after each turn.

## Decision

**Item 3, implemented in the bridge:**

- `ClaudeSettingsDefaults.resolve(cwd, configDir, userHome, env)` (package `bridge.session`) finds the model, effort and permission mode with the priority Claude Code uses, highest first:
  1. `ANTHROPIC_MODEL` and `CLAUDE_CODE_EFFORT_LEVEL`, for model and effort only;
  2. `~/.claude/settings.json`, when the account has its own config folder: the bridge passes that file with `--settings`, which outranks project files;
  3. `<cwd>/.claude/settings.local.json`;
  4. `<cwd>/.claude/settings.json`;
  5. the account's `settings.json`.

  The first valid value of each key (`model`, `effortLevel`, `permissions.defaultMode`) wins, and `manual` means `default`.
- `SessionManager.settingsDefaults` applies the result in `createSession` (`session/new`, and `session/load` or `session/resume` of a chat not yet open) through `Session(initialDefaults = ...)`. It never fails: any error gives the built-in defaults, so a chat always opens.
- A value that is pre-selected is passed explicitly (`--model`, `--effort`, `--permission-mode`), so the chat keeps it when the files change later. **Account default**/**Default** still let `claude` decide.
- A model outside the fixed aliases is accepted when `ClaudeCommand.isCustomModelId` matches. The pattern is `^[A-Za-z0-9][A-Za-z0-9._:\[\]-]{0,79}$`: the first character is alphanumeric, so it can never be read as a flag. `ModeOptions` lists it as an extra value, with the id as its name, while it is the chat's model.
- `BridgeEnvironment.variable(name)` is the only environment read, so tests never see the machine's variables.

**Rules from the code review:**

- **Project files and permission modes.** A project's settings files may choose only `default`, `acceptEdits`, `plan` or `dontAsk`. `bypassPermissions` and `auto` from them are ignored, so a cloned repository cannot turn off permission prompts; only user-owned files can set those modes.
- **Symbolic links.** Project files that are symbolic links are never read, so a repository cannot point the bridge at a credentials file.
- **Robust reading.** Files over 1 MiB are skipped, a deeply nested JSON (`StackOverflowError`) counts as corrupt, and a UTF-8 BOM is dropped before parsing.

**Item 4, implemented.** On 2026-12-16, five tries with one-reply conversations got no suggestion. A three-turn run that day (CLI 2.1.347, `--prompt-suggestions` with `CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=1`, stdin kept open) got none after the first reply, and one after the second and the third, each a `{"type":"prompt_suggestion","suggestion":"…","uuid":"…","session_id":"…","written_at":"…"}` message right after the `result`. The message had the format documented for `SDKPromptSuggestionMessage`. The flow:

- an option `promptSuggestions` in `profiles.json`, off by default and global for all accounts. With it on and the detected claude version at least 2.1.287, the bridge starts claude with `--prompt-suggestions` and `CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=1`, from the next claude process. For an older or unknown version both are skipped and the bridge logs one line;
- the bridge does not keep `session/prompt` open for the suggestion, so the reply ends at claude's `result`. The bridge keeps reading claude's output in the background and accepts the `prompt_suggestion` message only within 5 s after the `result` (superseded, see Update 2026-12-19), with no new turn running and the option still on; a later one is dropped. The accepted suggestion is written to the file below with owner-only permissions on POSIX, and the file is removed as soon as a new prompt or autonomous turn starts (the user's next message, or one claude starts by itself). A setting or account change during a turn restarts claude, and that turn's suggestion is lost. The first version waited up to 5 s after the result to print the suggestion, which held Air's queue, so the owner chose background delivery instead;
- `SuggestionOutbox` writes `run/suggestions/<sessionId>.json` (`sessionId`, `text`, `createdAt`) for each accepted, non-stale suggestion;
- `PromptSuggestionWatcher` in the plugin polls that folder every 300 ms while the option is on (no WatchService). It claims each file with an atomic rename, reads it, deletes it, accepts only a file whose sessionId is a UUID and whose `createdAt` is within 10 s of now in either direction, and hands the text to the Air chat tab with the same ACP session id. `PromptSuggestionFile` holds the file format;
- `AirPromptInput` fills that tab's input, selects all the text, never takes focus, keeps any text already in the input (even a space), and skips the terminal (TUI) view and chats not open in an editor tab. It uses reflection on Air's internals, with public members only and no `setAccessible`. The chat is matched by `AgentThreadViewVirtualFile.getAgentSessionId().getValue()` on Air 263.8311.230, or by `getThreadIdentity()` containing the id on 263.8311.190. The text is then set by `ThreadGuiThreadScreen.applyPromptText(AgentPromptSubmittedText(text, AgentPromptTextMode.REPLACE))`. `setText` on the input's `EditorTextField` is used only when `applyPromptText` returns false. When an Air class or method is missing, or the input is not found, the plugin logs one warning and fills nothing. The owner decided this exception to AGENTS.md on 2026-12-16. It is confined to `air/AirPromptInput.kt`. ArchitectureRulesTest enforces that `com.intellij.air.` appears only there, and that `setAccessible`, `trySetAccessible`, `isAccessible = true`, `sun.misc.Unsafe` and the `getDeclaredMethod`/`getDeclaredField`/`getDeclaredConstructor` lookups are absent, which keeps the reflection on public members.

## Alternatives Considered

- **Showing the effective value only in the label**, for example "Default (Opus)", and keeping `default` selected. Rejected: the owner asked for the value to be selected.
- **Reading the model from the `init` message of `claude`.** It is known only after the first prompt starts a process, too late for the toolbar of a new chat.
- **Accepting every mode from project files**, as `claude` would read them. Rejected after the review: the explicit flag would make a repository's `bypassPermissions` certain.
- **Item 4 by clipboard or notification instead of reflection.** Offered first; the owner chose reflection and accepted the risk of it breaking when Air changes. Reflection is now in effect, confined to `air/AirPromptInput.kt`, under the exception to AGENTS.md decided on 2026-12-16.

## Consequences

- New chats show and use the settings' model, effort and mode. A chat keeps them, and switching its account does not recompute them.
- Managed settings and the `env` block inside settings files are not read; a value set only there is not pre-selected.
- The custom model value disappears from the list after the user picks another model in that chat.

## Non-Obvious Constraints

- `claude` 2.1.347 no longer lists `default` among the `--permission-mode` choices (it is now `manual`), but still accepts it. The bridge keeps passing `default`; a future CLI may reject it.
- Observed on 2026-12-16, not guaranteed: claude gave no suggestion after a conversation with one reply, and the skip conditions noted that day were plan mode, a cold cache and the model answering "(silence)". Claude Code may change these. Each suggestion is an extra model request, so it costs a little usage even when the user ignores it.

## Update 2026-12-19

- The bridge accepts a `prompt_suggestion` message within 30 s after the `result`, not 5 s. On 2026-12-19, on Windows, claude sent one 6.2 s after the `result`, which the 5 s window dropped (issue #2). The other conditions are unchanged.
- A tab born in Air's new-chat screen has no session id until Air resolves it. Since 2026-12-19 (issue #2), `AirPromptInput.fill` reads that id from Air's session catalog (`SessionDiscoveryState`) by the tab's local session identity, through public members only, on a pooled thread, and fills the input on the EDT. If the catalog cannot be read, one warning is logged and the suggestion is not filled. A tab with its own session id is never looked up in the catalog.
- Bug write-up: [specs/archived/prompt-suggestions-new-chat-and-window](../../specs/archived/prompt-suggestions-new-chat-and-window/plan.md).
