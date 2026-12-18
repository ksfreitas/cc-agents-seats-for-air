# ADR-019: The plugin writes env.CLAUDE_CODE_ENTRYPOINT in ~/.claude/settings.json

**Status:** Accepted
**Date:** 2026-12-18
**Feature:** claude-code-entrypoint-in-user-settings
**Spec:** [Archived spec](../../specs/archived/claude-code-entrypoint-in-user-settings/plan.md)

## Context

On 2026-12-18 the owner asked that the plugin add `CLAUDE_CODE_ENTRYPOINT` = `claude-vscode` to `~/.claude/settings.json` automatically, so that Claude Code identifies the IDE. The method comes from a third-party page, https://www.turboai.dev/docs/claude-code/env-vars/CLAUDE_CODE_ENTRYPOINT (updated 2026-12-17). The page says the variable is not in Anthropic's official reference, that Claude Code sets it automatically depending on the context, and that it can be fixed in the `env` block of that file. The page lists only `cli`, `vscode` and `sdk-py` as examples. `claude-vscode` is not among them; the owner chose the value.

Every account runs `claude` with `--settings ~/.claude/settings.json` when that file exists, the default account included (`ClaudeCommand.userSettingsArgs`). So the file's `env` block reaches the `claude` processes that the bridge starts, for every account, without touching the accounts' config directories.

## Decision

- **Only adds.** `IdeEntrypointSetting.ensure(file)` in the `shared` module adds `env.CLAUDE_CODE_ENTRYPOINT` when the key is missing. An existing key, with any value, wins and nothing is changed.
- **Runs the first time a project opens in each IDE session.** The startup activity calls it off the EDT, in its own `try`, so a failure never blocks the steps after it.
- **Creates the file when it is missing**, with only the `env` block, and creates `~/.claude` if needed.
- **Never damages the file.** Invalid JSON, a root that is not an object, or an `env` that is not an object leave the file untouched. The file is never renamed (`quarantine = false`). Only a log line reports the result.
- **Symbolic links.** The path is resolved and the real target is written, so a dotfiles link stays a link.
- **Atomic, locked write** through `JsonFiles`. The other keys keep their order. The file is reformatted with a 4-space indent.
- **No new user-visible text.** Nothing is added to the bundles.

## Alternatives Considered

- **Set the variable only in the environment of the `claude` process that the bridge starts**, as `ClaudeCommand` already does for `CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION`. Passed over at the owner's request. It would not touch a user file and would not affect the terminal.
- **Do nothing.** Passed over.
- **A Settings option to turn the feature off.** Left out of scope. It would need keys in both bundles under `src/main/resources/messages/`.

## Consequences

- The `claude` in the terminal also reads `~/.claude/settings.json`, so it is expected to identify itself as `claude-vscode` too (not yet verified in the IDE).
- The file is reformatted with a 4-space indent.
- A `settings.json.lock` file appears beside it in `~/.claude`.
- If the user deletes the key, the plugin puts it back the next time a project opens. To turn the value off, the user changes it; the plugin never overwrites an existing value.
- No automated test proves the effect. Only the manual check in the spec does: the `entrypoint` field in the transcripts of a new chat.
- The plugin can no longer say it never changes the user's settings file. `docs/architecture.md`, `docs/api.md` and AGENTS.md are updated in the same change to say so. The README does not mention it, by the owner's decision on 2026-12-18.

## Non-Obvious Constraints

- A chat that is already open picks up the value only when `claude` starts again. Transcripts already written keep their recorded entrypoint.
- If a new chat still records `sdk-cli`, `claude` does not apply the variable from `env` after setting its own entrypoint. The owner must decide the next step; the fallback in Alternatives Considered is not adopted without that decision.
- The variable is undocumented by Anthropic and may change in any Claude Code update.
