# Tasks: Code review — issue-2-prompt-suggestions

**Branch**: main (uncommitted changes) **Context**: GitHub issue #2 **Target**: working tree, 11 files **Base**: main @ 1304b44 **Head**: 1304b44 + working tree **Reviewed**: 2026-12-19 **Status**: Done ✅

## Summary

Verdict: ship after fixes. The change does what the context asks. A chat born in Air's new-chat screen is matched through Air's session catalog, read on a pooled thread and filled on the EDT, and a tab with its own id is never looked up there. The bridge window is 30 s. No Critical or High findings. The fixes are stale docs that still say 5 s, an ADR rewritten in place against AGENTS.md, missing tests for the fill path and the catalog success path, and small robustness items in `AirPromptInput`.

| Severity | Count |
|---|---|
| Critical | 0 |
| High | 0 |
| Medium | 5 |
| Low | 9 |
| Info | 5 |

Requirement fit:

| Criterion | Status | file:line |
|---|---|---|
| 1. Fill a new-chat tab through the catalog, keep the own-id match | Met (blank id: T004) | src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/air/AirPromptInput.kt:83-95, 385-412 |
| 2. Catalog off the EDT, fill on the EDT, failures never escape and are logged once | Partial: `resolveAndFill` does not catch `LinkageError` (T002); the catalog warning names only the widget (T003) | AirPromptInput.kt:107-115, 202-211 |
| 3. Own-id tab never matched through the catalog; draft never overwritten | Met (Air 263.8311.230) | AirPromptInput.kt:411, 146 |
| 4. Bridge accepts up to 30 s; a new turn makes a waiting suggestion stale | Met | bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/Session.kt:1096-1119, 1442 |
| 5. Tests and docs describe both changes | Partial: README.md:97, docs/api.md:76 still say 5 s; fill path and catalog success path untested | T006-T014 |

Not completed: no diagnostics source covered the Kotlin files (SonarLint has no Kotlin mapping; IntelliJ MCP not connected). Runtime behaviour in Air was not exercised.

## Phase 1: Low and conventions (code) ✅

- [x] T001 [Low] [P] Rename the five new tests in src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/air/AirPromptInputTest.kt:569-630 to camelCase.
  - Problem: they use backtick sentence names; every other test in the file is camelCase.
  - Why (trace): AirPromptInputTest.kt:264, 330, 373 and about 50 others.
  - Fix direction: e.g. `newChatTabWhoseCatalogIdIsTheSuggestionSessionIsMatched`.
  - Verify: run AirPromptInputTest.
- [x] T002 [Low] Catch `LinkageError` in `resolveAndFill`, src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/air/AirPromptInput.kt:107-115.
  - Problem: only `Exception` is caught on the pooled thread; `fill` and `fillResolved` catch `LinkageError` first.
  - Why (trace): fill :95 → resolveAndFill :107 → a LinkageError (for example linking `ModalityState` at :111) escapes unlogged, against criterion 2.
  - Fix direction: add `catch (e: LinkageError)` with the same `warnedReflection` message as `fill`.
  - Verify: read the catches; run AirPromptInputTest.
- [x] T003 [Low] Make the catalog warning in `withCatalogSessionId` cover the suggestion fill, AirPromptInput.kt:202-211.
  - Problem: the message names only the usage widget, and the flag is shared, so a failed read during a fill logs a wrong cause.
  - Why (trace): resolveAndFill :109 → catalogMatches :406 → withCatalogSessionId → warnOnce(warnedCatalog, "...the usage widget uses the agent of a new chat...").
  - Fix direction: one wording for both uses.
  - Verify: read both warn calls.
- [x] T004 [Low] Treat a blank session id as missing in `sessionIdOf`, AirPromptInput.kt:240-248.
  - Problem: `""` counts as an own id in `chatTabOf`/`unresolvedChatTabs` (:392) but as no id in `agentSessionIdIn` (:285).
  - Why (trace): a new-chat tab whose id value is blank is never sent to the catalog lookup.
  - Fix direction: `takeIf { it.isNotBlank() }`; add a test with a fake whose getValue returns "".
  - Verify: AirPromptInputTest.

**Checkpoint**: ✋ `.\gradlew.bat :test --tests "*AirPromptInputTest*" --tests "*ArchitectureRulesTest*"`.

## Phase 2: Tests and docs ✅

- [x] T005 [Medium] Extract and test the draft-and-fallback rule of `fillTabs`, AirPromptInput.kt:137-157, tests in AirPromptInputTest.kt.
  - Problem: no test reaches the draft rule (criterion 3) or the plain-text fallback.
  - Why (trace): fillTabs :146 keeps a non-empty field, :148-151 falls back to `field.text`; no caller in src/test.
  - Fix direction: an internal pure function taking the current text, the suggestion, an apply lambda and a set-plain lambda; tests: "x" kept and apply not called; " " kept; apply true → no plain set; apply false → plain set.
  - Verify: AirPromptInputTest.
- [x] T006 [Medium] Test the success path of `withCatalogSessionId` through a seam, AirPromptInput.kt:190-214.
  - Problem: the simulated-catalog test rebuilds the resolver by hand, so `Class.forName` → `getInstance` → `sessionIdFromCatalog` → `copy` is untested.
  - Why (trace): AirPromptInputTest.kt:611-630 resolve lambda; tests :497-529 cover only early returns.
  - Fix direction: internal parameter `catalogClass: String = SESSION_CATALOG_CLASS`; a test fake class with a static `getInstance()`; assert "S1", and run `catalogMatches` with that resolver.
  - Verify: AirPromptInputTest and ArchitectureRulesTest.
- [x] T007 [Medium] [P] Add the bridge test "a suggestion of a finished reply is dropped while the next prompt runs", bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/SessionManagerTest.kt.
  - Problem: with the 30 s window only the busy check (Session.kt:1099) drops such a suggestion, and no test has `running` = turn 2 with `lastEndedTurn` = turn 1.
  - Fix direction: turn 1 to its result, turn 2 scripted with the suggestion line before its result, fixed clock; expect no file and "suggestion dropped: a turn is running".
  - Verify: SessionManagerTest.
- [x] T008 [Low] Pin the window edge in SessionManagerTest.kt:411-443: exactly 30_000 ms is written, 30_001 ms is dropped.
  - Why (trace): Session.kt:1103 uses `>`; the tests check only 6.2 s and 31 s.
  - Verify: SessionManagerTest.
- [x] T009 [Medium] [P] README.md:95, 97, 98: window, timing and catalog.
  - Problem: :97 still says "5-second window"; :95 keeps only the 1–2 s observation; :98 (Risk) does not name the catalog read.
  - Fix direction: 30-second; add the 2026-12-19 Windows range (0.6 to 6.2 s); name `SessionDiscoveryState` in Risk.
  - Verify: no "5-second" in README.md.
- [x] T010 [Medium] [P] docs/api.md:74, 76, 87: same three points.
  - Problem: "only within 5 s"; timing "about 1–2 s"; the fill sentence omits tabs without an id.
  - Verify: read the prompt-suggestion section.
- [x] T011 [Low] [P] docs/adr/017-settings-defaults-and-prompt-suggestions.md:40, 42: restore the original text and add a dated update.
  - Problem: the 2026-12-16 decision was rewritten in place; AGENTS.md:17 says ADRs are historical records and must not be rewritten.
  - Fix direction: restore lines 40 and 42 from HEAD; add "## Update 2026-12-19" (30 s window, catalog fill for new-chat tabs, issue #2), following ADR-015.
  - Verify: `git diff` shows only an added section.
- [x] T012 [Low] [P] docs/adr/021-usage-widget-per-chat-graph.md:35, 37: record that the suggestion fill now reads the same catalog.
  - Problem: "nothing else is affected" and "widget-only" are no longer true.
  - Fix direction: add a dated line (2026-12-19, issue #2) instead of rewriting the old text.
- [x] T013 [Low] [P] docs/manual-test.md A24 step 7 (:371) and step 12 (:376).
  - Problem: step 7 depends on the suggestion arriving after about 2 s, but it arrives 0.6 to 6.2 s after the result; step 12 has no "Expected:".
  - Fix direction: step 7 passes on the bridge log line "suggestion dropped: a turn is running" or "suggestion withdrawn: a turn started"; step 12 gets "Expected:".

**Checkpoint**: ✋ AirPromptInputTest, ArchitectureRulesTest, SessionManagerTest (the path-separator failure is known and unrelated).

## Needs Verification

- F-A01: a suggestion for reply A is accepted when it arrives after the result of reply B. claude's `prompt_suggestion` carries no turn id, so the bridge cannot tell. It needs claude to emit A's suggestion after B's result, which was not observed (stdout is ordered and the suggestion came right after its own result in every run). Not fixable in the bridge.
- F-A07 (pre-existing): a suggestion claimed while a modal dialog is open is filled after the option is turned off in that dialog. Check whether that matters; fix would be a generation counter in `PromptSuggestionWatcher`.
- F-A08: on Air 263.8311.190 the tab's own id is read only through `getThreadIdentity`, so those tabs go through the catalog lookup. Confirm whether that build has the catalog.
- F-A09 (pre-existing): `PromptSuggestionInbox` does not compare the file name with the `sessionId` inside it. Only a same-user writer could exploit it.
- F-A10 (pre-existing): a suggestion after an autonomous turn is measured from the last prompt result. Confirm whether claude sends one.
- Runtime: the catalog fill was not exercised in Air (no Air on this machine), and the reporter's Air 263.8311.230 may not have `SessionDiscoveryState`.

## Diagnostics Coverage

| Source | Status | Notes |
|---|---|---|
| SonarLint | ran, 0 files analysed | no Kotlin language mapping in the collector |
| TypeScript | ran, nothing in scope | no TS/JS files |
| IntelliJ | skipped | MCP tool not available |

Files not covered by any source: Session.kt, SessionManagerTest.kt, AirPromptInput.kt, PromptSuggestionFile.kt, AirPromptInputTest.kt.

## Not Flagged

- Threading: fill is called only from the watcher's EDT runnable; catalog read on a pooled thread; write on the EDT with `nonModal`.
- Disposed projects and closed tabs are filtered before the fill.
- Reflection uses public members only; no `setAccessible`; `com.intellij.air.` named only in AirPromptInput.kt.
- No suggestion text or session id logged.
- Performance: the catalog scan runs only for unresolved tabs (usually 0-2) once per suggestion (Info F-B13).
- The 6.2 s test's wait loop matches its sibling tests (F-B12 dropped).
- Info: KDoc "EDT:"/"Pooled thread:" prefixes (F-C05); CHANGELOG "30 s" spelling (F-C06); README Risk bullet incompleteness merged into T009.

## Dependencies & Execution Order

- T002-T006 edit AirPromptInput.kt and AirPromptInputTest.kt: one implementer, in order T004, T002, T003, T005, T006, T001 (rename last so new tests follow the style).
- T007 and T008 edit SessionManagerTest.kt: one implementer.
- T009-T013 are independent docs.

## Progress Tracking

| Phase | Tasks | Done |
|---|---|---|
| 1: Low and conventions | 4 | 4 |
| 2: Tests and docs | 9 | 9 |
| Total | 13 | 13 |

---

_Generated by /ks-codereview. Read-only review; nothing implemented. Next step: `/codeadvisor-dev:implement specs/codereview/codereview-issue-2-prompt-suggestions.md`_
