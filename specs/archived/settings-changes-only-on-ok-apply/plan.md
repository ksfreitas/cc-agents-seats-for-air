# Bug: Settings changes must be saved only with OK and Apply

## Bug Description

In **Settings > AI > Air > CC Agents Seats for Air** the controls follow two different rules:

- The account table saves at once. Rename…, Add Account…, Remove… and the Move Up / Move Down buttons write `profiles.json` (and sync the Air agents) as soon as the user confirms the small dialog or clicks the arrow. The Settings dialog stays "unmodified": Apply is disabled and Cancel does not undo anything.
- The **Terminal MCP** column, the claude path field and the prompt suggestions checkbox only record the edit. They are written when the user clicks **Apply** or **OK**.

Expected: every change made in the form is saved only by **OK** or **Apply**, and **Cancel** (or reopening the page) discards it. Actual: renaming (and adding, removing, reordering) an account is persisted immediately, while the Terminal MCP click waits for Apply.

Out of scope, because they are commands and not settings: **Sign In…**, **Sign Out**, **Refresh Status**, **Repair Sharing**, **Detect** (it only fills the path field, which already waits for Apply) and the catalog **Refresh** button. They stay immediate.

## Problem Statement

`CcAgentsSeatsForAirConfigurable` mixes immediate writes (`runProfileChange` for add/rename/remove, `moveSelected` for the order) with deferred ones (`apply()` for path, prompt suggestions and Terminal MCP). The user sees two behaviors in one form and has no way to cancel an account edit.

## Solution Statement

Keep every account-list edit in an in-memory draft (the same idea the Terminal MCP column already uses with `pendingTerminalMcp`), show the draft in the table, report it through `isModified()`, and write it in `apply()`:

1. A new pure class `AccountDraft` (in `AccountTableRules.kt`, unit tested) holds the pending renames, additions, removals (with the "also delete data" choice) and the table order, and can build the list of rows to show from the saved profiles.
2. `Add`, `Rename`, `Remove`, `Move Up` and `Move Down` only change the draft and call `ActivityTracker.getInstance().inc()` so Apply is enabled.
3. `apply()` runs the draft on one pooled thread, in a fixed order (removals, renames, additions, order), together with the existing path, Terminal MCP and prompt suggestions saves. On success it clears the draft and reloads; a failure is reported with the existing `settings.saveFailed` dialog and the accounts are reloaded from the file.
4. `reset()` drops the draft, so Cancel and reopening show the saved state.
5. Texts that promise immediate effect or "Saved with Apply" are updated to "OK or Apply".

The reorder machinery that exists only to save at click time (`moveEpoch`, `pendingSaves`, the per-click save and `withCurrentOrder`) is removed. `reorderExecutor` stays, as the serial queue for `apply()` writes and reloads.

## Steps to Reproduce

1. Open **Settings > AI > Air > CC Agents Seats for Air**.
2. Select an account, click **Rename…**, type a new name, click OK in the small dialog. Do not click Apply. The new name is already in `~/.cc-agents-seats-for-air/profiles.json`, and **Apply stays disabled**. Cancel the Settings dialog: the name stays changed.
3. Click the **Terminal MCP** checkbox of an account. Nothing is written until **Apply** (or OK) is clicked. Cancel discards it.
4. Same as step 2 for **Add Account…**, **Remove…**, **Move Up** and **Move Down**: all are written at once.

## Root Cause Analysis

The account actions were written as "actions" (`runProfileChange` calls `ProfileService.add/rename/remove` on a pooled thread and then `reload(bindValues = false)`; `moveSelected` queues `ProfileService.reorder` on `reorderExecutor`), while the Terminal MCP, the path and the prompt suggestions were added later on the `BoundConfigurable` model (`isModified()` / `apply()` / `reset()`). Nothing makes the two models agree, and `isModified()` (`CcAgentsSeatsForAirConfigurable.kt:265`) knows only the DSL-bound values and `terminalMcpChanges(...)`.

## Relevant Files

- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/settings/CcAgentsSeatsForAirConfigurable.kt`: the form. `addAccount` (l. 359), `renameAccount` (l. 366), `removeAccount` (l. 377), `runProfileChange` (l. 526), `moveSelected` (l. 328), `reload` / `showChecking` (l. 563 / 611), `isModified` (l. 265), `apply` (l. 273), `reset` (l. 246), the `Row` class (l. 68), the class KDoc (l. 54–61).
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/settings/AccountTableRules.kt`: pure rules of the table (Terminal MCP maps, `withCurrentOrder`). The new `AccountDraft` goes here, and `withCurrentOrder` is removed when nothing uses it.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/profiles/ProfileService.kt` and `ProfileOperations.kt`: existing `add`, `rename`, `remove`, `reorder`, `setUseTerminalMcp`. They stay as they are; `apply()` calls them. Each of them already syncs the Air agents, so there is one sync per operation (see Notes).
- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/ProfileStore.kt`: `validateName(name, existing, exceptId)` is reused on the draft list; `add` returns the real id used to resolve draft accounts.
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/settings/AccountTableRulesTest.kt`: add the `AccountDraft` tests here.
- `src/main/resources/messages/CcAgentsSeatsForAirBundle.properties` and `..._pt_BR.properties`: `settings.profiles.comment` (l. 26), `settings.column.terminalMcp.tooltip` (l. 31, "Saved with Apply" / "Salvo com Aplicar"), plus one new key.
- `README.md` (l. 179 and its Portuguese twin l. 417): "Change it for an account, then click **Apply**" becomes "OK or Apply". Also say that the account list edits are saved the same way.

### New Files

None.

## Step by Step Tasks

### 1. Add `AccountDraft` (pure, `AccountTableRules.kt`)

Add `internal class AccountDraft` (immutable-style: every operation returns a new draft, so tests are simple). Draft accounts get a temporary id that cannot clash with a real id, for example `"new:" + counter` (real ids are plain slugs, so `:` never appears in one).

State: `renames: Map<String, String>` (id → new name, only for saved accounts), `added: List<Profile>` (temporary id, name, `configDir = null`, `createdAt = ""`, `useTerminalMcp = true`), `removed: Map<String, Boolean>` (id → deleteData), `order: List<String>?` (ids of the table in display order, null while untouched).

Operations:

- `view(saved: List<Profile>): List<Profile>`: saved profiles minus `removed`, with `renames` applied, plus `added`, arranged by `order` (ids missing from `order` go to the end in their natural order; ids of `order` that no longer exist are ignored). Reuse the stable-sort logic of today's `withCurrentOrder`.
- `add(name)`, `rename(id, newName)` (for a draft id it changes `added` directly; renaming back to the saved name removes the entry), `remove(id, deleteData)` (for a draft id it just drops it from `added`), `move(id, delta, saved)` (writes `order` from the current `view`).
- `isEmpty` / `isModified`.
- `plan(saved: List<Profile>): AccountPlan` with `removals: List<Pair<String, Boolean>>`, `renames: List<Pair<String, String>>`, `additions: List<Profile>` (temporary ids), `orderChanged: Boolean`, and `finalOrder: List<String>` in terms of temporary/real ids. `orderChanged` is true only when the view's id order differs from the saved order after removals and additions are accounted for, so an untouched order is never saved.
- `afterApply(...)`: returns an empty draft (a new draft is built from edits made while the save ran only if that is cheap; otherwise the draft is cleared and the `ActivityTracker` tick is enough, as Terminal MCP does with `terminalMcpAfterSave`; decide while implementing and document the choice in the KDoc).
- A name check for the draft: `validateName(name, view(saved), exceptId)` from `ProfileStore`, so duplicates are checked against the draft names, not only the saved ones.

### 2. Rewire the form (`CcAgentsSeatsForAirConfigurable.kt`)

- Add a field `private var draft = AccountDraft()` (EDT only). `showChecking` builds the rows from `draft.view(config.profiles)`; rows of draft accounts are created with `checked = false` and the state text of the new key `settings.state.pending` (so `signInEnabled` / `signOutEnabled` are false for them) and get no status check.
- `profiles` (used by `nameValidator`) becomes the draft view, so the duplicate check sees pending names.
- `addAccount`, `renameAccount`, `removeAccount`: keep the dialogs, but replace `runProfileChange(...)` with `draft = draft.add(name)` / `rename` / `remove(id, deleteData)`, then refill the table from the cached saved profiles (no file read, no pooled thread), keep the selection, and `ActivityTracker.getInstance().inc()`. The "Items that could not be shared" warning moves to `apply()` (the `add` result is still returned by `ProfileService.add`).
- `moveSelected`: only `draft = draft.move(...)`, refresh the table, keep the selection on the moved account, tick the tracker. Delete `moveEpoch`, `pendingSaves` and the queued per-click save.
- `isModified()`: `super.isModified() || terminalMcpChanges(...).isNotEmpty() || draft.isModified`.
- `apply()`: after `super.apply()`, compute `plan = draft.plan(savedProfiles)` and include `!plan.isEmpty` in the early-return check. On the pooled thread run, in this order and each in its own `runSave`: removals (`service.remove(id, deleteData)`), renames (`service.rename`), additions (`service.add(name)`, collecting each real id and its `notShared`), then `service.reorder(finalOrder with temporary ids replaced by real ids)` when `orderChanged`, then the existing path, Terminal MCP and prompt suggestion saves. Terminal MCP edits made on a draft account are keyed by its temporary id: after its `add` succeeds, translate them to the real id before `setUseTerminalMcp`.
- After the pooled thread finishes, `invokeLater`: clear the draft for the operations that succeeded (a failed operation keeps its part of the draft), show the `settings.saveFailed` dialog for failures, show the `settings.notShared` warning for items that could not be shared, and call `reload(bindValues = false)`. Because `apply()` already keeps the DSL values, nothing else changes.
- `reset()`: also `draft = AccountDraft()`.
- Keep `runProfileChange` only if something else still uses it; otherwise delete it.
- Update the class KDoc (l. 54–61): "Account actions take effect at once" becomes "All edits (accounts, path, prompt suggestions, Terminal MCP) are saved with OK or Apply; Sign In, Sign Out, Refresh Status and Repair Sharing act at once".
- Sign In on a not yet saved account is disabled (draft rows are `checked = false`). A row whose rename is pending can still sign in (the id is real).

### 3. Texts and README

- `settings.profiles.comment` EN: "Changes to the account list and the other options are saved with OK or Apply. After that they reach the Air agents at once while the catalog is active (see the status below)." PT with the same meaning ("são salvas com OK ou Aplicar"; accents and `…` as in the file).
- `settings.column.terminalMcp.tooltip`: "Saved with Apply." → "Saved with OK or Apply." / "Salvo com OK ou Aplicar."
- New key `settings.state.pending` in both bundles: EN `Not saved yet`, PT `Ainda não salva`.
- README (EN l. 179, PT l. 417): change "then click **Apply**" to "then click **OK** or **Apply**" and add one sentence that adding, renaming, removing and reordering accounts also wait for OK or Apply, while Sign In, Sign Out, Refresh Status and Repair Sharing act at once.
- Every key in both bundles; comments in code in English; all text under `specs/` in English (this file).

### 4. Regression tests (`AccountTableRulesTest.kt`)

Add JUnit 4 tests (the plugin module uses JUnit 4) for `AccountDraft`:

- `view` shows a renamed, an added and a moved account, and hides a removed one.
- Renaming a saved account back to its saved name leaves the draft empty (`isModified` false).
- Removing a draft account removes it from `added` and leaves nothing to apply.
- Removing a renamed account drops the rename and keeps only the removal.
- `plan` lists removals, renames and additions, and `orderChanged` is false when the only edits are renames or when a move was undone.
- A duplicate against a pending name is rejected, a name freed by a pending removal or rename can be reused (the case that the old immediate model could not express).
- Draft ids never match a saved id.

Keep the existing Terminal MCP tests (`terminalMcpChanges`, `reconcileTerminalMcp`, `terminalMcpAfterSave`, `terminalMcpValue`) green. Remove the `withCurrentOrder` test together with the function if nothing else calls it.

### 5. Run Validation Commands

Run the commands below and fix anything they report.

## Validation Commands

Replace `...` with the IDE path of the build commands in `AGENTS.md`. JDK 27 is required.

```powershell
$env:JAVA_HOME = "<JDK 27 or the JBR of IntelliJ IDEA 2026.2>"
.\gradlew.bat test -PplatformLocalPath="..."
.\gradlew.bat build -PplatformLocalPath="..."
```

On this machine (macOS) use `./gradlew` with the same properties.

- Before the fix, to reproduce: `./gradlew runIde -PplatformLocalPath="..."`, then follow "Steps to Reproduce" and check `~/.cc-agents-seats-for-air/profiles.json` after step 2: the new name is already there and Apply is disabled.
- After the fix, same session:
  1. Rename, Add, Remove, Move: the table changes, **Apply is enabled**, `profiles.json` is untouched; **Cancel**, reopen: the original list is back.
  2. Same edits plus OK: `profiles.json` has them, the Air agent list follows (catalog active), and the dialog closes.
  3. Same edits plus Apply: the form stays open, shows the saved state, Apply goes gray again.
  4. Add an account and click its Terminal MCP checkbox before Apply: after Apply the new account has the chosen value in `profiles.json`.
  5. Add "X" and rename another account to "X": the name check refuses it. Rename account A to "B" and account B to "A" in one session: report in Notes how it behaves (see Notes).
  6. Sign In on a new, unsaved account is disabled; Sign Out and Refresh Status still act at once.
- `ArchitectureRulesTest` still passes (no new IntelliJ internal API, no `com.intellij.air.` outside the two allowed files).

## Notes

- No new dependency.
- Decision taken: Sign In, Sign Out, Refresh Status and Repair Sharing stay immediate, because they run `claude` or repair the disk and are not "saved" values. If the user wants Repair Sharing also staged, it is a separate change.
- Order of the writes in `apply()` (removals, renames, additions, reorder) lets a name freed by a removal be reused by an addition. A rename swap (A↔B) cannot be written by sequential `rename` calls, because the second name is still taken: `apply()` reports the duplicate through `settings.saveFailed` and keeps that rename in the draft. Handling swaps would need a temporary name; not done here (surgical fix). Record the observed behavior during validation.
- Each `ProfileOperations` call syncs the Air agents, so an Apply with many edits syncs several times. That is correct but chatty; a batch operation in `ProfileOperations` is a possible later optimization, not part of this fix.
- Execution rule of the user for the implementation: the orchestrator does not edit code. Haiku agents apply the edits with this plan as the briefing (the two Kotlin files and the two bundles plus README are each edited by one agent); the orchestrator runs the tests, lint and the diff review.

## Implementation Notes (2026-12-19)

- Tasks 1 to 4 done. `./gradlew test` passes (`AccountTableRulesTest` 30 tests, bundle and architecture tests green). `./gradlew build` and the manual `runIde` checks of Validation Commands were not run.
- Deviation: `apply()` writes on `reorderExecutor` (one thread), not on a new pooled task, so the reload that follows cannot read the file during a save.
- Deviation: after Apply, the final `reload` runs only when the page is still showing (`table.isShowing`), so OK does not start `claude` status checks for a closed page.
- Failed removals, renames and additions stay in the draft; the account order is written only when every removal and addition succeeded.
