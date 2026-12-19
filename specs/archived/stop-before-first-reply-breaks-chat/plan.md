# Bug: Stop right at the first prompt leaves the chat always in error

## Bug Description

Observed on 2026-12-15 with the **Claude Code · Codebit** agent (profile `default`, folder `~/.claude`), new chat `9b641e9f-dc1e-49f9-a868-49d352285e55`:

1. Prompt "Start a process and wait 20s"; the Stop came 2 s later ("You stopped after 2s").
2. Next prompt, "Hi": `Claude Code ended the turn with an error (error_during_execution).`
3. Every following prompt in the same chat ends with the same error.

Log `~/.cc-agents-seats-for-air/logs/bridge-default.log` (UTC):

```
19:36:35.391 session/prompt sessionId=9b641e9f…
19:36:35.468 claude started pid=92177
19:36:37.416 session/cancel sessionId=9b641e9f…      ← before any line from claude (not even init)
19:36:37.783 claude exited code=143
19:36:39.579 session/prompt sessionId=9b641e9f…
19:36:39.649 claude started pid=92224
19:36:39.790 stderr line count=1 / claude exited code=1
19:37:29.665 session/prompt … claude started pid=92369 … claude exited code=1
```

There is no `9b641e9f….jsonl` in any `~/.claude/projects/*/` folder.

Expected: after the Stop, the next prompt works. If `claude` did not get to record the conversation, it starts a new conversation with the same id; if it did record it, it continues where it stopped. Actual: the chat stays unusable until the IDE restarts.

## Problem Statement

On the next start, the bridge chooses `--resume <id>` whenever it has already launched a `claude` for the session, even when that process died before recording the transcript. `claude` refuses to resume an id with no recorded conversation, and the bridge repeats the same choice on every prompt.

## Solution Statement

The choice between `--resume` and `--session-id` now follows `claude`'s own rule: `--resume` only when the session's transcript, in the folder of the account in use, has at least one conversation line (`"type":"user"` or `"type":"assistant"`). Otherwise it uses `--session-id`.

- `TranscriptIndex` gains `hasConversation(sessionId)`, which looks for `<claudeDir>/projects/*/<id>.jsonl`. It searches all project folders, as `SessionManager.transcriptExists` does, so that it does not depend on `encodeCwd` matching the name `claude` gave the folder.
- `Session.ensureProcess` computes `resume = claudeStarted && TranscriptIndex(claudeDirOf(account, paths)).hasConversation(id)`.
- `claudeStarted` stays as it is (set at the start, reset on an account switch without a copy). It just no longer suffices on its own.

Setting `claudeStarted` only on the `init` event is not enough: the test below showed that `claude` emits `init` about 0.2 s after starting, before recording anything.

## Steps to Reproduce

1. In Air, open a new chat with any **Claude Code · …** agent.
2. Send a long prompt, such as "Start a process and wait 20s", and press Stop within about 2 s, before the first reply appears.
3. Send "Hi". `Claude Code ended the turn with an error (error_during_execution).` appears, and the same happens on every following prompt.

Direct reproduction in the CLI (done on 2026-12-15, `claude` 2.1.347):

```bash
cd "$(mktemp -d)"
echo '{"type":"user","message":{"role":"user","content":"hi"}}' \
  | claude -p --input-format stream-json --output-format stream-json --verbose \
      --resume 00000000-0000-4000-8000-000000000001
# → {"type":"result","subtype":"error_during_execution", ...,
#    "errors":["No conversation found with session ID: 0000…0001"],
#    "startup_failure_reason":"resume_target_not_found"}   exit=1
```

## Root Cause Analysis

- `bridge/.../session/Session.kt:187`: `private var claudeStarted = resumed` is the only data that chooses the flag.
- `Session.kt:587-594`: `ensureProcess` passes `claudeStarted` as `resume` to `ClaudeCommand.build`, and `ClaudeCommand.kt:89` does `if (resume) "--resume" else "--session-id"`.
- `Session.kt:612-615`: `claudeStarted = true` right after `started.start(...)`, before the process writes anything. It stays `true` forever; only an account switch without a copy resets it (`Session.kt:676`).
- `Session.cancel()` (`Session.kt:254-262`) and `onExit` (`Session.kt:920-938`) do not touch it.

Sequence: the 1st prompt launches `claude --session-id X` and sets `claudeStarted = true`. The Stop kills the process with SIGTERM (`ClaudeProcess.kt:119`, exit 143) before it writes `X.jsonl`. The 2nd prompt launches `claude --resume X`, which replies `result/error_during_execution` with `resume_target_not_found` and exits with 1. `StreamJsonMapper.mapResult` (`StreamJsonMapper.kt:582-587`) shows `turn.error` with the subtype, which is exactly the message from the capture. Since `claudeStarted` stays `true`, every following prompt repeats the error.

`claude` behavior verified on 2026-12-15 (temporary folder, deleted afterwards):

| Situation | Result |
|---|---|
| `--resume` with id without `.jsonl` | `resume_target_not_found`, exit 1 |
| `--resume` of `.jsonl` with only a `{"type":"summary"}` line | `resume_target_not_found` |
| `--session-id` with an existing `.jsonl` | starts normally (exit 0) |
| `--session-id`, killed right after `init` (≈0.2 s) | no `.jsonl` recorded |

That is why the only reliable source is the disk, with a conversation line. Neither the process start nor `init` is usable for this.

The test `SessionManagerTest.cancel ends the turn as cancelled and the next prompt resumes` (`SessionManagerTest.kt:259`) enshrined the wrong behavior: it expects `--resume` after a cancel with no transcript on disk. It only passes because `FakeRunner` never writes transcripts.

## Relevant Files

- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/TranscriptIndex.kt`: receives `hasConversation(sessionId)`. It already reads transcripts (titles) and has `parse`, `stringField`, `isCanonicalUuid` and `TRANSCRIPT_SUFFIX`.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/Session.kt`: `ensureProcess` (lines ~587-615) now uses the disk to choose the flag. `TranscriptIndex` and `claudeDirOf` are already imported or in the same package.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/TranscriptIndexTest.kt`: tests of `hasConversation`.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManagerTest.kt`: `FakeRunner` can now record the prompt as `claude` does, the regression test is added, and the tests that expect `--resume` are adjusted.

## Step by Step Tasks

### 1. `TranscriptIndex.hasConversation`

In `TranscriptIndex.kt`, right after `customTitle`, add:

```kotlin
/**
 * True when a saved transcript of [sessionId], in any project folder of [claudeDir], holds at least one conversation
 * line (type "user" or "assistant"). claude resumes only such a transcript: an id with no file, or a file with only
 * metadata lines, fails with "No conversation found". Unreadable files and non-canonical ids yield false.
 */
fun hasConversation(sessionId: String): Boolean
```

- Returns `false` if `!isCanonicalUuid(sessionId)` or if `claudeDir/projects` is not a directory.
- Lists the subfolders of `projects` (`Files.list(...).use { }`). For each regular `<folder>/<id>.jsonl`, reads the lines with `Files.newBufferedReader(file).useLines { lines -> lines.any { ... } }` and stops at the first line where `parse(line)?.stringField("type")` is `"user"` or `"assistant"`. Lines that are not JSON are ignored.
- Catches `IOException` and `UncheckedIOException` → `false`, in the same style as `customTitle`.
- Never logs or returns the content of the lines.

### 2. `Session.ensureProcess` checks the disk

In `Session.kt`, in the `synchronized(lock)` that builds the `Triple(settings, resume, account)` (~line 587), rename the second field to `started` (it still reads `claudeStarted`). Right after, outside the lock, because it is I/O:

```kotlin
// claude resumes only a transcript that holds a conversation. A process stopped before it recorded the first
// prompt (a Stop right after sending it) leaves none, and --resume would then fail on every later prompt.
val resume = started && TranscriptIndex(claudeDirOf(account, paths)).hasConversation(id)
```

Pass this `resume` to `ClaudeCommand.build`. Do not change `claudeStarted = true` (line ~615), `applyPendingAccount`, or `cancel()`/`onExit`.

### 3. `FakeRunner` records the prompt when the script asks for it

In `SessionManagerTest.kt`:

- `TurnScript` gains `val records: Boolean = false`, documented in the KDoc: "when true, the fake claude appends a user line to the session transcript as soon as it receives the prompt, as the real claude does".
- `FakeFactory` gains `@Volatile var defaultClaudeDir: Path? = null`, set to `paths.defaultClaudeDir` where `paths` is created (setup or `manager()`).
- `FakeFactory.create(launch)` passes `launch` to `FakeRunner` (`FakeRunner(this, launch)`).
- In `FakeRunner.writeLine`, when `turn?.records == true` and before `factory.writeSignal.release()`, append `USER_PROMPT_LINE + "\n"` to `<configDir>/projects/<TranscriptIndex.encodeCwd(launch.workDir)>/<id>.jsonl`. `configDir` is `launch.env[ClaudeLocator.CONFIG_DIR_ENV]` or, without it, `factory.defaultClaudeDir`. `id` is `launch.command.valueAfter("--session-id") ?: launch.command.valueAfter("--resume")`. Use `Files.createDirectories` and `Files.writeString(..., CREATE, APPEND)`.
- Helper `private fun recorded(script: TurnScript) = script.copy(records = true)`.

### 4. Adjust the tests that expect `--resume`

Every test in which the first process received a turn and the next one must use `--resume` now uses `recorded(...)` on the turn that the real `claude` would have recorded. Current lines with `valueAfter("--resume")`: 271, 328, 363, 410, 953, 1007, 1101, 1146, 1208, 1246, 1279, 1347 and 1682. Those that already write the transcript by hand (such as 1101) may not need a change: run them and adjust only the ones that fail.

- `cancel ends the turn as cancelled and the next prompt resumes` (259): use `recorded(TurnScript(listOf(MESSAGE_START, textDelta("partial"))))`. The name is still right: `claude` recorded the prompt before the cancel.
- `loadSession with a saved transcript starts claude with resume` (514): the empty file (`""`) now generates `--session-id`, which is the correct one, because the real `claude` also refuses to resume an empty file. Write `USER_PROMPT_LINE` to the transcript instead of `""`.
- Do not weaken any assertion. If an account switch test changes behavior because of the recorded transcript, use `records = false` (the default) and note the reason.

### 5. Regression test

In `SessionManagerTest.kt`, near the test at line 259:

```kotlin
@Test
fun `cancel before claude records the prompt starts the next prompt with the session id`() {
    // The first claude never prints a line nor records the prompt, as when Stop comes before claude has started.
    factory.script(TurnScript(emptyList()), turn("next"))
    val manager = manager()
    val sessionId = newSessionId(manager)
    val running = CompletableFuture.supplyAsync { manager.prompt(sessionId, textPrompt("long")).stopReason }
    assertTrue(factory.writeSignal.tryAcquire(5, TimeUnit.SECONDS), "turn did not start")

    manager.cancel(sessionId)

    assertEquals("cancelled", running.get(5, TimeUnit.SECONDS))
    assertEquals("end_turn", manager.prompt(sessionId, textPrompt("again")).stopReason)
    assertEquals(2, factory.launches.size)
    assertEquals(sessionId, factory.launches[1].command.valueAfter("--session-id"))
    assertFalse(factory.launches[1].command.contains("--resume"))
}
```

In `TranscriptIndexTest.kt`, tests of `hasConversation`:

- id with no file → `false`;
- non-canonical id (`"not-a-uuid"`) → `false`;
- empty file → `false`;
- file with only `{"type":"summary","summary":"x"}` and one non-JSON line → `false`;
- file with one `"type":"user"` line → `true`;
- file with one `"type":"assistant"` line in a project folder different from the `cwd` one → `true`.

### 6. Validation

Run the Validation Commands and reproduce the bug in Air, before and after.

## Validation Commands

```bash
export JAVA_HOME="<JDK 27>"   # see AGENTS.md
./gradlew :bridge:test --tests '*SessionManagerTest*' --tests '*TranscriptIndexTest*'
./gradlew :bridge:test :shared:test
./gradlew build -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"
```

- Before the fix, the new test `cancel before claude records the prompt…` fails: `launches[1]` carries `--resume`.
- After the fix, the whole suite passes.
- In Air (`./gradlew bumpBuild` in a separate call, then `buildPlugin`, install and restart), repeat the Steps to Reproduce. The "Hi" after the Stop must reply normally. In `bridge-*.log`, the `claude started` of the 2nd prompt must not be followed by `claude exited code=1`.
- Also in Air: send a prompt, wait for the text to start appearing, press Stop and send another prompt. It must continue the conversation (`--resume`), because the transcript already has the `user` line.

## Notes

- **Chats already broken:** in this bridge session, they work again on the next prompt after the fix. Today, restarting the IDE already recovers them, because `session/load` uses `transcriptExists`, which returns `false` when there is no file.
- **Same root in `session/load`:** `SessionManager.transcriptExists` accepts a `.jsonl` without a conversation and returns `resumed = true`. The check in step 2 already covers the process start. `resumed` still controls the replay and the title, which is out of scope for this plan.
- **Better diagnostics (out of scope):** the error `result` of `claude` carries `errors` and `startup_failure_reason`, but the bridge shows only the subtype (`turn.error`) and logs only the stderr line count. Showing `errors` (with `BridgeLog.redact`) and logging `startup_failure_reason` would have made this bug visible right away. It deserves a plan of its own.
- **Cost:** `hasConversation` runs only when a process starts, not on every turn, and it stops at the first conversation line, which in a real transcript sits in the first lines.
- **Terms of use:** only the type of the transcript lines is read, as `TranscriptIndex` already does for the titles. No credential is touched and no content goes to the log.
- No new dependency.
