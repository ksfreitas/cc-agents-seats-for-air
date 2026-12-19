# Bug: Switching the account of a chat from the default account leaves a second frozen row in Air's list

## Bug Description

Observed on 2026-12-15 in chat `40ad46c5-d26a-4d51-93fe-c52d398b3f5c` ("Can you rename the project conversations…"), project `~/GitHub/cc-agents-seats-for-air`, agent **Claude Code · Codebit** (profile `default`, folder `~/.claude`). With a reply in progress, the user switched the chat's account to **Personal** (`personal-3d5a`).

Symptom (screenshot at 13:17:51): the same conversation appears twice in Air's list, with the same title.

- One row "now", with the reply-in-progress indicator (`•••`): it is the plugin's ACP chat, which stays on the Personal account.
- Another row "2m", with the Claude icon: stopped at the moment of the switch and no longer follows the conversation.

Expected: after the switch, the conversation appears only once in the list, under the origin agent, with the title and date of the copy in use (ADR-007). No frozen row of the conversation is left behind.

## Problem Statement

When switching accounts, `Session.applyPendingAccount` (`bridge/.../session/Session.kt:607-665`) **copies** `<id>.jsonl` and `<id>/` to the new account and keeps the original in the origin account (`TranscriptTransfer.copy`, `TranscriptTransfer.kt:34-52`). When the origin is the default account, that original stays in `~/.claude/projects/<cwd>/`. This folder is watched by Claude Code's native integration in Air, which registers each transcript in it as its own session (ADR-003, Non-Obvious Constraints). The copy is no longer written after the switch, and Air keeps showing a row for it, with a frozen date and the same conversation. If the user opens that row, it resumes an old version in a terminal, a silent fork of the conversation.

This copy serves no purpose anymore. ADR-007 justified keeping it ("keeps the conversation row visible under the original agent"), but `SessionManager.listSessions` (`SessionManager.kt:116-130`) builds the origin agent's row from `session-accounts.json` and from the transcript of the account in use (`TranscriptIndex.summary`, lines 124-128). The row stays in the list even without the origin file.

## Solution Statement

A surgical change in the bridge: when an **applied** switch copied the transcript (`copied > 0`) and the origin folder is `~/.claude`, the folder that Air watches, the origin transcript (`<id>.jsonl` and `<id>/` in each project folder) is deleted right after the association is written. This way Air's native integration does not keep a frozen row. For the other accounts the behavior does not change (the origin copy stays), because Air does not watch them.

The removal reuses the routine that `session/delete` already uses (`SessionManager.deleteTranscript`, lines 223-252). It moves to `TranscriptTransfer.delete`, with the same guarantees: it does not read bytes, does not follow symbolic links and ignores `<id>` folders whose real path is outside `projects`. A failure in the removal does not cancel the switch, which has already been applied: it only logs the exception class, and the frozen copy stays as it is today.

## Steps to Reproduce

1. In **Settings > AI > Air > CC Agents Seats for Air**, have the default account (folder `~/.claude`) and one more connected account, for example **Personal**.
2. In Air, open a new chat with **Claude Code · <default account>** and send a long prompt.
3. With the reply still in progress, switch the **Account** (Conta) selector to **Personal**.
4. When the reply finishes, send another message. The switch is applied here (log `account switch session=<id> from=default to=personal-… copied=1` in `~/.cc-agents-seats-for-air/logs/bridge-default.log`).
5. Wait a minute or two and look at Air's chat list: the conversation appears twice, one updated ("now") and another stopped at the time of the switch.

It also reproduces when switching without a reply in progress: what matters is leaving the default account. With a reply in progress, the switch is only applied on the next prompt.

## Root Cause Analysis

Evidence from the 2026-12-15 case (UTC in the log, BRT in the screenshot):

- `bridge-default.log`: `session/prompt` at 16:14:23, `set_config_option` at 16:14:32 (switch during the turn), `claude exited code=143` at 16:15:10 (restart requested, at the end of the turn, as ADR-003 requires), and on the next prompt, at 16:15:59, `account switch session=40ad46c5… from=default to=personal-3d5a copied=1`.
- `~/.cc-agents-seats-for-air/session-accounts.json`: `origin=default`, `account=personal-3d5a`, `copies=[personal-3d5a]`.
- The bridge's own lists do not duplicate: the `session/list` of the default agent returned `count=2` before and after the switch (the chats `eda4205c…` and `40ad46c5…`), and the one of the Personal agent stayed at `count=8` (the copy is hidden, `SessionManager.kt:121`).
- Files: `~/.claude/projects/-Users-cassio-GitHub-cc-agents-seats-for-air/40ad46c5….jsonl` is 412 KB with mtime 13:15 (frozen), while the copy in `profiles/personal-3d5a/claude/projects/…/40ad46c5….jsonl` is 938 KB and keeps growing. The "2m" row in the screenshot (13:17:51) matches the frozen mtime, and the "now" row matches the copy in use, which is the one the plugin lists.
- Air does not store these sessions on disk (no file in `~/Library/Application Support/JetBrains`, in the caches or in `~/.jetbrains` cites the ids). The row comes from the watcher of the native integration on `~/.claude/projects/<cwd>/` (ADR-003).

Causal chain: the switch keeps the transcript in `~/.claude` (`TranscriptTransfer.copy` never deletes the origin, covered by `copiesTheTranscriptAndTheSubagentFolderToTheSameProjectFolderAndKeepsTheSource`), Air keeps listing the frozen file as a native session, and the plugin lists the live conversation. Result: two rows with the same title and diverging dates.

Note: under ADR-003, while the chat was on the default account, Air could already show a native row with the same title and the same date, identical to the plugin's. With the switch, that row stops in time and becomes an old version of the conversation, which makes the duplication visible and dangerous. This fix removes that row after the switch. The generic duplication of chats that **are** on the default account remains out of scope (ADR-003, rejected alternative).

## Relevant Files

- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/Session.kt`: `applyPendingAccount` (607-665), where the switch is applied. This is where the removal of the origin in `~/.claude` goes. The KDoc (596-606) describes the switch.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/TranscriptTransfer.kt`: receives `delete(configDir, sessionId)`, sibling of `copy`.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManager.kt`: `deleteTranscript`/`deleteTree` (216-260) now delegate to `TranscriptTransfer.delete`, keeping the current logs. `listSessions` (116-130) does not change and proves that the row does not depend on the origin file.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/ClaudeDirs.kt`: `claudeDirOf`, used to decide whether the origin is `~/.claude`.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManagerTest.kt`: switch and delete tests that assume the origin stays (around lines 976, 1189 and 1369).
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/TranscriptTransferTest.kt`: tests of the new `delete`.
- `README.md`: sections "Chat list, history and delete" (~85) and "Lista de chats, histórico e exclusão" (~261), and the known limitations (~131 and ~307).

## Step by Step Tasks

### [x] 1. Move the transcript removal to `TranscriptTransfer.delete`

- In `TranscriptTransfer.kt`, create `fun delete(configDir: Path, sessionId: String): Deleted`, with `data class Deleted(val removed: Int, val outsideSkipped: Int)`. `require(isCanonicalUuid(sessionId))`, as in `copy`. The body is that of `SessionManager.deleteTranscript` + `deleteTree`: it walks `configDir/projects/*` without following links, deletes `<id>.jsonl` and the `<id>/` tree when the real path is under `projects`, and counts the skipped folders. An `IOException` or `UncheckedIOException` propagates to the caller. The KDoc is in English.
- In `SessionManager.deleteTranscript`, replace the body with a call to `TranscriptTransfer.delete(claudeDirOf(profile, paths), sessionId)`, keeping the `try/catch`, the current log texts (`session/delete transcript cleanup failed: …`, `session/delete folders outside projects skipped=…`) and the `removed` return. Remove `deleteTree` from `SessionManager` if it is left unused.

### [x] 2. Delete the origin in `~/.claude` after an applied switch

- In `Session.applyPendingAccount`, after `if (!applied) { … return }` and before `client.sendAuthStatus(target.name)`, outside the `lock`:
  - the condition is `copied > 0 && watchedByAir(claudeDirOf(scheduled.source, paths))`, with `private fun watchedByAir(dir: Path): Boolean = dir.toAbsolutePath().normalize() == paths.userHome.resolve(".claude").toAbsolutePath().normalize()`;
  - when it holds, call `TranscriptTransfer.delete(claudeDirOf(scheduled.source, paths), id)` and log `log.info("account switch origin removed session=$id entries=${result.removed}")`. If `outsideSkipped > 0`, also log `account switch origin folders outside projects skipped=<n>`;
  - catch `IOException`, `UncheckedIOException` and `SecurityException` and log only `log.info("account switch origin cleanup failed session=$id error=${e.javaClass.simpleName}")`. The switch stays applied, without `cancelSwitch`.
- Update the KDoc of `applyPendingAccount`: when the origin is `~/.claude`, which Air's native integration watches, the origin transcript is removed after an applied switch with a copy; in the other accounts it stays.
- Do not change `TranscriptTransfer.copy`, `SessionAccounts`, `listSessions`, `deleteSession` or the moment of the copy.

### [x] 3. Regression tests (bridge, JUnit 5)

In `SessionManagerTest.kt`:

- **New**: `switching away from the default account removes its transcript from the default claude folder and the chat is still listed once`. Default account with a transcript and a `subagents` folder, switch to Work, prompt. Checks that `<id>.jsonl` and `<id>/` no longer exist in `projectFolderIn(paths.defaultClaudeDir)`, that the copy exists in Work and that `manager.listSessions(cwd)` returns a single entry, with the title of the Work copy. Before the fix this test fails.
- **New**: `switching between two accounts with their own folder keeps the origin transcript`. Accounts Work and Home; the chat starts on Work (`manager(work.id)`), switches to Home and checks that the Work transcript is still there.
- **New**: `a switch to the default account keeps the transcript of the origin account`. Starts on Work and switches to `Profile.DEFAULT_ID`: the Work file stays (the origin is not `~/.claude`).
- **Adjustment** in `switching the account without a turn copies the transcript and the next prompt resumes it there` (~976): the assertion `assertTrue(Files.exists(origin), "the origin account lost its transcript")` becomes `assertFalse(Files.exists(origin), "the frozen copy stayed in the default claude folder")`. Also check that the origin `<id>/` folder is gone.
- **Adjustment** in `deleteSession removes the transcript from both accounts and the session accounts entry` (~1189): the expected return goes from `4` to `2`, because the origin was already removed in the switch. The `assertFalse` assertions still hold.
- **Adjustment** in `deleteSession from another account also deletes the origin transcript` (~1369): the expected return goes from `2` to `1`. Rename the test or adjust the comment to say that the origin `~/.claude` had already been removed in the switch, keeping the assertion that it does not exist.
- Check that `a failed copy cancels the switch and the process starts on the account in use` (~1075) still passes and add `assertTrue(Files.exists(<source>))`: a cancelled switch deletes nothing.

In `TranscriptTransferTest.kt`:

- `deleteRemovesTheTranscriptAndTheSubagentFolderInEveryProjectFolder`
- `deleteDoesNotTouchOtherSessions`
- `deleteDoesNotFollowSymbolicLinks` (same pattern as `symbolicLinksInsideTheSessionFolderAreNotCopied`)
- `deleteOfAMissingProjectsFolderRemovesNothing`

### [x] 4. README (English and Portuguese)

- "Chat list, history and delete", after the item "A conversation moved to another account…": "When a conversation moves away from the default account, its transcript is removed from `~/.claude` after the copy, so Air's built-in Claude Code integration does not keep an outdated second row of it."
- "Lista de chats, histórico e exclusão", with the same content: "Quando uma conversa sai da conta padrão, o transcrito dela é removido de `~/.claude` depois da cópia, para que a integração própria do Claude Code no Air não mantenha uma segunda linha desatualizada dela."
- In the known limitations (~131 and ~307), add the caveat that this applies while the chat is on the default account.

### [x] 5. Run the Validation Commands

Run the commands below and do the manual check in Air.

> **Implementation note (2026-12-15).** Tasks 1 to 4 done as planned. `TranscriptTransfer.delete` reused the private `deleteTree` that `TranscriptTransfer` already had, and the one in `SessionManager` was removed. `SessionManager.deleteTranscript` now returns 0 on a failure (before it returned the partial count), with no effect on the callers. The switch test between accounts and the one switching to the default account make a first prompt before the switch, so that there is something to copy. Reproduction: with the call to `removeWatchedOrigin` disabled, the new test failed at `SessionManagerTest.kt:1376` (the original stayed in `~/.claude`); with the fix, `:shared:test :bridge:test build` passed with 442 tests, 0 failures and 3 ignored. **Pending:** the manual check in Air (items 1 to 5 below). It is not yet known whether the native integration removes the row as soon as the file is deleted. The comparison in `removeWatchedOrigin` uses the normalized path, not the real one: an account whose `configDir` is a symbolic link to `~/.claude` is not cleaned (an unlikely case, left as is).

## Validation Commands

```bash
export JAVA_HOME="/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home"
IDE="/Applications/IntelliJ IDEA.app/Contents"

# Before the fix: the new test reproduces the bug (it fails because the transcript stays in ~/.claude).
./gradlew :bridge:test --tests '*SessionManagerTest.switching away from the default account*' -PplatformLocalPath="$IDE"

# After the fix: the affected tests and the new ones.
./gradlew :bridge:test --tests '*SessionManagerTest*' --tests '*TranscriptTransferTest*' --tests '*SessionAccountsTest*' -PplatformLocalPath="$IDE"

# No regressions: all tests and the full build.
./gradlew :shared:test :bridge:test -PplatformLocalPath="$IDE"
./gradlew build -PplatformLocalPath="$IDE"
```

Manual check in Air (the native integration's watcher cannot be simulated in a test):

1. `./gradlew bumpBuild`, then `./gradlew buildPlugin -PplatformLocalPath="$IDE"`, update the plugin and restart the IDE.
2. Repeat the Steps to Reproduce.
3. Check in `bridge-default.log` the lines `account switch … copied=1` and `account switch origin removed session=<id> entries=…`, and that `~/.claude/projects/<cwd>/<id>.jsonl` no longer exists.
4. In Air's list, the conversation appears only once, under **Claude Code · <default account>**, and its date follows the new account. If the native row only disappears after restarting the IDE, record this in the Notes of the final ADR: Air does not remove the row right away when the file is deleted.
5. Open the conversation from the list: the history appears in full and the next message continues on the new account (`--resume <id>` with its `CLAUDE_CONFIG_DIR`).

## Notes

- **Behavior change documented in ADR-007.** "The origin account keeps a copy frozen at the moment of the switch" stops holding when the origin is the default account. Consequence: if the account in use is removed in Settings, `session/load` falls back to the agent's account (`SessionManager.accountOf`) and no longer finds the frozen copy, so a new conversation starts with the same id. This only happens when the account in use is deleted. Record it in the ADR when running `/codeadvisor-dev:finalize`.
- Switching back to the default account (Personal → default) copies the transcript again to `~/.claude`, and the native integration lists it again. This is the generic ADR-003 case (chat that **is** on the default account) and remains out of scope.
- `SessionAccounts.copies` may cite the default account after its file was removed (chat that went to the default and left again). It is harmless: `session/delete` uses `deleteIfExists`.
- Found in the analysis and **outside this plan**: the comment of `applyPendingAccount` says that an unapplied copy ("account switch skipped") is harmless because "listings read the recorded associations only". That is not true. `listSessions` lists the files of the account itself (`SessionManager.kt:119-123`), so this unrecorded copy shows up as a normal row in the agent of the target account, and `session/delete` on the origin does not remove it. That is not what happened in this case (the switch was applied, `copied=1`). It deserves a bug of its own.
- No new dependencies and no new production files.
