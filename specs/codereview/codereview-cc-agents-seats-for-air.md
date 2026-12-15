# Tasks: Code review — CC Agents Seats for Air (full tree)

**Branch**: air-agent-connector (no commits) **Context**: owner request 2026-12-15 (full review + switch-chat-account + AGENTS.md rules) **Target**: `src`, `bridge/src`, `shared/src`, 102 files **Base**: none (no commits) **Head**: working tree 2026-12-15 **Reviewed**: 2026-12-15 **Status**: Implemented ✅ (T001-T027 applied in 0.1.14; items under Needs Verification stay open)

## Summary

Ship after fixes. The account switch works on the common path and every AGENTS.md hard rule holds, except that a few log lines can carry paths. One upgrade bug is confirmed on the owner's machine: after the rename, profiles keep `configDir` under the legacy home, so non-default accounts lose their sign-in. The docs still describe the retired Automatic agent and the removed project settings page.

| Severity | Count |
|---|---|
| Critical | 0 |
| High | 4 |
| Medium | 12 |
| Low | 30 (tasks) + many coverage/convention notes |
| Info | see Needs Verification |

Requirement fit:

| Criterion | Status | file:line |
|---|---|---|
| Account switch as in specs/switch-chat-account.md | Partial (races and failure cleanup) | bridge/.../session/Session.kt:267-293, 537-572; claude/TranscriptTransfer.kt:32-127 |
| session list/load/delete (0.1.12) | Met, junction check open | bridge/.../acp/AcpAgent.kt:81, 146-183; session/SessionManager.kt:216-242 |
| AGENTS.md hard rules | Met except path logging | bridge/.../acp/AcpConnection.kt:175; src/.../CcAgentsSeatsForAirEnvironment.kt:65, 73 |

Not covered: diagnostics. SonarLint analysed 0 files (no Kotlin support), the IntelliJ MCP was not available, and TypeScript does not apply. Windows junction, UNC and device behaviour was read only, not run.

## Phase 1: Critical and High ⏳

- [ ] T001 [High] Migrate stored `configDir` values from legacy homes in shared/.../ProfileStore.kt (load/normalize), using CcAgentsSeatsForAirPaths.LEGACY_HOME_DIR_NAMES.
  - Problem: after the home rename, `profiles.json` keeps `configDir` under `~/.air-claude-accounts`. Confirmed on disk: codebit-5770 points at a folder that no longer exists.
  - Why: shared/.../CcAgentsSeatsForAirPaths.kt:72-87 moves the folder but does not rewrite profiles; bridge/.../session/ClaudeDirs.kt:9 and src/.../profiles/ProfileOperations.kt:95-101 use the stale path.
  - Fix direction: on load, rewrite a configDir under a legacy home to the same relative path under the current home, then persist.
  - Verify: ProfileStoreTest with a legacy absolute configDir.
- [ ] T002 [High] Stop the login process off the EDT in src/.../settings/LoginDialog.kt:141-150, 204-208 (AGENTS.md "process calls never run on the EDT").
- [ ] T003 [High] Remove the Automatic agent and the project settings page from README.md (EN+PT) and docs/manual-test.md (A2, A6, A10, line 78).
- [ ] T004 [High] Add a CHANGELOG entry for the removed Automatic agent and the project settings page.

## Phase 2: Medium ⏳

- [ ] T005 [Medium] Session.kt:525: keep `restartRequested` when a switch or option arrives during the copy or spawn (F-A02).
- [ ] T006 [Medium] TranscriptTransfer.kt: remove the entries written by a failed copy, and refuse when the real paths of source and target are the same (F-A03, F-A35).
- [ ] T007 [Medium] ToolCallMapper.kt:208-224: do not read files outside cwd, UNC or device names; no disk read during replay (F-A04, F-A15, F-B10).
- [ ] T008 [Medium] UsageText.kt:46-52: treat a window whose resetsAt has passed as reset (F-A05).
- [ ] T009 [Medium] AcpAgentInitTest.kt:112: use a temp home and shut the agent down (F-B11).
- [ ] T010 [Medium] README.md: version (F-B04), widget text "left" (F-B05), session list/load/delete and Account docs (F-B08); plugin.xml change notes path (F-B06); CHANGELOG 0.1.7-0.1.12 and the stale "History is not replayed" line (F-B07).
- [ ] T011 [Medium] SessionManagerTest: assert the account.switched chunk, the success config_option_update, usage under the new account, the limit reset, the removed-account fallback, the idle stop and the started-without-transcript branch (F-B17, F-B18, F-B53, F-B54).

## Phase 3: Low and conventions ⏳

- [ ] T012 [Low] Session.kt:270-273: switching back clears the account restart and wins over a switch in progress (F-A07, F-A08).
- [ ] T013 [Low] Session.kt:745-761: cancel pending approvals on exit (F-A11). Fail and clear pending tool calls on cancel and exit (StreamJsonMapper.kt:479, F-A10).
- [ ] T014 [Low] Session.kt:413-416: stop a runner started when a cancel arrives during spawn (F-A29). Guard each output in onLine so the turn always settles (F-A30).
- [ ] T015 [Low] SessionManager.kt:194-195: include the origin in delete holders (F-A34). Report an error when the association file is unreadable (F-A09). Refuse junctions or real paths outside projects before deleting (F-A33). Log the class name on association read failures (F-A06; the spec is amended to quarantine=false).
- [ ] T016 [Low] AcpConnection.kt: log class names only (F-A19, F-C18, Main.kt:22); checkError after stdout writes (F-A16); run session/cancel in stdin order (F-A17).
- [ ] T017 [Low] McpPermissionServer.kt:132-142: allow large approve bodies (F-A14).
- [ ] T018 [Low] ClaudeCommand.kt:165: keep the host in file:// UNC URIs (F-A12). TranscriptIndex.kt:170-174: use "<"-prefixed text as a last-resort title (F-A13). BridgeMessages.kt:40-45: map every pt locale to pt_BR (F-A18).
- [ ] T019 [Low] CcAgentsSeatsForAirEnvironment.kt:65, 73; UsageStatusBarWidget.kt:80, 89; Configurable.kt:200, 342: log class names, not paths (F-A20, F-C08). Notify when the bridge jar is missing (F-A24).
- [ ] T020 [Low] LoginDialog.kt:213: open only https URLs (F-A21).
- [ ] T021 [Low] Configurable.kt:265-276: catch sign-out failures (F-A22). Say a restart is needed when the icon setting is turned off (F-A23). Shut the status executor down on dispose (F-B30).
- [ ] T022 [Low] UsageText.kt: round once (F-A27, F-B39) and guard out-of-range resetsAt (F-A31). UsageStatusBarWidget: warn once while profiles.json is corrupt (F-B27).
- [ ] T023 [Low] ProfileOperations.remove: delete the account's usage file (F-A26).
- [ ] T024 [Low] ClaudeLocator.kt:40: require an executable on POSIX (F-A28). CcAgentsSeatsForAirPaths.kt:81-86: return the current home when a concurrent move won (F-A36).
- [ ] T025 [Low] ClaudeIconPatch.kt: fix the KDoc "opt-in" (F-C06), and set `applied` after the cache clear (F-C07).
- [ ] T026 [Low] Delete the nine unused bundle keys from both plugin bundles (F-C09).
- [ ] T027 [Low] README.md:115-118 settings.json wording (F-B33); manual-test.md:55 projects.json and session-accounts.json (F-B34).

## Needs Verification

- F-C02: tool results (rawOutput) are shown as claude produced them. The plugin reads no credentials; this is the user's own tool output. No change.
- F-C04, F-C05: the icon patch's asset and reflection scope are the owner exception in AGENTS.md:25.
- F-B09: the command probe runs on every session/new or load of a closed chat, with no cache. A cache needs Air's call pattern first.
- F-A25 (corrupt state.json leaves stale acp.json keys), F-A32 (utilization unit at 1.0), F-A37 (empty real folder at a shared item), F-A38 (remove with an open chat), F-A17 (cancel ordering): these depend on external behaviour.
- Remaining Low perf items F-B19 to F-B31 (except B27 and B30), test-coverage items F-B36 to F-B67 (except those in T011), and convention notes F-C10 to F-C20: coverage and style gaps with no failing behaviour. Left for later.

## Diagnostics Coverage

| Source | Status | Notes |
|---|---|---|
| SonarLint | ran, 0 files analysed | Kotlin, properties and xml are not supported |
| TypeScript | skipped | no TS/JS files |
| IntelliJ | skipped | IDE MCP tool not available in the session |

Files not covered by any source: all 102.

## Not Flagged

- No credential read, copy or log in production code. Only the user's `claude` runs. No Agent SDK. Sign-in only through `claude auth login`. Stdout carries only ACP. The MCP server binds to loopback, and its token is compared in constant time and never logged. Plan usage comes only from the stream. The icon patch fails silently.

## Progress Tracking

| Phase | Tasks | Done |
|---|---|---|
| 1: Critical and High | 4 | 0 |
| 2: Medium | 7 | 0 |
| 3: Low | 16 | 0 |
| Total | 27 | 0 |

---

_Generated by /ks-codereview. Read-only review; nothing implemented. Next step: `/codeadvisor-dev:implement specs/codereview/codereview-cc-agents-seats-for-air.md`_
