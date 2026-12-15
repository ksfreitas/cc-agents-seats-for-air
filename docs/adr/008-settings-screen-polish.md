# ADR-008: The accounts table can be reordered, and the account order reaches Air's agent list

**Status:** Accepted
**Date:** 2026-12-15
**Feature:** settings-screen-polish
**Spec:** [Archived spec](../../specs/archived/settings-screen-polish/plan.md)

## Context

The order of the accounts in `profiles.json` is also the order of the agents the plugin writes to `~/.jetbrains/acp.json` (`AcpJsonSync.desiredEntries` maps the profiles in order) and of the **Account** selector in the chat. The usage tooltip lists accounts by id. The settings page had its up and down buttons disabled, so the order could not be changed, and the sign-in and sign-out buttons were always enabled, whatever the selected account's state. The docs also pointed to old settings paths.

## Decision

- **Reordering in the table.** The page enables the toolbar's Move Up and Move Down buttons on the selected row. The row moves at once in the table and the selection follows it. The default account can be moved too; its id does not change.
- **The whole order is saved, not a step.** `ProfileStore.reorder(ids)` takes the full list of ids in the displayed order. Ids not listed keep their relative order at the end, unknown and repeated ids are ignored, and unknown fields of the profile objects are kept. The last save wins, so saves are idempotent. `ProfileOperations.reorder` (called through `ProfileService.reorder`) also syncs the Air agents.
- **Saves in a serial queue.** The page saves on a one-thread executor, so quick clicks are written in order, and the reload of the accounts also reads the file on that executor, so it never reads before a queued save. A `moveEpoch` counter marks a move made while a reload was loading: that reload applies the table's current order instead of the older list from the file. The `claude` lookup and the status checks run on other threads, so they do not delay saves.
- **The order reaches `acp.json`.** `AcpJsonSync.sync` now places the plugin's keys, in the desired order, in the positions that plugin keys already occupy in `agent_servers`. Third-party servers keep their exact positions. Keys without a slot fill the remaining slots in the desired order, and what is left goes at the end. A change of order alone counts as a change (it is written, with the `acp.json.bak` backup, and the "agents updated" notice appears).
- **Sign In and Sign Out follow the state.** The row keeps the `AuthState` of the last check and whether the check answered. Sign Out is enabled only for a signed-in account; Sign In only for a checked account that is not signed in (signed out, expired or unknown); both are off without a selection and while the account is still being checked. Remove is disabled for the default account. The toolbar re-evaluates through `ActivityTracker` when a status arrives.
- **Smaller changes.** The selected account stays selected after a reload, and the first row is selected when the page opens. The sign-in method column shows a dash for `none`. A note under the table says that list changes reach Air after the IDE restarts.
- **Docs.** The settings path is written as **Settings > AI > Air > CC Agents Seats for Air** everywhere, matching the breadcrumb of the page, and **Tools > Manage Claude Accounts** for the action.

## Alternatives Considered

- **A "move one step" call (`move(id, delta)`).** Passed over: with quick clicks on separate threads the result depends on the order the threads run. Saving the full id list is idempotent.
- **Reloading the table after each move.** Passed over: every reload puts all rows back to "Checking…" and re-runs the status checks, so the table would flicker and the buttons would be off after each click.
- **The platform's default up and down actions on the table model.** Passed over: they only change the model, with no save and no sync of the agents.

## Consequences

- The order shows in Air only after an IDE restart, like add, rename and remove, because Air reads `acp.json` at startup.
- Reordering rewrites `acp.json` through `AcpJsonSync`, with the same backup and the same rules for third-party servers and unknown fields.
- The save for a move is not cancelled by closing the page; it ends on the pooled thread.
- Behavior changes for users: Sign In or Sign Out can no longer be pressed on an account in the wrong state, and Remove is no longer clickable on the default account (the message in `removeAccount()` stays as a guard).

## Non-Obvious Constraints

- Two `JsonObject` values with the same entries in a different key order are equal in kotlinx-serialization, so the plain `newRoot != root` check never sees a reordering. `AcpJsonSync` compares the key lists too.
- The platform methods for the toolbar are named `setRemoveActionUpdater`, `setMoveUpActionUpdater` and `setMoveDownActionUpdater` (not `...ActionUpdate`), as checked on the 2026.2 platform jar. `ActivityTracker` is public API, in line with the rule not to use `@ApiStatus.Internal`.
- At the time of the change, the page was not exercised in a running IDE; the checks are in the "Settings screen" section of `docs/manual-test.md`. The settings path in the docs follows the breadcrumb of a screenshot of the page, and the position of the Tools menu action was not confirmed in `runIde`.
- Released as 0.1.16.
