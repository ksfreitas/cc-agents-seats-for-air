# Bug: Each chat of the default account appears twice in the Air list

## Bug Description

Observed on 2026-12-15 with the agent **Claude Code · Codebit** (profile `default`, folder `~/.claude`):

- Chat `8bad3210-b6a4-4abd-8fbb-033bba9ed25f` (`~/Codebit/codebit-codebot-ai`, `/ks-codereview SGM 108797`): two rows "now" with the same title, one with the Claude icon (✳) and the other with `•••`.
- Chat `7f32541d-d231-49ba-8d43-a8470b8352c1` (`~/GitHub/cc-agents-seats-for-air`, `/codeadvisor-dev:fast:bug começou a duplicar…`): two rows `•••` with the same title.
- The user deleted the extra row of `8bad3210` twice, and it came back on the next prompt (including the one for `/ks-conversation-title`).

Expected: one chat, one row, in any account. Current: in the default account, each chat gets a second row, the "native row". It opens Claude Code in a terminal on the same transcript, comes back after every prompt once it is deleted and, when deleted, probably takes the chat history with it (see Root Cause Analysis).

## Problem Statement

The default account runs `claude` without `CLAUDE_CONFIG_DIR`, so the transcripts go to `~/.claude/projects/<cwd>/`. The native Claude Code integration in Air watches only that folder (`ClaudeStoreThreadBackend - Starting Claude threads watcher … bases={home=/Users/cassio/.claude}`) and registers as its own session each transcript that appears there. Accounts with their own folder (`~/.cc-agents-seats-for-air/profiles/<id>/claude`) never duplicate.

ADR-003 knew about the problem and left it with only a warning in the README. ADR-009 removed the frozen row left over after an account switch, but not the row of a chat that runs in the default account.

## Solution Statement

Give the default account its own config directory, as the other accounts already have: `~/.cc-agents-seats-for-air/profiles/default/claude`. The default account's `claude` stops writing to `~/.claude/projects` and Air stops creating the native row. Hiding the row with Air's internals is still forbidden by AGENTS.md, and Claude Code has no option to write transcripts to another folder without `CLAUDE_CONFIG_DIR`.

Almost all code that treats the default account in a special way uses `configDir == null`, not the id: `ClaudeLocator.environmentFor`, `ClaudeCommand.userSettingsArgs`, `ClaudeCli` (login, logout and manual command) and `claudeDirOf`. Filling `configDir` makes the login, the logout, the `--settings ~/.claude/settings.json` and the environment follow the new folder without changing those points. The plan changes:

1. **Profile.** `ProfileStore` writes `configDir = profiles/default/claude` to the default account: in new installs and, once, in those that have `null`. A value edited by hand is kept.
2. **Prepared folder.** `ProfileOperations.repairSharing` no longer skips the default account. So, at IDE startup, `ConfigDirLinker.prepare` creates the folder, the links `skills`, `agents`, `commands` and `plugins`, and the `CLAUDE.md` with `@~/.claude/CLAUDE.md`, as it already does for the other accounts.
3. **History in `~/.claude`.** The bridge starts treating `~/.claude` as the legacy folder of the default account:
   - **List:** the legacy transcripts stay in the list of the default agent. When the same id exists in both folders, the one from the new folder counts.
   - **Open:** when opening (`session/load`) a chat that exists only in the legacy folder, the transcript is copied to the new folder with `TranscriptTransfer.copy` and resumed there. The source in `~/.claude` is never deleted in this step, because it may be a session from the terminal or from Claude Desktop.
   - **Delete:** `session/delete` also deletes the legacy copy, as it does today.
4. **Login once.** On macOS, Claude Code stores the login in the Keychain by config directory (ADR-004), and on Linux and Windows in `.credentials.json` inside it. The default account stays signed out until a **Sign In…** (`claude auth login` with the new folder). No credential is read, copied or linked. A notification on the first startup warns about this.
5. **Docs.** A new ADR replaces the alternative rejected in ADR-003. README (EN and pt-BR), CHANGELOG, `docs/architecture.md`, `docs/api.md` and `docs/manual-test.md` also change.

## Steps to Reproduce

1. In Air, open a new chat in **Claude Code · <default account>** in any project.
2. Send a prompt.
3. About 1 to 5 s later, the list shows a second row with the same title, and `idea.log` records `session identity registered: … currentAgentIdentity=claude:<id>`.
4. Delete that row and send another prompt: it comes back with another `localSessionId`.

With any non-default account, step 3 does not happen.

## Root Cause Analysis

Evidence from 2026-12-15 (`bridge-*.log` in UTC, `idea.log` in BRT, UTC-3):

- **The bridge does not duplicate.** `session/new` and `session/list` show a single session per chat. For `8bad3210`, `session/list` at 19:25:57Z gave `count=1`.
- **Air registers the native row by itself, seconds after the first prompt in the default account.**
  - `8bad3210`: prompt at 16:25:43, `claude:8bad3210…` registered at 16:25:47.688 (`local:38ebf589…`).
  - `7f32541d`: prompt at 16:26:47, `claude:7f32541d…` registered at 16:26:51.525 (`local:8542ac70…`).
- **No account switch is needed.** The two chats above got the row without a switch. The switch *to* the default account also creates the row, because it copies the transcript to `~/.claude`: `64ea39b0…` (`account switch … from=personal-3d5a to=default copied=1` at 18:26:23Z, row registered at 15:26:24 BRT) and `0d6da34e…` (`copied=2`). ADR-009 already noted this case.
- **Removing the file from `~/.claude` removes the row.** In `7f32541d`, the switch to Personal at 19:29:05.697Z removed the source (`account switch origin removed … entries=1`). Air dropped the native row 0.6 s later (`Agent Sessions frontend state dropped 1 sessions … local:8542ac70…`, 16:29:06.291), and the chat got no more rows in the following prompts. This proves that the fix works, and answers point A13 of `docs/manual-test.md` (ADR-009): the row disappears right away.
- **Deleting the row does not solve it, because it comes back.** In `8bad3210` the user deleted the row at 16:26:59 (`Session delete completed: agent=claude … local:38ebf589…`) and at 16:30:28 (`local:3ea7108c…`). The prompt at 16:29:49 made Air register the second one (`local:3ea7108c…`, 16:29:51).
- **Deleting the row probably deletes the history.** The native row and the plugin's chat use the same `~/.claude/projects/…/<id>.jsonl`. After the deletes, `8bad3210….jsonl` was left with 7 lines and 2568 bytes, only with what came after 16:30:40, even though the chat had run a long `/ks-codereview`. The `subagents/` folder was left. There is no earlier copy to confirm the original size.
- **Opening the row starts a second `claude`.** At 16:26:02 the native row of `8bad3210` was opened from the list (`Opening Thread View … agent=claude, target=terminal.claude, entryPoint=TREE_ROW`), which started a second `claude` on the same transcript.
- **It is not a regression of 0.1.17.** There are `claude:` identities of the default account in `idea.3.log` since 2026-12-14 13:21.

Causal chain: default account without `CLAUDE_CONFIG_DIR` → transcript in `~/.claude/projects/<cwd>/` → Air's watcher registers each new transcript as a native session → two rows for the same chat. Deleting the row deletes the shared file, and the next prompt recreates the file and the row.

Why ADR-003 rejected the own folder, and how this plan handles each point:

- **Loses the login.** It becomes a single **Sign In…**, through the allowed path (`claude auth login`), with a notification.
- **Loses the history.** The legacy folder stays listed and is copied on open (step 3 of the solution).
- **Loses the terminal sessions.** `~/.claude` stays intact: the terminal and Claude Desktop keep using the folder as they do today.

## Relevant Files

- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/ProfileStore.kt`: `load` (27-36, `complete` condition), `normalize` (131-137, creates the default account with `null` on line 134). Receives the migration of the default account's `configDir`.
- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/Profile.kt`: `configDir`, `isDefault`, `DEFAULT_ID`. Only the KDoc changes.
- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/CcAgentsSeatsForAirPaths.kt`: `defaultClaudeDir` (43), `profileConfigDir` (46). Does not change.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/profiles/ProfileOperations.kt`: `repairSharing` (108-118, `if (profile.isDefault) continue` on line 112).
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/startup/CcAgentsSeatsForAirStartup.kt`: `checkSharing` (50-58). Receives the new-login notification.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/notifications/CcAgentsSeatsForAirNotifier.kt`: new notification.
- `src/main/resources/messages/CcAgentsSeatsForAirBundle.properties` and `CcAgentsSeatsForAirBundle_pt_BR.properties`: notification texts.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/claude/ClaudeCli.kt`: login, logout and `manualLoginCommand` (66-88) already follow `configDir`. Nothing changes, just check.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/ClaudeDirs.kt`: receives `legacyClaudeDirOf(profile, paths)`.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManager.kt`: `listSessions` (116-130), `deleteSession` (184-215), `createSession` (259-290), `transcriptExists` (323-336), `replayTranscript` (342-351).
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/TranscriptTransfer.kt`: `copy` (36-54) and `delete` (70-103), reused without change.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/Session.kt`: `removeWatchedOrigin` (700-719). Stays as it is and still applies to a `configDir` that points to `~/.claude` by hand.
- Tests: `shared/src/test/…/ProfileStoreTest.kt`, `src/test/…/profiles/ProfileOperationsTest.kt`, `bridge/src/test/…/session/SessionManagerTest.kt` (default account fixtures, see task 6).
- Docs: `README.md` (≈110-111 and 132, and the Portuguese passages), `CHANGELOG.md`, `docs/architecture.md` (≈61), `docs/api.md` (≈26), `docs/manual-test.md`, `docs/adr/003-…`, `docs/adr/004-…`, `docs/adr/009-…`.

### New Files

- `docs/adr/011-default-account-own-config-folder.md`.

## Step by Step Tasks

### [x] 1. Default account with its own `configDir` (`shared`)

- `ProfileStore.normalize`: the default account created now has `configDir = CcAgentsSeatsForAirPaths.toPortable(paths.profileConfigDir(Profile.DEFAULT_ID))`.
- Migration: a `default` entry with `configDir` missing or `null` gets that same value. A non-null `configDir` (edited by hand) is never replaced.
- `ProfileStore.load`: the `complete` condition also requires the default account to have a non-null `configDir`, so the migration is written once with `JsonFiles.update`, which already uses the lock.
- KDoc in English on `Profile.configDir` and `ProfileStore.load`: no account uses `~/.claude` as its config directory, and `null` only appears in old files, migrated on `load`.

### [x] 2. Prepare the default account folder (plugin)

- `ProfileOperations.repairSharing`: remove `if (profile.isDefault) continue` and keep `val dir = profile.configDir ?: continue`. Update the KDoc ("every profile with its own folder").
- `CcAgentsSeatsForAirStartup.checkSharing`: before `repairSharing`, note whether `paths.profileConfigDir(Profile.DEFAULT_ID)` does not exist yet. If it did not exist and now exists, show the notification `notification.defaultAccount.ownFolder` once: the default account now has its own folder so chats are not duplicated in Air, go to **Settings > AI > Air > CC Agents Seats for Air** and click **Sign In…**. The notification has an action that opens those settings.
- Bundle (EN and pt-BR): new keys in both files.

### [x] 3. Legacy folder in the bridge (`ClaudeDirs.kt`)

- Create `internal fun legacyClaudeDirOf(profile: Profile, paths: CcAgentsSeatsForAirPaths): Path?`. It returns `paths.defaultClaudeDir` when `profile.isDefault` and `claudeDirOf(profile, paths)` is another folder (compare with `toAbsolutePath().normalize()`), and `null` in the other cases. KDoc: the legacy folder is only read, or copied from, and never receives writes.

### [x] 4. List, open and delete with the legacy folder (`SessionManager.kt`)

- **`listSessions`:**
  - After building `listed` with the own folder, when `legacyClaudeDirOf(bridgeProfile)` is not null, append `TranscriptIndex(legacy).list(cwd)` for the ids that are neither in `listed` nor in `hidden`.
  - In the origin → account loop, when `account` is the default account and `summary` from the own folder gives `null`, use `summary` from the legacy folder. This covers the old associations with `account=default`, for example `0d6da34e`.
- **`createSession`:**
  - Before computing `resumed`, when `resumeIfPossible`, `legacyClaudeDirOf(account)` is not null, `!transcriptExists(account, sessionId)` and `<legacy>/projects/*/<id>.jsonl` exists, call `TranscriptTransfer.copy(legacy, claudeDirOf(account), sessionId)`.
  - Write `session/load legacy transcript copied entries=<n>` to the log.
  - If the copy fails (`IOException`, `UncheckedIOException` or `SecurityException`), log only the exception class and throw `AcpError(INTERNAL_ERROR, messages.get("session.legacyCopyFailed"))`. Never start with `--session-id` on an id that has history: that would create a silent fork.
  - The source in `~/.claude` is not deleted.
  - New message `session.legacyCopyFailed` in `bridge.properties` and `bridge_pt_BR.properties`.
- **`deleteSession`:** besides the `holders`, when `legacyClaudeDirOf(bridgeProfile)` (or the default account's one, if it is in `holders`) is not null, call `deleteTranscript` on the legacy folder, with the same log and the same partial count. So deleting a chat in the default agent keeps deleting the file in `~/.claude`, as it does today.
- **Stays as it is:** `transcriptExists`, `replayTranscript` (reads the own folder, which already has the copy), `Session.applyPendingAccount` and `removeWatchedOrigin`.

### [x] 5. Documentation

- **ADR-011 (new), "The default account gets its own config folder":**
  - Context, with the evidence from this analysis.
  - Decision: tasks 1 to 4.
  - Alternatives: hide the row with Air's internals (forbidden), `--no-session-persistence` (loses the resume), move the file after each turn (Air registers it in less than 1 s).
  - Consequences: one Sign In; `~/.claude.json` stops applying to the default account, as it already does for the other accounts, which includes user-scope MCP servers and per-project trust; old chats opened in the plugin diverge from the copy in `~/.claude`; signing out of the default account stops signing out the terminal.
  - Mark the alternative rejected in ADR-003 and ADR-004 (line 19) as superseded by ADR-011, with a status line in each. ADR-009 still applies to a `configDir` pointed by hand to `~/.claude`.
- **README (EN and pt-BR):**
  - Replace "The default account uses `~/.claude` and does not set `CLAUDE_CONFIG_DIR`…" with the new rule.
  - Add a section "Upgrading to <version>": Sign In once, the history in `~/.claude` stays in the list and is copied on open, and the native row of old chats can be deleted without losing the chat once it has been opened in the plugin.
  - Remove the twin-row item from "Known limitations".
- **`CHANGELOG.md`, `[Unreleased]`:**
  - `### Fixed`: the default account's chats no longer appear twice in Air.
  - `### Changed`: the default account uses its own folder and asks for a new Sign In.
- **`docs/architecture.md` (≈61) and `docs/api.md` (≈26):** update the folder rule.
- **`docs/manual-test.md`:** add the manual test (Validation Commands) and mark A13 as verified on 2026-12-15.

### [x] 6. Regression tests

**`shared` (JUnit 5), `ProfileStoreTest.kt`:**

- `a new profiles file gives the default profile its own config folder`
- `a default profile with a null configDir is migrated once to its own folder` (the second `load` does not rewrite the file: compare the mtime or the content)
- `a hand-edited configDir of the default profile is kept`
- Adjust `ProfileStoreTest.kt:46` (`assertNull(default.configDir)`) and the fixture at line ≈184, which sets up the default account with `"configDir":null`.

**Plugin (JUnit 4), `ProfileOperationsTest.kt`:**

- `repairSharing prepares the default profile folder too` (links and `CLAUDE.md` in `profiles/default/claude`).
- Adjust the tests that expect the default account to be skipped.

**`bridge` (JUnit 5), `SessionManagerTest.kt`:**

- Fixtures: the tests that write default account transcripts to `paths.defaultClaudeDir` now write to `paths.profileConfigDir(Profile.DEFAULT_ID)` (helper `defaultDir()`). The ADR-009 tests (≈1498, ≈1570, ≈1645 and ≈1700) now set up the default account with `configDir` pointed by hand to `paths.defaultClaudeDir`, to keep covering `removeWatchedOrigin`.
- New:
  - `the default account starts claude with its own config folder`: `CLAUDE_CONFIG_DIR` is `profiles/default/claude` and `--settings ~/.claude/settings.json` is present. Before the fix, it fails.
  - `a new chat of the default account writes nothing under the user claude folder`: the fake runner receives the session folder; nothing in `~/.claude/projects`.
  - `listSessions of the default account shows legacy transcripts from the user claude folder`.
  - `listSessions prefers the own folder when an id exists in both`.
  - `loadSession of a legacy chat copies it to the own folder, resumes it there and keeps the origin`.
  - `loadSession fails when the legacy copy fails and does not start claude`.
  - `deleteSession of the default account also deletes the legacy copy`.
  - `listSessions of the origin falls back to the legacy transcript of an old default association`.
- Check that `ClaudeCommandTest` (`settingsOmittedWhenConfigDirNullEvenIfFileExists`, `inheritedConfigDirIsRemovedWhenConfigDirNull`) and `CommandProbeTest` (≈39-56) stay green: they test `configDir == null`, which still applies to old files.

### [x] 7. Run the Validation Commands

### Status (2026-12-15)

- [x] 1. `ProfileStore`: new and migrated default account with `configDir = profiles/default/claude`; hand-edited value is kept.
- [x] 2. `repairSharing` prepares the default account folder; notification `notification.defaultAccountOwnFolder.*` with an action to open the settings. The title became "Sign in to the default account" (without "again"), because on a new install the notification also appears.
- [x] 3. `legacyClaudeDirOf` in `ClaudeDirs.kt`.
- [x] 4. `listSessions`, `createSession` → `adoptLegacyTranscript`, `deleteTranscript`/`deleteTranscriptIn` and `transcriptExistsIn` in `SessionManager.kt`; message `session.legacyCopyFailed` in both languages.
- [x] 5. ADR-011 new; notes in ADR-003, ADR-004 and ADR-009 (A13 marked as verified); README (EN and pt-BR, section "Upgrading to 0.1.18"); CHANGELOG; `architecture.md`, `api.md`, `manual-test.md` (A15).
- [x] 6. Tests: 3 new in `ProfileStoreTest`, 1 in `ProfileOperationsTest` and 7 in `SessionManagerTest`. 22 existing bridge tests were adjusted: default account fixtures in `defaultDir()`, expected `CLAUDE_CONFIG_DIR` = own folder, and the ADR-009 tests with `defaultOnUserClaudeFolder()`. Change from the plan: in `switching the account without a turn copies the transcript…` the source is now kept, because the default account's own folder is not watched by Air; the test also checks that nothing was written to `~/.claude`.
- [x] 7. `:shared:test` 89, `:bridge:test` 392 and plugin `test` 86, all without failures (with `--rerun-tasks`). `bumpBuild` → 0.1.18; `buildPlugin` generated `build/distributions/cc-agents-seats-for-air-0.1.18.zip`. The manual test in Air (A15) is left to the user. The "before the fix" reproduction was not run separately: the 21 failures of the bridge's first run, with the new code and the old tests, showed the behavior change.
- `gradlew` has no execute permission in the repository; the commands ran with `sh ./gradlew`.
- Another session created `specs/stop-before-first-reply-breaks-chat.md` at the same time; nothing from it was touched.

## Validation Commands

```bash
# Before the fix: the new test "the default account starts claude with its own config folder" fails.
./gradlew :bridge:test --tests 'br.com.ksfreitas.ccagentsseatsforair.bridge.session.SessionManagerTest'

# After the fix: all green.
./gradlew :shared:test :bridge:test test

# Zip for the manual test (bumpBuild in a separate call, as AGENTS.md requires).
./gradlew bumpBuild
./gradlew buildPlugin -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"
```

Manual test in Air, after installing the zip and restarting the IDE:

1. The new-login notification appears once. In Settings, the default account appears signed out; **Sign In…** works.
2. `ls ~/.cc-agents-seats-for-air/profiles/default/claude` shows `skills`, `agents`, `commands` and `plugins` as links, and `CLAUDE.md`.
3. New chat in **Claude Code · <default account>**, one prompt. Expected: one row only in the list. `grep "identity registered.*claude:<id>" ~/Library/Logs/JetBrains/IntelliJIdea2026.3/idea.log` finds nothing, and `ls ~/.claude/projects/<cwd>/ | grep <id>` finds nothing.
4. Open an old chat of the default account (listed from `~/.claude`). Expected: the history appears, the next prompt continues the conversation, `<id>.jsonl` now exists in `profiles/default/claude/projects/<cwd>/` and the file in `~/.claude` is still there.
5. `claude` in the terminal stays signed in and with the history from `~/.claude`.

## Notes

- **Decisions taken by default.** The questions to the user were not answered, so these defaults apply; any of them can be reviewed before `/codeadvisor-dev:implement`:
  - the legacy folder is never deleted when an old chat is opened;
  - there is no option to go back to using `~/.claude`.
- **No new dependency.** No use of Air's internal API, and the credential rules of AGENTS.md are respected: the new login is done only through `claude auth login`.
- **Loading without restart.** If the plugin is loaded without restarting the IDE, the folder and the links are only created on the next startup (or in **Repair Sharing**). Until then, the default account's `claude` creates the empty folder, without skills. This is acceptable because the update asks for a login anyway.
- **Signal for review.** A `Profile.isDefault` that still means "uses `~/.claude"` is a bug. Today the `grep` only finds `isDefault` in removal rules (`ProfileStore.remove`, `ProfileOperations.kt:124`, Settings) and in `repairSharing`, which changes in task 2.
- **Immediate caution, until the fix ships:** in the default account, do not delete the native row or open it. `8bad3210` has probably already lost the history from before 16:30:40.
