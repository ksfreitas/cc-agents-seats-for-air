# ADR-001: The command probe gets the same shared settings as a chat session

**Status:** Accepted
**Superseded in part by:** [ADR-011](011-default-account-own-config-folder.md) (the default account now has its own config folder, so it gets CLAUDE_CONFIG_DIR and --settings like the other accounts).
**Date:** 2026-12-15
**Feature:** plugin-skills-missing-on-non-default-profiles
**Spec:** [Archived spec](../../specs/archived/plugin-skills-missing-on-non-default-profiles/plan.md)

## Context

Each account other than the default one runs claude with its own `CLAUDE_CONFIG_DIR` (`~/.cc-agents-seats-for-air/profiles/<id>/claude`). That folder has no `settings.json` of its own. A chat session gets the user's settings, including `enabledPlugins`, through `--settings ~/.claude/settings.json`.

The bridge builds the chat's `/` menu (`available_commands_update`) from a separate, short-lived claude process: the command probe, which sends the stream-json `initialize` request and makes no model call. The probe had its own argv and did not pass `--settings`. On those accounts it therefore loaded no plugins, and the menu lacked every plugin command and skill (for example `codeadvisor-dev:*`). The chat itself still had them, so a skill typed in full still ran.

Evidence collected on 2026-12-15 (claude 2.1.345):
- With the config folder of a non-default account, the `initialize` response listed 0 `codeadvisor-*` commands without `--settings` and 35 with it.
- Bridge logs showed `namespaced=34` for the default account and `namespaced=2` for `personal-3d5a`.

## Decision

- **One rule for both processes.** The `--settings` rule lives in one function, `ClaudeCommand.userSettingsArgs(configDir, userHome)`. It returns `--settings <userHome>/.claude/settings.json` when the account has its own config folder and the file is a regular file, and nothing otherwise.
- **Both processes call it.** `ClaudeCommand.build` (chat sessions) and `CommandProbe.probeArgs` (the probe) both use that function.
- **The probe gets `userHome`.** `CommandProbe.commands` gains a `userHome` parameter, which `SessionManager` fills with `paths.userHome`, the same value sessions use.
- **The probe's argv is testable.** `CommandProbe.probeArgs` is a pure function, so tests can check it.

## Alternatives Considered

The plan weighed only one other option: sending the command list again after a chat's **Account** selector switches accounts. It was deferred. Once the probe reads the shared settings, every account returns the same plugin commands, so the list built when the chat opened stays correct. No other alternative is recorded.

## Consequences

- **Plugin commands on every account.** Accounts other than the default one list the plugin commands and skills enabled in `~/.claude/settings.json` in the `/` menu, the same as the default account.
- **No API change outside the bridge.** `CommandProbe` is a bridge-internal `fun interface`, and test fakes take four parameters.
- **Single source for the rule.** A future change to how shared settings reach claude has one place to change.
- **No new dependencies and no new process calls.**

## Non-Obvious Constraints

- **Do not judge the menu from the chat.** The `/` menu comes from the probe, not from the chat process, so the two can disagree. When a command shows in one but not the other, compare their argv and environment first.
- **The default account takes no `--settings`.** It reads `~/.claude/settings.json` natively, so its `configDir` is `null` and the flag is never added.
- **No copy of `settings.json` per account.** Each account's folder deliberately has none (README, "Accounts and sharing"). Shared settings reach claude only through `--settings`.
- **A switch does not refresh the menu.** An account switch in an open chat does not run the probe again. The list stays the one from when the chat opened.
