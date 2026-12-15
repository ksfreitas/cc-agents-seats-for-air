# ADR-003: The bridge never restarts claude while background work runs

**Status:** Accepted
**Superseded in part by:** [ADR-011](011-default-account-own-config-folder.md) (the default account now has its own config folder; the "second chat row" constraint no longer applies to new chats).
**Date:** 2026-12-15
**Feature:** background-agent-killed-and-duplicate-chat
**Spec:** [Archived spec](../../specs/archived/background-agent-killed-and-duplicate-chat/plan.md)

## Context

A chat option (model, effort, mode, autocompact, account and so on) is passed to `claude` as a flag, so a change needs a new `claude` process (`--resume <same id>`). `Session.setOption` and `Session.setAccount` therefore ask for a restart, and `Session.stopRunnerIfRestartRequested` carries it out at the end of the turn.

Air sends its preferences with `session/set_config_option` while the first turn is already running (`applyPromptPreference … foregroundTurn=true`). In the chat of 2026-12-15 four options arrived that way. The turn then started a background agent and ended, and the pending restart stopped `claude` (exit 143) and settled the agent as `failed`. The next process found no completion record and wrote "Background agent … didn't finish before the previous session ended".

Only `releaseIfIdle` knew that stopping claude kills work that runs outside a turn (background tasks, autonomous turns). The three restart paths did not check it.

The same chat also showed the notice "The new setting applies after this reply." twice, glued together: it was sent once per `set_config_option` request, with no deduplication.

## Decision

- `Session.backgroundBusyLocked()` is true while an autonomous turn runs or the mapper has an active background task. It is read under `lock`.
- While it is true, no path stops the process: `stopRunnerIfRestartRequested`, `ensureProcess` (reuses the live process), and the "live process, no turn" branches of `setOption` and `setAccount`. Those two mark `restartRequested` and report the change as deferred. The restart happens at the first prompt after the work ends.
- `setOption` with the value already in use returns without touching `restartRequested` or the process.
- The deferred notice is sent once per turn: `Session.takeDeferredNotice()` is reset in `prompt()`, and `SessionManager.setOption` sends the text only when it returns true.

## Alternatives Considered

- **Restart the process as soon as the background work settles.** Passed over. It needs a new callback from the mapper and a start with no prompt, for no gain: the next prompt already restarts it.
- **Deduplicate the notice by option id.** Passed over. The text does not name the option, so one notice per turn is enough and simpler.
- **Hide the second chat row that Air creates for the default account** (see Non-Obvious Constraints) with Air's private internals, or give the default account its own config folder. Passed over for now: the first breaks with Air updates, and the second loses the sign-in, history and terminal sessions in `~/.claude`. Only a README note was added.

## Consequences

- Changing an option during or after a turn never kills a background agent or command. The change applies after that work ends, even if new prompts arrive meanwhile.
- A restart that waits on background work is not triggered when the work settles. It happens at the next prompt, or at idle release.
- `deferredNoticeSent` resets only in `prompt()`, so a change made while only background work runs shows the notice once until the next prompt.
- Choosing the current value is now a no-op, so a selector that re-sends its value does not restart `claude`.
- Not fixed, and out of scope: a `set_config_option` that arrives during preflight and applies to the current reply while the notice says "after this reply" (`Session.kt`, `ensureProcess`).
- No new dependencies and no new files.

## Non-Obvious Constraints

- **Air lists every chat of the default account twice.** Air's built-in Claude Code integration watches `~/.claude/projects/<cwd>/` and registers every new transcript as its own session (namespace `claude`, opened in a terminal), about 0.7 s after claude writes the first line. Checked by experiment on 2026-12-15 with `claude -p --session-id`: the registration happens with or without the `AIR_CLI_*` variables, and not with `--no-session-persistence`. The accounts with their own config folder are not affected.
- Opening that terminal copy starts a second live `claude` on the same transcript. The README warned against it until ADR-011. The duplicate is not caused by an error; the error only led the user to open it.
- The bridge never uses `--continue` or `--fork-session`, and never changes a chat's session id.
- The regression tests use a fake runner. The real check is manual: change an option while a background agent runs, and confirm there is no `claude exited code=143` in `~/.cc-agents-seats-for-air/logs/bridge-<profile>.log`.
