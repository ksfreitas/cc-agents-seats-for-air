# Chore: Write `CLAUDE_CODE_ENTRYPOINT=claude-vscode` to `~/.claude/settings.json`

## Chore Description

The plugin must add by itself, in `~/.claude/settings.json`, the entry `"env": { "CLAUDE_CODE_ENTRYPOINT": "claude-vscode" }`, so that Claude Code identifies that it runs inside an IDE. Requested by the owner on 2026-12-18; the purpose the owner stated is "identify the IDE". The method comes from the third-party page https://www.turboai.dev/docs/claude-code/env-vars/CLAUDE_CODE_ENTRYPOINT (updated on 2026-12-17), which says that the variable is undocumented ("not in the official reference"), is set automatically depending on the context, and can be pinned through the `env` block of `~/.claude/settings.json`. The page cites only `cli`, `vscode` and `sdk-py` as examples and does not list `claude-vscode`; the value was chosen by the owner.

Why this file reaches the bridge: every account, the default one included, runs `claude` with `--settings ~/.claude/settings.json` when the file exists (`ClaudeCommand.userSettingsArgs`, used in the chat and in `CommandProbe`). So the `env` block of this file applies to all accounts, without touching their config directories.

Rules for the write (the feature must not damage the user's file):

- **Only adds.** If `env.CLAUDE_CODE_ENTRYPOINT` already exists, with any value, nothing is changed: the user's value wins.
- **Keeps everything else.** The other keys of `env` and of the file stay as they are, in the same order. The reformatting (4-space indent from `JsonFiles.pretty`) is accepted and is documented.
- **Missing file:** it is created with only the `env` block. The `~/.claude` folder is created if it is missing.
- **Unreadable file** (invalid JSON, root that is not an object, not UTF-8) or `env` that is not an object: nothing is written and the file is not renamed (`quarantine = false`; `JsonFiles` cannot move a user's file to `.corrupt-*`). A warning in the log, with no user-facing text.
- **Symbolic link** (dotfiles): writes to the real target (`toRealPath()`), because `JsonFiles.writeObject` replaces the file with a new one and would break the link.
- **When it runs:** once per IDE session, in the startup activity, off the EDT, in its own `try`, so that a failure never blocks the following steps. A chat that is already open only uses the value when `claude` is started again.
- **No new user-facing text:** nothing goes into the bundles; failures only appear in the log.

## Relevant Files

- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/JsonFiles.kt`: `update(path, default, quarantine = false, transform)` does read, change and atomic write under a lock; it is what the feature uses. Read only.
- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/CcAgentsSeatsForAirPaths.kt`: `defaultClaudeDir` (`~/.claude`) gives the file path. Read only.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/startup/CcAgentsSeatsForAirStartup.kt`: where the call goes, next to `startPromptSuggestions()`.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/ClaudeCommand.kt` (`userSettingsArgs`, line 133): confirms that the file reaches `claude`; does not change.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/ClaudeSettingsDefaults.kt`: reads `model`, `effortLevel` and `permissions.defaultMode` from the same file; ignores the `env` block, so it is not affected. Just check.
- `README.md` (line 93 and section "Accounts and sharing", lines 171 to 174; Portuguese versions on lines 319 and 397 to 400): the sentence "the files are never changed" stops being true and the shared settings item gets the new write.
- `docs/architecture.md` (line 160, "Settings files are never written") and `docs/api.md` (line 44, "no file is changed"): adjust to say that reading the defaults never writes, and that the plugin's only write to this file is the `env` entry.
- `AGENTS.md`: one line in the conventions list, so that the exception is recorded.
- `CHANGELOG.md`: item under `[Unreleased]`, in `Added`.
- `docs/adr/018-catalog-only-connector.md`: format template for the new ADR.

### New Files

- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/IdeEntrypointSetting.kt`: pure logic, without IntelliJ, testable with JUnit 5.
- `shared/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/IdeEntrypointSettingTest.kt`: tests for it.
- `docs/adr/019-ide-entrypoint-in-user-settings.md`: decision and risks.

## Step by Step Tasks

### 1. Create `IdeEntrypointSetting` in the `shared` module

File `IdeEntrypointSetting.kt`, comments in English, without `@Serializable`, only the tree API of `kotlinx-serialization-json` (`JsonObject`, `buildJsonObject`, `JsonPrimitive`).

- `object IdeEntrypointSetting` with `const val KEY = "CLAUDE_CODE_ENTRYPOINT"` and `const val VALUE = "claude-vscode"`.
- `enum class Outcome { ADDED, ALREADY_SET, SKIPPED_UNREADABLE, SKIPPED_ENV_NOT_OBJECT }`.
- `fun ensure(settingsFile: Path): Outcome`:
  1. If `settingsFile` exists, replace it with `settingsFile.toRealPath()` (follows the symbolic link); if `toRealPath()` fails, return `SKIPPED_UNREADABLE`.
  2. Call `JsonFiles.update(path, default = { JsonObject(emptyMap()) }, quarantine = false) { root -> ... }`. Inside the transformation: if `root["env"]` exists and is not a `JsonObject`, record the result `SKIPPED_ENV_NOT_OBJECT` and return `root` unchanged; if `env` has the key `KEY`, record `ALREADY_SET` and return `root`; otherwise return `root` with `env` = the current `env` (or empty) plus `KEY to JsonPrimitive(VALUE)` at the end, keeping the order of the other keys (`JsonObject(LinkedHashMap)` copied from `root`) and record `ADDED`. The result goes into a captured local variable, since `update` returns the object, not the result.
  3. Catch `CorruptJsonException` and `IOException` and return `SKIPPED_UNREADABLE`; never throw.
- KDoc explaining that the user's existing key wins and that the file is never renamed.

### 2. Call the feature at startup

In `CcAgentsSeatsForAirStartup.execute`, right after the `startPromptSuggestions()` block and before `clearObsoletePreferences()`, add a `try { ensureIdeEntrypoint() } catch (e: Exception) { log.warn(...) }` in the same style. Write `ensureIdeEntrypoint()` as a private method with KDoc:

- Resolves `CcAgentsSeatsForAirPaths().defaultClaudeDir.resolve("settings.json")` (use the same paths instance that the rest of the class or `CcAgentsSeatsForAirEnvironment` uses, if there is one).
- Calls `IdeEntrypointSetting.ensure(...)`.
- Logs a short line with the result (`added`, `already set`, `skipped`), without the full user path beyond what the log already records, and without values of other keys.

### 3. Tests for the `shared` module

`IdeEntrypointSettingTest.kt`, JUnit 5, with `@TempDir`. Cases:

- missing file: creates the file (and the parent folder) with only `env.CLAUDE_CODE_ENTRYPOINT = "claude-vscode"`; result `ADDED`;
- file with other keys (`model`, `permissions`, `enabledPlugins`) and without `env`: all remain, in the same order, and `env` appears at the end;
- `env` with other variables: they remain and the new one is added;
- `env.CLAUDE_CODE_ENTRYPOINT` already existing with a different value (`cli`): file content byte for byte equal, result `ALREADY_SET`;
- a second call right after the first: no change (idempotent), `ALREADY_SET`;
- invalid JSON: file intact, no `*.corrupt-*` created, result `SKIPPED_UNREADABLE`;
- root that is not an object (`[]`): same;
- `env` that is not an object (`"env": "x"`): file intact, `SKIPPED_ENV_NOT_OBJECT`;
- file with UTF-8 BOM: read and updated;
- symbolic link to the real file (skip the test on Windows with `assumeTrue`): the link is still a link and the target was changed.

### 4. Documentation

- `README.md`, in English and Portuguese: in the sentence on line 93 (and 319), replace "the files are never changed" with "the files are never changed, except for the one `env` entry described in Accounts and sharing". In the "Accounts and sharing" section (and "Contas e compartilhamento"), add an item at the end of the shared list: at the first start of each IDE session the plugin adds `CLAUDE_CODE_ENTRYPOINT` = `claude-vscode` to the `env` block of `~/.claude/settings.json`, to identify the IDE; an existing value there is never changed; it also applies to the `claude` in the terminal that uses this file; the file is reformatted with a 4-space indent; an unreadable file is not touched; to turn it off, the user changes this key's value (the plugin does not overwrite it), but deleting it makes the plugin put it back at the next start. Also say that the variable is undocumented by Anthropic and that the effect may change.
- `docs/architecture.md` line 160 and `docs/api.md` line 44: adjust as described in Relevant Files.
- `AGENTS.md`: add to the conventions list: "The plugin writes exactly one entry in `~/.claude/settings.json`, `env.CLAUDE_CODE_ENTRYPOINT` (see ADR-019), through `IdeEntrypointSetting`; it never changes another key and never renames that file."
- `CHANGELOG.md`, under `[Unreleased]`, new section `### Added`: "The plugin adds `CLAUDE_CODE_ENTRYPOINT` = `claude-vscode` to the `env` block of `~/.claude/settings.json` at the first start of each IDE session, so Claude Code identifies the IDE. An existing value is never changed, and an unreadable file is left alone."
- `docs/adr/019-ide-entrypoint-in-user-settings.md`, in the format of ADR-018: context (owner's request on 2026-12-18; undocumented variable), decision (write to the shared file, only add), alternatives (set the variable only in the environment of the `claude` process started by the bridge, as is already done with `CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION` in `ClaudeCommand`, which does not touch a user's file nor affect the terminal; do nothing), consequences (the terminal that uses the file starts identifying itself the same way; the file is reformatted; `settings.json.lock` appears next to the file; the value belongs to the owner and is not among the examples on the source page).

### 5. Run the validation commands

Run the Validation Commands below, in order.

## Validation Commands

```bash
export JAVA_HOME="<IDE install dir>/jbr"   # JBR 27, as in AGENTS.md
./gradlew :shared:test --tests '*IdeEntrypointSettingTest' -PplatformLocalPath="<IDE install dir>"
./gradlew test :shared:test :bridge:test -PplatformLocalPath="<IDE install dir>"
./gradlew build -PplatformLocalPath="<IDE install dir>"
git diff --stat
```

The first two confirm the new tests and zero regressions (including `ArchitectureRulesTest`, `BundleParityTest` and `BundleKeysInCodeTest`, which must not change, since there is no new text). The tests use only `@TempDir`; none touches the real `~/.claude`.

Effect check, manual, in the IDE (`runIde`), after the tests:

1. Before: `cp ~/.claude/settings.json /tmp/settings.json.bak` and `shasum -a 256 ~/.claude/settings.json`.
2. Open the IDE with the plugin, wait for startup and check `~/.claude/settings.json`: `env.CLAUDE_CODE_ENTRYPOINT` equal to `claude-vscode`, no other key changed (`diff` against the backup can only show the indent and the new block).
3. Open a new chat in an account, send a prompt and run: `grep -oh '"entrypoint":"[^"]*"' ~/.cc-agents-seats-for-air/profiles/default/claude/projects/*/*.jsonl | sort | uniq -c`. The new chat must record `claude-vscode`; the old ones stay `sdk-cli`.
4. If the new chat still records `sdk-cli`, `claude` does not apply the variable from the `env` block after setting its own entrypoint: stop and tell the owner, without changing approach on your own (the alternative is in the ADR).
5. Restore the user's file (`cp /tmp/settings.json.bak ~/.claude/settings.json`), check the checksum from step 1 and delete `/tmp/settings.json.bak` and the `~/.claude/settings.json.lock` that was created.

## Notes

- **Not verified.** No automated test proves that Claude Code respects `CLAUDE_CODE_ENTRYPOINT` coming from the `env` block; step 3 of the manual check is the only one that shows it. The source page is third-party, not Anthropic's official documentation, and says that the variable is not in the official reference.
- **Value.** `claude-vscode` is not among the examples on the page (`cli`, `vscode`, `sdk-py`). The owner chose it; the plan writes it as it is.
- **Effect on the terminal.** Since the file is global, the `claude` in the terminal that reads `~/.claude/settings.json` will also identify itself as `claude-vscode`. The owner was told about this alternative (setting the variable only in the environment of the bridge process) and kept `settings.json`.
- **Not a quota measure.** The plan makes no claim about effect on the plan's meter. The open question from the 2026-12-18 memory note (issues #97074, #112968, #105621) is still open.
- **Side effects of the write.** `JsonFiles` reformats the file (4-space indent) and leaves a `settings.json.lock` next to it in `~/.claude`.
- **Re-adding.** If the user deletes the key, the plugin puts it back at the next IDE start. An option in the Settings screen to turn the feature off is out of scope; if it is wanted, it needs a key in both bundles in `src/main/resources/messages/`.
- **Version.** No `bumpBuild` in this plan; it is only needed when a zip is delivered.

## Implementation Notes (2026-12-18)

- Steps 1 to 4 done: `IdeEntrypointSetting` (module `shared`), the call in `CcAgentsSeatsForAirStartup` (extracted as `internal fun ensureIdeEntrypoint(settingsFile)`, skipped outcomes logged at WARN), tests (`IdeEntrypointSettingTest`, 17 cases; `IdeEntrypointStartupTest`, 2 cases), `architecture.md`, `api.md`, `AGENTS.md`, `CHANGELOG.md`, ADR-019 and manual test A28. The README mentions were removed afterwards at the owner's request (2026-12-18).
- Validation: `build` and all tests pass (shared 110, bridge 499, plugin 260). Three bridge tests fail only when `CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=1` is exported in the shell, which is unrelated to this change; run with `env -u CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION`.
- Wording fixed after the review: the entry is written the first time a project opens in each IDE session (the startup activity is a `ProjectActivity`), not at the IDE start.
- Code review: `specs/codereview/codereview-ide-entrypoint-setting.md`. The one Medium finding (stack overflow on a deeply nested `settings.json`) could not be reproduced: a file with 100,000 nested `[` returns `SKIPPED_UNREADABLE` without a catch, so no catch was added and the test stays as a guard.
- Not done: the manual check in the IDE (validation step 3, now `docs/manual-test.md` A28). It is the only proof that Claude Code applies `CLAUDE_CODE_ENTRYPOINT` from the `env` block.
