# Tasks: Air Claude Accounts connector

**Branch**: `air-agent-connector`
**Specs**: [spec.md](spec.md)
**Architecture**: [architecture.md](architecture.md)
**Status**: Completed ✅

## Phase 1: Mechanical rename ✅ (~1h)

⚠️ CRITICAL: blocks the following phases, because it changes the paths of all files.

- [x] T001 [US8] Move the package directories `br/com/ksfreitas/agentseats` to `br/com/ksfreitas/airclaudeaccounts` in `src`, `shared/src` and `bridge/src` (main and test).
- [x] T002 [US8] Replace the texts in all `.kt`, `.kts`, `.xml`, `.properties` files and in `gradle.properties` and `settings.gradle.kts`, in the order of the table in Decision 2.
- [x] T003 [US8] Rename the files: classes `AgentSeats*`, `ProjectSeatConfigurable` and the bundles `AgentSeatsBundle*.properties`.

**Checkpoint**: ✋ build and tests pass; the grep for `agentseats`/`Agent Seats` only finds `specs/` and the migration.

## Phase 2: Migration, settings and documentation ✅ (~1h)

- [x] T004 [P] [US8] `AirClaudeAccountsPaths.resolveHome` with the three cases and the tests (new folder exists; old one moved; none).
- [x] T005 [P] [US3] `plugin.xml`: `parentId="com.intellij.air.settings"` in both configurables, the `ManageAccountsAction` action in the Tools menu and the en and pt_BR keys.
- [x] T006 [P] [US8] AGENTS.md, README.md, CHANGELOG.md and `docs/manual-test.md`: new name, new folder, warning to uninstall "Agent Seats" and a possible new login on macOS; naming rule updated; block of the card and icon recorded.

**Checkpoint**: ✋ build, tests, `bumpBuild` and zip.

**Notes (2026-12-13)**:

- Phase 1 was redone by an agent with PowerShell, because the first one could not move folders.
- The final build passed with 300 tests and no failures, and generated `air-claude-accounts-0.1.2.zip`.
- The settings path in the documents was corrected to Settings > AI > Air, because the Air page is inside the "AI" group.

## Dependencies & Execution Order

Phase 1 comes before everything. In Phase 2, T004, T005 and T006 touch different files and run in parallel.

## Implementation Strategy

The rename is done by a single agent, because it is mechanical and touches everything. Then, three agents in parallel.

## Progress Tracking

⏳ Not Started · ⏰ In Progress · ✅ Completed
