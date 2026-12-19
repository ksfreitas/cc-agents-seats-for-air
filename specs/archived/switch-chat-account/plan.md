# Chore: Switch the account of a conversation that is already open

## Chore Description

Today each Air agent ("Claude Code · Personal", "Claude Code · Codebit"...) starts a fixed bridge on one account (`--profile <id>`), and each `Session` keeps that account in `private val profile` (`bridge/.../session/Session.kt:130`). Air does not let the agent of an existing session change, so a conversation that hits the limit of one subscription cannot continue on the other.

The change is entirely in the bridge:

1. **"Account" option (`account`)**: a new `select` config option in the chat bar, after Effort, with all the accounts in `profiles.json` (value = profile id, name = profile name). The current value is the account the session is using (or the pending one, if a switch is scheduled).
2. **Scheduled switch, like model and effort**: `session/set_config_option` with `configId = "account"` only schedules the switch. If a turn is running, it waits for the turn to end (same `restartRequested` mechanism as `Session.setOption`); with no turn, the live process is stopped right away. The chat gets a notice that the account changes from the next message.
3. **Copy of the history at the moment the switch takes effect**: on the next prompt, before starting `claude`, the bridge (a) checks the sign-in of the new account with the existing preflight; (b) copies, from the `projects` folder of the current account to the new one, the `<sessionId>.jsonl` file and the `<sessionId>/` folder of each project folder that contains them, keeping the same project folder name; (c) records the session → account association; (d) starts using the new account. The copy happens here, and not in `set_config_option`, because only at this point has the old process already stopped and the transcript is complete. Nothing beyond these two paths is touched: no credential, `.claude.json`, Keychain entry or token is read or copied, and the transcript content is neither read nor logged (byte copy with `Files.copy`).
4. **Continuation**: the `claude` process starts with the new account's `CLAUDE_CONFIG_DIR` and `--resume <id>`. The account label (`_auth/status_update`), login cache, usage (`UsageStore.recordCost/recordWindow`) and limit warnings move to the new account.
5. **Persistence**: a new file `~/.air-claude-accounts/session-accounts.json` records, per session, the origin account, the current account and the accounts that received a copy. With it, after restarting the IDE:
   - `session/load` / `session/resume` under the original agent open the session on the current account (replay and `--resume` from its folder);
   - `session/list` of the original agent shows the conversation with the title and date from the current account's transcript (including when it exists only there);
   - `session/list` of the other agents hides the copy, so the conversation does not appear twice;
   - `session/delete` deletes the transcript in every account that received it and removes the entry.
6. **What does not change**: the conversation's row in Air's list stays under the original agent, with its name. The IDE plugin, `acp.json` and the bridge arguments do not change.

Failures:

- New account without sign-in: the `profile.notConnected` message is sent with the new account's name, the turn ends without starting `claude`, nothing is copied and the switch stays pending (the user signs in to the account or switches the selector back).
- Failure when copying or when writing `session-accounts.json`: the switch is cancelled, the session stays on the current account, the chat receives `account.switchFailed` and a `config_option_update` with the current account; the turn continues on the current account.
- Chosen account that does not exist in `profiles.json`: `INVALID_PARAMS` "Unsupported value for account: <id>", as with the other options.

## Relevant Files

- `bridge/src/main/kotlin/br/com/ksfreitas/airclaudeaccounts/bridge/session/ModeOptions.kt`: `SessionSettings`, ids, `isKnown`/`isValid` and `configOptions(...)`. Gains `ACCOUNT_CONFIG_ID = "account"`, the `account` field in `SessionSettings` and the option item in the list. Since the values come from `profiles.json`, `isValid` does not validate `account`; the `SessionManager` does.
- `bridge/src/main/kotlin/br/com/ksfreitas/airclaudeaccounts/bridge/session/Session.kt`: `profile` becomes mutable state under `lock` (plus `pendingProfile`); `setAccount`, `currentSettings`, `profileName`, `runPreflight` (sign-in of the target account), `ensureProcess` (copy + switch before `ClaudeCommand.build`), usage by `profile.id` (lines ~674 and ~689) and `limitStatuses` (reset on the switch).
- `bridge/src/main/kotlin/br/com/ksfreitas/airclaudeaccounts/bridge/session/SessionManager.kt`: `setOption` (validation of `account` against `profiles.json`), `newSession` (replies with `session.currentSettings()`), `loadSession`/`createSession` (account taken from `session-accounts.json`), `listSessions` (filter and title of the current account), `deleteSession` (deletes in all copies), new `configOptions(sessionId)`.
- `bridge/src/main/kotlin/br/com/ksfreitas/airclaudeaccounts/bridge/acp/AcpAgent.kt`: lines 138, 181 and 237 replace `ModeOptions.configOptions(result.settings, messages)` with `sessions.configOptions(sessionId)`; KDoc of `setConfigOptionRequest` (list of ids).
- `bridge/src/main/kotlin/br/com/ksfreitas/airclaudeaccounts/bridge/session/AcpClient.kt`: no interface change (`sendAuthStatus` and `sendUpdate` are already enough); cited because the switch resends `_auth/status_update`.
- `bridge/src/main/kotlin/br/com/ksfreitas/airclaudeaccounts/bridge/claude/TranscriptIndex.kt`: gains a public `summary(cwd, sessionId): TranscriptSummary?` (reuses the private `summaryOf`) so that `listSessions` can read the title and date from the current account.
- `shared/src/main/kotlin/br/com/ksfreitas/airclaudeaccounts/shared/AirClaudeAccountsPaths.kt`: new `sessionAccountsFile` (`home/session-accounts.json`).
- `shared/src/main/kotlin/br/com/ksfreitas/airclaudeaccounts/shared/JsonFiles.kt`: `update(...)` and `readObject(...)` to read and write the new file atomically and with a lock (no change).
- `bridge/src/main/resources/i18n/bridge.properties` and `bridge_pt_BR.properties`: new keys (see step 2). `BridgeMessagesTest` already requires key and placeholder parity.
- `bridge/src/test/kotlin/.../session/SessionManagerTest.kt`: new tests; `FakeEnv` (line ~1070) must answer the sign-in by `configDir` for the test of an account without sign-in.
- `bridge/src/test/kotlin/.../acp/AcpAgentFlowTest.kt`: the test "session new answers eight config options with the mode first" (line ~168) becomes nine; new `set_config_option` tests with `account`.
- `shared/src/test/kotlin/.../shared/AirClaudeAccountsPathsTest.kt`: new path.
- `README.md`: selector lists (EN 65-73, PT 222-230), "Accounts and sharing"/"Contas e compartilhamento" (EN 108, PT 265: "Chats on a fixed account always use that account" stops being true).
- `CHANGELOG.md`: entry under `## [Unreleased]` / `### Added`.
- `docs/manual-test.md`: manual test script for the switch.
- `specs/claude-chat-multi-account/spec.md`: FR-005 (line 61) says the session stays "tied to the profile chosen when it was opened"; it gets an amendment note.

### New Files

- `bridge/src/main/kotlin/br/com/ksfreitas/airclaudeaccounts/bridge/claude/TranscriptTransfer.kt`: copies the transcript of a session between two config directories of claude.
- `bridge/src/main/kotlin/br/com/ksfreitas/airclaudeaccounts/bridge/session/SessionAccounts.kt`: reading and writing of `session-accounts.json`.
- `bridge/src/test/kotlin/br/com/ksfreitas/airclaudeaccounts/bridge/claude/TranscriptTransferTest.kt`
- `bridge/src/test/kotlin/br/com/ksfreitas/airclaudeaccounts/bridge/session/SessionAccountsTest.kt`

## Step by Step Tasks

Conventions for all steps: Kotlin, comments and KDoc in English, JSON only through the `kotlinx-serialization-json` tree API (never `@Serializable`), no new process calls, logs without titles, prompts or transcript content (session and profile ids may go to the log, as already happens).

### 1. Path of the association file (shared)

- In `AirClaudeAccountsPaths`, add after `stateFile`:
  `/** Account of each chat whose account was switched in the chat (`session-accounts.json`). */ val sessionAccountsFile: Path = home.resolve("session-accounts.json")`.
- In `AirClaudeAccountsPathsTest`, check that `sessionAccountsFile == home.resolve("session-accounts.json")`.

### 2. Messages (both bridge bundles, same keys and placeholders)

Add them next to the `config.*` keys:

| Key | en | pt_BR |
|---|---|---|
| `config.account.name` | Account | Conta |
| `config.account.desc` | Claude account for this chat. A change copies the conversation to the new account and applies from the next message. | Conta do Claude neste chat. Uma troca copia a conversa para a nova conta e vale a partir da próxima mensagem. |
| `account.switchScheduled` | From the next message, this chat uses the account "{0}". | A partir da próxima mensagem, este chat usa a conta "{0}". |
| `account.switched` | This chat now uses the account "{0}". | Este chat agora usa a conta "{0}". |
| `account.switchFailed` | The conversation could not be copied to the account "{0}", so this chat stays on the account "{1}". | Não foi possível copiar a conversa para a conta "{0}", então este chat continua na conta "{1}". |

### 3. `TranscriptTransfer` (bridge/claude)

New `internal object TranscriptTransfer` with:

```kotlin
/**
 * Copies the saved transcript of [sessionId] from the claude config folder [source] to [target]: for every project
 * folder `<source>/projects/<name>` that holds `<sessionId>.jsonl` or the folder `<sessionId>/`, the same entries are
 * copied to `<target>/projects/<name>`, replacing what is there. Bytes are copied without being read or logged, and
 * nothing outside these entries is touched. Symbolic links are neither followed nor copied. Returns the number of
 * entries copied (0 when there is nothing to copy or [source] and [target] are the same folder).
 * Throws [IOException] when a copy fails; entries already copied are left in place.
 */
fun copy(source: Path, target: Path, sessionId: String): Int
```

Rules:

- `sessionId` must be a canonical UUID (otherwise `IllegalArgumentException`).
- `source` and `target`, once normalized and absolute, are the same → returns 0.
- List `source/projects` with `Files.list`, only directories, with `LinkOption.NOFOLLOW_LINKS`; `source/projects` missing → 0.
- File: copy to `<target>/projects/<name>/<id>.jsonl.tmp` with `REPLACE_EXISTING` and `NOFOLLOW_LINKS`, then `Files.move` with `ATOMIC_MOVE` + `REPLACE_EXISTING` (fallback without `ATOMIC_MOVE` on `AtomicMoveNotSupportedException`, as in `JsonFiles.moveOver`). Create the project folder with `createDirectories`.
- `<id>/` folder: delete the target folder if it exists (children first, without following links, as in `SessionManager.deleteTree`), then walk the source with `Files.walk` (without `FOLLOW_LINKS`), recreate the directories and copy the regular files with `NOFOLLOW_LINKS`; symbolic links are skipped.
- Every target path must stay under `target/projects` (`startsWith` after `normalize()`); otherwise → `IOException`.

### 4. `SessionAccounts` (bridge/session)

New `internal class SessionAccounts(private val paths: AirClaudeAccountsPaths)` over `paths.sessionAccountsFile`, using `JsonFiles`:

- Format:
  ```json
  {"version": 1, "sessions": {"<sessionId>": {"origin": "<profileId>", "account": "<profileId>", "copies": ["<profileId>"], "updatedAt": "<ISO-8601>"}}}
  ```
- `data class Entry(val origin: String, val account: String, val copies: Set<String>)`.
- `fun find(sessionId: String): Entry?`, `fun all(): Map<String, Entry>`: reading with `JsonFiles.readObject(path, quarantine = false) { empty }` (the corrupted file stays in place, so the user's associations are not lost; with it corrupted, a new switch fails with `account.switchFailed`); a malformed entry is ignored. `fun allOrThrow(): Map<String, Entry>` does the same reading and throws `CorruptJsonException`, so that deletion can tell that it does not know the copies.
- `fun record(sessionId: String, origin: String, account: String, copiedTo: String?)`: atomic `JsonFiles.update`; keeps the `origin` already recorded if there is one; appends `copiedTo` to `copies`; updates `updatedAt`. When `account == origin` and `copies` is empty, the entry is removed.
- `fun remove(sessionId: String)`.
- Read failures (`CorruptJsonException`) in `find`/`all` return empty and are logged by the caller only with the exception class name; `record` propagates `IOException` (the switch depends on it).

### 5. `ModeOptions`: `account` option

- `const val ACCOUNT_CONFIG_ID = "account"`; include it in `isKnown`.
- `isValid(ACCOUNT_CONFIG_ID, _)` returns `false` (document in the KDoc that `account` is validated by `SessionManager` against `profiles.json`); `SessionManager.setOption` handles `account` before calling `isValid`.
- `SessionSettings` gains `val account: String = Profile.DEFAULT_ID` at the end (the no-argument constructor stays valid).
- New `data class AccountChoice(val id: String, val name: String)`.
- `configOptions(settings: SessionSettings, accounts: List<AccountChoice>, messages: BridgeMessages)`: after `effort`, add `selectOption(id = ACCOUNT_CONFIG_ID, category = null, name = messages.get("config.account.name"), description = messages.get("config.account.desc"), currentValue = settings.account, values = accounts.map { buildJsonObject { put("value", it.id); put("name", it.name) } })`. Update the KDoc that lists the order (mode, model, effort, account, autocompact, fallbackModel, chrome, safeMode, maxBudget).

### 6. `Session`: mutable account and switch on the next start

- Replace `private val profile: Profile` (constructor) with `initialProfile: Profile` and fields under `lock`: `private var profile: Profile = initialProfile` and `private var pendingProfile: Profile? = null`. Every use of `profile` now reads it under `lock` (or through a `currentProfile()` getter that does this). New constructor parameter `private val accounts: SessionAccounts`.
- `currentSettings()` fills `account = (pendingProfile ?: profile).id`; `ensureProcess` does not use `account` from `SessionSettings`.
- `profileName` returns the name of the account in use (`profile`, not the pending one).
- New `fun setAccount(target: Profile): Boolean` (returns `deferred`, as `setOption` does):
  - under `lock`: if `target.id == profile.id`, `pendingProfile = null` and nothing restarts (it cancels a pending switch before it is applied); if `target.id == pendingProfile?.id`, nothing changes; otherwise `pendingProfile = target` and the same `when` as `setOption` (turn → `restartRequested = true`, deferred; live process → detach and stop outside the lock with `settleBackgroundTasks()`).
  - Returns `true` if a turn is in progress.
- `runPreflight()`: the sign-in is checked for `pendingProfile ?: profile`, and `profile.notConnected` uses that account's name. The switch stays pending in that case.
- `ensureProcess(claude)`: after stopping the old process and before `ClaudeCommand.build`, call `applyPendingAccount()`:
  - reads `pendingProfile`, `profile` and `claudeStarted` under `lock`; with nothing pending, returns;
  - if `claudeStarted`, `copied = TranscriptTransfer.copy(claudeDirOf(profile), claudeDirOf(pending), id)`, otherwise `copied = 0`;
  - `accounts.record(id, origin = source profile (the session's initial account or the one already recorded), account = pending.id, copiedTo = pending.id if copied > 0 else null)`;
  - success: under `lock`, `profile = pending`, `pendingProfile = null`, `limitStatuses.clear()`, and `claudeStarted = claudeStarted && copied > 0` (without a copied transcript, the new account starts with `--session-id`, because `--resume` would fail); outside the lock, `client.sendAuthStatus(pending.name)`, `sendText(messages.get("account.switched", pending.name))`, `onAccountChanged(this)`; log `account switch session=<id> from=<old> to=<new> copied=<n>`;
  - failure (`IOException`, `UncheckedIOException`, `SecurityException`): under `lock`, `pendingProfile = null`; `sendText(messages.get("account.switchFailed", pending.name, profile.name))`; `onAccountChanged(this)`; log only with the exception class name. The process start continues on the current account.
  - `claudeDirOf(profile)` = `profile.configDir?.let(Path::of) ?: paths.userHome.resolve(".claude")` (same rule as `SessionManager.claudeDirOf`; move the function to an `internal fun claudeDirOf(profile, paths)` in the `session` package and use it in both places).
- `ClaudeCommand.build(... configDir = profile.configDir ...)` and `checks.login(...)` now use the account read under `lock`; `recordCost`/`recordWindow` use `currentProfile().id`.
- `onAccountChanged: (Session) -> Unit` is a new constructor parameter (default `{}`), which `SessionManager` uses to send `config_option_update`.
- Update the class KDoc (the account can change, with a transcript copy, on the next start).

### 7. `SessionManager`

- New `private val accounts = SessionAccounts(paths)`, passed to each `Session`.
- `private fun accountChoices(current: Profile): List<AccountChoice>`: profiles from `ProfileStore(paths).load(messages.get("profile.default.name")).profiles` in file order; if the session's current account is not in the list (removed), it is appended at the end; `CorruptJsonException` → only the current account.
- `fun configOptions(sessionId: String): JsonArray` = `ModeOptions.configOptions(session.currentSettings(), accountChoices(...), messages)`; used in the `config_option_update` of `setOption` and in the `onAccountChanged` callback.
- `newSession`: return `NewSessionResult(sessionId, session.currentSettings())`.
- `setOption(sessionId, configId, value)`: when `configId == ModeOptions.ACCOUNT_CONFIG_ID`, load `profiles.json` (corrupted → `INTERNAL_ERROR` `profiles.corrupt`), `find(value)` or `INVALID_PARAMS "Unsupported value for account: $value"`, call `session.setAccount(target)`, send `config_option_update` with `configOptions(sessionId)` and, if the pending account really changed, `session.sendText(messages.get("account.switchScheduled", target.name))` (in place of `config.deferred`). The other ids follow the current flow, now with `configOptions(sessionId)`.
- `loadSession` / `createSession`: before creating, `val entry = accounts.find(sessionId)`; the session's account is `entry?.account` resolved in `profiles.json` when it exists, otherwise `resolveProfile()`. `transcriptExists`, `replayTranscript` and `submitCommandProbe` use that account. A session that is already open keeps answering with `open.currentSettings()` and `open.profileName`.
- `listSessions(cwd)`:
  - `own = TranscriptIndex(claudeDirOf(resolveProfile())).list(cwd)`;
  - `entries = accounts.all()`; remove from `own` the ids whose entry has `origin != args.profile`;
  - for each entry with `origin == args.profile` and `account != args.profile`, read `TranscriptIndex(claudeDirOf(conta atual)).summary(cwd, id)`; if it exists, replace (or add) the item in `own`;
  - sort again by `updatedAt` desc and `sessionId`.
- `deleteSession(sessionId)`: besides the profile's own folder, delete `<id>.jsonl` and `<id>/` in the accounts `entry.account` and `entry.copies` (those that still exist in `profiles.json`), with the same routine that does not follow links; then `accounts.remove(sessionId)`. Extract the current routine that deletes by config directory into a reusable private function.
- Update the KDoc of `setOption`, `settings`, `listSessions`, `loadSession` and `deleteSession`.

### 8. `TranscriptIndex.summary`

- `fun summary(cwd: Path, sessionId: String): TranscriptSummary? = transcriptOf(cwd, sessionId)?.let { summaryOf(it) }`, with KDoc.

### 9. `AcpAgent`

- `newSessionRequest`, `loadSessionRequest` and `setConfigOptionRequest` use `sessions.configOptions(sessionId)` (in `newSession`, `result.sessionId`).
- KDoc of `setConfigOptionRequest`: include `"account"` and say that the account switch copies the conversation on the next message.

### 10. Tests

`TranscriptTransferTest` (JUnit 5, `@TempDir`):
- copies `<id>.jsonl` and `<id>/subagents/agent-1.jsonl` to the same project folder name and keeps the source;
- replaces an old copy in the target (file and folder, including files that no longer exist in the source);
- does not touch other sessions, nor `.credentials.json` or `.claude.json` in the source or the target;
- source without `projects` → 0; source equal to target → 0; non-canonical id → `IllegalArgumentException`;
- a symbolic link inside `<id>/` is not copied (`assumeTrue` when the OS does not allow creating links).

`SessionAccountsTest`: writes and reads an entry; keeps `origin` on the second switch; accumulates `copies`; going back to the origin with no copies removes the entry; corrupted file → `find` empty.

`SessionManagerTest` (reuse `manager()`, `FakeFactory`, `FakeRunner`, `FakeClient`, `ProfileStore(paths).add("Work")`):
- the `account` option lists all profiles, with the bridge's account as `currentValue`;
- switch with no turn, session that already started `claude`: the next prompt starts with the new account's `CLAUDE_CONFIG_DIR` and `--resume <id>`; `<id>.jsonl` and `<id>/` are in the project folder with the same name in the new account; the origin is still there; `authStatuses` receives the new name; `session-accounts.json` has the entry;
- switch during a turn: `set_config_option` replies right away, the copy happens only on the next prompt, and the process of the turn in progress is not stopped;
- new session that never started: the switch copies nothing and the start uses `--session-id`;
- new account without sign-in (extend `FakeEnv` to answer by `configDir`): chunk `profile.notConnected` with the new account's name, no start, no copy, `currentValue` stays the pending account;
- copy failure (create a regular file in place of `<new account>/projects`): chunk `account.switchFailed`, the start uses the old account, `config_option_update` goes back to the old account;
- unknown value → `AcpError` `INVALID_PARAMS`;
- switching the selector back to the current account before the next prompt cancels the switch (no copy);
- "IDE restart": a second `manager()` does `loadSession` with replay and starts with the new account;
- `listSessions` of the origin profile shows the title coming from the current account; a `manager` of the target profile does not list the session;
- `deleteSession` deletes the transcript in both accounts and the entry in `session-accounts.json`.

`AcpAgentFlowTest`:
- "session new answers nine config options with the mode first" (rename the current test and check that `account` comes right after `effort`);
- `set_config_option` with `account` of another profile replies with `configOptions` carrying the new `currentValue` and sends `config_option_update`;
- `set_config_option` with a non-existent `account` → invalid params.

### 11. Documentation

- `README.md` EN, selector list (after **Effort**): `- **Account**: moves the chat to another account. The conversation (`<id>.jsonl` and its `<id>/` folder) is copied to the new account's \`projects\` folder, and the next message resumes it there with that account's sign-in. Credentials are never read or copied. The chat stays listed under its original agent in Air.` Same idea in PT (`**Conta**`).
- `README.md` EN 108 / PT 265: replace "Chats on a fixed account always use that account." with "A chat uses its agent's account unless you switch it with the **Account** selector." / "Um chat usa a conta do seu agente, a menos que você troque pelo seletor **Conta**."
- `CHANGELOG.md`, `## [Unreleased]`: create `### Added` with "The chat has an **Account** selector that moves an open conversation to another account: the bridge copies the conversation's transcript to that account and resumes it there from the next message. The chat stays listed under its original agent."
- `docs/manual-test.md`: script "Switch the account of a chat": open a chat on Personal, send a message, switch to Codebit, send another; check the label, the continuity of the context, the usage widget of the new account; restart the IDE and reopen the chat from the Personal agent's list; check that it does not appear in the Codebit list.
- `specs/claude-chat-multi-account/spec.md` FR-005: add "(Amendment 2026-12-15: the **Account** selector can move the session to another profile; see `specs/switch-chat-account.md`.)".

### 12. Run the Validation Commands

Run all the commands in the section below and fix what fails. If a zip is going to be generated for the user, run `.\gradlew.bat bumpBuild` first, in a separate call.

## Validation Commands

```powershell
$env:JAVA_HOME = "C:\Program Files\JetBrains\IntelliJ IDEA 2026.2\jbr"

# Focused tests for the bridge and shared
.\gradlew.bat :bridge:test --tests "*TranscriptTransferTest" --tests "*SessionAccountsTest" --tests "*SessionManagerTest" --tests "*AcpAgentFlowTest" --tests "*BridgeMessagesTest" -PplatformLocalPath="C:\Program Files\JetBrains\IntelliJ IDEA 2026.2"
.\gradlew.bat :shared:test --tests "*AirClaudeAccountsPathsTest" -PplatformLocalPath="C:\Program Files\JetBrains\IntelliJ IDEA 2026.2"

# Full build with all tests (plugin, shared, bridge), with no regressions
.\gradlew.bat build -PplatformLocalPath="C:\Program Files\JetBrains\IntelliJ IDEA 2026.2"
```

Then, with Grep: no occurrence of `credentials`, `.claude.json` or `Keychain` in the new files outside the tests that check those files were not touched; no call to `ModeOptions.configOptions(` outside `SessionManager`; the five new keys present in both bundles. Finally, `/codeadvisor-dev:fix-idea-diagnostics` on the changed files.

## Notes

- **Account label is per connection**: `_auth/status_update` does not carry a `sessionId` (`AcpAgent.kt:57-68`). After the switch, the agent's label in Air shows the new account; if another chat of the same agent is open, it gets the right label again on the next `session/load`. Check in the manual test how Air displays this; there is no way to send it per session.
- **Copy, not move**: the origin account keeps a copy left in place at the moment of the switch. That copy is what keeps the row visible in the original agent's list even without `session-accounts.json`; the association file is what guarantees that the load opens the current version. Switching back overwrites the old copy.
- **Scope of the copy**: only `<id>.jsonl` and `<id>/`, as requested. `file-history/<id>/` (rewind checkpoints), `todos/` and `session-env/` of claude are not copied; rewinding to checkpoints from before the switch may not work in the new account. If needed, extend later with the same routine.
- **Removed account**: if a session's current account is removed in Settings, the load goes back to the agent's account (with the copy left in the origin) and the old entry is ignored.
- **Background processes**: as with the other options, a switch with no turn stops the live process right away, even with a background task or an active autonomous turn (existing behavior of `Session.setOption`, `Session.kt:250-259`).
- **Terms of use**: no credential is read, copied or logged; only the installed `claude` runs; each account's sign-in stays its own (`claude auth login`). The bridge copies transcript bytes without reading the content.
- **Out of scope, but seen during the research**: the agent "Claude Code · Automatic" was removed from the code (`AcpJsonSync.kt:131`, `AcpJsonSyncTest.kt:60`), but the README (lines 11, 52, 108 and the equivalent PT lines) and `specs/claude-chat-multi-account/contracts.md` (`--profile <id|auto>`, the `ClaudeCommand` contract without the option flags) still describe it. It deserves a separate documentation chore.
- The IDE plugin does not change: the bridge already reads `profiles.json` on its own.
