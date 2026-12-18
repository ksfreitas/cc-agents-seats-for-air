# Chore: Polishing the plugin settings screen

## Chore Description

The **Settings > AI > Air > CC Agents Seats for Air** screen (`settings/CcAgentsSeatsForAirConfigurable.kt`) works, but has rough edges. This chore gathers what the user asked for and the polish that follows from it. The attached screenshot (`AIR_Screenshot_2026-12-15_11-34-05.png`) shows the screen as it is: breadcrumb `AI › Air › CC Agents Seats for Air`, group "Claude accounts", toolbar with Add, Remove, Edit (disabled), Sign In, Sign Out, Refresh Status and Repair Sharing, and the table Name / Status / Sign-In Method with Codebit and Personal connected and Codebit Extra disconnected.

### 1. Menu path in the documentation

The user saw that the menu path in the docs does not match the screen. The real path, from the breadcrumb in the screenshot, is `AI › Air › CC Agents Seats for Air` (inside Settings). The research found these outdated or inconsistent points, which become the fix list:

- `CcAgentsSeatsForAirConfigurable.kt:50`: the KDoc says `Settings > Tools > CC Agents Seats for Air`. It is the old path, from before the Air group.
- `README.md:55` and `README.md:230` (section "Upgrading from Agent Seats"): point to the page `Air Claude Accounts`, a name that no longer exists. The page is called `CC Agents Seats for Air`.
- `docs/manual-test.md:222`: same, `Settings > AI > Air > Air Claude Accounts`.
- `plugin.xml:23` (change-notes): uses the notation `Settings | AI | Air | ...` and `Tools | Manage Claude Accounts`, different from the `>` used in the rest of the project and the docs.
- `ManageAccountsAction.kt:9`: the KDoc only cites "Tools menu or Find Action"; it is correct, but the docs must say where the action is (Tools menu, last item) in the same way as the README.

The default form becomes **Settings > AI > Air > CC Agents Seats for Air** (EN) and **Configurações > AI > Air > CC Agents Seats for Air** (PT), the same as the breadcrumb in the screenshot. The Tools menu entry stays **Tools > Manage Claude Accounts** / **Ferramentas > Gerenciar contas do Claude**. The executor must **check in the running IDE** (`./gradlew runIde`) the real Settings path and the position of the action in the Tools menu, and fix the default above if the IDE shows something else (see Notes).

### 2. Reorder accounts (up and down arrows)

Today the toolbar has `.disableUpDownActions()`. The order of the accounts in `profiles.json` sets the order of the agents in `acp.json` (`AcpJsonSync.desiredEntries` maps `config.profiles` in order), of the account selector in the chat (bridge), and of the usage widget tooltip. The user cannot yet change this order:

- **Move Up** and **Move Down** buttons on the toolbar, acting on the selected row, with the selection following the row. Disabled on the first row (up) and on the last row (down), and when there is no selection.
- The default account (`Personal`) can also be moved; the id `default` does not change.
- The row change shows up right away (optimistic) and is saved to `profiles.json` by a pool thread, in a serial queue (an executor with 1 thread), so that fast clicks do not save out of order. The **whole list of ids in the displayed order** is saved (`reorder(ids)`), not "move one step", so the last save wins and it is idempotent. On a save failure, it shows an error and reloads the list from the file.
- The order must reach Air: `AcpJsonSync.sync` today keeps the position of keys that already exist and compares the JSON by map equality (which ignores order), so reordering would write nothing. The sync now reorders the keys that the plugin manages within the same positions, without moving the positions of third-party servers, and treats "same list, different order" as a change. When it changes, `onAgentsChanged` warns, as it already does on add/remove/rename (the warning says to restart the IDE).

### 3. Sign In and Sign Out enabled according to the state

Today **Sign In…** and **Sign Out** are always enabled. Requested rule: a connected account enables only **Sign Out**; a disconnected account enables only **Sign In…**. Full definition, for the selected row:

| Row state | Sign In… | Sign Out |
| --- | --- | --- |
| no selection | disabled | disabled |
| `CONNECTED` (Signed in) | disabled | enabled |
| `DISCONNECTED`, `EXPIRED`, `UNKNOWN` | enabled | disabled |
| still checking ("Checking…") | disabled | disabled |

`EXPIRED` and `UNKNOWN` keep Sign In because the way to recover the account is to sign in again. For this, the `Row` now keeps the `AuthState` (today it keeps only the text). The toolbar must update when the state arrives after the check: `replaceRow`/`showChecking` call `ActivityTracker.getInstance().inc()` (public API) so that the toolbar re-evaluates the buttons, besides the update on selection change, which the `ToolbarDecorator` already does.

### 4. Additional polish on the screen

My own decisions, within the request to "polish it carefully and improve the finish", all small and contained in the screen:

- **Remove disabled for the default account.** Today the button is enabled and shows a warning "não pode ser removida". It is now disabled (`setRemoveActionUpdate`) when the row is the default account or when there is no selection. The warning `settings.remove.defaultNotAllowed` stays as a guard inside `removeAccount()`.
- **The selection survives reloads.** Today `tableModel.items = ...` in `showChecking` loses the selection on every Refresh, add, rename and return from login. It now stores the id of the selected account before and restores it afterwards. When the page opens (with no previous selection), it selects the first row, so the buttons already reflect an account.
- **"Sign-In Method" column without a raw value.** When claude reports `none` or nothing, it shows `—` instead of `none`. A constant in the code, with no translatable text.
- **Hint below the table** (new key `settings.profiles.comment`, EN and PT): "Changes to the account list apply to the Air agents after the IDE restarts." It aligns the screen with the `notification.agentsUpdated` warning and explains why the order only appears in Air after the restart.
- **Tooltips of the new arrows** come from the `ToolbarDecorator` itself (standard platform names, already translated by the IDE); do not create new keys for them.

Out of scope: changing the login window, the executable field, the icon option, the `RemoveAccountDialog` and any text outside this screen.

## Relevant Files

- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/settings/CcAgentsSeatsForAirConfigurable.kt`: the screen. Removes `.disableUpDownActions()`, adds `setMoveUpAction`/`setMoveDownAction` with enabling update, `setRemoveActionUpdate`, login/logout actions with `update(e)`, `Row` with `AuthState`, selection restoration, method text, hint below the table, and the corrected KDoc (line 50, "Settings > Tools").
- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/ProfileStore.kt`: gets `reorder(ids: List<String>)`. It follows the pattern of `rename`/`remove` (`JsonFiles.update`, `normalize`, `rawProfiles`, `withProfiles`): it reorders the objects of the raw list, preserving unknown fields of each profile; unknown ids are ignored; profiles that are not in `ids` (for example created by another window in the meantime) stay at the end, in the current order; the `default` profile still exists.
- `shared/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/ProfileStoreTest.kt`: `reorder` tests (see step 2).
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/profiles/ProfileOperations.kt`: `reorder(ids)`: calls `store().reorder(ids)` and `syncAgents()`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/profiles/ProfileService.kt`: `reorder(ids)` delegating to `ops`, with KDoc.
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/profiles/ProfileOperationsTest.kt`: test that `reorder` saves the order and calls the `sync`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/acp/AcpJsonSync.kt`: `sync` reorders the managed keys within the positions they already occupy (third-party keys do not move; new keys go to the end) and considers `changed` also a change in order alone (comparing `servers.keys.toList()` with `merged.keys.toList()`, since `JsonObject ==` ignores order).
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/acp/AcpJsonSyncTest.kt`: reordering tests (see step 3).
- `src/main/resources/messages/CcAgentsSeatsForAirBundle.properties` and `CcAgentsSeatsForAirBundle_pt_BR.properties`: new key `settings.profiles.comment`. `BundleParityTest` and `BundleKeysInCodeTest` require parity of keys and that every key used in the code exists.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/actions/ManageAccountsAction.kt`: only the KDoc (aligns the text with the standard path).
- `src/main/resources/META-INF/plugin.xml`: 0.1.x change-notes with the `|` notation (line 23), aligned to `>`.
- `bridge/src/main/resources/i18n/bridge.properties` and `bridge_pt_BR.properties` (lines 73 and 75) and `src/main/resources/messages/CcAgentsSeatsForAirBundle*.properties` (line 15): already use the standard path; check and keep them equal. They must not change, unless the check in the IDE (step 1) shows another path.
- `README.md` (EN and PT): lines 55 and 230 (old name of the page); section "Accounts and sharing" / "Contas e compartilhamento" (lines 111 to 118 and 286 to 293): the action list of the table now includes **Move Up** / **Move Down** and the Sign In / Sign Out rule; remove from the `Remove…` list the sentence about the default account only if the button becomes disabled (keep "não pode ser removida"). `Status: ... (0.1.13)` stays as it is (it is not part of this chore).
- `docs/manual-test.md`: line 222 (old name), the Sign Out section (SC-006, line ~90) and the translation checks (SC-005, line 78); new screen verification block (see step 6).
- `docs/architecture.md` (line 72) and `docs/adr/005-air-agent-connector.md` (lines 21 and 43): only check the path; the ADR is historical and is not rewritten, so only `architecture.md` changes if it diverges.
- `CHANGELOG.md`: entries under `[Unreleased]`: Added (reorder accounts) and Changed (Sign In / Sign Out and Remove buttons according to the state, selection kept, menu path in the documentation).
- `AGENTS.md`: no change (relevant rules: comments in English; all visible text in a bundle in both languages; no `@ApiStatus.Internal` API; process calls never on the EDT).

### New Files

No new code file. This plan stays in `specs/settings-screen-polish.md`.

## Step by Step Tasks

### 1. Confirm the menu path in the IDE and fix the documentation

- Run `./gradlew runIde -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"` (or the local path used in the project) and check: (a) the breadcrumb of the page in Settings; (b) where **Manage Claude Accounts** is in the Tools menu; (c) the real text of the menu in PT (`Ferramentas > Gerenciar contas do Claude`, comes from `action.br.com.ksfreitas.ccagentsseatsforair.ManageAccounts.text` in the PT bundle).
- Standardize, at all the points listed in "Chore Description, item 1", to what the IDE shows. If it confirms `AI › Air › CC Agents Seats for Air`, use **Settings > AI > Air > CC Agents Seats for Air** (EN) and **Configurações > AI > Air > CC Agents Seats for Air** (PT).
- Fix: KDoc `CcAgentsSeatsForAirConfigurable.kt:50`; `README.md` lines 55 and 230; `docs/manual-test.md` line 222; `plugin.xml` line 23 (replace `|` with `>`); adjust the KDoc of `ManageAccountsAction.kt`.
- Search again with `grep -rnIE "Air Claude Accounts|Settings \||Settings > Tools" . --exclude-dir=build --exclude-dir=.git --exclude-dir=archived --exclude-dir=.idea` and check that only legitimate historical mentions remain (old plugin name in the migration section, `CHANGELOG.md` and `docs/adr/`).

### 2. `ProfileStore.reorder` and its tests

- `reorder(ids: List<String>)`: inside `JsonFiles.update`, `normalize` and `rawProfiles`; builds the new list: first the objects whose `id` is in `ids`, in the order of `ids` (repeated and unknown ids ignored), then the rest in the current order; `withProfiles(root, novaLista)`. It does not change any field of the profiles.
- Tests in `ProfileStoreTest` (JUnit 5, `@TempDir`): order applied and persisted (reload and compare); unknown id ignored; profile missing from the list goes to the end; unknown field of a profile is kept; reordering with a corrupted file throws `CorruptJsonException` and keeps the file; the `default` account can go to any position.

### 3. Order in `acp.json`

- In `AcpJsonSync.sync`: build `merged` keeping the third-party keys and the managed ones in their current positions, but filling the positions occupied by the managed ones, in sequence, with the keys of `entries` in the desired order; the ones left over (new) go to the end. `changed` becomes `newRoot != root || ordem das chaves mudou`. Keep the `acp.json.bak` backup and the rest as it is.
- Tests in `AcpJsonSyncTest`: (a) swapping the order of two profiles rewrites the file and returns `changed = true`; (b) a third-party server between two plugin agents stays in its position; (c) a repeated sync with the same order returns `changed = false`; (d) unknown fields of an agent (for example `env`) survive the reordering.

### 4. `ProfileOperations` and `ProfileService`

- `ProfileOperations.reorder(ids)`: `store().reorder(ids)` and `syncAgents()`. `ProfileService.reorder(ids)` delegates, with KDoc in English.
- Test in `ProfileOperationsTest`: adds two accounts, calls `reorder`, `load()` returns the new order and the fake `sync` was called.

### 5. The screen (`CcAgentsSeatsForAirConfigurable.kt`)

- `Row`: add `authState: AuthState?`. `showChecking` creates the rows with `authState = null` and `state = "Checking…"`; the check fills `status?.state`.
- A selected row that is still "checking" is told apart by a field `checked: Boolean` (or `authState == null && state == checking`); pick only one form and document it in the KDoc of the `Row`.
- Replace `extraAction(...)` of the login and logout actions with a variant with `enabledWhen: (Row?) -> Boolean` applied in `update(e)`: `e.presentation.isEnabled = enabledWhen(selectedRow())`. Sign In: row exists, is checked and `authState != CONNECTED`. Sign Out: row exists and `authState == CONNECTED`. Refresh and Repair stay always enabled.
- Arrows: remove `.disableUpDownActions()`; `setMoveUpAction { moveSelected(-1) }`, `setMoveDownAction { moveSelected(+1) }`, plus `setMoveUpActionUpdate`/`setMoveDownActionUpdate` to disable them at the top, at the end and without a selection. `moveSelected(delta)` runs on the EDT: swaps the rows in the `tableModel` (`exchangeRows`) keeping the selection on the moved row, updates `profiles` in the new order and queues the save on the serial executor (`AppExecutorUtil.createBoundedApplicationPoolExecutor("CC Agents Seats for Air reorder", 1)`) with `ProfileService.getInstance().reorder(ids)`. Failure: `Messages.showErrorDialog` with the message and `reload(bindValues = false)`. A reload must not revert a save that is still in the queue: the reload runs on the same serial executor after the save, or `showChecking` discards the result if there is a pending save (choose the first; it is the simplest and correct one).
- `.setRemoveActionUpdate { selectedRow()?.profile?.isDefault == false }`.
- Selection: in `showChecking`, store `selectedRow()?.profile?.id` before replacing `tableModel.items` and restore it with `table.setRowSelectionInterval` afterwards; if there was no selection and `bindValues` is true, select row 0 when it exists.
- `ActivityTracker.getInstance().inc()` at the end of `replaceRow` and of `showChecking` (import `com.intellij.ide.ActivityTracker`; public API).
- Method column: when creating the result row, `method = status?.authMethod?.takeIf { it.isNotBlank() && !it.equals("none", ignoreCase = true) } ?: "—"`; the "Checking…" row keeps the method empty.
- Hint below the table: in the group, after `row { cell(decorator.createPanel()) }`, `row { comment(CcAgentsSeatsForAirBundle.message("settings.profiles.comment")) }`.
- Fix the class KDoc: `Settings > AI > Air > CC Agents Seats for Air`, and add that the accounts can be reordered.
- New key in both bundles, EN: `settings.profiles.comment=Changes to the account list apply to the Air agents after the IDE restarts.`; PT: `settings.profiles.comment=As mudanças na lista de contas valem para os agentes do Air depois que a IDE for reiniciada.` Follow the conventions of the bundles (accents as in the existing PT file; ellipses with `…`).

### 6. Documentation, test manual and changelog

- `README.md` EN and PT: in the action list of the table (lines 111 to 118 and 286 to 293), add **Move Up** / **Move Down** ("muda a posição da conta; a ordem vale também para a lista de agentes do Air, depois de reiniciar a IDE") and, in **Sign In…** and **Sign Out**, the sentence of the enabling rule (Sign In only for a disconnected account; Sign Out only for a connected account). In **Remove…**, say that it is disabled for the default account.
- `docs/manual-test.md`: new short block "Settings screen" (EN, as the rest of the file) with the steps: (1) select a connected account, only Sign Out enabled; (2) select a disconnected one, only Sign In enabled; (3) right after Refresh, both disabled until the check finishes; (4) default account selected, Remove disabled; (5) move an account up and down, the selection follows it, the top disables Move Up and the end disables Move Down; (6) restart the IDE and check the order in the Air agent list and in `~/.jetbrains/acp.json`; (7) Refresh keeps the selected account selected; (8) `none` appears as `—`; (9) the hint below the table exists in EN and in PT. Reference the block in SC-005 (strings) and SC-006 (sign out).
- `CHANGELOG.md` under `[Unreleased]`:
  - `### Added`: "The accounts table can be reordered with the Move Up and Move Down buttons. The order is also the order of the agents in Air, after a restart."
  - `### Changed`: "Sign In is enabled only for a signed-out account and Sign Out only for a signed-in one. Remove is disabled for the default account. The selected account stays selected after a refresh. The sign-in method column shows a dash instead of `none`. The settings page has a note about restarting the IDE. Documentation and the plugin change notes now use the same menu path as the settings page."
- Do not change the version (`pluginVersion`) nor `bumpBuild`; this only applies when a zip is delivered.

### 7. Run the validation commands

Run the "Validation Commands" below, fix what fails and run again until everything is green. Check the screen by hand in `runIde` with the cases of the new block of the manual test (the reference screenshot shows three accounts: two connected and one disconnected, a good scenario for steps 1 to 3).

## Validation Commands

Replace `<IDE>` with the IDE installation folder (for example `"/Applications/IntelliJ IDEA.app/Contents"`) or use `CC_AGENTS_SEATS_FOR_AIR_IDE_PATH`; JDK 25 (`JAVA_HOME` pointing to the IDE's `jbr`).

- `./gradlew :shared:test :bridge:test -PplatformLocalPath=<IDE>`: `ProfileStore.reorder` tests and no regression in `shared` and `bridge`.
- `./gradlew test -PplatformLocalPath=<IDE>`: plugin tests, including `AcpJsonSyncTest`, `ProfileOperationsTest`, `BundleParityTest` and `BundleKeysInCodeTest` (EN/PT parity and keys used in the code).
- `./gradlew build -PplatformLocalPath=<IDE>`: builds everything (plugin, shared, bridge) and runs the build checks.
- `grep -rnIE "Air Claude Accounts|Settings \||Settings > Tools" . --exclude-dir=build --exclude-dir=.git --exclude-dir=.gradle --exclude-dir=archived --exclude-dir=.idea`: only the historical mentions should remain (migration section of the README, `CHANGELOG.md`, `docs/adr/`).
- `grep -n "disableUpDownActions" src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/settings/CcAgentsSeatsForAirConfigurable.kt`: must not return anything.
- Manual check in `./gradlew runIde -PplatformLocalPath=<IDE>` following the "Settings screen" block of `docs/manual-test.md` (there is no automated UI test in the project).
- Run `/codeadvisor-dev:fix-idea-diagnostics` on the changed files before the commit.

## Notes

- **Unresolved point: which menu path the user saw as different.** The breadcrumb in the screenshot (`AI › Air › CC Agents Seats for Air`) matches what the README already said (`Settings > AI > Air > CC Agents Seats for Air`). The real mismatches found by the research are the ones listed in item 1 (KDoc "Settings > Tools", old name "Air Claude Accounts" in two places in the README and in the test manual, `|` notation in `plugin.xml`). If the user was referring to the menu path **Tools > Manage Claude Accounts** (for example, the action does not appear in Tools in Air, or appears in another menu), step 1 (the check in `runIde`) is what decides, and the docs and `plugin.xml` follow what the IDE shows.
- The order reaches Air only after restarting the IDE, as add, rename and remove do today (Air reads `~/.jetbrains/acp.json` at startup). The hint below the table and the message of `notification.agentsUpdated` make this explicit.
- Reordering changes `~/.jetbrains/acp.json`: `AcpJsonSync` already keeps `acp.json.bak` before writing; the reordering does not touch third-party servers or unknown fields of the plugin's agents.
- The `ToolbarDecorator.setMoveUpAction` / `setRemoveActionUpdate` API and `ActivityTracker` are public, in line with the `AGENTS.md` rule of not using `@ApiStatus.Internal`. If any of them turns out to be internal in platform 2026.2.5, replace it with an own `AnAction` in the toolbar (`addExtraAction`) with the icons `AllIcons.Actions.MoveUp` / `MoveDown`, keeping the same logic.
- The user's global rule for execution: the orchestrator does not edit code; the Haiku agents apply the edits of steps 2 to 6 (with this plan as the mechanical brief, exact files and the before/after) and the orchestrator runs lint, tests and checks the diff. Edits in the same file (`CcAgentsSeatsForAirConfigurable.kt`, `README.md`, the two bundles) go to a single agent.

## Implementation status

- [x] 1. Menu path fixed in the KDoc, README (EN and PT), `docs/manual-test.md`, `plugin.xml` and `ManageAccountsAction`. Not confirmed in `runIde`: the path follows the breadcrumb in the screenshot.
- [x] 2. `ProfileStore.reorder` with tests.
- [x] 3. `AcpJsonSync.sync` follows the order of the plugin keys, with tests.
- [x] 4. `ProfileOperations.reorder` and `ProfileService.reorder`, with tests.
- [x] 5. Settings screen: move up/down, Sign In/Sign Out by state, Remove disabled for the default account, selection kept, dash for `none`, note under the table.
- [x] 6. README, manual test ("Settings screen" section) and CHANGELOG.
- [ ] 7. `sh ./gradlew test :shared:test :bridge:test` and `build` pass. Manual check in `runIde` and `fix-idea-diagnostics` still pending.

Deviations: the platform methods are `setRemoveActionUpdater`, `setMoveUpActionUpdater` and `setMoveDownActionUpdater` (not `*ActionUpdate`). Review added a `moveEpoch` guard so a move made during a reload is not overwritten, and the claude lookup and status checks now run outside the serial reorder queue.
