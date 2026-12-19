# ADR-023: Every edit in the settings form is saved only with OK or Apply

**Status:** Accepted
**Date:** 2026-12-19
**Feature:** settings-changes-only-on-ok-apply
**Spec:** [Archived spec](../../specs/archived/settings-changes-only-on-ok-apply/plan.md)

## Context

The settings page followed two rules. Add, Rename, Remove, Move Up and Move Down wrote `profiles.json` and synced the Air agents as soon as the user confirmed the small dialog or clicked the arrow, and the page stayed "unmodified" (Apply disabled, Cancel undid nothing). The Terminal MCP column, the claude path and the prompt suggestions option only recorded the edit and were written by Apply or OK. The owner reported it as: renaming already saves, but the Terminal MCP click needs Apply; make everything go through OK and Apply.

## Decision

- **An account draft.** The edits of the accounts table live in `AccountDraft` (pure, immutable, in `AccountTableRules.kt`): pending renames, added accounts (temporary ids `new:N`, never equal to a real slug), removals with the "also delete data" choice, and the table order. `view(saved)` gives the rows shown, `plan(saved)` gives what Apply must write, `afterApply(plan, result)` drops what was saved. The configurable keeps `draft` and `savedProfiles` on the EDT; the table is rebuilt from them without reading the file (`refreshTable`), and rows keep their status.
- **`isModified()` and `apply()`.** `isModified()` also reports the draft, so Apply is enabled by an account edit. `apply()` plans on the EDT and writes on the one-thread `reorderExecutor`, each write in its own `runSave`, in this order: removals, renames, additions, the account order (only when every removal and addition succeeded), the Terminal MCP values (an edit made on a draft account is sent under its real id; edits of removed accounts are dropped), the claude path, the prompt suggestions option. Failed items stay in the draft and are reported with `settings.saveFailed`; items that could not be shared on an add are reported with `settings.notShared`. After the writes the table reloads from the file (only if the page is still showing, so OK does not start status checks for a closed page).
- **Cancel and reopening discard.** `reset()` also drops the draft.
- **Draft accounts.** A draft row shows "Not saved yet" (`settings.state.pending`) and is never `checked`, so Sign In and Sign Out are off for it. The duplicate-name check of the name dialogs runs against the draft view, so a name freed by a pending removal or rename can be reused.
- **Still immediate.** Sign In, Sign Out, Refresh Status, Repair Sharing, Detect and the catalog refresh are commands, not saved values.
- **Removed.** The per-click order save and its machinery (`moveEpoch`, `pendingSaves`, `withCurrentOrder`) and `runProfileChange`.
- **Texts.** The note under the table, the Terminal MCP tooltip and the README (English and Portuguese) say "OK or Apply".

## Alternatives Considered

- **Make Terminal MCP immediate, like the account actions.** Passed over: the owner asked for one rule, and OK and Apply with Cancel is the platform's expectation for a settings page.
- **Make Repair Sharing and Sign In/Out staged too.** Passed over: they run `claude` or repair files on disk and are not saved values.
- **Keep per-click saves and add undo on Cancel.** Passed over: it needs a rollback of folders, links and agent sync.

## Consequences

- Cancel now discards account edits; before, they were already saved.
- Sign In on a new account needs OK or Apply first.
- One Apply with several account edits syncs the Air agents once per service call (each `ProfileOperations` call syncs), not once in total.
- This replaces the per-click saving and the `moveEpoch` described in [ADR-008](008-settings-screen-polish.md); the rest of ADR-008 (order reaches `acp.json`, Sign In/Out by state) still holds. "Saved with Apply" in [ADR-022](022-terminal-mcp-servers-per-account.md) now reads "OK or Apply".

## Non-Obvious Constraints

- Swapping two names in one Apply (A to B and B to A) cannot be written by sequential `rename` calls: the second name is still taken in the file. Apply reports the duplicate and keeps the rename in the draft. A chain such as A to T, B to U, A to B passes the draft check but is written in map order and can fail the same way.
- The code review of this change (`specs/codereview/codereview-settings-ok-apply.md`, 2026-12-19) found no Critical or High problem and lists open items: a second Apply or OK before the first batch ends runs the same plan twice, the failure dialog shows raw exception names such as "DUPLICATE", and the pure parts of `apply()` and the failure paths of `afterApply` have no tests.
- At the time of the change, the form was not run in a running IDE (`runIde`); the tests cover only the pure rules.
