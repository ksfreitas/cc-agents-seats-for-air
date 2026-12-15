# ADR-009: A switch away from the default account removes its transcript from `~/.claude`

**Status:** Accepted
**Superseded in part by:** [ADR-011](011-default-account-own-config-folder.md) (the default account has its own config folder; the cleanup applies only to an account whose configDir is set by hand to ~/.claude).
**Date:** 2026-12-15
**Feature:** account-switch-duplicate-chat-row
**Spec:** [Archived spec](../../specs/archived/account-switch-duplicate-chat-row/plan.md)

## Context

[ADR-007](007-switch-chat-account.md) copies a chat's transcript to the new account and keeps the original on the origin account. When the origin is the default account (`~/.claude`), Air's built-in Claude Code integration watches `~/.claude/projects/<cwd>/` and registers every transcript there as its own session ([ADR-003](003-background-agent-killed-and-duplicate-chat.md), Non-Obvious Constraints). After a switch the original stops being written, so Air kept a second row of the chat, frozen at the moment of the switch, beside the live one. Opening it resumed an old version of the conversation in a terminal.

Seen on 2026-12-15 with chat `40ad46c5…`: a switch from the default account to another account, answered by one "now" row and one "2m" row with the same title. The bridge's own `session/list` did not duplicate: the origin agent listed the chat once and the target agent hid it.

The original was not needed for the list. `SessionManager.listSessions` builds the origin agent's row from `session-accounts.json` and the current account's transcript.

## Decision

- After an applied switch whose copy wrote at least one entry (`copied > 0`), `Session.removeWatchedOrigin` deletes `<sessionId>.jsonl` and the `<sessionId>/` folder from every project folder under the old account's `projects` folder, but only when that account uses `~/.claude` (`paths.defaultClaudeDir`).
- The routine is `TranscriptTransfer.delete(configDir, sessionId, keepSharedWith)`, moved out of `SessionManager.deleteTranscript`, which now calls it too. It reads no bytes, follows no symbolic link and skips a `<sessionId>` folder whose real path is outside `projects`. It does not throw on I/O: it returns `Deleted(removed, outsideSkipped, failure)`, so `session/delete` keeps its partial count and its logs.
- A project folder that the target account shares with `~/.claude` through a link (`Files.isSameFile`) is left alone, because there the copy is the origin file itself. `TranscriptTransfer.copy` writes nothing for such a folder (copying a folder onto itself would delete it) but counts its entries as copied, so the chat is still resumed on the new account.
- A cleanup failure never cancels the switch, which is already recorded. Only the exception class is logged (`account switch origin cleanup failed`).
- The next start waits (up to 10 s) for a runner that `setAccount` detached and is still stopping (`Session.stopping`), so the transcript is complete before it is copied and the origin removed.
- Accounts with their own configuration folder keep their copy, as in ADR-007.

## Alternatives Considered

- **Hide the row in Air.** Passed over: it needs Air's private internals (ADR-003 rejected it).
- **Move instead of copy for every account.** Passed over: it would change accounts that Air does not watch, for no gain.
- **Delete the origin in `session/set_config_option`.** Passed over for the reason in ADR-007: the old process may still be writing.

## Consequences

- Before ADR-011: ADR-007's "the origin account keeps a copy frozen at the moment of the switch" holds only for accounts with their own folder. A chat that left the default account exists only in its current account (and in older copies).
- Before ADR-011: if the current account is removed in Settings, a chat that came from the default account has no copy to fall back to, so `session/load` starts a new conversation with the same id. Removing an account with its data deletes its chats.
- Before [ADR-011](011-default-account-own-config-folder.md), going back to the default account copied the transcript into `~/.claude` again, and Air listed it again. Since ADR-011 the default account has its own folder, so a switch to it no longer writes to `~/.claude`.
- `session/delete` on a failed cleanup keeps the partial count; only the log text on failure changed.
- Verified on 2026-12-15: Air dropped the native row 0.6 s after the origin was removed (`docs/manual-test.md`, A13).
- After [ADR-011](011-default-account-own-config-folder.md), this cleanup applies only to an account whose `configDir` points to `~/.claude` by hand.

## Non-Obvious Constraints

- Not fixed here, found on the way: `Session.applyPendingAccount` says an unapplied copy ("account switch skipped") is harmless because listings read recorded associations only. `listSessions` also lists the account's own files, so such an unrecorded copy shows as a normal row of the target account and is not removed by `session/delete` from the origin. It deserves its own bug.
- On Windows a junction nested inside `<sessionId>/` may be walked by `deleteTree`. The code is shared with `session/delete` and `copy`, and was not tested there.
