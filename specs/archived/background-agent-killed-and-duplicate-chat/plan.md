# Bug: Changing the configuration kills the background agent, and the default account's chat appears duplicated in Air

## Bug Description

Observed on 2026-12-15 in the chat `19b8ad0c-e0dc-4127-ab14-2b9e7363152d` ("Resolve these problems: …actions/runs/49477043790"), project `~/Codebit/codebit-patrimonio`, agent **Claude Code · Codebit** (profile `default`, config directory `~/.claude`).

Symptoms:

1. **The "error".** The reply launched a background agent ("Add unzipper security override") and ended with "The agent is still editing the file. Waiting for the completion notification…". The notification never arrived. In the next message, Claude said the agent "didn't finish before the previous session ended".
2. **Repeated notice.** The start of the reply had "The new setting applies after this reply.The new setting applies after this reply.", with the notice pasted twice.
3. **Duplicate conversation that opens as a terminal.** The same conversation appears twice in the Air list. One is the plugin's ACP chat. The other opens Claude Code in a terminal (TUI v2.1.345, `claude --resume 19b8ad0c…`), and so two live `claude` processes are now writing to the same transcript.

Expected:

- Changing the model, effort, mode or another option during a reply never kills a background agent or command that is still running. The new configuration takes effect when the background work ends.
- Each reply shows the deferred configuration notice at most once. An option sent with the value already in use changes nothing.
- The README warns that, on the default account, Air also lists each chat as its own terminal session, and that this copy should not be opened while the chat is running.

## Problem Statement

`Session.stopRunnerIfRestartRequested` (called at the end of every turn at `Session.kt:459`) and the "live process" branches of `Session.setOption` and `Session.setAccount` stop the `claude` process without checking whether there is a background task (`mapper.activeBackgroundTaskCount() > 0`) or an autonomous turn (`autonomousId != null`). `releaseIfIdle` (`Session.kt:386-403`) knows this risk: it refuses to stop the process in these cases because "stopping claude would kill it". The other three paths have no such guard and also mark the tasks as `failed` in `settleBackgroundTasks()`.

The duplicated notice comes from `SessionManager.setOption` (`SessionManager.kt:451`): it sends an `agent_message_chunk` for each `set_config_option` that arrives during a turn, with no separator and no deduplication. `Session.setOption` also does not compare the old value with the new one, so resending the current value requests a restart in the same way.

The duplicated row in Air is not a file copy or a fork. There is only one `19b8ad0c….jsonl`. It comes from Air itself, as explained in the Root Cause Analysis section.

## Solution Statement

Surgical fix in `Session.kt` and `SessionManager.kt`, plus documentation:

1. **Do not stop `claude` while there is background work.** Create in `Session` a helper `backgroundBusyLocked()` = `autonomousId != null || mapper.activeBackgroundTaskCount() > 0`, called under `lock`. Use this helper in four places:
   - `stopRunnerIfRestartRequested`: with background work, it returns without stopping the process and keeps `restartRequested`.
   - `ensureProcess`: with `restartRequested`, a live process and background work, it reuses the current process (it returns early, as when no restart is pending) and keeps `restartRequested`. The next prompt without background work performs the restart.
   - `Session.setOption` and `Session.setAccount`, branch "no turn, live process": with background work, they do not stop the process. They set `restartRequested = true` (with `optionRestart` or `accountRestart`, as in the turn branch) and return `deferred = true`, so the chat receives the deferred configuration notice.
2. **Same value does not restart.** In `Session.setOption`, if the field already has `value`, return `false` without touching `restartRequested` or the process.
3. **One notice per turn.** `Session` gets `deferredNoticeSent` (under `lock`). `startTurn`, where `turn` is assigned in `Session.prompt`, resets the field. The test-and-set stays inside `Session`, for example `fun takeDeferredNotice(): Boolean`. `SessionManager.setOption` only calls `session.sendText(...)` when `deferred && session.takeDeferredNotice()`. The account notice (`account.switchScheduled`) does not change.
4. **Document Air's twin row** in "Known limitations" (README in English and in Portuguese), plus one entry in the CHANGELOG. Following the default decision taken (the question to the user went unanswered), the plugin does not try to hide Air's native identity (see Notes).

## Steps to Reproduce

Bug 1 (background agent killed):

1. In Air, open a new chat with any agent from the plugin.
2. Ask for something that starts a background agent, for example: "Launch a background agent that waits 60 s with `sleep 60` and then replies ok; do not wait for it".
3. While the reply is running, change **Effort** or **Model** in the chat selector.
4. The reply ends, and the log `~/.cc-agents-seats-for-air/logs/bridge-<profile>.log` shows `claude exited code=143` right after the end of the turn. The task appears as `failed` in Air, and the next message makes Claude say "didn't finish before the previous session ended".

Bug 2 (duplicated notice): during a reply, change two options, for example Effort and then Model. The reply starts with the notice twice, pasted together.

Bug 3 (twin row): with the default account's agent (the one that uses `~/.claude`), send any prompt in a project open in Air. About 0.7 s after `claude` writes the first line of the transcript, `idea.log` records `AirIdeConnectionImpl … session identity registered: … currentAgentIdentity=claude:<id>`. The session gets a native "claude" identity, which Air opens as a terminal. With another account this does not happen.

## Root Cause Analysis

Timeline checked in `bridge-default.log` and `idea.log` (times in UTC):

- `12:58:01.867` `session/prompt`, `claude started pid=14054`.
- `12:58:40`, `12:58:45`, `12:59:02` and `12:59:07.267`: four `session/set_config_option` while the turn is in progress. Air logs `applyPromptPreference … foregroundTurn=true` (auto mode, effort high, model sonnet, autocompact 500000). As `turn != null`, each request sets `restartRequested` and sends a `config.deferred` (`SessionManager.kt:451`), which explains the repeated notice.
- `12:59:07.174`: `task background_tasks_changed type=local_agent state=running`, the background agent.
- Claude ends the reply with `result`. `runTurn` returns from `current.get()` and calls `stopRunnerIfRestartRequested()` (`Session.kt:459`). As `restartRequested` was set, it runs `stale?.stop()` and then `settleBackgroundTasks()` (`Session.kt:680-689`).
- `12:59:10.405`: `claude exited code=143` (SIGTERM from `ClaudeProcess.stop` itself), with no `session/cancel`. The background agent dies with it, and its transcript stops at `12:59:08`.
- `12:59:32`: next prompt, `claude started pid=14307` with `--resume`. Claude finds no completion record and writes "Background agent … didn't finish before the previous session ended".

The twin row was verified by experiment on 2026-12-15 in this repository, with `claude -p … --session-id <uuid>` on the default account:

- With the `AIR_CLI_ACCESS` and `AIR_CLI_SOCKET` variables inherited, Air registered the identity `claude:<uuid>`.
- Without those variables, Air also registered it. The environment does not matter.
- With `--no-session-persistence` (no `.jsonl`), Air registered nothing.
- So, Claude Code's native integration in Air watches `~/.claude/projects/<cwd>/` and adopts each new transcript as its own session (namespace `claude`, opened in `terminal.claude`). This explains why `session-identities.json` has `acp.dynamic…` and `claude` pairs for almost all chats of the default account, and none for the other accounts, which write to `~/.cc-agents-seats-for-air/profiles/<id>/claude/projects`.
- In the reported case, the user opened this row at 09:59:57 local time (`Opening Thread View … target=terminal.claude … operation=RESUME`) after the error. This created the second live process (pid 14363, `entrypoint` `cli`) on the same transcript.
- The duplication is not caused by the error: it exists since the first prompt (`09:58:32`). The error only led the user to open the copy.

## Relevant Files

- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/Session.kt`: `setAccount` (≈279-312), `setOption` (≈322-352), `releaseIfIdle` (≈391-403, reference for the right guard), `prompt` (where `turn` is assigned, ≈221), `runTurn` (≈459), `ensureProcess` (≈512-536), `stopRunnerIfRestartRequested` (≈680-689) and `settleBackgroundTasks` (≈926-939). Gets the helper `backgroundBusyLocked()`, the field `deferredNoticeSent` and `takeDeferredNotice()`.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManager.kt`: `setOption` (≈427-452), where the notice is sent.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/StreamJsonMapper.kt`: `activeBackgroundTaskCount()` (≈165). Only read, does not change.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManagerTest.kt`: regression tests. It already has the `task_started` fixture for a background task (≈1462) and autonomous-turn tests (≈761) to copy the pattern from.
- `README.md`: the "Known limitations" section and the equivalent section in Portuguese ("Limitações conhecidas").
- `CHANGELOG.md`: entry in `[Unreleased]`, in the `### Fixed` subsection.

## Step by Step Tasks

### 1. Background work guard in `Session`

- Create `private fun backgroundBusyLocked(): Boolean = autonomousId != null || mapper.activeBackgroundTaskCount() > 0` (called only with `lock`). Comment in English.
- `stopRunnerIfRestartRequested`: inside `synchronized(lock)`, `if (!restartRequested || backgroundBusyLocked()) return`. Update the KDoc: the restart waits for the end of the background work.
- `ensureProcess`: replace the early-return condition with `if (current != null && current.isAlive && (!restartRequested || backgroundBusyLocked())) return`. Update the KDoc.
- `setOption` and `setAccount`, branch `current != null && current.isAlive`: when `backgroundBusyLocked()`, do as in the turn branch (`optionRestart = true` or `accountRestart = true`, `restartRequested = true`, return `Pair(null, true)`). Without background work, the behavior stays the same.
- Do not touch `releaseIfIdle`, `settleBackgroundTasks`, `cancel` or `close`.

### 2. Same value does not restart

- In `Session.setOption`, before assigning, read the current value of the field for the `configId`. If it equals `value`, return `false` without touching `restartRequested`, `optionRestart` or `runner`. Keep the `IllegalArgumentException` for an unknown id.
- `SessionManager.setOption` keeps sending `current_mode_update` and `config_option_update`, which are harmless.

### 3. One deferred configuration notice per turn

- `Session`: field `private var deferredNoticeSent = false`, reset under `lock` at the point in `prompt` where `turn` is assigned. Create `internal fun takeDeferredNotice(): Boolean = synchronized(lock) { if (deferredNoticeSent) false else { deferredNoticeSent = true; true } }`.
- `SessionManager.setOption`, line ≈451: `if (deferred && session.takeDeferredNotice()) session.sendText(...)`.
- The new branch from step 1 (deferred by background work, no turn) also uses `takeDeferredNotice()`. With no turn, the field only goes back to zero on the next prompt, which is enough to avoid repeating the notice.

### 4. Regression tests in `SessionManagerTest.kt`

Follow the pattern of the existing tests (fake runner, `task_started` fixture at ≈1462):

- `setting changed during a turn does not stop claude while a background task runs`: prompt; the fake emits `task_started` with `is_backgrounded=true` and then `result`; `setOption(effort)` during the turn. Expected: the runner was not stopped, no task was sent as `failed`, and the next prompt reuses the process while the task stays active.
- `pending restart applies once the background task ends`: after the task ends (the task completion line in the fake), the next prompt starts a new process with `--resume` and the new `--effort`.
- `setting changed between turns does not stop claude while a background task runs`: no turn, with an active task. `setOption` does not stop the process and sends the notice once.
- `setting changed during an autonomous turn does not stop claude`: same scenario with `autonomousId` active (reuse the setup of the test at ≈761).
- `account switch waits for the background task`: `setAccount` with no turn and an active task does not stop the process.
- `same value does not request a restart`: `setOption(model, <current value>)` with the live process and no turn. The process stays the same, and no notice is sent during a turn.
- `deferred notice is sent once per turn`: two different `setOption` calls in the same turn produce a single chunk with `config.deferred`. A third one, in the next turn, produces another.
- Check that the existing restart tests (`set_mode during a turn sends the deferred notice` ≈327, cancel and resume ≈254, account switch ≈824-900) keep passing without changing their expectations. If any depends on the notice per request, adjust only the count.

### 5. Documentation

- `README.md`, "Known limitations" (EN), new item: with the default account (`~/.claude`), Claude Code's native integration in Air also lists each chat of the plugin as its own session, which opens in a terminal. Do not open this copy while the chat is running, because two processes would then write to the same transcript. The other accounts are not affected.
- Same item in Portuguese in the "Limitações conhecidas" section.
- `CHANGELOG.md`, `[Unreleased]` → `### Fixed`:
  - changing a chat option no longer interrupts background agents or commands;
  - the deferred configuration notice appears once per reply;
  - resending the current value does not restart Claude.

### 6. Run the Validation Commands

### Status (2026-12-15)

- [x] 1. Background work guard (`Session.kt`)
- [x] 2. Same value does not restart (`Session.kt`)
- [x] 3. One notice per turn (`Session.kt`, `SessionManager.kt`)
- [x] 4. Seven new tests in `SessionManagerTest.kt`. The new constant `BACKGROUND_TASK_COMPLETED` (`task_notification` with `status` `completed`) ends the task in the fake.
- [x] 5. README (EN and pt-BR) and CHANGELOG. `[Unreleased]` already had `### Fixed`, and the three entries were added to the end of that list.
- [x] 6. `:bridge:test` passed with 349 tests, 0 failures. The plugin's `test` passed with 64 and `:shared:test` with 80, both with no failures. The manual test in Air was left for the user.

Note: another session was changing this repository at the same time (plan `plugin-skills-missing-on-non-default-profiles`: `ClaudeCommand.kt`, `CommandProbe.kt`, the call to `commandProbe.commands` in `SessionManager.kt`, `CommandProbeTest.kt`, a test in `SessionManagerTest.kt`, one CHANGELOG line and `docs/`). Those changes are not part of this plan. The tests ran with them in the working tree.

## Validation Commands

```bash
# Before the fix (reproduces): the new background-task test fails (runner stopped, task "failed").
./gradlew :bridge:test --tests 'br.com.ksfreitas.ccagentsseatsforair.bridge.session.SessionManagerTest'

# After the fix: all green, no regressions.
./gradlew :bridge:test
./gradlew test :shared:test :bridge:test

# Plugin build, for the manual test.
./gradlew buildPlugin -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"
```

Manual test (Steps to Reproduce, bug 1) with the new plugin:

- `grep "claude exited code=143" ~/.cc-agents-seats-for-air/logs/bridge-<profile>.log` should show no output right after the end of the turn in which the option changed.
- The background task ends and notifies, and the autonomous turn appears.
- The next prompt after that starts `claude` with the new `--effort` (`ps -o args= -p <pid>`).
- Changing two options during a reply shows the notice only once.

## Notes

- **Decision on the twin row:** I asked whether the plan should only document it, hide the native identity through Air's private internals (experimental, like the icon) or give the default account a folder of its own. There was no answer, so the plan follows the recommended option: document it. The alternatives are left for a separate plan:
  - hiding the native identity breaks on Air updates;
  - a folder of its own for the default account loses the login, the history and the terminal sessions of `~/.claude`.
- **`AIR_CLI_*` variables:** the experiment showed that removing `AIR_CLI_ACCESS` and `AIR_CLI_SOCKET` from the `claude` environment does not prevent the registration. It is not worth changing `ClaudeLocator.environmentFor` because of this.
- **Accepted side effect:** with background work active, a model or effort change only takes effect after that work ends, even if new prompts come in during that time. This is preferable to killing the agent.
- **Out of scope:**
  - the inconsistency of a `set_config_option` that arrives during the preflight and already applies to the current reply, even with the notice saying "depois desta resposta" (`Session.kt:524-536`);
  - the comment at `Session.kt:571-573`, which says that unregistered copies from an account switch are harmless for the listing. Both were pointed out in the research, but they do not cause this bug.
- **Experiment:** the two test transcripts created in `~/.claude/projects/-Users-cassio-GitHub-cc-agents-seats-for-air/` were deleted. The identities `claude:c3b4c66a…` and `claude:51011d20…` remain in Air's `session-identities.json`, which Air itself manages. If they show up in its list, they can be removed there.
- No new dependency.
