# ADR-007: An open chat can move to another account by copying its transcript

**Status:** Accepted
**Superseded in part by:** [ADR-011](011-default-account-own-config-folder.md) (the default account's copy is kept after a switch, because its own folder is not watched by Air).
**Date:** 2026-12-15
**Feature:** switch-chat-account
**Spec:** [Archived spec](../../specs/archived/switch-chat-account/plan.md)

## Context

Each Air agent ("Claude Code · Personal", "Claude Code · Codebit") starts a bridge fixed to one account (`--profile <id>`), and each `Session` kept that account. Air does not let a session change its agent, so a chat that hits the limit of one subscription could not continue on the other.

## Decision

The change lives entirely in the bridge.

- **An `account` config option.** A `select` in the chat bar after Effort, with every account of `profiles.json` (value = profile id, name = profile name). The current value is the account in use, or the pending one when a switch is scheduled.
- **The switch is scheduled, like model and effort.** `session/set_config_option` with `configId = "account"` only schedules it. With a turn running it waits for the turn to end (the `restartRequested` mechanism of `Session.setOption`). Without a turn the live process is stopped at once. The chat gets a notice that the account changes from the next message.
- **The transcript is copied when the switch takes effect.** At the next prompt, before `claude` starts, the bridge checks the new account's login with the existing preflight, copies `<sessionId>.jsonl` and the `<sessionId>/` folder from the current account's `projects` folder to the new one (same project folder name), records the session to account link, and uses the new account. The copy is done here, not in `set_config_option`, because only now has the old process stopped and the transcript is complete.
- **Continuation.** `claude` starts with the new account's `CLAUDE_CONFIG_DIR` and `--resume <id>`. The account label, the login cache, usage recording and limit warnings move to the new account.
- **Persistence.** `~/.cc-agents-seats-for-air/session-accounts.json` records, per session, the origin account, the current account and the accounts that received a copy. After an IDE restart, `session/load` and `session/resume` under the original agent open the session on the current account, `session/list` of the original agent shows it with the title and date of the current account's transcript, `session/list` of other agents hides the copy, and `session/delete` removes the transcript from every account that holds it.
- **Failures.** A new account without login: the `profile.notConnected` message names the new account, no process starts, nothing is copied and the switch stays pending. A failed copy or a failed write of `session-accounts.json`: the switch is cancelled, the session stays on the current account and the chat gets `account.switchFailed` and a `config_option_update` with the current account. An unknown account: `INVALID_PARAMS` "Unsupported value for account: <id>".

## Alternatives Considered

- **Copy in `set_config_option`.** Rejected: the old process may still be writing, so the transcript would be incomplete.
- **Move instead of copy.** The copy that stays on the origin account was meant to keep the conversation row visible under the original agent in Air's list. The list does not need it ([ADR-009](009-account-switch-duplicate-chat-row.md)), so for the default account (`~/.claude`) the origin copy is now removed after the switch.
- **Touching anything else of the account.** Out of the question: no credential, `.claude.json`, Keychain item or token is read or copied. Only the two transcript paths are copied.

## Consequences

- The conversation stays listed under its original agent with that agent's name, and the origin account keeps a copy frozen at the moment of the switch, except the default account (`~/.claude`), whose copy is removed ([ADR-009](009-account-switch-duplicate-chat-row.md)). Switching back overwrites the old copy.
- `file-history/<id>/` (rewind checkpoints), `todos/` and `session-env/` are not copied, so a rewind to a checkpoint from before the switch may not work on the new account.
- The `_auth/status_update` label has no session id, so after a switch the agent's label shows the new account; another open chat of the same agent gets the right label again at its next `session/load`.
- If the current account of a session is removed in Settings, the load falls back to the agent's account (with the frozen copy of the origin, when it still exists: it does not for a chat that came from the default account) and the old record is ignored.
- A switch without a running turn used to stop the live process even with a background task or an autonomous turn active. [ADR-003](003-background-agent-killed-and-duplicate-chat.md) later made it wait.
- The accounts and project plugin do not change, because the bridge already reads `profiles.json` by itself.

## Non-Obvious Constraints

- The transcript bytes are copied with `Files.copy` and are never read or written to a log. Logs carry only session and profile ids.
- Symbolic links inside the transcript folder are neither followed nor copied, and every destination path must stay under `<target>/projects`.
- The new account's login is still its own (`claude auth login`). Only the official `claude` runs.
- `README.md` and `specs/claude-chat-multi-account/contracts.md` still describe the retired "Automatic" agent. A documentation chore of its own was suggested.
