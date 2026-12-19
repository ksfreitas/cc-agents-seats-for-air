# Tasks: Share the terminal's user-scope MCP servers with each account

**Branch**: `share-user-mcp-servers` **Specs**: [spec.md](spec.md) **Architecture**: [architecture.md](architecture.md) **Contracts**: [contracts.md](contracts.md) **Status**: Not Started ⏳

Story groups:
- **G1 (US-001 + US-004)**: the bridge passes the terminal's file, with the silent retry. This is the MVP: with the default "on", it already solves issue #1 without any UI.
- **G2 (US-002 + US-003 + D6)**: the Settings column and the removal of `useIdeMcp`.

Tests come before the code they verify, following the repo's habit of shipping every change with tests. Each one must be seen failing first.

Build and test commands follow AGENTS.md. Use JDK 27, plus `-PplatformLocalPath=<local IDE>` or no local path (Gradle then downloads `platformVersion`). Single module: `./gradlew :shared:test`, `./gradlew :bridge:test`, `./gradlew test`.

## Phase 1: Setup ⏳ (~0.5h)

- [x] T001 Run `./gradlew build` on the branch before any change. Record in this phase's Notes any test that already fails, so it isn't blamed on this feature later.

**Notes**:

## Phase 2: Foundational ⏳ (~2h)

⚠️ CRITICAL: blocks everything below. Both the bridge and the plugin read the new profile field.

- [x] T002 Add the failing tests in `shared/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/ProfileStoreTest.kt`:
  - (a) A profile object without `useTerminalMcp` loads as `true`.
  - (b) `"useTerminalMcp": "x"` (not a boolean) loads as `true`.
  - (c) `add(name)` writes `"useTerminalMcp": true` on the new profile.
  - (d) `setUseTerminalMcp(mapOf("work" to false))` changes only `work`, keeps an unknown key of that profile object (for example `"extra": 1`) and keeps the other profiles' values. Check it through `load()` and the raw file.
  - (e) An unknown id in the map is ignored, with no exception.
- [x] T003 In `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/Profile.kt`:
  - Add `val useTerminalMcp: Boolean = true` as the **last** constructor parameter of `Profile`, so the existing positional calls still compile.
  - Write it in `toJson()` as `"useTerminalMcp"`.
  - Read it in `fromJson` as `o.bool("useTerminalMcp") ?: true`, using the same JSON helper `ProfileStore.parse` uses for `promptSuggestions`.
  - Add a KDoc line in English: whether this account's chats also get the terminal's user-scope MCP servers from `~/.claude.json`.
- [x] T004 In `shared/.../shared/ProfileStore.kt`, add `fun setUseTerminalMcp(values: Map<String, Boolean>)`:
  - It uses one `JsonFiles.update(paths.profilesFile, { JsonObject(emptyMap()) }, quarantine = false)` and `normalize(old, DEFAULT_NAME)`.
  - For each raw profile object whose `id` is in `values`, it replaces only the `useTerminalMcp` key, as `rename` does at :75-77. Ids not in the file are skipped.
  - It returns through `withProfiles(root, raw)`.
  - Add a KDoc in English.
  - Then run `./gradlew :shared:test`. T002 must pass.

**Checkpoint**: ✋ The profile model carries `useTerminalMcp`, and `:shared:test` passes.

**Notes**:

## Phase 3: G1, the terminal's servers in every chat, never breaking it (P1) ⏳ 🎯 MVP (~5h)

**Goal**: The bridge passes `~/.claude.json` to `claude`, putting it before the generated file, when the account's value is on. If `claude` rejects it, the same turn restarts silently without it.
**Independent Test**: `./gradlew :bridge:test`, plus a manual chat on an account with a user-scope server in the terminal (T026).

### Tasks

- [x] T005 [P] [G1] Create `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/TerminalMcpTest.kt` (JUnit 5, `@TempDir`). Its tests use a temp `userHome`, and some of them create `<userHome>/.claude.json` containing `{}`. `configPath(wanted, configDir, userHome, gate)` must return:
  - the absolute `<userHome>/.claude.json` when wanted, `configDir != null`, the file exists and the gate is clear;
  - null when `wanted == false`;
  - null when `configDir == null`;
  - null when the file is missing;
  - null after `gate.reject(path)`;
  - the path again after the file's mtime changes (`Files.setLastModifiedTime`) or its size changes;
  - the path after `gate.clear()`.
- [x] T006 [G1] Create `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/TerminalMcp.kt` with:
  - `class TerminalMcpGate`, thread-safe (synchronized), holding at most one fingerprint `(path, size, lastModified)`.
    - `fun usable(path: Path): Boolean` is false only when the current size and mtime equal the stored ones.
    - `fun reject(path: Path)` stores the current fingerprint, and does nothing if the file can't be stat'ed.
    - `fun clear()`.
  - `object TerminalMcp` with `fun configPath(wanted: Boolean, configDir: String?, userHome: Path, gate: TerminalMcpGate): Path?`.
  - Only `Files.isRegularFile`, `Files.size` and `Files.getLastModifiedTime` may touch the file. Never open it. Say so in an English KDoc that cites AGENTS.md's credentials rule.
  - Then T005 passes.
- [x] T007 [P] [G1] In `bridge/src/test/kotlin/.../bridge/claude/ClaudeCommandTest.kt`, add tests for a `terminalMcpConfig` path:
  - The argv contains `"--mcp-config", <terminal abs path>, <generated abs path>, "--permission-prompt-tool", …` in that exact order.
  - With `terminalMcpConfig = null` the argv is unchanged. `fixedFlagsAppearInOrder` keeps passing.
- [x] T008 [G1] In `bridge/src/main/kotlin/.../bridge/claude/ClaudeCommand.kt`:
  - Add the parameter `terminalMcpConfig: Path? = null` to `build`, right after `mcpConfig`.
  - Emit `--mcp-config`, then `terminalMcpConfig.toAbsolutePath()` when it is non-null, then the generated file, then `--permission-prompt-tool` as today.
  - Add an English comment: the generated file goes last so that it wins name clashes (`claude` keeps the last definition), and a terminal server therefore can't shadow the permission server.
  - Then T007 passes.
- [x] T009 [G1] Extend the fakes in `bridge/src/test/kotlin/.../bridge/session/SessionManagerTest.kt`:
  - Add a way to make a `FakeRunner` exit with `(code, tail)` **inside `start()`**, before any `writeLine`, to model `claude` dying at launch.
  - Add a way to script per-launch behavior, for example a queue of scripts consumed by successive `create` calls.
  - Keep every existing test green.
- [x] T010 [G1] Add the failing tests in `SessionManagerTest.kt`. Each uses a temp user home with `.claude.json` = `{}` and a profile with a non-null `configDir`.
  - (a) Value on: the launch argv has the terminal path right after `--mcp-config`.
  - (b) `useTerminalMcp: false` in profiles.json: no terminal path.
  - (c) The first launch exits 1 with no stdout (at start, and in a variant after `writeLine`). A second launch has no terminal path and receives the same prompt line. The turn ends normally, and no `process.exited` text is sent.
  - (d) After (c), a new session's first launch has no terminal path, while the file is unchanged.
  - (e) Both launches exit early: `process.exited` is sent once, and the next launch includes the terminal path again (gate cleared).
  - (f) An exit after at least one stdout line: no retry, `process.exited` as today.
  - (g) An early exit of a launch **without** the terminal path: no retry.
  - (h) A cancelled turn: no retry.
  - (i) Turning the value off in profiles.json between two turns of an open session doesn't restart the running process. The next launch (after a forced restart, for example an option change) has no path.
- [x] T011 [G1] In `bridge/src/main/kotlin/.../bridge/session/Session.kt` `ensureProcess` (Decision 4), make the new runner current before calling `started.start(...)`:
  - Set `runner = started` under `lock` before `start`.
  - Keep `claudeStarted = true` and `lastProcessCost = 0.0` where they are, or move them together with it.
  - If `start` throws, reset `runner` to null under `lock` and rethrow.
  - Add an English comment: a `claude` that exits at launch must still be seen by `onExit`.
  - Then run the existing `:bridge:test`, which must stay green.
- [x] T012 [G1] In `Session.kt`, wire the value and the path:
  - `runPreflight` stores `terminalMcpWanted = config.find(<selected account id>)?.useTerminalMcp ?: <snapshot>.useTerminalMcp` under `lock`, the same way `suggestionsWanted` is stored.
  - `ensureProcess` computes `TerminalMcp.configPath(wanted, account.configDir, paths.userHome, terminalMcpGate)` **after** `applyPendingAccount` and passes it as `terminalMcpConfig`. Re-read the value for the account actually being launched when a pending switch changed it.
  - Remember, per runner, whether it was launched with the path, and whether it has produced a stdout line: set the flag in `onLine` when `owner === runner`.
- [x] T013 [G1] In `Session.kt`, add the early-failure branch and the retry (contracts.md, "Bridge: retry outcome").
  - `onExit`: when the owner is the current runner, was launched with the path, saw no stdout, `code != 0`, and the turn is open and not cancelled, complete the turn with an internal outcome (for example a private sentinel `StopReason` or result type). Do not send `process.exited` and do not log the stderr tail. Keep today's cleanup: `broker.cancelPending()`, `failPendingToolCalls()`, `settleBackgroundTasks()` and `invalidateLogin`.
  - `runTurn`: on that outcome, once per turn, call `gate.reject(path)` and log `log.info("terminal MCP config rejected by claude (exit N); retrying without it: <path>")`. Then start a new turn future the same way the first one was started, call `ensureProcess(claude)` and write the same `line` again.
  - If the second attempt also exits early with no stdout, `gate.clear()` runs and the user gets today's `process.exited` text.
  - Then T010 passes.
- [x] T014 [G1] In `bridge/src/main/kotlin/.../bridge/session/SessionManager.kt`:
  - Create one `TerminalMcpGate` per `SessionManager`, with a constructor parameter defaulting to a new instance so tests can inject it.
  - Pass it to every `Session` it constructs (`SessionManager.kt:291` and any other construction site).
  - Run `./gradlew :bridge:test`. Everything must be green.

**Checkpoint**: ✋ With the default value, every account's chat gets the terminal's servers, or silently runs without them when `claude` rejects the file. `:bridge:test` passes.

**Notes**:

## Phase 4: G2, the Settings column and the removal of `useIdeMcp` (P2) ⏳ (~4.5h)

**Goal**: Per-account checkbox "Terminal MCP" with a header tooltip, saved on Apply. The dead "IDE MCP tools" option is gone.
**Independent Test**: `./gradlew test`, plus `runIde`: toggle a row, check that Apply becomes enabled, then Apply, Reset and reopen.

### Tasks

- [x] T015 [P] [G2] In `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/settings/AccountTableRulesTest.kt`, add the failing tests for a pure helper:
  - `terminalMcpChanges(saved: Map<String, Boolean>, pending: Map<String, Boolean>): Map<String, Boolean>` returns only the ids whose pending value differs from the saved one. It returns empty when they are equal, or when pending holds an id that saved doesn't.
- [x] T016 [G2] Add `terminalMcpChanges` to `src/main/kotlin/.../settings/AccountTableRules.kt`, with an English KDoc. Then T015 passes.
- [x] T017 [P] [G2] In `src/test/kotlin/.../profiles/ProfileOperationsTest.kt`, add a test: `setUseTerminalMcp(mapOf(id to false))` persists the value and does **not** trigger the agent sync. Detect the sync the same way the existing tests do for `setPromptSuggestions`, or the way they count `syncAgents` calls.
- [x] T018 [G2] In `src/main/kotlin/.../profiles/ProfileOperations.kt` and `ProfileService.kt`:
  - Add `setUseTerminalMcp(values: Map<String, Boolean>)`, which calls `store().setUseTerminalMcp(values)` with no `syncAgents()`. The KDoc says the bridge rereads profiles.json on each turn.
  - Remove `setUseIdeMcp` from both.
  - T017 passes once T022 compiles.
- [x] T019 [P] [G2] In `src/main/kotlin/.../acp/AcpJsonSync.kt`:
  - Remove `AcpAgentEntry.useIdeMcp` and the `"use_idea_mcp"` output.
  - In `src/test/kotlin/.../acp/AcpJsonSyncTest.kt`, delete `useIdeMcpFollowsTheProfilesFlag` and drop the `useIdeMcp` argument from its helpers (:44-56).
- [x] T020 [P] [G2] Bundles: add the keys below and delete `settings.useIdeMcp` and `settings.useIdeMcp.comment` in both files. Keep the files' existing key order and apostrophe style (`’`).

  `src/main/resources/messages/CcAgentsSeatsForAirBundle.properties`:
  - `settings.column.terminalMcp=Terminal MCP`
  - `settings.column.terminalMcp.tooltip=<html>Also give this account’s chats the MCP servers you added in the terminal (user scope, ~/.claude.json), under their own names.<br>Project servers in .mcp.json are always loaded. Servers stored per project in ~/.claude.json are not shared.<br>A server that signs in with OAuth asks for a sign-in once per account.<br>Saved with Apply. Applies to new chats, and to open chats the next time Claude Code restarts.</html>`

  `CcAgentsSeatsForAirBundle_pt_BR.properties`:
  - `settings.column.terminalMcp=MCP do terminal`
  - `settings.column.terminalMcp.tooltip=<html>Dá também aos chats desta conta os servidores MCP que você adicionou no terminal (escopo de usuário, ~/.claude.json), com os nomes de lá.<br>Os servidores de projeto do .mcp.json sempre são carregados. Os servidores guardados por projeto no ~/.claude.json não são compartilhados.<br>Um servidor que faz login por OAuth pede o login uma vez em cada conta.<br>Salvo com Aplicar. Vale para novos chats e, nos chats abertos, na próxima vez que o Claude Code reiniciar.</html>`
- [x] T021 [G2] In `shared/.../shared/Profile.kt` and `ProfileStore.kt`, remove `ProfilesConfig.useIdeMcp`, `ProfileStore.setUseIdeMcp`, and the `useIdeMcp` lines in `withProfiles` and `parse`. Then:
  - Update `ProfileStoreTest`: the legacy test at :266-285 asserts that a file **with** `"useIdeMcp": false` still loads, and that the key survives a rewrite (`withProfiles` keeps unknown root keys). Remove the `setUseIdeMcp` asserts.
  - Fix every positional `ProfilesConfig(...)` call: `AccountTableRulesTest.kt:71, 84, 97, 108` (including the `result.useIdeMcp` assert at :113), `AcpJsonSyncTest.kt:44` and `ProfileStore.kt:221`.
- [x] T022 [G2] In `src/main/kotlin/.../settings/CcAgentsSeatsForAirConfigurable.kt`:
  - Remove the `useIdeMcp` checkbox row (:192-196), `useIdeMcpValue`, `savedUseIdeMcp`, and their uses in `apply` (:240-257) and `showChecking` (:574-577).
  - Add `savedTerminalMcp` and `pendingTerminalMcp` (`MutableMap<String, Boolean>`). `showChecking(bindValues = true)` fills `saved` from `config.profiles` and clears `pending`. A plain reload without `bindValues` keeps `pending` and refreshes `saved` only for ids with no pending entry.
  - Add `terminalMcpColumn = object : ColumnInfo<Row, Boolean>(message("settings.column.terminalMcp"))` with these overrides:
    - `valueOf` returns `pending[id] ?: saved[id] ?: row.profile.useTerminalMcp`;
    - `setValue` sets `pending[id]` and calls `ActivityTracker.getInstance().inc()`;
    - `isCellEditable` is true;
    - `getColumnClass` is `java.lang.Boolean::class.java`;
    - `getTooltipText` returns `message("settings.column.terminalMcp.tooltip")`.
  - Add the column as the 4th in `ListTableModel` and give it a narrow width (preferred and max set from the header text width).
  - `isModified()` = `super.isModified() || terminalMcpChanges(saved, pending).isNotEmpty()`.
  - In `apply()`, compute the changes with `terminalMcpChanges` and save them through `runSave(failures) { service.setUseTerminalMcp(changes) }` with the other saves. On success, copy them into `saved` and remove them from `pending`. Keep the early return only when nothing at all changed.
  - Update the class KDoc at :58: account actions take effect at once, while the executable path, prompt suggestions and the Terminal MCP column are saved with Apply.
- [x] T023 [G2] Run `./gradlew test` and `./gradlew build`. `BundleParityTest` and `BundleKeysInCodeTest` must pass, and the whole suite must be green.

**Checkpoint**: ✋ The column works in `runIde`, the old option is gone, and the full build is green.

**Notes**:

## Final Phase: Polish ⏳ (~2.5h)

- [x] T024 [P] `README.md`:
  - EN :43 and pt-BR :270: say that the terminal's user-scope MCP servers now reach accounts that have the Terminal MCP column on (the default). Per-project trust still doesn't.
  - Remove EN :171 and pt-BR :398 (the old option).
  - Add a short "Terminal MCP servers" / "Servidores MCP do terminal" note in both languages covering: the per-account column, user scope only, OAuth sign-in per account, the precedence (plugin/Air > terminal > the account's own servers), possible duplicate IDE tools, the silent fallback when `claude` rejects the file, and that the plugin never reads the file.
- [x] T025 [P] `docs/api.md`, `docs/architecture.md` and `docs/manual-test.md`:
  - `docs/api.md`: document the `useTerminalMcp` profile key (contracts.md) and drop `useIdeMcp` from :24 and :86. Leave :19 alone, because it describes the format written up to 0.1.30.
  - `docs/architecture.md`: add the terminal file to the MCP data flow.
  - `docs/manual-test.md`: add the manual cases of T026.
- [ ] T026 Manual test in `runIde`. Record the results and the measured time of a rejected start in Notes.
  - (1) Run `claude mcp add` of a harmless stdio server in the terminal. A new chat on two accounts lists it under its own name (SC-001).
  - (2) Turn one account off, then Apply and start a new chat: the server is absent there and present on the other account (SC-002).
  - (3) With no `mcpServers` key (or `~/.claude.json` renamed, for which you need the owner's consent), chats still answer (SC-003, US-004).
  - (4) The header tooltip shows, in both languages.
  - (5) A `profiles.json` from 0.1.40 loads, and all accounts are on (SC-005).
  - (6) Grep the bridge log: only the path of `~/.claude.json` appears, never its content (SC-004).
- [ ] T027 Run `/codeadvisor-dev:fix-idea-diagnostics` on the changed files, then `./gradlew build` again.

**Notes**:

## Dependencies & Execution Order

```
Phase 1 Setup ─▶ Phase 2 Foundational ─┬─▶ Phase 3 G1 (bridge) ─┐
                                       └─▶ Phase 4 G2 (plugin) ─┴─▶ Polish
```

- G1 and G2 depend only on Phase 2, and touch disjoint files (bridge vs plugin). The one exception is T021, which edits `shared`. The bridge never uses `useIdeMcp`, so the two don't conflict. Run `:bridge:test` again after T021 anyway.
- Inside G1, everything in `Session.kt` is sequential (T011 → T012 → T013). T005/T006 and T007/T008 can run in parallel with T009/T010.
- Inside G2, T015, T017, T019 and T020 are parallel (different files). T021 must come after T018, T019 and T022 have removed their uses, or the build breaks. In practice, run T018, T019, T020 and T022, then T021, then T023.

## Implementation Strategy

- **MVP = Phases 1 to 3 (~7.5h).** With the default value on, issue #1 is solved with no UI. The value is changed only by editing profiles.json by hand.
- **Then G2 (~4.5h)** adds the user control and removes the dead option.
- **Polish (~2.5h)** brings the docs and the manual check.
- **Total ≈ 14.5h.**
- A plugin zip handed to the user needs `./gradlew bumpBuild` first, in its own call (AGENTS.md). That is not part of this plan.
- The issue #1 reply happens after the release, by the owner.

## Progress Tracking

⏳ Not Started · ⏰ In Progress · ✅ Completed. Update this as you go, including the Notes section of each phase.
