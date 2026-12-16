# ADR-017: The chat toolbar starts from Claude Code's settings; prompt suggestions are deferred

**Status:** Accepted (item 3); item 4 deferred
**Date:** 2026-12-16
**Feature:** settings-defaults-and-prompt-suggestions
**Spec:** [Archived spec](../../specs/archived/settings-defaults-and-prompt-suggestions/plan.md)

## Context

The Air toolbar of a chat opened at the generic placeholders **Account default** (model), **Default** (effort) and **Ask before actions** (mode), and the bridge did not know what `claude` would really use. On top of that, the bridge always passed `--permission-mode default` on a new chat, which overrode the user's `permissions.defaultMode`. The owner asked whether the toolbar could read the settings and show the real values already selected (item 3).

The owner also asked for Claude Code's next-prompt suggestion in Air (item 4): an option, off by default, that prints the suggestion after the reply and fills Air's chat input by reflection, selecting the whole text. `claude` 2.1.347 accepts `--prompt-suggestions` and, in print mode with stream-json, should emit a `prompt_suggestion` message after each turn.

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

**Item 4, deferred.** It is blocked on step 1 of the plan. In five runs on 2026-12-16 `claude` 2.1.347 emitted no `prompt_suggestion`, although it accepted the flag. The runs covered:

- the flag alone;
- `CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=1`;
- `initialize` with `promptSuggestions: true`;
- `--settings '{"promptSuggestionEnabled":true}'`;
- haiku and sonnet, over two turns.

The owner did not answer whether to build it blind, so the plan's default applies: wait. The design stays in the archived plan:

- an option in `profiles.json`, off by default;
- `--prompt-suggestions` and `MapperOutput.PromptSuggestion`;
- a wait of up to 5 s after the `result`, and the suggestion printed after a separator;
- the file `run/suggestions/<sessionId>.json`, watched by the plugin;
- `AirPromptInput`, filling the input with public Air methods only (`AgentThreadViewVirtualFile.getAgentSessionId`, then `ThreadGuiThreadScreen.applyPromptText`), selecting all the text, and never overwriting a draft.

## Alternatives Considered

- **Showing the effective value only in the label**, for example "Default (Opus)", and keeping `default` selected. Rejected: the owner asked for the value to be selected.
- **Reading the model from the `init` message of `claude`.** It is known only after the first prompt starts a process, too late for the toolbar of a new chat.
- **Accepting every mode from project files**, as `claude` would read them. Rejected after the review: the explicit flag would make a repository's `bypassPermissions` certain.
- **Item 4 by clipboard or notification instead of reflection.** Offered first; the owner chose reflection and accepted the risk of it breaking when Air changes. That exception to AGENTS.md is not in effect yet, because nothing of item 4 was built.

## Consequences

- New chats show and use the settings' model, effort and mode. A chat keeps them, and switching its account does not recompute them.
- Managed settings and the `env` block inside settings files are not read; a value set only there is not pre-selected.
- The custom model value disappears from the list after the user picks another model in that chat.

## Non-Obvious Constraints

- `claude` 2.1.347 no longer lists `default` among the `--permission-mode` choices (it is now `manual`), but still accepts it. The bridge keeps passing `default`; a future CLI may reject it.
- Prompt suggestions seem to depend on something outside the CLI flags, maybe a server-side gate. `~/.claude.json` has a `promptSuggestionUnusedStreak` counter, but the plugin's account folders do not, and they did not get suggestions either.
