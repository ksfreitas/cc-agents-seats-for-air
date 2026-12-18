# Bug: `/rename` in the chat does not change the conversation title in the Air list

## Bug Description

Observed on 2026-12-15, at 13:52, in the chat `40ad46c5-d26a-4d51-93fe-c52d398b3f5c` of the project `~/GitHub/cc-agents-seats-for-air`. The chat belongs to the source agent **Claude Code · Codebit** and today uses the account **Personal** (`personal-3d5a`). The user typed `/rename Skill to propose conversation titles in Air` and the chat replied `Session renamed to: Skill to propose conversation titles in Air`.

- **Current:** the Air chat list keeps showing the old title (the first prompt, "Can you rename the conversations of the projects…"), both right away and after reopening the list.
- **Expected:** after `/rename`, the conversation's row shows the new title in the Air list. This holds right away, for the open chat, and in every later listing, including for conversations renamed in a terminal with the same account.

## Problem Statement

Claude Code writes the new name to the transcript, but the bridge never reads that record and only sends a title to Air once.

1. **`session/list` ignores the custom title.** `TranscriptIndex.titleOf` (`bridge/.../claude/TranscriptIndex.kt:135-149`) only considers `"type":"user"` lines among the first `MAX_TITLE_LINES = 400` lines and returns the first prompt. The `{"type":"custom-title","customTitle":"…","sessionId":"…"}` record that `/rename` writes is not read (there is no occurrence of `custom-title` or `customTitle` in `bridge/src`). Also, the record sits at the end of the file: in the affected transcript it is on line 669 of 675, in a 2.1 MB file.
2. **The open chat does not get the new title.** `Session.announceTitleOnce` (`bridge/.../session/Session.kt:906-919`) sends a single `session_info_update` with the first prompt's title, and none in resumed sessions (`titlePending = !resumed`, `Session.kt:210`). After that, nothing sends another `session_info_update`.

## Solution Statement

The custom title that Claude Code writes to the transcript becomes the source of the title when it exists. The first prompt remains as the fallback.

1. **`TranscriptIndex`:** new read of the last `custom-title` in the last `CUSTOM_TITLE_TAIL_BYTES = 64 * 1024` bytes of the file. `summaryOf` uses that title, with the spaces collapsed and cut at `MAX_TITLE`, and falls back to the first prompt's title when there is none. This fixes `list` and `summary` at once, so also the row of the source agent of a chat that switched accounts (`SessionManager.listSessions`, `SessionManager.kt:124-128`). It also gains the public function `customTitle(cwd, sessionId): String?`.
2. **`Session`:** on every `TurnEnd`, the bridge reads `customTitle` from the transcript of the account in use. If the title changed since the last one sent, it sends a `session_info_update` with it, before completing the prompt. `announceTitleOnce` now records the title it sent, for comparison.

Reading only the end of the file is enough and keeps the listing cost low: Claude Code rewrites the `custom-title` record at the end of the transcript as the conversation goes on. Measured on 15 real transcripts with a title, the last record was at most ~33 KB from the end, below the 64 KB window.

## Steps to Reproduce

1. Open in Air a chat of any plugin agent in the project `cc-agents-seats-for-air` and send a prompt (for example `oi`). The row appears in the list with the title `oi`.
2. In the same chat, send `/rename Novo título de teste`. The chat replies `Session renamed to: Novo título de teste`.
3. Check the transcript: `grep -n '"custom-title"' <pasta da conta>/projects/-Users-cassio-GitHub-cc-agents-seats-for-air/<id>.jsonl` shows `"customTitle":"Novo título de teste"`.
4. Look at the Air chat list. The row still has the title `oi`. Close and reopen the list, or restart the IDE: the title is still `oi`.

Unit test version, which fails before the fix: a transcript with a `hello` prompt followed by a line `{"type":"custom-title","customTitle":"Renamed"}` is listed by `TranscriptIndex.list` with the title `hello` instead of `Renamed`.

## Root Cause Analysis

- The list title was designed as "the first prompt, read at the start of the file" (KDoc of `TranscriptIndex`, `TranscriptIndex.kt:19-24`, and README, "Chat list, history and delete"). The Claude Code transcript format has its own record for the conversation name, `custom-title`, written by `/rename` and read by Claude Code's own resume picker. The bridge never considered it.
- This record is written at the end of the file and rewritten at the end as the conversation goes on. Reading only the first 400 lines would not reach it even if the type were recognized.
- In the active chat, the title is only announced to Air on the first prompt (`announceTitleOnce`). No path reacts to a name change during the session. `StreamJsonMapper` also does not handle the output of the local command (`system`/`local_command`), and does not need to: the transcript is the reliable source of the name.

## Relevant Files

- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/TranscriptIndex.kt`: `summaryOf` (115-128) and `titleOf` (135-149) define the list title. This is where the read of the end of the file, the preference for `custom-title` and the new `customTitle(cwd, sessionId)` go.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/Session.kt`: `announceTitleOnce` (906-919), the handling of `MapperOutput.TurnEnd` (815-824), `currentProfile()` (1065) and `claudeDirOf(profile, paths)`, already used at 617 and 677. This is where the title resend after each turn goes.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManager.kt`: `listSessions` (116-130). Does not change: it inherits the fix through `TranscriptIndex.summary`/`list`. It is listed for verification.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/TranscriptIndexTest.kt`: title tests (89-205) and helper `writeTranscript` (64). Receives the list regression tests.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManagerTest.kt`: `session_info_update` tests (698-732) and `listSessions` (590, 1174). Receives the resend tests.
- `README.md`: lines 87 (EN) and 264 (PT) say the title is the first prompt.
- `docs/manual-test.md`: line 166, same criterion. Receives the manual test step for `/rename`.

## Step by Step Tasks

### [x] 1. Read the custom title in `TranscriptIndex`

In `TranscriptIndex.kt`:

- In the `companion object`, add `const val CUSTOM_TITLE_TAIL_BYTES = 64 * 1024`, with KDoc in English: bytes read from the end of the transcript to find the last `custom-title` record. Claude Code rewrites this record at the end of the file.
- New private function `customTitleOf(file: Path): String?`:
  - Open with `Files.newByteChannel(file)`, position at `max(0, size - CUSTOM_TITLE_TAIL_BYTES)`, read to the end and decode as UTF-8. When the position is greater than 0, discard the fragment up to the first `\n`, because it is a cut-off line.
  - Walk the lines **from back to front**. Only parse the lines that contain `"custom-title"` (cheap filter). Use the existing JSON parse (the same `parse`/`stringField` used by `userTextsOf`), require `type == "custom-title"` and return the first non-empty `customTitle` after `trim`.
  - Null when there is none.
- `summaryOf`: `val title = customTitleOf(file)?.let { cut(WHITESPACE.replace(it, " ").trim()) } ?: titleOf(file) ?: return null`. The handling of `IOException`/`UncheckedIOException` stays the same.
- New public function in the class: `fun customTitle(cwd: Path, sessionId: String): String?`. It uses `transcriptOf(cwd, sessionId)` and applies the same space collapsing and `cut`. Returns null on `IOException` or `UncheckedIOException`.
- Update the class KDoc (lines 19-24): the title is the last name given with `/rename` (`custom-title` record, read from the end of the file); without it, the first prompt applies.

### [x] 2. Resend the title to Air after each turn

In `Session.kt`:

- Keep `titlePending` as it is and add next to it the field `private var announcedTitle: String? = null`, guarded by `lock`. `announceTitleOnce` writes to `announcedTitle` the title it sent.
- New private method `announceCustomTitle()`:
  - `val title = TranscriptIndex(claudeDirOf(currentProfile(), paths)).customTitle(cwd, id) ?: return`.
  - Inside `synchronized(lock)`: if `title == announcedTitle`, return; otherwise, write `announcedTitle = title`.
  - Send `client.sendUpdate(id, buildJsonObject { put("sessionUpdate", "session_info_update"); put("title", title) })`.
- In the `is MapperOutput.TurnEnd` branch (`Session.kt:815-824`), call `announceCustomTitle()` before `current?.complete(...)` and also in the standalone branch, so that the title arrives before the prompt's reply. The existing `try/catch (RuntimeException)` covers failures. Comments in English.
- Do not send a title for resumed sessions without `custom-title`: the behavior of `a session that resumed a transcript sends no title` stays.

### [x] 3. Regression tests for `TranscriptIndex`

In `TranscriptIndexTest.kt`, with the helper `writeTranscript`:

- `customTitleOverridesTheFirstPromptAsTitle`: prompt `hello` and then `{"type":"custom-title","customTitle":"Renamed","sessionId":"…"}`; `list(cwd)` gives the title `Renamed`. Fails before the fix.
- `theLastCustomTitleWins`: two `custom-title` records (`First` and then `Second`); the title is `Second`.
- `customTitleIsFoundAtTheEndOfALargeTranscript`: prompt `hello`, more than 400 lines and more than 64 KB of `assistant` lines, and the `custom-title` near the end; the title is the custom one.
- `blankCustomTitleFallsBackToTheFirstPrompt`: blank `customTitle`; the title is `hello`.
- `customTitleIsCollapsedAndCutTo80Characters`: title with line breaks and 100 characters; spaces collapsed and cut to 79 characters plus `…`.
- `transcriptWithOnlyACustomTitleIsListed`: no prompt, only with `custom-title`; the transcript is listed with that title.
- `summaryUsesTheCustomTitle`: `summary(cwd, id)` returns the custom title (the source agent's row after an account switch).

### [x] 4. Regression tests for `Session`/`SessionManager`

In `SessionManagerTest.kt`, following the pattern of `session info title is sent on the first prompt only`, with `sessionInfoTitles()`:

- `session info title follows a rename written to the transcript`: new session, prompt `hello`. The script's turn writes, before the result, a line `custom-title` `Renamed` in `<claude dir da conta>/projects/<encodeCwd(cwd)>/<id>.jsonl` (if the fake `factory` does not allow it, write the file before the second prompt). Expected: `["hello", "Renamed"]` after the turn in which the name appears.
- `an unchanged custom title is sent only once`: two turns with the same `custom-title`; only one `Renamed` in `sessionInfoTitles()`.
- `a resumed session with a custom title announces it after its first turn`: existing transcript with `custom-title` `Saved name`, `loadSession` and one prompt; `sessionInfoTitles()` is `["Saved name"]`.
- `listSessions shows the custom title`: following the pattern of `listSessions returns the saved conversations of the cwd` (590), with `custom-title` in the transcript.
- Confirm that `a session that resumed a transcript sends no title` (721) still passes without change.

### [x] 5. Documentation

- `README.md` line 87 (EN): "…newest first, with the name given with `/rename` as the title, or else the first prompt. A `/rename` in the chat updates the title after the reply." Make the same change in Portuguese on line 264.
- `docs/manual-test.md` near line 166: new step. In the chat, `/rename Novo título`; expected: the list row shows `Novo título` after the reply and keeps it after restarting the IDE.

### [x] 6. Run the validation commands

Run all the **Validation Commands**: the new and the existing tests pass, and the manual reproduction shows the new title.

## Validation Commands

```bash
# Before the fix: the new TranscriptIndex test fails (title is "hello", not "Renamed")
./gradlew :bridge:test --tests '*TranscriptIndexTest.customTitleOverridesTheFirstPromptAsTitle'

# After the fix: the title tests, then the whole bridge suite and the full build
./gradlew :bridge:test --tests '*TranscriptIndexTest' --tests '*SessionManagerTest' --tests '*AcpAgentFlowTest'
./gradlew :bridge:test
./gradlew check

# Real-data check: the affected transcript has a custom title near its end
F=~/.cc-agents-seats-for-air/profiles/personal-3d5a/claude/projects/-Users-cassio-GitHub-cc-agents-seats-for-air/40ad46c5-d26a-4d51-93fe-c52d398b3f5c.jsonl
tail -c 65536 "$F" | grep -c '"type":"custom-title"'   # expected: >= 1
```

Manual validation, with the plugin built (`./gradlew buildPlugin`) and installed:

1. Before the fix: follow **Steps to Reproduce**; the row still has the old title.
2. After the fix: restart the IDE. The chat `40ad46c5…` appears as **Skill to propose conversation titles in Air** under the agent **Claude Code · Codebit**.
3. In an open chat, `/rename Outro nome`: the row changes to **Outro nome** as soon as the reply ends, without restarting.

## Notes

- **64 KB window.** It comes from a measurement, not from a documented Claude Code contract. In 15 transcripts with `custom-title`, the last record was at most ~33 KB from the end, because Claude Code rewrites it at the end as the conversation goes on. If a future version stops rewriting it, an old name may fall out of the window and the list goes back to the first prompt, without an error. The alternative, reading the whole file, would cost a full read of all transcripts on every `session/list`.
- **Write order.** The resend at `TurnEnd` assumes that Claude Code has already written the `custom-title` to the transcript when it emits the turn's `result`. In the affected transcript, the `custom-title` (line 669) comes before the output of the command (line 675). If in some case it arrives later, the title appears at the end of the next turn or in the next listing.
- **Air title vs. `session/list`.** It is not known whether Air keeps the title received by `session_info_update` or rereads `session/list`. So the fix covers both paths. If Air ignores `session_info_update` after the first one, the new title appears in the next listing (step 2 of the manual validation).
- **Renaming from the Air interface** (the Air "rename" that the `ks-conversation-title` skill mentions) does not write `custom-title` to the transcript and is outside this bug. If Air sends an ACP rename request, it deserves its own plan.
- The `agent-name` record, written together with `custom-title`, is not used.
- No new dependency.
- The working tree already has uncommitted changes in `Session.kt`, `SessionManager.kt` and the tests (from the spec `account-switch-duplicate-chat-row`). Apply this plan on top of them, without reverting anything.

## Implementation Notes

Implemented on 2026-12-15 (`/codeadvisor-dev:implement --ff`).

- Steps 1 to 5 applied as planned. Small changes from the plan: the manual test gained two steps (7 action and 8 expected result) in `docs/manual-test.md` A2, and `SessionManagerTest.kt` gained the private helper `customTitleLine`.
- Step 6: `bash gradlew :bridge:test check` passed with 374 tests and 0 failures. Without the `summaryOf` line, 7 of the new tests fail (`TranscriptIndexTest` and `listSessions shows the custom title`); with it, they pass. `./gradlew` has no execute permission in this checkout, so the commands ran through `bash gradlew`.
- Not verified: the real behavior in Air (manual validation steps 2 and 3), which requires installing the plugin and restarting the IDE.
