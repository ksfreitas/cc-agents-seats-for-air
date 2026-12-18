# Feature: Settings values pre-selected in the bar and next prompt suggestion in Air

## Status (2026-12-16)

- [x] **Item 3** (steps 2, 3, 4 and the item 3 part of step 14): implemented. `ClaudeSettingsDefaults` and the extra model in `ModeOptions` and `ClaudeCommand` (`isCustomModelId`). The pre-selection lives in `SessionManager.settingsDefaults`, which never throws: an invalid `configDir` returns the defaults. Documented in the README, the CHANGELOG, `docs/api.md` and `docs/manual-test.md` (A23). Bridge and shared tests passing.
  - Change during execution: the profile test with an invalid path failed, because `Path.of` threw `InvalidPathException`. The read was isolated in a try/catch.
  - The resolver receives `env: (String) -> String?` instead of a `Map`, and `BridgeEnvironment.variable` was created for that.
- [x] **Item 4** (steps 1, 5 to 13): implemented on 2026-12-16 and released in 0.1.30, with changes from this plan.
  - **Phase 0 overcome.** In the first 5 attempts no suggestion came. In a 3-turn conversation with `claude` 2.1.347, with `--prompt-suggestions`, `CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=1` and the input open, `{"type":"prompt_suggestion","suggestion":"…","uuid","session_id","written_at"}` came right after the `result` of turns 2 and 3, and none in turn 1.
  - **No wait and no printed line** (owner's decision). The wait of up to 5 s and the `💡 Sugestão:` of steps 8 and 14 held up Air's queue. Instead, the response closes at the `result`, and the bridge accepts the suggestion in the background for up to 5 s (`Session.SUGGESTION_WINDOW_MILLIS`). It discards the suggestion if another turn has started or if the option was turned off, and deletes `run/suggestions/<sessionId>.json` when a new turn starts.
  - **Minimum version.** The flag and the variable are only passed with `claude` 2.1.287 or newer.
  - **Plugin.** `PromptSuggestionWatcher` reads the folder every 300 ms (without `WatchService`, which on macOS only checks every few seconds). `PromptSuggestionInbox` takes the file by atomic rename, accepts only a `createdAt` within 10 s of the current time and a `sessionId` in UUID format.
  - **Filling.** `AirPromptInput` finds the tab by `getAgentSessionId` (Air 263.8311.230) or by `getThreadIdentity` (263.8311.190), calls `applyPromptText` and selects all the text. It never writes without finding the field and never replaces text that is already typed.
  - **Code review:** `specs/codereview/codereview-prompt-suggestions.md`, with 19 tasks, all resolved.
  - **Missing:** the manual test A24 in a real Air.

## Feature Description

Two improvements to the Air chat:

1. **Settings values already selected (item 3).** Today the chat bar opens with **Account default** (model), **Default** (effort) and **Ask before actions** (mode), and the bridge does not know what `claude` is going to use. With the change, when opening or loading a chat the bridge reads the Claude Code settings files and the environment variables, and leaves the effective model, effort and mode selected in the bar. The value "Default" stays in the list for anyone who wants to let `claude` decide.
2. **Next prompt suggestion (item 4).** A new option in the plugin settings, **off by default**. When on, the bridge runs `claude` with `--prompt-suggestions`, reads the `prompt_suggestion` message, prints the suggestion at the end of the response with a separator, and the plugin fills that chat's input box in Air **by reflection** and selects all the text. So typing replaces the suggestion, and Enter sends it.

## User Story

As an Air user with Claude Code, I want to see in the bar the model, the effort and the mode that my settings actually define, and I want the Claude Code next prompt suggestion to appear in the input box as it does in the terminal, so I do not have to guess the defaults or retype the next question.

## Problem Statement

- **Item 3.** The bar shows generic labels ("Account default", "Default") that hide the real value. Besides that, the bridge always passes `--permission-mode default` (`bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/ClaudeCommand.kt:90`), which **overrides** the user's `permissions.defaultMode` setting.
- **Item 4.** The terminal shows a next prompt suggestion after each response, and Air does not. `claude` 2.1.347 has `--prompt-suggestions`: in print mode with stream-json, it emits a `prompt_suggestion` message after each turn. Today the bridge does not pass the flag, and `StreamJsonMapper` would discard the message (`logIgnored`). ACP has no way to fill the client's input box, and AGENTS.md forbids reflection in Air's internal modules.

## Solution Statement

**Item 3, in the bridge.** A new reader, `ClaudeSettingsDefaults`, resolves `model`, `effortLevel` and `permissions.defaultMode` in the same priority order as Claude Code:

1. the environment variables `ANTHROPIC_MODEL` and `CLAUDE_CODE_EFFORT_LEVEL`, only for model and effort;
2. `~/.claude/settings.json`, but only when the bridge passes it with `--settings`, that is, when `configDir != null` and the file exists (same rule as `ClaudeCommand.userSettingsArgs`); passed on the command line, it wins over the project files;
3. `<cwd>/.claude/settings.local.json`;
4. `<cwd>/.claude/settings.json`;
5. `<configDir da conta>/settings.json`.

The first valid value of each key wins.

`SessionManager.createSession` applies the result to the `mode`, `model` and `effort` fields of `Session`, in `session/new` and in `session/load`, because today the load already falls back to the defaults. With the value selected, the bridge starts sending `--model` and `--effort` explicitly. The result is the same, but the value stays fixed in the chat. A model that is not in the fixed list (for example `claude-opus-5-5` or `opus[1m]`) is added as an **extra value** of the option, with the id itself as its label.

**Item 4, in four parts:**

1. **Option.** The `promptSuggestions` field (boolean, default `false`) goes into `profiles.json`, on the same model as `useIdeMcp`: getter and setter in `ProfileStore`, and a checkbox in the settings screen. The bridge already rereads `profiles.json` on each `newSession`/`loadSession` (`SessionManager.kt:47`), so there is no need to rewrite `acp.json`. The change applies to the next `claude` processes.
2. **Bridge.**
   - With the option on, `ClaudeCommand.build` adds `--prompt-suggestions`.
   - `StreamJsonMapper` maps `prompt_suggestion` to `MapperOutput.PromptSuggestion(text)`.
   - `Session`:
     1. prints `\n\n---\n💡 <rótulo do bundle> <texto>` as `agent_message_chunk` while the turn is still open;
     2. writes `~/.cc-agents-seats-for-air/run/suggestions/<sessionId>.json` (`{"sessionId","text","createdAt"}`) atomically.
   - Since the suggestion can arrive **after** the `result`, with the option on `Session` waits at most `SUGGESTION_WAIT_MILLIS` (5 s) after the `result` before closing the `session/prompt`. If the suggestion arrives after that deadline, it is not printed, but the file is still written.
3. **Plugin, watcher.** `PromptSuggestionWatcher` (application service, `Disposable`) watches the folder with `java.nio.file.WatchService` on a daemon thread, off the EDT. It only runs while the option is on. For each file: reads it, deletes it, discards it if it is more than 60 s old, and calls `AirPromptInput.fill(sessionId, text)` on the EDT.
4. **Plugin, reflection (`AirPromptInput`).** Uses only **public** methods, without `setAccessible`:
   - Walks `FileEditorManager.getInstance(project).openFiles` of each open project and finds the file whose class is `com.intellij.air.thread.view.AgentThreadViewVirtualFile` and whose `getAgentSessionId().getValue()` equals the `sessionId` (fact: Air creates this id with `new AgentSessionId(clientSession.getSessionId())`, that is, it is the ACP id).
   - Gets the components of that tab's editors and looks in the Swing tree for an instance of `com.intellij.air.frontend.session.view.gui.screen.ThreadGuiThreadScreen` (public class, `JPanel`).
   - Using the class loader of that instance, builds `com.intellij.air.shared.prompt.AgentPromptSubmittedText(text, AgentPromptTextMode.REPLACE)` (public constructor) and calls `applyPromptText(...)`, which is public and is in the interface `AgentThreadViewContent`.
   - If any class or method is missing, or if the call returns `false`, it falls back to the `com.intellij.ui.EditorTextField` (public platform API) found inside the screen, using `setText`.
   - Then, selects everything: `editor.selectionModel.setSelection(0, document.textLength)` and puts the cursor at the end.
   - **Does not overwrite a draft:** if the box already has text, it does nothing.

The reflection is isolated in a single file, explicitly allowed in the `ArchitectureRulesTest` and in AGENTS.md, and recorded in ADR-017 with the risk accepted by the owner on 2026-12-16. If Air changes, the feature stops filling the input: the plugin logs a warning only once, the suggestion stays printed in the response and nothing breaks.

## Relevant Files

**Bridge**
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/ModeOptions.kt`:
  - fixed lists `MODE_IDS` (:39), `MODEL_IDS` (:72) and `EFFORT_IDS` (:75);
  - `isValid` (:110-121) and `configOptions(settings, accounts, messages)` (:142);
  - `namedValue` (:278), which today requires one bundle key per value;
  - the extra model needs a variant without a bundle key.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/ClaudeCommand.kt`:
  - copies `MODES`, `MODELS` and `EFFORTS` (:25-29) and the `require` checks (:73-82);
  - fixed arguments (:83-91) and `userSettingsArgs` (:119-122);
  - the extra model needs to pass the `require`, and `--prompt-suggestions` goes in here.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/Session.kt`:
  - constructor (:142-158), option fields (:173-180) and `currentSettings()`;
  - `onLine` (:825-859), which closes the turn at `TurnEnd`, and `runTurn` (:472-497);
  - `sendText` (:1108-1119) and the MCP config path in `run/` (:1126).
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManager.kt`:
  - `newSession` (:93-106), `loadSession` (:151-169) and `createSession` (:274-302);
  - `setOption` (:448-475) and `configOptions` (:504-514).
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/ClaudeDirs.kt`: `claudeDirOf(profile, paths)`.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/StreamJsonMapper.kt`:
  - `MapperOutput` (:16-48);
  - `mapLocked` (:199-225), with the new branch for `prompt_suggestion`;
  - `mapSystem` (:249-268).
- `bridge/src/main/resources/i18n/bridge.properties` and `bridge_pt_BR.properties`: the suggestion label.

**Shared**
- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/ProfileStore.kt`: the pattern of `useIdeMcp` (:118-119, :197, :217) and `ProfilesConfig`.
- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/Profile.kt`: `ProfilesConfig` (:50-56).
- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/CcAgentsSeatsForAirPaths.kt`: `runDir` (:25), where `suggestionsDir` goes.
- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/JsonFiles.kt`:
  - `readObject(path, quarantine = false)`, to never rename a user's settings file;
  - `writeObject`, which writes atomically.

**Plugin**
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/settings/CcAgentsSeatsForAirConfigurable.kt`: the `useIdeMcp` checkbox (:198-200, :113, :598-600, :252-256), as the model for the new one.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/profiles/ProfileService.kt` (:63-66) and `ProfileOperations.kt` (:99-102): `setUseIdeMcp`, as the model.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/startup/CcAgentsSeatsForAirStartup.kt`: turns the watcher on, and `catalog/CatalogAppListener.kt` turns it off in `appWillBeClosed`.
- `src/main/resources/messages/CcAgentsSeatsForAirBundle.properties` and `_pt_BR.properties`: `settings.promptSuggestions` and `settings.promptSuggestions.comment`.
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/ArchitectureRulesTest.kt`: forbids `com.intellij.air.` (:89-97) and already has a per-file exception (:100, `AirRegistryKey.kt`) that serves as the model.
- `AGENTS.md`: the paragraph about Air's internals gets the exception.

**Documentation:** `README.md` (list of the selectors, in English :83-92 and in Portuguese :300-305, plus one new section), `CHANGELOG.md` (`[Unreleased]`), `docs/api.md` (stream-json options and types), `docs/architecture.md` (suggestions channel), `docs/manual-test.md` and `docs/adr/` (the next free number is 017).

### New Files

- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/ClaudeSettingsDefaults.kt`: resolves model, effort and mode from the settings and the environment.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SuggestionOutbox.kt`: writes `run/suggestions/<sessionId>.json`.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/ClaudeSettingsDefaultsTest.kt` (JUnit 5).
- `bridge/src/test/resources/streamjson/prompt-suggestion-turn.jsonl`: fixture captured in Phase 0.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/air/AirPromptInput.kt`: the **only** file with `com.intellij.air.` class names and with reflection.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/air/PromptSuggestionWatcher.kt`: application service with the `WatchService`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/air/PromptSuggestionFile.kt`: reading and validation of the file, as a pure and testable function.
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/air/PromptSuggestionFileTest.kt` (JUnit 4).
- `docs/adr/017-prompt-suggestions-and-air-input-reflection.md`.

## Implementation Plan

### Phase 1: Foundation

- **Phase 0 (verification that blocks item 4).** Make `claude` emit a `prompt_suggestion` in `-p` mode with stream-json, capture the fixture and note the format and the order relative to `result`.
  - If no suggestion comes out, item 4 stops here and goes back to the owner; item 3 continues on its own.
  - Already tried on 2026-12-16, with no suggestion:
    - only the flag;
    - the flag with `CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=1`;
    - `initialize` with `promptSuggestions: true`;
    - the config directory of the Personal account, with `--settings`.
  - `~/.claude.json` has `promptSuggestionUnusedStreak: 21`, which suggests that `claude` stops suggesting after many ignored suggestions.
- Reader `ClaudeSettingsDefaults` and its tests.
- `promptSuggestions` in `profiles.json` (shared) and `suggestionsDir` in the paths.

### Phase 2: Core Implementation

- **Item 3:**
  - values pre-selected in `createSession`;
  - extra model in `ModeOptions` and `ClaudeCommand`;
  - tests in `SessionManagerTest` and `ClaudeCommandTest`.
- **Item 4 in the bridge:**
  - flag `--prompt-suggestions`;
  - `MapperOutput.PromptSuggestion`;
  - wait after the `result`;
  - printing with a separator;
  - `SuggestionOutbox`.

### Phase 3: Integration

- **Plugin:**
  - checkbox;
  - `PromptSuggestionWatcher`;
  - `AirPromptInput` with full selection;
  - exception in `ArchitectureRulesTest` and in AGENTS.md.
- **Documentation:** ADR-017, README in both languages, CHANGELOG, `docs/api.md`, `docs/architecture.md` and `docs/manual-test.md`.

## Step by Step Tasks

### 1. Phase 0: capture the suggestion (blocks steps 7 to 13)

- In an empty folder in `/tmp`, run `claude` with `-p --input-format stream-json --output-format stream-json --verbose --no-session-persistence --prompt-suggestions --model haiku`, with the input open for about 40 s after the first turn, in conversations of 2 or 3 turns with open questions.
- Also test with `CLAUDE_CONFIG_DIR` set to a new, empty folder, which only works if that folder already has a login. If it does not, ask the owner for a test account. This finds out whether the counter `promptSuggestionUnusedStreak` blocks the suggestion.
- **Never** reset or edit the user's `~/.claude.json` without authorization.
- Expected result:
  - the fixture `prompt-suggestion-turn.jsonl`, without personal data and with the `cwd` replaced by `CWD`;
  - the name of the text field;
  - the position relative to the `result`;
  - the time between the `result` and the suggestion.
- If there is no suggestion in 3 attempts, stop and report.

### 2. `ClaudeSettingsDefaults` (bridge)

- `data class SettingsDefaults(val model: String?, val effort: String?, val mode: String?)` and `fun resolve(cwd: Path, configDir: Path?, userHome: Path, env: Map<String, String>): SettingsDefaults`.
- Priority order: the one in the Solution Statement. `~/.claude/settings.json` only counts when `configDir != null` and the file exists.
- Reading with `JsonFiles.readObject(path, quarantine = false) { JsonObject(emptyMap()) }`. IO or JSON errors are ignored.
- Validation:
  - **model:** if the lowercase value is in `MODEL_IDS` without `default`, it becomes that id; otherwise, if it matches `^[A-Za-z0-9._:\[\]-]{1,80}$`, it is accepted as extra; otherwise, it is ignored;
  - **effort:** must be in `EFFORT_IDS` without `default`;
  - **mode:** must be in `MODE_IDS`; `manual` becomes `default`.
- Tests in `ClaudeSettingsDefaultsTest`:
  - priority across all sources;
  - `~/.claude` ignored when `configDir` is null;
  - corrupted JSON ignored and **not** renamed;
  - unknown values;
  - `manual` becomes `default`;
  - full model id;
  - environment variables.

### 3. Extra model in `ModeOptions` and `ClaudeCommand`

- `configOptions` receives `extraModel: String?` (through `SessionSettings`). When it is not null and is not in `MODEL_IDS`, a value `{value = id, name = id}` is added right after `default`.
- `isValid(MODEL_CONFIG_ID, v)` accepts `v == extraModel` of the session. `SessionManager.setOption` passes the current extra.
- `ClaudeCommand.build`: the model `require` accepts the `MODELS` or the safe pattern from step 2. `fallbackModel` keeps the current rules.
- Tests in `ClaudeCommandTest`: `--model claude-opus-5-5` is accepted; `--model "a b"` is rejected.

### 4. Pre-selection in `createSession`

- In `SessionManager.createSession`, compute `ClaudeSettingsDefaults.resolve(cwd, profile.configDir?.let(Path::of), paths.userHome, System.getenv())` and pass it to `Session` as the initial values (new parameter `initialSettings`, with a default of "everything default").
- Applies to `session/new` and to `session/load` when the session is not open. A session that is already open keeps its values.
- Switching account in the middle of the chat does not recalculate the values.
- Tests in `SessionManagerTest`:
  - with `~/.claude/settings.json` containing `{"model":"opus","effortLevel":"high","permissions":{"defaultMode":"acceptEdits"}}` (the test already writes this file, :154), `session/new` returns `currentValue` `opus`, `high` and `acceptEdits`, and `claude` receives `--model opus --effort high --permission-mode acceptEdits`;
  - `setOption("model","default")` keeps working;
  - without settings, everything stays as it is today.

### 5. `promptSuggestions` in `profiles.json` (shared)

- `ProfileStore.setPromptSuggestions(Boolean)` and the read with default `false` (same model as `useIdeMcp`, :118-119, :197, :217). New field in `ProfilesConfig`.
- `CcAgentsSeatsForAirPaths.suggestionsDir = runDir.resolve("suggestions")`.
- Test in `ProfileStoreTest`: round trip, with default `false`.

### 6. Flag in `ClaudeCommand`

- Parameter `promptSuggestions: Boolean = false`. When `true`, `args += "--prompt-suggestions"` right after `--include-partial-messages`.
- `Session` receives the value of `ProfilesConfig` read in `createSession`.
- Tests in `ClaudeCommandTest`: with and without the flag.

### 7. `MapperOutput.PromptSuggestion` (bridge)

- New `data class PromptSuggestion(val text: String) : MapperOutput`. Branch `"prompt_suggestion"` in the `when` of `mapLocked`, which reads the field confirmed in Phase 0. Empty text or only spaces produces no output.
- Matching branch in the `when (output)` of `Session.onLine` (:840), which has no `else`.
- Test in `StreamJsonMapperTest` with the fixture.

### 8. Wait after the `result` and printing

- With `promptSuggestions` on, at the `TurnEnd` of a prompt turn (not autonomous), `Session` schedules `complete` in `SUGGESTION_WAIT_MILLIS = 5000`, instead of completing right away.
- If a `PromptSuggestion` arrives before the deadline:
  - `sendText(separador + rótulo + texto)`;
  - writes the file;
  - completes right away.
- `session/cancel`, the process exit and a new prompt complete right away (without waiting).
- Suggestion outside a turn: only writes the file.
- Option off: current behavior, without waiting.
- Bridge bundle: `suggestion.label` = `Suggestion:` / `Sugestão:`. The separator is `\n\n---\n💡 **<rótulo>** <texto>`.
- Tests in `SessionManagerTest`, with a fake runner:
  - the suggestion is printed before the response of `session/prompt`;
  - without a suggestion, the response comes out within about 5 s;
  - a cancel during the wait returns `cancelled` right away;
  - with the option off, the response comes out without waiting and nothing is written.

### 9. `SuggestionOutbox` (bridge)

- `write(sessionId, text)`:
  - validates the `sessionId` with `^[A-Za-z0-9-]{1,64}$`;
  - writes `{"sessionId","text","createdAt"}` with `JsonFiles.writeObject` (atomic) to `suggestionsDir/<sessionId>.json`;
  - creates the folder if it is missing;
  - IO errors only go to the log.
- Tests: writes, overwrites and rejects an invalid id.

### 10. Option in the settings screen (plugin)

- Checkbox `settings.promptSuggestions` with the comment `settings.promptSuggestions.comment`, in both languages. The comment warns that:
  - each suggestion is an extra call to the model;
  - filling uses internal parts of Air and may stop working in an update;
  - it applies to the next chats or after restarting the process.
- Saves on a pool thread (`ProfileService.setPromptSuggestions`, modeled on `setUseIdeMcp`). After saving, turns the `PromptSuggestionWatcher` on or off.

### 11. `PromptSuggestionFile` and `PromptSuggestionWatcher` (plugin)

- **`PromptSuggestionFile.parse(json: String, now: Long): Suggestion?`** (pure function):
  - rejects invalid JSON, a `sessionId` outside the pattern and empty text;
  - rejects files more than 60 s old;
  - cuts the text at 4000 characters.
- **Watcher:**
  - service `@Service(APP)`, `Disposable`;
  - `start()` creates the folder, processes the files that already exist and registers `ENTRY_CREATE`/`ENTRY_MODIFY` on a daemon thread;
  - for each file: reads, deletes, parses and calls `ApplicationManager.getApplication().invokeLater({ AirPromptInput.fill(...) }, ModalityState.any())`;
  - `stop()` closes the `WatchService`.
- **Who turns it on and off:** startup turns it on if the option is active; `CatalogAppListener.appWillBeClosed` and turning the option off turn it off.
- Tests in `PromptSuggestionFileTest`.

### 12. `AirPromptInput` (plugin, reflection)

- **`fill(sessionId, text)`**, called on the EDT:
  1. For each `ProjectManager.getInstance().openProjects`, walk `FileEditorManager.getInstance(project).openFiles` and keep the files whose `javaClass.name == "com.intellij.air.thread.view.AgentThreadViewVirtualFile"`. Call `getAgentSessionId` and then `getValue` with `getMethod` (public) and compare with the `sessionId`.
  2. For each `FileEditor` of the tab, look in the Swing tree for the component whose class is named `com.intellij.air.frontend.session.view.gui.screen.ThreadGuiThreadScreen`. The terminal screen (TUI) is left out.
  3. Find the `EditorTextField` of the input box inside the screen (`UIUtil.findComponentsOfType`). If the current text is not empty, stop: it is a draft from the user.
  4. With `screen.javaClass.classLoader`: `Class.forName("com.intellij.air.shared.prompt.AgentPromptTextMode", false, cl)`, get the constant `REPLACE`, build `AgentPromptSubmittedText(String, AgentPromptTextMode)` and call `applyPromptText`.
  5. Fallback: if there is a `ReflectiveOperationException`, `LinkageError` or a `false` return, use `editorTextField.text = text`.
  6. Select everything: `editorTextField.editor?.let { it.selectionModel.setSelection(0, it.document.textLength); it.caretModel.moveToOffset(it.document.textLength) }`.
  7. Do not request focus.
- **Failures:** one `LOG.warn` per kind of failure, once per IDE session (atomic flag). Never throw an exception out.
- **Forbidden:** `setAccessible`, `trySetAccessible`, `isAccessible = true`, reading private fields (`inputArea`, `ref`), `Unsafe`, declaring a dependency on the Air plugin or the namespace `jetbrains`.

### 13. Exception in `ArchitectureRulesTest` and AGENTS.md

- **In the test:** allow `com.intellij.air.` only in `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/air/AirPromptInput.kt`, modeled on the exception for `AirRegistryKey.kt` (:100). Add a test that fails if another file uses the prefix. The other rules still apply to all files, including this one.
- **In AGENTS.md:** in the paragraph on Air's internals, add that the only exception is `air/AirPromptInput.kt`, which fills the chat input box by reflection, only with public methods and without `setAccessible`, behind an option that is off by default; decided by the owner on 2026-12-16, with the risk of breakage accepted (ADR-017).

### 14. Documentation

- **ADR-017** (`docs/adr/017-prompt-suggestions-and-air-input-reflection.md`): context, decision, classes used, fallback, risk and how to turn it off.
- **README**, in English and Portuguese:
  - selectors showing the value of the settings;
  - the new option and the extra cost.
- **`CHANGELOG.md`** (`[Unreleased]`).
- **`docs/api.md`:**
  - pre-selected options and extra model value;
  - `prompt_suggestion`;
  - `run/suggestions/`.
- **`docs/architecture.md`:** the bridge → plugin channel, by file.
- **`docs/manual-test.md`:** new cases (see Testing Strategy).

### 15. Run the Validation Commands

## Testing Strategy

### Unit Tests

- **Bridge (JUnit 5):**
  - `ClaudeSettingsDefaultsTest`;
  - `ClaudeCommandTest`: extra model, `--prompt-suggestions` and the rule for `--permission-mode` coming from the settings;
  - `StreamJsonMapperTest`: the fixture `prompt-suggestion-turn.jsonl`;
  - `SessionManagerTest`: pre-selection in new and load, `setOption` with the extra model, wait, printing, cancel during the wait and option off;
  - `SuggestionOutbox` tests.
- **Shared (JUnit 5):** `ProfileStoreTest`, for `promptSuggestions`.
- **Plugin (JUnit 4):**
  - `PromptSuggestionFileTest`;
  - `ArchitectureRulesTest`, with the new exception;
  - `BundleParityTest` and `BundleKeysInCodeTest`, which cover the new keys.

### Integration Tests

- `AcpAgentFlowTest`: `session/new` with user settings returns the pre-selected `currentValue`s.
- **Manual in Air**, in `docs/manual-test.md`:
  1. With `"model":"sonnet"` and `"effortLevel":"medium"` in `~/.claude/settings.json`, a new chat shows **Sonnet** and **Medium** in the bar, and the bridge log shows `init model=` with Sonnet.
  2. With the suggestions option on, after a response, the separator with the suggestion appears, and that chat's input box is filled with the whole text selected. Typing replaces it, and Enter sends it.
  3. With two chats open, the suggestion goes only to the right chat.
  4. With a typed draft, the suggestion does not replace it.
  5. With the option off, no new flag is passed and no file is created in `run/suggestions/`.

### Edge Cases

- **Settings:**
  - corrupted or with the wrong type (`"model": 3`): ignored, without renaming the file;
  - model with a space or strange characters: ignored;
  - `defaultMode: "manual"`: becomes `default`;
  - the same value in several sources: the highest-priority one wins.
- **Chats and sessions:**
  - a loaded chat (`session/load`) with the session already open keeps the current values;
  - the suggestion arrives after 5 s: it is not printed, but it fills the box;
  - a suggestion during an autonomous turn only writes the file;
  - a cancel during the wait returns `cancelled` without delay.
- **Plugin:**
  - the chat is in the Agent Sessions tool window and not in an editor tab: it does not fill (documented limitation);
  - Air changes the classes: the `EditorTextField` fallback is used; without it, only the log warning;
  - two projects open: only the project whose tab has the `sessionId` is changed;
  - old files from closed sessions are discarded (more than 60 s) and deleted.

## Acceptance Criteria

1. **Item 3:**
   - with `~/.claude/settings.json` containing valid `model`, `effortLevel` and `permissions.defaultMode`, a new chat from any account opens with those three values selected;
   - `claude` receives `--model`, `--effort` and `--permission-mode` equal to them;
   - without settings, the bar and the command line stay identical to today's;
   - a model id outside the list appears as its own value in the bar and is accepted in `set_config_option`.
2. **Item 4, option off (default):** no difference in the command line, in the response or on disk.
3. **Item 4, option on:**
   - the suggestion appears at the end of the response, after `---` and the bridge language's label;
   - the response of `session/prompt` never takes more than 5 s beyond the `result`;
   - the input box of the right chat keeps the suggestion text **fully selected**, without stealing focus and without erasing a draft.
4. No use of `setAccessible`, `trySetAccessible`, `isAccessible = true` or `Unsafe`. The prefix `com.intellij.air.` appears only in `air/AirPromptInput.kt`, and `ArchitectureRulesTest` guarantees it.
5. All the new keys exist in both bundles of the corresponding module.
6. The build, the tests of the three modules and the release build (`-Prelease`) pass.

## Validation Commands

Run from the repository root, on macOS:

```bash
export JAVA_HOME=/Users/cassio/Library/Java/JavaVirtualMachines/openjdk-27.0.1.1/Contents/Home
./gradlew :shared:test :bridge:test
./gradlew test -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"
./gradlew build -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"
./gradlew build -Prelease
grep -rn "com.intellij.air\." src/main/kotlin shared/src/main/kotlin bridge/src/main/kotlin   # only air/AirPromptInput.kt
grep -rnE "setAccessible|trySetAccessible|isAccessible\s*=\s*true" src/main/kotlin shared/src/main/kotlin bridge/src/main/kotlin   # nothing
```

Then, the new manual cases of `docs/manual-test.md` in Air, with a new-version zip: `./gradlew bumpBuild` in a separate call, then the build.

## Clarification Needed

1. **Maximum wait for the suggestion after the `result`.** Default: 5 s, in a constant. A longer wait delays the end of each response when the option is on.
2. **Draft in the input box.** Default: do not overwrite; the suggestion is only printed in the response.
3. **Focus.** Default: do not pull focus to the input box. The full selection is applied, and typing replaces it when the box already has focus.
4. **Where the option lives.** Default: the plugin's settings screen, global for all accounts (`profiles.json`), and not as a per-chat selector in the bar.
5. **Switching account in the middle of the chat.** Default: keeps the current values, without recalculating from the new account's settings.
6. **Ignored sources.** Default: managed settings (`/Library/Application Support/ClaudeCode/managed-settings.json`) and the `env` block inside the settings are left out of the resolution.
7. **Item 4 if Phase 0 fails.** Default: stop item 4, deliver only item 3 and report to the owner, without trying to get around the counter `promptSuggestionUnusedStreak` in the user's `~/.claude.json`.

## Notes

- **Reflection.** It is an explicit exception to AGENTS.md, requested by the owner on 2026-12-16 with the risk accepted. `ArchitectureRulesTest` only catches literal patterns, so step 13 creates the list of allowed files.
- **Classes checked with `javap`** in Air 263.8311.230, installed in `~/Library/Application Support/JetBrains/IntelliJIdea2026.3/plugins/air-plugin`; the IDE still ships 263.8311.190:
  - `ThreadGuiThreadScreen extends JPanel implements AgentThreadViewContent`, with `public boolean applyPromptText(AgentPromptSubmittedText)`;
  - `AgentThreadViewVirtualFile extends LightVirtualFile`, with `public AgentSessionId getAgentSessionId()`;
  - `AgentPromptSubmittedText` is in `intellij.air.shared.prompt.jar`.
  - All these modules are `visibility="internal"`.
- **Marketplace.** The Plugin Verifier does not see reflection strings, so the release build should not report anything. Even so, the plugin description must not promise the filling.
- **`--permission-mode default`.** The 2.1.347 help no longer lists `default` (it is now `manual`), but the CLI still accepts it; I tested on 2026-12-16. It is out of this scope, but it deserves an item of its own.
- **No new dependencies.**
