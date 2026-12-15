# ADR-012: `--resume` only when the transcript holds a conversation

**Status:** Accepted
**Date:** 2026-12-15
**Feature:** stop-before-first-reply-breaks-chat
**Spec:** [Archived spec](../../specs/archived/stop-before-first-reply-breaks-chat/plan.md)

## Context

The bridge starts one `claude` process per chat and chooses between `--session-id <id>` (first start) and `--resume <id>` (later starts) with `Session.claudeStarted`. That flag became true as soon as a process was launched, before it wrote anything.

Seen on 2026-12-15 in chat `9b641e9f…`: the user sent the first prompt of a new chat and pressed Stop 2 s later. The bridge killed `claude` with SIGTERM (exit 143) before it recorded `<id>.jsonl`. Every later prompt started `claude --resume <id>`, which answered `result/error_during_execution` with `startup_failure_reason: resume_target_not_found` and exited with code 1. `claudeStarted` stayed true, so the chat failed on every prompt until the IDE restarted.

Behaviour of `claude` 2.1.347, checked on 2026-12-15 in a temporary folder:

| Situation | Result |
|---|---|
| `--resume` of an id with no `.jsonl` | `resume_target_not_found`, exit 1 |
| `--resume` of a `.jsonl` with only a `{"type":"summary"}` line | `resume_target_not_found` |
| `--session-id` with an existing `.jsonl` | starts normally |
| `--session-id`, process killed right after `init` (about 0.2 s) | no `.jsonl` written |

## Decision

- `--resume` is used only when `claudeStarted` is true and `TranscriptIndex.hasConversation(id)` is true for the claude folder of the account in use. Otherwise `--session-id` is used again. `Session.ensureProcess` computes this outside the lock, because it reads the disk.
- `hasConversation(sessionId)` looks for `<claudeDir>/projects/*/<id>.jsonl` in every project folder, like `SessionManager.transcriptExists`, so it does not depend on `encodeCwd` matching the folder name that claude chose. It is true when a line has `"type":"user"` or `"type":"assistant"`.
- The read is lenient: an invalid UTF-8 byte is replaced, not thrown, and a file that cannot be read counts as "no conversation" for that file only, so another folder is still checked. Only the `type` field of each line is read; nothing is logged or returned.
- `claudeStarted`, `cancel()`, `onExit` and `applyPendingAccount` do not change.
- The test fake `FakeRunner` can record the prompt like the real `claude` (`TurnScript.records`). Tests that expect `--resume` after a turn use `recorded(...)`.

## Alternatives Considered

- **Set `claudeStarted` only on the `init` event.** Passed over: `claude` emits `init` about 0.2 s after it starts, before it writes anything, so a Stop right after `init` leaves the same state.
- **Check that the transcript file exists.** Passed over: `claude` also refuses a file with only metadata lines.
- **Reset `claudeStarted` in `cancel()` or `onExit`.** Passed over: it cannot tell a Stop before the prompt was recorded from a Stop after it, and the second case must resume.
- **Retry with `--session-id` when `--resume` fails.** Passed over: it needs the failure text of `claude` as a signal and spends a process start on every failure.

## Consequences

- A Stop before `claude` records the first prompt leaves a chat that starts a new conversation with the same id on the next prompt. A Stop after the prompt was recorded still resumes it.
- A process start now reads the disk once: one directory listing plus one file check per project folder, and the first lines of the transcript until the first `user` or `assistant` line. On 2026-12-15, in 82 project folders and 338 transcripts, that line was at index 26 at most. It runs when a process starts, not on every turn.
- If `hasConversation` gave a false negative for a real conversation, `claude` would start with `--session-id` on an id that already has a transcript. The lenient read and the scan of the whole file exist to avoid that.
- `docs/architecture.md` states the rule. ADR-003, ADR-004 and ADR-007 still say `--resume` is used after a cancel or a restart; read them with this ADR.

## Non-Obvious Constraints

- Not fixed here, found on the way: `SessionManager.transcriptExists` accepts a `.jsonl` with no conversation line on `session/load` and sets `resumed = true` (replay and title). `ensureProcess` already covers the process start, so the chat works, but the `resumed` flag can be true for such a file.
- Not fixed here: the `result` of a failed start carries `errors` and `startup_failure_reason`, but the bridge shows only the subtype (`turn.error`) and logs only the count of stderr lines. Showing them (with `BridgeLog.redact`) would have made this bug visible at once.
- Not checked against the real CLI: a truncated last transcript line after SIGTERM, and a flush delay at restart. No concrete path reaches either.
