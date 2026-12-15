# ADR-010: The chat title follows the name given with `/rename`

**Status:** Accepted
**Date:** 2026-12-15
**Feature:** rename-not-reflected-in-chat-list
**Spec:** [Archived spec](../../specs/archived/rename-not-reflected-in-chat-list/plan.md)

## Context

A `/rename` typed in a chat made Claude Code answer `Session renamed to: …`, but the chat list in Air kept the old title, the first prompt. Seen on 2026-12-15 with chat `40ad46c5…`.

Claude Code saves the name as a `{"type":"custom-title","customTitle":"…","sessionId":"…"}` record in the transcript, written next to the end of the file and written again later in the conversation (an `agent-name` record goes with it and is not used). In that transcript the record was on line 669 of 675, in a file of 2.1 MB. The bridge never read it:

- `TranscriptIndex` titled each conversation with the first prompt, read from the first 400 lines (ADR-004), so it could not reach a record at the end of the file even if it had known the type.
- `Session.announceTitleOnce` sent one `session_info_update` with the title of the first prompt, and none for a resumed session. Nothing sent a title after that.

## Decision

- **List.** `TranscriptIndex.summaryOf` uses the last non-blank `custom-title` record as the title, read from the last `CUSTOM_TITLE_TAIL_BYTES` (64 KiB) of the file, with whitespace collapsed and a cut at `MAX_TITLE` (80) characters. Without such a record the title is the first prompt, as before. A transcript with only a custom title is listed. `list` and `summary` both use it, so the row of the origin agent of a chat that switched account (ADR-007, ADR-009) also shows the name.
- **Open chat.** At every `TurnEnd`, also of an autonomous turn, `Session.announceCustomTitle` reads `TranscriptIndex.customTitle(cwd, sessionId)` from the account in use and sends a `session_info_update` with it when it differs from the last title sent (`announcedTitle`), before the prompt completes. `announceTitleOnce` records the title it sent. A resumed session without a custom title still sends no title. A failure of the announcement is logged by class and never keeps the prompt from settling.
- **Reading the tail.** The file is opened with a byte channel, the last 64 KiB are decoded as UTF-8, the first (possibly cut) line is dropped when the window starts inside the file, and the lines are scanned from the end. Only lines that contain `custom-title` are parsed.

## Alternatives Considered

- **Read the whole file.** Passed over: `session/list` opens every transcript of the project folder on each call, so it would read all of them in full.
- **Keep reading the head of the file.** Passed over: the record is at the end, so a head read cannot find it.
- **Handle the `Session renamed to:` local command output.** Passed over: the transcript is the reliable source, it also covers a rename made in a terminal with the same account, and the stream-json output is not read for it.
- **Rename from Air's own UI.** Out of scope: it writes no `custom-title` record. If Air sends an ACP request for it, it deserves its own plan.

## Consequences

- A conversation renamed in a terminal with the same account shows the new name in the list too.
- `session/list` reads up to 64 KiB more per transcript and opens the transcripts without a custom title twice (tail, then head). There is no cache. If the list gets slow with hundreds of chats, cache the title per path by size and modification time.
- The title of the open chat is cut to 80 characters for a `/rename` and to 60 for the first prompt (`TITLE_CHARS`). Whether the open chat should use one limit is an open decision.
- A custom title that falls out of the 64 KiB window makes the row go back to the first prompt, silently.

## Non-Obvious Constraints

- The 64 KiB window comes from a measurement, not from a documented contract of Claude Code: in 15 real transcripts with a title, the last record was at most about 33 KB from the end, because Claude Code writes it again near the end as the conversation goes on. A future version that stops doing that would push an old name out of the window.
- The announcement at `TurnEnd` assumes Claude Code has saved the `custom-title` record when it emits the `result` of the turn. In the transcript seen, the record (line 669) came before the command output (line 675). If it ever comes later, the title shows up at the end of the next turn or in the next listing.
- Not verified in a running Air: whether a second `session_info_update` updates the chat, and whether the list row is read again from `session/list` or refreshed from the notification (steps in `docs/manual-test.md`, A2 steps 7 and 8).
