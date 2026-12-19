# Tasks: Per-account mascot color

**Branch**: `main` **Specs**: [spec.md](spec.md) **Architecture**: [architecture.md](architecture.md), [contracts.md](contracts.md) **Status**: In Progress ⏰ (implementation done; manual runIde checks pending)

Story map: US-001 settings column · US-002 picker · US-003 widget · US-004 palette contrast and color blindness (Foundational) · US-005 upgrade safety (Foundational + Phase 4) · US-006 chat tab and account switch. Tests are included because SC-002 to SC-005 ask for automated checks; each test task comes before the code it checks and must fail first.

Conventions for every task: Kotlin, comments in English, user-visible text only in `CcAgentsSeatsForAirBundle.properties` and `_pt_BR` (same keys in both), JSON only through the kotlinx tree API, no `com.intellij.air.` names outside `air/AirPromptInput.kt`, no file IO on the EDT, `shared` tests JUnit 5, plugin tests JUnit 4. Paths below drop the package prefix `br/com/ksfreitas/ccagentsseatsforair/`.

## Phase 1: Spike in a running Air ⏳ (~2.5h)

Goal: settle the two unverified Air behaviors from architecture.md (Risks) before building on them. Spike code is throwaway and is reverted at the end of the phase; only the Notes below are kept.

- [ ] T001 Spike the catalog version suffix: temporarily make `src/main/kotlin/catalog/CatalogComposer.kt` give the second account `version = "<pluginVersion>+blue"` and an `icon` URL ending in `/icon-blue.svg`, and make `src/main/kotlin/catalog/LocalCatalogServer.kt` answer that path with the mascot SVG whose fill is `#2F80ED`. Run `./gradlew.bat runIde`, install both agents, then check and note: picker icon color; whether Air shows an update dot, asks for Install/Update, or rejects the entry; whether an existing chat of that agent still opens and runs; what folder appears under `air/acp-agent-icons/<agentId>/`. (skipped: see Phase 1 Notes)
- [ ] T002 If `+` fails in T001, repeat T001 with `-c.blue` and with `.1` style suffixes and note which one Air accepts without an update prompt. (skipped: see Phase 1 Notes)
- [ ] T003 Spike the tab path: add a throwaway `FileIconPatcher` (registered as `com.intellij.fileIconPatcher` in `plugin.xml`) that, for files where `AirPromptInput.chatTabOf(file) != null`, returns `IconUtil.filterIcon(baseIcon, { /* map #D97757 to #2F80ED */ }, null)`. In runIde check: does the chat tab turn blue; does Air's activity dot still show while a reply streams; does the recolor look right at 100 % and 200 % scale; is the picker unaffected. (skipped: see Phase 1 Notes)
- [ ] T004 In the same spike, from a 2 s timer call `FileEditorManagerEx.getInstanceEx(project).updateFilePresentation(file)` for open chat files while the patcher alternates two colors; note whether the tab repaints without user action. If not, try `FileStatusManager.getInstance(project).fileStatusChanged(file)` and note the result. (skipped: see Phase 1 Notes)
- [ ] T005 Run `./gradlew.bat verifyPlugin` with the spike code and note any internal or deprecated API reported for `FileIconPatcher`, `IconUtil.filterIcon` or `updateFilePresentation`. (skipped: see Phase 1 Notes)
- [ ] T006 Revert all spike code (`git checkout -- src`), record the results in "Phase 1 Notes" below, and update architecture.md Decisions 2 to 4 with the confirmed version format and refresh call. If the tab path (T003) or the version handling (T001/T002) fails, stop and bring the owner the options listed under architecture.md Risks before Phase 2. (skipped: see Phase 1 Notes)

Phase 1 Notes (2026-12-19): the runIde spike was replaced by a static analysis of the installed Air jars, because it needs someone to look at a running Air. Findings: (1) Air compares registry versions after stripping a leading `v` and everything from the first `+` (`AcpAgentInstallationStateKt#isSameVersion`), so `0.1.42` to `0.1.42+blue` is not an update and is not rejected; the icon cache folder name keeps only letters and digits (`0142` vs `0142blue`), so a new folder and a new download happen. (2) The chat tab icon comes from Air's own `FileIconProvider` (`AgentThreadViewFileIconProvider`, order=first, `resolveAgentThreadViewFileIcon`), which is part of the platform icon pipeline, so a `FileIconPatcher` applies on top of it. Still unverified at runtime: that `updateFilePresentation` repaints Air's tab on its own, and the look of the recolor at 100 % and 200 % scale (steps T030 and T038). (3) `IconUtil.filterIcon` is scheduled for removal (verifyPlugin) and `IconLoader.filterIcon` takes an `@ApiStatus.Internal` supplier, so the plugin paints recolored icons with its own `RecoloredIcon` (renders the base icon, maps palette pixels with `MascotRecolorFilter`, draws it back).

**Checkpoint**: ✋ Air behavior confirmed, decisions final

## Phase 2: Foundational ⏳ (~3h)

⚠️ CRITICAL: blocks everything below. Covers US-004 and the data half of US-005.

- [x] T007 [P] Write `shared/src/test/kotlin/shared/MascotColorTest.kt`: (a) keys and order are `orange, blue, green, purple, rose, gray`; (b) `fromKey` returns null for unknown and null input; (c) `firstUnused` returns the first key not in the set, and `ORANGE` when all are used; (d) WCAG contrast ≥ 3.0 for every color against `#FFFFFF`, `#F7F8FA`, `#1E1F22`, `#2B2D30`; (e) CIEDE2000 ≥ 8.0 for every pair under normal vision and Machado 2009 (severity 1.0, linear RGB) protanopia, deuteranopia and tritanopia matrices. Put sRGB/Lab/CIEDE2000 helpers in the test file. Confirm it fails (no class yet).
- [x] T008 Create `shared/src/main/kotlin/shared/MascotColor.kt`: enum with `key`, `hex` and `bundleKey` (`mascot.color.<key>`) for `ORANGE #D4704F, BLUE #2F80ED, GREEN #2B8C1A, PURPLE #B852A8, ROSE #D63E6E, GRAY #8C8C8C`; `companion fun fromKey(key: String?): MascotColor?`; `fun firstUnused(used: Collection<MascotColor>): MascotColor`. Run `./gradlew.bat :shared:test --tests "*MascotColorTest"` green.
- [x] T009 Add to `shared/src/test/kotlin/shared/ProfileStoreTest.kt`: a 0.1.42 file without `iconColor` loads every profile as `ORANGE` and is not rewritten; an unknown or non-string `iconColor` reads as `ORANGE`; `add` gives the first unused color (default orange → new gets blue, then green); `setIconColors` writes only the given ids and keeps other fields and unknown fields. Confirm they fail.
- [x] T010 Add `iconColor: MascotColor = MascotColor.ORANGE` to `shared/src/main/kotlin/shared/Profile.kt` (`toJson` writes `"iconColor": key`; `fromJson` uses `MascotColor.fromKey(...) ?: ORANGE`). In `shared/src/main/kotlin/shared/ProfileStore.kt`: `add` sets `iconColor = MascotColor.firstUnused(existing colors)`; add `setIconColors(values: Map<String, MascotColor>)` modeled on `setUseTerminalMcp` (`ProfileStore.kt:127-136`). Run `./gradlew.bat :shared:test` green.
- [x] T011 Add tests to `src/test/kotlin/profiles/ProfileOperationsTest.kt`: `setIconColors` persists the values and calls the agents sync (contrast with the existing Terminal MCP test at `:199`). Then add `setIconColors` to `src/main/kotlin/profiles/ProfileOperations.kt` (save, then `syncAgents()`) and `src/main/kotlin/profiles/ProfileService.kt` (delegate). Run the test class green.
- [x] T012 [P] Write `src/test/kotlin/icons/MascotRecolorFilterTest.kt` and `src/test/kotlin/icons/MascotIconsTest.kt`: the filter maps an opaque `#D97757`, an opaque `#D4704F` and a half-transparent palette pixel to the target RGB with alpha kept, and leaves `#3574F0`-ish blue badge and fully transparent pixels unchanged when the target is not that color (use a non-palette test color for the badge); `MascotIcons.svgFor(color)` contains exactly one `fill="<hex>"` for the mascot path and passes the checks of `LocalCatalogServerTest.agentAssetsIconIsAWellFormedSvg`; `svgFor(ORANGE)` differs from the resource only in the fill. Confirm they fail.
- [x] T013 Create `src/main/kotlin/icons/MascotRecolorFilter.kt` (`RGBImageFilter`; a pixel whose RGB is within a small per-channel tolerance of `#D97757` or any palette hex becomes the target RGB, alpha kept) and `src/main/kotlin/icons/MascotIcons.kt` (`RESOURCE = "/agentIcon/cc-agents-seats.svg"`, `svgFor(color): ByteArray` replacing the single fill, `of(color): Icon` = `IconUtil.filterIcon(base, { MascotRecolorFilter(color) }, null)` cached per color, `recolor(icon, color): Icon`). Make `src/main/kotlin/catalog/AgentAssets.kt` and `src/main/kotlin/usage/UsageBarsComponent.kt:137` use `MascotIcons.RESOURCE`. Run the two test classes green.
- [x] T014 Add bundle keys to `src/main/resources/messages/CcAgentsSeatsForAirBundle.properties` and `_pt_BR.properties`: `mascot.color.orange|blue|green|purple|rose|gray` (Orange/Laranja, Blue/Azul, Green/Verde, Purple/Roxo, Rose/Rosa, Gray/Cinza), `settings.column.iconColor` (Icon color / Cor do ícone), `settings.column.iconColor.tooltip` (color of this account's mascot in the agent picker, chat tabs and usage widget; the picker may update only after it is reopened), and run `./gradlew.bat test --tests "*Bundle*"`.

**Checkpoint**: ✋ Foundation ready: palette proven, colors persisted, recolored icons available

## Phase 3: US-001 Settings color column (P1) ⏳ 🎯 MVP (~3h)

**Goal**: pick a color per account, staged until OK/Apply. **Independent Test**: change a color, Apply, and see `"iconColor"` in `profiles.json`; Cancel leaves the file unchanged (SC-005).

### Tasks
- [x] T015 [US-001] Add tests to `src/test/kotlin/settings/AccountTableRulesTest.kt` for new pure functions in `AccountTableRules.kt`: `colorValue(id, pending, saved, fallback)` (pending, then saved, then fallback); `colorChanges(saved, pending)` (only differing known ids); `colorsAfterSave` (keeps edits made during the save, like `terminalMcpAfterSave`); `draftColor(savedColors, draftColorsSoFar)` = first unused across saved accounts and earlier draft additions. Confirm they fail.
- [x] T016 [US-001] Implement those functions in `src/main/kotlin/settings/AccountTableRules.kt` next to the Terminal MCP rules (`:32-81`). Run the test class green.
- [x] T017 [US-001] In `src/main/kotlin/settings/CcAgentsSeatsForAirConfigurable.kt` add `savedColors` and `pendingColors` maps (next to `savedTerminalMcp`/`pendingTerminalMcp`, `:89-95`) and a `ColumnInfo<Row, MascotColor>` `iconColorColumn` after the name column: renderer and combo editor show `MascotIcons.of(color)` plus `message(color.bundleKey)`; `setValue` writes `pendingColors` and calls `ActivityTracker.getInstance().inc()`; header tooltip `settings.column.iconColor.tooltip`; fixed width like Terminal MCP (`:119-128`). Draft-added rows show `draftColor(...)`.
- [x] T018 [US-001] Wire the column into `reset()` (clear `pendingColors`), `isModified()` (`colorChanges` non-empty), the reload/reconcile path (`showChecking`/`updateTerminalMcp` equivalent, `:617-691`), `removeAccount()` (drop the pending entry) and `apply()`: after additions, build the map with real ids (each added account always gets its shown color), call `service.setIconColors(values)` through `runSave` after Terminal MCP, then `colorsAfterSave`. Build with `./gradlew.bat compileKotlin`.
- [ ] T019 [US-001] Run `./gradlew.bat runIde` and check: column shows each mascot in its color with its name; changing it enables Apply; Cancel discards; OK writes `profiles.json`; a newly added account shows the next unused color and keeps it after OK.

**Checkpoint**: ✋ Colors chosen and saved; no visible effect outside Settings yet

## Phase 4: US-002 Picker icon per account (P1) ⏳ (~2.5h)

**Goal**: Air's agent picker shows each account's color. **Independent Test**: with two accounts in different colors, the picker shows two colors (SC-001, picker part).

### Tasks
- [x] T020 [US-002] Add tests to `src/test/kotlin/catalog/CatalogComposerTest.kt`: an orange account keeps the plugin version and `.../<version>/icon.svg`; a blue account gets the version and `icon-blue.svg` URL in the format confirmed in Phase 1; an all-orange account list composes to the same text and file name as before this feature (SC-004); the archive URL keeps the plugin version. Confirm they fail.
- [x] T021 [US-002] Add `color: MascotColor` to `CatalogAccount` in `src/main/kotlin/catalog/CatalogDeps.kt` (`:109-111` builds it from the profile) and compute the per-account `version` and `icon` in `src/main/kotlin/catalog/CatalogComposer.kt` (`agentEntry`, `:125-156`). Run the test class green.
- [x] T022 [US-002] Add tests to `src/test/kotlin/catalog/LocalCatalogServerTest.kt`: `icon-<key>.svg` for every palette key returns 200 `image/svg+xml` with that key's hex, for any version segment including the Phase 1 suffix; `icon.svg` stays orange; `icon-unknown.svg` is 404. Confirm they fail.
- [x] T023 [US-002] In `src/main/kotlin/catalog/LocalCatalogServer.kt` change `publish` to take a `Map<MascotColor, ByteArray>` (or a `(MascotColor) -> ByteArray`) and match `icon.svg` / `icon-<key>.svg` with one regex (`:107-125`); in `src/main/kotlin/catalog/AgentCatalogEngine.kt:215-218` and `src/main/kotlin/catalog/AgentAssets.kt` publish `MascotIcons.svgFor` for every color. Update `src/test/kotlin/catalog/AgentCatalogServiceTest.kt:545-548`. Run `./gradlew.bat test --tests "*catalog*"` green.
- [ ] T024 [US-002] runIde: change an account to blue, Apply, reopen the picker; note how long until the color shows and whether any Install/Update prompt appears (must match Phase 1 Notes).

**Checkpoint**: ✋ Picker colored per account

## Phase 5: US-006 Chat tab color and instant switch (P1) ⏳ (~3.5h)

**Goal**: every plugin chat tab shows its current account's color; an Account switch repaints it within about half a second (D6). **Independent Test**: switch a chat's account and watch the tab change color without reopening (SC-001, tab part).

### Tasks
- [x] T025 [US-006] Write `src/test/kotlin/icons/AccountColorIndexTest.kt` for a pure `AccountColorIndex.Snapshot` built from profiles, the agent-id map (`ChatAccountResolver.agentProfiles`) and session accounts: pending (if a known profile) beats account, which beats the agent's own profile; unknown profile ids are skipped; unknown agent and no session → null; a removed profile → null. Confirm it fails.
- [x] T026 [US-006] Create `src/main/kotlin/icons/AccountColorIndex.kt`: app `@Service` holding a volatile `Snapshot`; `reload()` (pooled thread only) reads `ProfileStore` and `session-accounts.json` through `SessionAccountLookup`/`ChatAccountResolver`; `colorOf(agentId, sessionId): MascotColor?` reads memory only. Run the test green.
- [ ] T027 [US-006] In `src/main/kotlin/air/AirPromptInput.kt` add, if `chatTabOf` is too heavy for icon calls, a cheap `pluginChatTabOf(file)` that returns `(agentId, sessionId?)` only for this plugin's agents, using the same public members (no new Air class names, no IO). Keep `ArchitectureRulesTest` green. (skipped: chatTabOf is already cheap and never throws)
- [x] T028 [US-006] Create `src/main/kotlin/icons/ChatTabIconPatcher.kt` (`FileIconPatcher`): for a plugin chat tab with a known color return `MascotIcons.recolor(baseIcon, color)`, else the base icon; never throws (catch and return base). Register `<fileIconPatcher implementation="...icons.ChatTabIconPatcher"/>` in `src/main/resources/META-INF/plugin.xml`.
- [x] T029 [US-006] Create `src/main/kotlin/icons/ChatTabIconRefresher.kt`: project `@Service` with `Disposable`; every 500 ms on a pooled thread stats `profiles.json` and `session-accounts.json` (reuse `UsageFilesStamp` or a two-file variant); on change, or on `FileEditorManagerListener.fileOpened`, it fills new-chat session ids with `AirPromptInput.withCatalogSessionId`, calls `AccountColorIndex.reload()`, computes the color per open plugin chat file, and on the EDT calls the refresh call confirmed in Phase 1 for files whose color changed. Start it from `src/main/kotlin/startup/CcAgentsSeatsForAirStartup.kt` (per project) and cancel the timer on dispose.
- [ ] T030 [US-006] runIde: (a) tabs of two accounts show two colors; (b) Account select in a chat repaints its tab within about 1 s, before the next message (pending); (c) a failed switch (sign-in missing) goes back to the old color; (d) Air's activity dot still shows during a reply; (e) a color change in Settings repaints open tabs at Apply; (f) chats of other agents (Air's own Claude Code, Junie) keep their icons.

**Checkpoint**: ✋ Tabs follow the chat's account

## Phase 6: US-003 Usage widget color (P2) ⏳ (~1h)

**Goal**: the status bar mascot shows the color of the account it displays. **Independent Test**: select chats of two accounts and watch the widget logo change color (SC-001, widget part).

### Tasks
- [x] T031 [US-003] Add a test (new `src/test/kotlin/usage/ChatUsageResolverTest.kt` or the existing usage test file) that `ChatUsageResolver.resolve` returns `Shown(..., color = <account color>)` for a switched (pending) chat and for an agent-id match. Confirm it fails.
- [x] T032 [US-003] Add `color: MascotColor` to `ChatUsage.Shown` in `src/main/kotlin/usage/ChatUsageResolver.kt` (`:8-41`), pass it through `src/main/kotlin/usage/UsageStatusBarWidget.kt` to `UsageBarsComponent.show`, and paint `MascotIcons.of(color)` in `src/main/kotlin/usage/UsageBarsComponent.kt:77-92` (orange when nothing is shown). Run `./gradlew.bat test --tests "*usage*"` green, then check in runIde.

**Checkpoint**: ✋ Widget colored

## Final Phase: Polish ⏳ (~2h)

- [x] T033 [P] Update `AGENTS.md` line 31: the read-only `chatTabOf` use also serves the chat tab icon patcher and refresher (owner request of 2026-12-19, this spec).
- [x] T034 [P] Add color-column, picker, tab and widget steps (both themes, account switch, Cancel) to the "Settings screen" checklist in `docs/manual-test.md`, and a short "Account colors" note to `README.md`.
- [x] T035 [P] Add an Unreleased entry to `CHANGELOG.md` (per-account mascot color; orange slightly darker for contrast).
- [ ] T036 Run `./gradlew.bat test`, `./gradlew.bat :shared:test`, `./gradlew.bat :bridge:test` and `./gradlew.bat verifyPlugin`; fix anything red. Done except the bridge failure above and the `-Prelease` verifyPlugin rerun (pending).
- [ ] T037 Run `/codeadvisor-dev:fix-idea-diagnostics` on the changed files and re-run T036. Pending: runs after this implementation, before the commit.
- [ ] T038 Full manual pass of `docs/manual-test.md` new steps on light and dark themes; record results in the Notes below.

## Dependencies & Execution Order

```
Phase 1 (spike) ──> Phase 2 (foundation) ──┬─> Phase 3 US-001 (settings) ──┐
                                            ├─> Phase 4 US-002 (picker) ─────┤
                                            ├─> Phase 5 US-006 (tab) ────────┼─> Polish
                                            └─> Phase 6 US-003 (widget) ─────┘
```

- Phase 1 can stop the feature or change Decisions 2 to 4; nothing else starts before it.
- Phases 3 to 6 only need Phase 2; they touch different files and can run in parallel. Without Phase 3, colors can be set by hand in `profiles.json` to test Phases 4 to 6.
- Inside Phase 2: T007 ∥ T012 (different modules); T008 → T009/T010 → T011; T013 after T012. T014 is independent.
- Same-file chains with no `[P]`: T017 → T018 (Configurable), T020 → T021 and T022 → T023 (catalog files), T028 → T029 (plugin.xml and startup).

## Implementation Strategy

- MVP = Phases 1 to 3 plus Phase 5 (~11.5h): what the owner asked for most directly is the color choice and the tab that follows the account. Phase 4 (picker) and Phase 6 (widget) complete the visible surfaces.
- Each phase ends with a runIde check; ship nothing until Polish passes, and bump the build with `bumpBuild` before any zip goes out (AGENTS.md).
- Total estimate: ~17.5h (spike 2.5, foundation 3, settings 3, picker 2.5, tab 3.5, widget 1, polish 2).

## Progress Tracking

⏳ Not Started · ⏰ In Progress · ✅ Completed — update as you go, including the Notes sections per phase.

**Notes**:

- Tests: root `:test` 444 tests green, `:shared:test` green. `:bridge:test` has 1 failure that also fails on a clean HEAD (51a9839): `SessionManagerTest` 'an account switch scheduled during the failed start applies to the restart' (config dir path with `/` vs `\` on Windows); it belongs to the earlier prompt-suggestion commit, not to this feature.
- verifyPlugin: against 263 the plugin was compatible; the only finding of this feature was the scheduled-for-removal `IconUtil.filterIcon`, now removed. Against 262 the verifier reports `FileEditorManager.Companion` unresolved in `AirPromptInput`, `UsageStatusBarWidget` and the new `ChatTabIconRefresher`: that is an artifact of compiling against the local IDE and is re-checked with a `-Prelease` build (compiled against platformVersion) before the release.
- Pending manual checks (owner): T019, T024, T030, T038 in a running Air.
- Decisions taken without the owner (user said to decide): skip the visual spike, use static analysis; keep the AGENTS.md exception wording of T033; icon.svg for orange now serves #D4704F.
