# Bug: Agent without an icon that does not leave the selector, and the catalog as the only registration method

## Bug Description

In the Air agent selector, three items appear: **Claude Code · Codebit** with the generic icon, **Claude Code · Codebit** with the plugin icon, and **Claude Code · Personal** with the plugin icon. The first one does not go away, and the user has no way to remove it.

It is the "legacy" agent from `~/.jetbrains/acp.json`, written by the plugin (ADR-015/016):

```json
"Claude Code · Codebit": { "args": [..., "--profile", "default", "--locale", "en", "--legacy"] }
```

and the `~/.cc-agents-seats-for-air/state.json` file keeps the 14-day window that holds it (`legacyAgents.until = 2026-12-30T21:31:12Z`, profiles `default` and `personal-3d5a`). The Personal account was recreated today (`personal-f1f6`), so it no longer has a legacy agent; Codebit remains.

In addition, the owner asks that the option **Show the accounts as connectors in Air** (Settings) stop existing: the local catalog becomes the only method, and `acp.json` stops being a fallback.

- **Expected:** the selector shows only the catalog agents (one per account, with the plugin icon); Settings has no checkbox for catalog mode; the plugin never writes accounts to `acp.json`.
- **Actual:** the legacy agent stays until 2026-12-30 with no way out; the checkbox exists and, when it is off or when the catalog fails, the accounts go to `acp.json`.

## Problem Statement

The plugin keeps two registration methods (catalog and `acp.json`) and a third, temporary mechanism (legacy agents with a 14-day window) that writes to `acp.json` even when the catalog is active. The user does not control this mechanism and wants a single method.

## Solution Statement

1. **Catalog always on.** Remove `CatalogSetting`, the checkbox and the `deps.enabled()` gate of the engine. The IDE key `cc-agents-seats-for-air.catalogMode` is deleted at startup.
2. **No fallback to `acp.json`.** When the catalog does not start, the engine enters `CatalogState.Failed(reason)` (formerly `Fallback`), stops the server, returns the key as today, warns once per session and writes nothing to `acp.json`. The texts now say that the accounts are not in Air and how to try again (**Refresh Catalog** in Settings, or the 6-hour timer). `FallbackReason` becomes `FailureReason`.
3. **`acp.json` becomes cleanup only.** `CcAgentsSeatsForAirEnvironment.syncAgents()` always calls `clearAcpJson()`, which removes the entries registered in `state.json` `acpKeys` (`AcpJsonSync.sync(emptyList())`), keeps the third-party ones and reports the real `changed`. So, on the first start after the update, the legacy agent leaves `acp.json` and the restart notice appears once (Air reads `acp.json` only at startup).
4. **Legacy agents removed.** `LegacyAgentsPolicy`, `AcpJsonSync.legacyEntries`, `desiredEntries`, `syncForCatalogMode`, `syncAcpJson` and the `legacy` parameter of `bridgeArgs` go away. `sync` deletes the `legacyAgents` field from `state.json`.
5. **The bridge keeps `--legacy`** with no code change, only with the KDoc updated. Reason: on the first start after the update, Air may read `acp.json` before the cleanup and still start the legacy agent. Without the mode, the bridge would exit with code 2 ("Unknown argument") and Air would show an error; with it, the agent stays read-only until the restart. Removal in a future version.

## Steps to Reproduce

1. With 0.1.30 installed and an account that existed before catalog mode, start the IDE.
2. `cat ~/.jetbrains/acp.json`: there is `Claude Code · <account>` with `--legacy`.
3. In Air, open the agent selector: `Claude Code · <account>` appears with the generic icon, besides the catalog agent.
4. There is no action in Settings or in Air that removes it; it leaves only after `legacyAgents.until`.
5. In **Settings > AI > Air > CC Agents Seats for Air** there is the checkbox **Show the accounts as connectors in Air**; when it is off, the accounts go back to `acp.json`.

## Root Cause Analysis

- `CcAgentsSeatsForAirEnvironment.clearAcpJson()` (`CcAgentsSeatsForAirEnvironment.kt:98-117`), called by `syncAgents()` and by `AgentCatalogEngine.activate()` (`AgentCatalogEngine.kt:238`), asks `LegacyAgentsPolicy.entriesFor` for the legacy entries and writes them while the 14-day window is open (`LegacyAgentsPolicy.kt:44-65`, `:111`). The window was opened on 2026-12-16 and is valid until 2026-12-30. No user action closes it; ADR-016 removed the option on purpose.
- The double registration comes from ADR-014: `CatalogSetting` (`CatalogSetting.kt`) turns the mode on and off, `AgentCatalogEngine.enterFallback` (`:285-301`) calls `deps.restoreAcpJson()` → `syncAcpJson()`, and `syncAgents()` chooses between `clearAcpJson()` and `syncAcpJson()` based on the catalog state.
- Removal from `acp.json` is by key registered in `state.json` `acpKeys` (`AcpJsonSync.kt:68`, `:105-107`), and the legacy key is registered (`"acpKeys": ["Claude Code · Codebit"]`). A single empty sync removes it.

## Relevant Files

- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/catalog/CatalogSetting.kt`: the preference; goes away.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/catalog/CatalogDeps.kt`: `CatalogState.Fallback`, `FallbackReason`, `enabled()`, `restoreAcpJson()` and `notifyFallback()`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/catalog/AgentCatalogEngine.kt`: gates `deps.enabled()` (`:86`, `:148`), `enterFallback` (`:285-301`), `fallbackNotified` (`:60`) and the KDocs.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/catalog/AgentCatalogService.kt` and `AirRegistryKey.kt` (`:56-57`): KDocs that cite the fallback.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/catalog/CatalogTexts.kt`: `mode()`, `modeComment()`, `statusFallback`, `fallbackReason`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/notifications/CcAgentsSeatsForAirNotifier.kt`: `catalogFallback` (`:125-139`) and `bridgeMissing` (`:55-63`). From this change on, the missing bridge is reported with the catalog's `NO_BRIDGE` reason.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/settings/CcAgentsSeatsForAirConfigurable.kt`: the checkbox (`:210-214`), `savedCatalogMode`, `applyCatalogMode` (`:460-481`) and the call in `apply()`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/startup/CcAgentsSeatsForAirStartup.kt`: `unsetValue` of the old key and the `bridgeMissing` branch (`:42`).
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/CcAgentsSeatsForAirEnvironment.kt`: `syncAgents`, `clearAcpJson` and `syncAcpJson`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/acp/AcpJsonSync.kt`: `desiredEntries`, `legacyEntries`, `syncForCatalogMode`, `bridgeArgs(legacy)` and the `sync`, which starts deleting `legacyAgents`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/acp/LegacyAgentsPolicy.kt`: goes away.
- `src/main/resources/messages/CcAgentsSeatsForAirBundle.properties` and `_pt_BR`: keys `settings.catalogMode*`, `settings.catalog.status.off/fallback`, `notification.catalog.fallback.*`, `notification.bridgeMissing.*` and `settings.profiles.comment`.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/acp/AcpAgent.kt` (`:98-102`) and `BridgeArgs.kt` (`:8-11`): KDoc of the temporary legacy mode.
- Tests: `AgentCatalogServiceTest.kt`, `LinkageFailureTest.kt`, `AcpJsonSyncTest.kt`, `LegacyAgentsPolicyTest.kt` (goes away) and `CatalogComposerTest.kt:180`.
- Docs: `README.md` (EN and pt-BR), `docs/architecture.md`, `docs/api.md`, `docs/manual-test.md`, `AGENTS.md:25` and `CHANGELOG.md` (`[Unreleased]`). The ADRs are left for `/codeadvisor-dev:finalize`.

## Step by Step Tasks

### [x] 1. Catalog engine without a preference and without a fallback

- `CatalogDeps.kt`:
  - `CatalogState.Fallback(reason: FallbackReason)` becomes `Failed(reason: FailureReason)`, with the KDoc "The catalog could not start; the accounts are not in Air until a later start works", and `FallbackReason` becomes `FailureReason`;
  - the KDoc of `Off` becomes "Not running: not started yet, the IDE is closing or the plugin is unloading";
  - removed `enabled()` and `restoreAcpJson()` (interface and production), and `notifyFallback` becomes `notifyFailed` (production: `CcAgentsSeatsForAirNotifier.catalogFailed`).
- `AgentCatalogEngine.kt`:
  - without `if (!deps.enabled()) return` in `start()`, and in `runRefresh` the `else -> runStart(queuedAt)` branch;
  - `enterFallback` becomes `fail(reason)`: same body, without the `restoreAcpJson` block;
  - `fallbackNotified` becomes `failureNotified`;
  - KDocs: `start` ("From Off or Failed..."), `refresh` (without "if the preference is on") and `stop` ("acp.json is not touched").
- `AgentCatalogService.kt` and `AirRegistryKey.kt`: KDocs without "fall back to acp.json".
- Delete `CatalogSetting.kt`.

### [x] 2. Texts, notice, Settings and startup

- `CatalogTexts.kt`: remove `mode()` and `modeComment()`; `statusFallback` becomes `statusFailed` (key `settings.catalog.status.failed`) and `fallbackReason` becomes `failureReason` (keys `notification.catalog.failed.*`). The `when` of `status` uses `CatalogState.Failed`.
- Bundles (EN and pt-BR, same keys):
  - remove `settings.catalogMode`, `settings.catalogMode.comment`, `notification.bridgeMissing.title` and `.content`;
  - rename `notification.catalog.fallback.*` to `notification.catalog.failed.*` and `settings.catalog.status.fallback` to `settings.catalog.status.failed`;
  - new texts: the title says "CC Agents Seats for Air could not add the accounts to Air", and each reason says that the accounts are not in Air and what to do (without "acp.json");
  - `settings.catalog.status.off` says "Not running: the accounts are not in Air yet.";
  - `settings.profiles.comment` says "Changes to the account list reach the Air agents at once.".
- `CcAgentsSeatsForAirNotifier.kt`: `catalogFallback` becomes `catalogFailed(reason: FailureReason)`, with the same body and the new title; `bridgeMissing` goes away.
- `CcAgentsSeatsForAirConfigurable.kt`: remove the checkbox line, `savedCatalogMode` (declaration and `reset()`), `applyCatalogMode` and the call in `apply()`, and the orphaned imports. The KDoc of `scheduleCatalogStatusUpdates` cites only `refreshCatalog`. The status line and **Refresh Catalog** stay.
- `CcAgentsSeatsForAirStartup.kt`:
  - `PropertiesComponent.getInstance().unsetValue("cc-agents-seats-for-air.catalogMode")`, with the comment "Removes the setting of the dropped catalog mode option; the catalog is always on.";
  - the `when` keeps only `result?.changed == true -> agentsUpdated(project)`;
  - the comment of `start()` loses "or the preference is off".

### [x] 3. `acp.json` only as cleanup and end of the legacy agents

- `CcAgentsSeatsForAirEnvironment.kt`:
  - `syncAgents()`: `val result = clearAcpJson()`; then, `catalogService()?.takeIf { it.isCatalogMode() }?.refresh(false)`; returns `result`;
  - `clearAcpJson()`: `syncWith { AcpJsonSync(paths).sync(emptyList()) }`, without requiring the bridge and without loading profiles;
  - remove `syncAcpJson()`; new KDocs (the plugin registers the accounts only through the catalog; `acp.json` only loses the plugin's old entries; the real `changed` triggers the restart notice, because Air reads `acp.json` at startup).
- `AcpJsonSync.kt`:
  - remove `desiredEntries`, `legacyEntries`, `syncForCatalogMode` and the `legacy` parameter of `bridgeArgs`;
  - in `sync`, `state.json` writes `JsonObject(old - LEGACY_WINDOW_FIELD + jsonOf(...))`, with `private const val LEGACY_WINDOW_FIELD = "legacyAgents"` and the comment "Field of the removed legacy agents window (0.1.28 to 0.1.30); dropped on the next sync";
  - class KDoc: "Removes the plugin's old agents from acp.json".
- Delete `LegacyAgentsPolicy.kt` and `LegacyAgentsPolicyTest.kt`.
- Bridge: the KDoc of `AcpAgent.registerLegacy` and the one of `BridgeArgs.legacy` say that the mode exists only for the `--legacy` entries written by versions 0.1.27 to 0.1.30, which Air may still start until the restart after the update; the plugin no longer writes them.

### [x] 4. Regression tests

- `AcpJsonSyncTest.kt`:
  - the fixtures that used `desiredEntries` now use a private helper in the test, with the same format;
  - the tests for `legacyEntries`, `syncForCatalogMode` and `bridgeArgs(legacy)` go away;
  - new test: with an `acp.json` that has the legacy entry registered in `acpKeys` and a third-party one, and a `state.json` with `legacyAgents`, `sync(emptyList())` removes the legacy entry, keeps the third-party one, reports `changed = true`, leaves `acpKeys = []` and deletes `legacyAgents`;
  - new test: a second `sync(emptyList())` reports `changed = false`.
- `CatalogComposerTest.kt:180`: compares the catalog args directly with `AcpJsonSync.bridgeArgs(...)`.
- `AgentCatalogServiceTest.kt` and `LinkageFailureTest.kt`:
  - fakes without `enabled`, `restoreAcpJson` and `restoreCalls`; `notifyFallback` becomes `notifyFailed`;
  - the test `preference off makes start do nothing` goes away;
  - the fallback tests become "failure" tests: state `Failed(reason)`, a single notice, and `acp.json` is not touched (the fake records that `clearAcpJson` was not called on failure before activation).

### [x] 5. Documentation

- `README.md`, EN and pt-BR:
  - the catalog is the only method;
  - when it does not start, the accounts do not appear in Air until a start that works (**Refresh Catalog** or the 6-hour timer), with the notice that explains the reason;
  - remove the checkbox, the `acp.json` mode, the fallback, the legacy agents and the Move Up/Down note in `acp.json` mode;
  - in Known limitations: the rows of chats from before catalog mode that remain in Air can only be archived;
  - instruction for users who still see the agent without an icon: restart the IDE once after the update.
- `docs/architecture.md`, `docs/api.md` and `docs/manual-test.md`: same adjustments. In the manual, the cases A16, A18 and A21 (fallback to `acp.json`) and A22 (legacy) go away; a "failure without fallback" case (offline on the first start: notice, nothing in `acp.json`, **Refresh Catalog** after the network is back) and a "cleanup" case (`acp.json` with the legacy entry → it disappears after a restart) are added.
- `AGENTS.md:25`: "agents are registered only through the local catalog (`catalog/`, see below); the plugin only removes its own old entries from ~/.jetbrains/acp.json".
- `CHANGELOG.md`, `[Unreleased]`:
  - `### Removed`: the option **Show the accounts as connectors in Air** and the fallback to `acp.json`; the legacy agents without an icon;
  - `### Changed`: when the catalog does not start, the accounts stay out of Air until a new start, with the notice of the reason.

### [x] 6. Run the Validation Commands

## Validation Commands

```bash
export JAVA_HOME="/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home"   # if it is JDK 27; otherwise, the local JDK 27
./gradlew :shared:test :bridge:test test -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"
./gradlew build -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"

# nothing of the optional mode, the fallback or the legacy policy may remain in the code or in the bundles
grep -rIn "CatalogSetting\|settings.catalogMode\|LegacyAgentsPolicy\|legacyEntries\|desiredEntries\|syncAcpJson\|restoreAcpJson\|FallbackReason\|CatalogState.Fallback\|notification.catalog.fallback\|bridgeMissing" src shared bridge/src --include=*.kt --include=*.properties --include=*.xml
```

The `grep` must return nothing.

Manual validation, on the owner's machine, after the build and the installation:

```bash
python3 -I -c 'import json,os;print(list(json.load(open(os.path.expanduser("~/.jetbrains/acp.json"))).get("agent_servers",{})))'
python3 -I -c 'import json,os;d=json.load(open(os.path.expanduser("~/.cc-agents-seats-for-air/state.json")));print(d.get("acpKeys"), "legacyAgents" in d)'
```

1. **Before:** the first command shows `['Claude Code · Codebit']` and the second `['Claude Code · Codebit'] True`.
2. **First start after the update:** the commands show `[]` and `[] False`, and the restart notice appears.
3. **After restarting:** the Air selector shows only the two agents with an icon.
4. **Settings:** the checkbox **Show the accounts as connectors in Air** no longer exists, and the status and **Refresh Catalog** remain.

## Notes

- **Accepted consequence.** The rows of chats from before catalog mode that are still in Air go back to having no **Delete** (only **Archive**), because it was the legacy agent that deleted them (ADR-015). The owner asked to remove the legacy agent.
- **No fallback.** When the catalog does not start (Air without the `air.acp.registry.path` key, another registry source configured, unsupported platform, bridge missing, official catalog unavailable or local server failure), the accounts do not appear in Air. The notice gives the reason, and the 6-hour timer and **Refresh Catalog** try again. It is the owner's decision: a single method.
- **`--legacy` in the bridge** stays for one version, for the reason in item 5 of the solution, and can be removed when no installation is on 0.1.27 to 0.1.30 any more.
- **Not solved here:** uninstalling still does not clean `acp.json`, but from this change on an entry is left only if the IDE has never started with this version.
- **Renamed names** (`Fallback` → `Failed`, `FallbackReason` → `FailureReason`, keys `*.fallback.*` → `*.failed.*`), so that the code no longer talks about fallback.
- No new dependency. The new ADR (the catalog as the only method, partly replacing ADRs 005, 014, 015 and 016) is written by `/codeadvisor-dev:finalize`.
- Edits made by Haiku agents, per the global rule. Steps 1-2 (catalog), 3 (acp and bridge, with their tests) and 5 (docs) touch disjoint files; the catalog tests (step 4) come after step 1.

## Implementation note (2026-12-17)

Steps 1-6 done as planned. `:shared:test :bridge:test test build` passed, and the validation `grep` finds nothing in `src/main`, `shared/src` and `bridge/src`; in `src/test` only the private helper `desiredEntries` of `AcpJsonSyncTest` remains, a local fixture.

Corrections to the plan:
- **Missing `acp.json`.** `AcpJsonSync.sync(emptyList())` created `{"agent_servers":{}}` and reported `changed = true` when `acp.json` did not exist, which would show a restart notice for no reason on a new installation. Now it does not create the file and reports `changed = false` (test `emptySyncWithoutAcpJsonWritesNothingAndReportsNoChange`). `state.json` is also not written when it stays equal to the default.
- **Manual.** Cases A6, A7, A9, A12, A17, A19 and A20 and the Settings steps were adjusted to the catalog as the only method. Cases A25 (failure without fallback) and A26 (old entries leave `acp.json`) were added.
