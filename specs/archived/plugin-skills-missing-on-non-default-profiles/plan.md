# Bug: Plugin skills do not appear in the "/" menu of the chat for accounts that are not the default one

## Bug Description

The skills and commands of Claude Code plugins installed in `~/.claude` (for example `codeadvisor-dev:*`, `codeadvisor-git:*`, `codeadvisor-security:*`), enabled in `enabledPlugins` of `~/.claude/settings.json`, do not appear in the "/" command list of the Air chat when the conversation uses an account that is not the default one (for example `personal-3d5a`, `codebit-extra-28d8`).

- **Expected**: all accounts show the same plugin skills as the default account, with nothing installed per profile. The README promises this: "Shared by every account, with no extra step … the settings in `~/.claude/settings.json`, including enabled plugins" (`README.md:121-124`).
- **Current**: the default account shows the plugin skills, but the other accounts show only the skills from `~/.claude/skills` and the built-in commands. Bridge logs in `~/.cc-agents-seats-for-air/logs/`:
  - `bridge-default.log`: `available commands sent=85 skills=12 namespaced=34`;
  - `bridge-personal-3d5a.log`: `available commands sent=74 skills=4 namespaced=2`.
- The model, inside the chat, receives the skills normally, because the conversation process is started with `--settings ~/.claude/settings.json`. Typing the whole command by hand (for example `/codeadvisor-dev:fast:bug ...`) works. What is missing is only the list that Air shows in the "/" menu, besides the skill marking done by `SkillCatalog` for these names (`Session.setSkillNames`).

There is no need to install the plugins in each profile. It is a bug in the plugin.

## Problem Statement

The `claude` process that the bridge starts only to discover the commands (`CommandProbe`) does not receive `--settings <userHome>/.claude/settings.json`. For an account that is not the default one, `CLAUDE_CONFIG_DIR` points to `~/.cc-agents-seats-for-air/profiles/<id>/claude`, and this folder has no `settings.json` per project (`README.md:124`). Without `enabledPlugins`, the probe's `claude` loads no plugin, and the `initialize` response comes without their commands. It is this response that becomes the `available_commands_update` sent to Air.

## Solution Statement

The probe now uses the same `--settings` rule as the conversation process: with a non-null `configDir` and an existing `<userHome>/.claude/settings.json` as a regular file, it appends `--settings <caminho>`. The rule is extracted into a single function in `ClaudeCommand`, used by both sides, so that they do not diverge again. `CommandProbe` now receives `userHome` (the same `paths.userHome` that `Session` already passes to `ClaudeCommand.build`), and the probe's argv is now built by a pure, testable function.

Nothing changes for the default account (`configDir == null`), in the `SkillCatalog`, in the shared links or in the probe timeout.

## Steps to Reproduce

1. Have a plugin installed and enabled in `~/.claude` (for example `codeadvisor-dev@codebit-codeadvisor-skills: true` in `enabledPlugins` of `~/.claude/settings.json`) and a non-default account created by the plugin (for example `codebit-extra-28d8`).
2. In Air, open a new chat with the agent "Claude Code · Personal" (default account) and type `/`: the `codeadvisor-dev:*` entries appear.
3. Open a new chat with the agent of the other account and type `/`: the `codeadvisor-*` entries do not appear.
4. Check in `~/.cc-agents-seats-for-air/logs/bridge-<id>.log` the line `available commands sent=… skills=… namespaced=…`: the `namespaced` drops from about 34 to 2.
5. Reproduction outside Air, with the same request that the probe makes (the stream-json `initialize` does not call the model):

   ```bash
   cd /tmp
   P=$HOME/.cc-agents-seats-for-air/profiles/codebit-extra-28d8/claude
   REQ='{"type":"control_request","request_id":"probe_1","request":{"subtype":"initialize"}}'
   # How CommandProbe does it today (without --settings): 0 codeadvisor commands
   (echo "$REQ"; sleep 10) | CLAUDE_CONFIG_DIR=$P claude -p --input-format stream-json --output-format stream-json --verbose 2>/dev/null \
     | grep -m1 '"control_response"' | grep -o '"name":"codeadvisor-[^"]*"' | wc -l
   # How the conversation does it (with --settings): 35 codeadvisor commands
   (echo "$REQ"; sleep 10) | CLAUDE_CONFIG_DIR=$P claude -p --input-format stream-json --output-format stream-json --verbose --settings "$HOME/.claude/settings.json" 2>/dev/null \
     | grep -m1 '"control_response"' | grep -o '"name":"codeadvisor-[^"]*"' | wc -l
   ```

   Result on 2026-12-15 (claude 2.1.345): 0 without `--settings` and 35 with `--settings`. The response arrived in about 0,1 s in both cases, well below the probe's 20 s timeout.

## Root Cause Analysis

- `bridge/.../claude/ClaudeCommand.kt:106-109`: the conversation process receives `--settings <userHome>/.claude/settings.json` when `configDir != null` and the file exists. That is why the model sees the plugins.
- `bridge/.../claude/CommandProbe.kt:57-66` (`startClaude`): the probe uses only `-p --input-format stream-json --output-format stream-json --verbose`, with the environment of `ClaudeLocator.environmentFor(configDir, …)`. Without `--settings`, the `claude` reads the user settings from the account's `CLAUDE_CONFIG_DIR`, where there is no `settings.json`, so `enabledPlugins` is empty and no plugin is loaded.
- `bridge/.../session/SessionManager.kt:576-588` (`sendAvailableCommands`): the probe result is the only source of `availableCommands`. The `SkillCatalog` only marks, among the commands that `claude` returned, those that are skills. It does not add commands, so it does not make up for the gap.
- On the default account, `configDir == null`: `claude` reads `~/.claude/settings.json` by itself, and the bug does not appear. That is why the problem only shows up "when switching profile".
- The `--settings` rule was added only in `ClaudeCommand.build` when the settings sharing was done, and the probe, which has its own argv builder, was left out. No test covers the probe's argv: `CommandProbeTest` only tests `parseCommands`, and `SessionManagerTest` injects a fake probe.

## Relevant Files

- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/ClaudeCommand.kt`: the `--settings` rule (lines 106-109) is extracted into `userSettingsArgs(configDir, userHome)`, and `build` now calls it.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/CommandProbe.kt`: the interface gets the `userHome` parameter, the companion gets `probeArgs(configDir, userHome)`, and `runProbe`/`startClaude` pass `userHome` on.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManager.kt`: `sendAvailableCommands` (line 579) passes `paths.userHome` to the probe.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/CommandProbeTest.kt`: new tests for `probeArgs`.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/ClaudeCommandTest.kt`: the existing `--settings` tests (lines 197-215) still apply and protect the extraction.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManagerTest.kt`: the fake probes (lines 452, 472, 486 and 1271) now take four parameters, and a new test checks that the probe receives the bridge's `userHome`.
- `CHANGELOG.md`: entry under `## [Unreleased]` / `### Fixed`.

## Step by Step Tasks

Conventions: Kotlin, comments and KDoc in English, no new process call and no logging of command names (only counts, as today). Do not touch `SkillCatalog`, `ConfigDirLinker`, the probe timeout or the default account path.

### [x] 1. Extract the `--settings` rule into `ClaudeCommand`

- In `object ClaudeCommand`, add:

  ```kotlin
  /**
   * `--settings <userHome>/.claude/settings.json` for an account with its own config folder, so that it gets the shared
   * user settings (enabled plugins included); empty for the default account or when that file does not exist.
   */
  fun userSettingsArgs(configDir: String?, userHome: Path): List<String> {
      val settings = userHome.resolve(".claude").resolve("settings.json")
      return if (configDir != null && Files.isRegularFile(settings)) listOf("--settings", settings.toString()) else emptyList()
  }
  ```

- In `build`, replace lines 106-109 with `args += userSettingsArgs(configDir, userHome)`. The position in the argv does not change: the snippet still comes right after `--permission-prompt-tool`.

### [x] 2. Pass `--settings` to the probe

- In `CommandProbe.kt`:
  - signature: `fun commands(claude: Path, configDir: String?, userHome: Path, cwd: Path): JsonArray?`, with the KDoc saying that `userHome` is used only for the shared settings rule;
  - `DEFAULT`: `CommandProbe { claude, configDir, userHome, cwd -> runProbe(claude, configDir, userHome, cwd) }`;
  - in the companion:

    ```kotlin
    /** Arguments of the probe: the stream-json flags plus the same shared-settings rule as a chat session. */
    fun probeArgs(configDir: String?, userHome: Path): List<String> =
        listOf("-p", "--input-format", "stream-json", "--output-format", "stream-json", "--verbose") +
            ClaudeCommand.userSettingsArgs(configDir, userHome)
    ```

  - `runProbe(claude, configDir, userHome, cwd)` and `startClaude(claude, configDir, userHome, cwd)` pass `userHome` on. In `startClaude`, use `ClaudeLocator.command(claude, *probeArgs(configDir, userHome).toTypedArray())`.
  - Update the KDoc of `startClaude` ("Starts claude with the same command and environment as a session") to mention the shared settings.
- In `SessionManager.sendAvailableCommands` (line 579): `commandProbe.commands(claude, profile.configDir, paths.userHome, cwd)`.

### [x] 3. Regression tests

- `CommandProbeTest` (with `@TempDir` as home):
  - `probeArgsAddSharedSettingsForAccountWithConfigDir`: creates `<home>/.claude/settings.json`; `probeArgs("/p/claude", home)` contains `--settings` followed by `home/.claude/settings.json`, and starts with `-p --input-format stream-json --output-format stream-json --verbose`;
  - `probeArgsOmitSettingsForDefaultAccount`: with the file created, `probeArgs(null, home)` does not contain `--settings`;
  - `probeArgsOmitSettingsWhenFileMissing`: without the file, `probeArgs("/p/claude", home)` does not contain `--settings`.
- `SessionManagerTest`:
  - replace the lambdas `CommandProbe { _, _, _ -> … }` (lines 452, 472, 486 and 1271) with `CommandProbe { _, _, _, _ -> … }`;
  - new test `commandProbeReceivesTheBridgeUserHome`: a fake probe records the received `userHome` and counts down a `CountDownLatch`; after `newSession` with a non-default profile, check that the value is the manager's `paths.userHome`.
- `ClaudeCommandTest`: nothing new. The three `--settings` tests (lines 197-215) must keep passing without change.

### [x] 4. CHANGELOG

- Under `## [Unreleased]`, create `### Fixed` (if it does not exist yet in that section) with: "Accounts other than the default one now list the skills and commands of plugins enabled in `~/.claude/settings.json` in the chat's `/` menu. The command probe now gets the shared settings, like the chat itself."

### [x] 5. Run the Validation Commands

> Implemented on 2026-12-15 (`/codeadvisor-dev:implement --ff`). Steps 1-4 applied as written. The CHANGELOG entry went at the end of the `### Fixed` list of `[Unreleased]`, after "Logs no longer include file paths.". Focused tests: `CommandProbeTest` 6, `ClaudeCommandTest` 39 and `SessionManagerTest` 73, all green. Full suite (`test :shared:test :bridge:test`, with the IDE's JBR and `-PplatformLocalPath="/Applications/IntelliJ IDEA.app"`): 63 + 80 + 342 tests, no failures. The manual validation in Air is still missing, which requires a new build (`bumpBuild` + `buildPlugin`) and restarting the IDE.

## Validation Commands

```bash
# Before the fix: reproduces (0 codeadvisor commands without --settings, 35 with) — see Steps to Reproduce, step 5.

# Focused tests
./gradlew :bridge:test --tests '*CommandProbeTest' --tests '*ClaudeCommandTest' --tests '*SessionManagerTest'

# Full suite, no regressions
./gradlew test :shared:test :bridge:test

# After the fix, in Air (build installed and IDE restarted):
# 1. new chat with the agent of a non-default account, type "/" → the codeadvisor-* entries appear;
# 2. the most recent line of the account's log shows namespaced close to the default account's:
grep 'available commands' ~/.cc-agents-seats-for-air/logs/bridge-codebit-extra-28d8.log | tail -1
grep 'available commands' ~/.cc-agents-seats-for-air/logs/bridge-default.log | tail -1
```

## Notes

- **Direct answer to the question**: it is a bug, and there is no need to install the plugins in each profile. `skills/` and `plugins/` are already linked (`~/.cc-agents-seats-for-air/profiles/<id>/claude/{skills,plugins} -> ~/.claude/...`), and the conversation process already receives `--settings`. Until the fix, the skill works when typed in full (for example `/codeadvisor-dev:fast:bug …`), even without appearing in the menu.
- **Out of scope (related behavior)**: when the account of an open chat is switched with the **Account** selector, the probe does not run again (`SessionManager.kt:317` is the only `submitCommandProbe`, and `Session.applyPendingAccount`, `Session.kt:615`, does not resend the list). With the fix, all accounts start returning the same plugin list, because `~/.claude/settings.json` is shared, and the old list stays right in practice. Resending the list after the switch would be a separate change, if a real difference between accounts shows up (for example, project skills do not change with the account).
- **Secondary point observed, no change here**: `ConfigDirLinker.kt:50` does not create the link when a real `skills` or `plugins` folder already exists in the account, and does not report it in **Repair Sharing**. In the current profiles the links exist, so it is not the cause of this bug.
- No new dependency.
