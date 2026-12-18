# Chore: Remove the "Keep the agents of chats made before catalog mode" option and make the legacy agents automatic

## Chore Description

Version 0.1.27 brought, in **Settings > AI > Air > CC Agents Seats for Air**, the option **Keep the agents of chats made before catalog mode** (`LegacyAgentsSetting`, on by default). It decides whether the plugin writes to `~/.jetbrains/acp.json` one "legacy" agent per account, which allows deleting the old rows of the Air chat list (ADR-015). The request is to take this option off the screen: if there is anything old, the plugin should only allow removing it, or remove the duplicates on its own.

**What is possible.** Removing the duplicates on its own is not possible: the rows are internal data of Air (`acp/projects/*/threads`, `air/session-identities`), and AGENTS.md forbids depending on them. Answering with an empty list does not help either: in the bridge logs Air called `session/list` on the legacy agent 543 times, always empty, and 5 old rows stay in the list. Only `session/delete` of the legacy agent removes them, and it worked (24 `session/delete legacy` calls in the logs of 2026-12-16).

**Decision.** Without an option, the plugin now manages the legacy agents on its own, with three rules:
1. **Only for those who may have old rows.** Only the accounts that already existed before this update are kept. A new installation does not get a legacy agent, and an account created later does not either.
2. **With a deadline.** After 14 days they leave the `acp.json` on their own, at the next IDE start. Nothing needs to be turned off.
3. **No option.** The key `cc-agents-seats-for-air.legacyAgents` in the IDE is deleted.

**How the plugin knows whether the installation is old.** The first time catalog mode writes the legacy agents, it compares the `createdAt` of the default profile (`profiles.json`) with the clock: if the profile is more than 1 hour old, the plugin was already in use, and the 14-day window opens. If it is less, it is a new installation and the window is born already expired. The window is saved in `state.json`, so that it applies only once. This criterion does not depend on the order in which `profiles.json` is created at the start of the IDE.

**Current state of the owner's machine (the reason for care with the deadline).** The legacy agents were turned off by the option, the `acp.json` is empty, and 5 old rows still remain in Air (3 from `acp.claude-code-codebit`, 2 from `acp.claude-code-personal`), with no way to delete them. With the rule above, the first start of the new version opens the window (the default profile is from 2026-12-13 or earlier), writes the legacy agents and shows the restart warning.

## Relevant Files

- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/catalog/LegacyAgentsSetting.kt`: the preference to remove (including `shouldResync`).
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/catalog/LegacyAgentsSettingTest.kt`: tests only `shouldResync`; it goes together with it.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/settings/CcAgentsSeatsForAirConfigurable.kt`: the checkbox (line after `catalogBox`), `savedLegacyAgents`, `applyLegacyAgents`, `catalogModeChanged` in `apply()` and the imports that only they use (`Cell`, `selected`, `LegacyAgentsSetting`, `CcAgentsSeatsForAirNotifier`). It goes back to the form it had before 0.1.27: `checkBox(CatalogTexts.mode())...` directly, and `apply()` with `super.apply(); applyCatalogMode()`.
- `src/main/resources/messages/CcAgentsSeatsForAirBundle.properties` and `CcAgentsSeatsForAirBundle_pt_BR.properties`: keys `settings.legacyAgents` and `settings.legacyAgents.comment`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/CcAgentsSeatsForAirEnvironment.kt`: `clearAcpJson()` (today reads `LegacyAgentsSetting.enabled`) now uses the policy.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/acp/AcpJsonSync.kt`: `legacyEntries`, `bridgeArgs(..., legacy)` and `syncForCatalogMode` stay as they are. The `state.json` already keeps unknown fields: `JsonObject(old + jsonOf("version" to 1, "acpKeys" to keys))` (line ~106).
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/startup/CcAgentsSeatsForAirStartup.kt`: delete the old preference, following the pattern of `unsetValue("cc-agents-seats-for-air.claudeIcon")` (line ~27).
- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/JsonFiles.kt`: `JsonFiles.update` (atomic, with a lock) writes the window. `Profile.createdAt` and `ProfilesConfig` come from `Profile.kt` and `ProfileStore.kt`.
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/acp/AcpJsonSyncTest.kt`: test that `sync` preserves the new field of `state.json`.
- Documentation: `README.md` (catalog-mode paragraph and bullet of Known limitations, in English and Portuguese), `docs/api.md` (lines ~14, ~21, ~37), `docs/architecture.md` (lines ~48 and ~149-152), `docs/adr/015-legacy-agents-for-pre-catalog-chats.md`, `docs/manual-test.md` (lines ~27, ~374, ~381 and case A22), `CHANGELOG.md` (`[Unreleased]`).

### New Files

- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/acp/LegacyAgentsPolicy.kt`: the policy (pure) and the access to the window in `state.json`.
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/acp/LegacyAgentsPolicyTest.kt`: tests of the policy.

## Step by Step Tasks

### [x] 1. Policy for the legacy agents (new)

In `acp/LegacyAgentsPolicy.kt` (comments in English), an `object LegacyAgentsPolicy`:
- `const val RETENTION_DAYS = 14L` and `MIN_PROFILE_AGE = Duration.ofHours(1)`.
- `data class Window(val until: Instant, val profileIds: Set<String>)`.
- Pure function `fun select(stored: Window?, config: ProfilesConfig, now: Instant): Selection`, with `data class Selection(val window: Window, val profiles: List<Profile>)`:
  - `stored == null`: opens the window. The default profile (`config.profiles` with `isDefault`) with a parseable `createdAt` earlier than `now - MIN_PROFILE_AGE`, or with a `createdAt` that cannot be parsed, opens `Window(now + 14 dias, todos os ids)`; otherwise `Window(now, ids)` (already expired).
  - with the window (stored or just opened): if `now < until`, `profiles` are the profiles of `config.profiles` whose id is in `profileIds`, in the order of the config; otherwise, an empty list. An account created after the opening is not included, and a removed one disappears.
- File access, in the same class or in a small class in the same file: `read(paths): Window?` and `write(paths, window)` over `paths.stateFile`, using `JsonFiles.update(paths.stateFile, { jsonOf("version" to 1, "acpKeys" to emptyList<String>()) })` and the field `"legacyAgents"` (`{"until": "<ISO-8601>", "profiles": [...]}`), without touching the other fields. A missing or malformed field counts as "no window".
- Convenience function `fun entriesFor(paths, config, now, javaPath, bridgeJar, localeTag): List<AcpAgentEntry>`: reads the window, calls `select`, writes the window when it is new, and returns `AcpJsonSync.legacyEntries(config.copy(profiles = selection.profiles), javaPath, bridgeJar, localeTag)` (an empty list when there are no profiles).

### [x] 2. Use the policy in `clearAcpJson()`

In `CcAgentsSeatsForAirEnvironment.clearAcpJson()`: without `bridgeJar()`, the `syncForCatalogMode(null)` continues without loading profiles (as today). With the jar, inside the same `syncWith { ... }`: load the `ProfilesConfig`, call `LegacyAgentsPolicy.entriesFor(...)` with `Instant.now()`, and `AcpJsonSync(paths).syncForCatalogMode(entries.takeIf { it.isNotEmpty() })`. Remove the import and the use of `LegacyAgentsSetting`. Update the KDoc of `clearAcpJson()` and of `syncAgents()` (they already cite the option).

### [x] 3. Remove the option from the settings

- `CcAgentsSeatsForAirConfigurable.kt`: remove the `lateinit var catalogBox`, the line of the **Keep the agents...** checkbox (with the `enabledIf`), `savedLegacyAgents` (declaration and assignment in `reset()`), `applyLegacyAgents`, the `catalogModeChanged` and its call in `apply()`, and the imports that become unused. The rest of the file does not change.
- Bundles: delete `settings.legacyAgents` and `settings.legacyAgents.comment` in both files.
- Delete `LegacyAgentsSetting.kt` and `LegacyAgentsSettingTest.kt`.
- `CcAgentsSeatsForAirStartup.kt`: next to the `claudeIcon` line, add `PropertiesComponent.getInstance().unsetValue("cc-agents-seats-for-air.legacyAgents")` with the comment "Removes the setting of the dropped legacy agents option."

### [x] 4. Regression tests

- `LegacyAgentsPolicyTest` (JUnit 4, files in a temporary folder like `AcpJsonSyncTest`):
  1. no window and default profile created 3 days ago: opens the 14-day window and selects all profiles;
  2. no window and default profile created 5 minutes ago: window already expired, no profile;
  3. no window and unreadable `createdAt`: opens the 14-day window;
  4. active window: only the stored profiles, in the order of the config; a new profile stays out and a removed one disappears;
  5. expired window (`now >= until`): no profile;
  6. `entriesFor` writes the window only once: the second call returns the same `until` (clock advanced) and does not reopen it;
  7. the returned entries have the same key as `desiredEntries` and `--legacy` at the end of the args.
- `AcpJsonSyncTest`: a `sync` and a `syncForCatalogMode(null)` after the window is written keep the `legacyAgents` field of `state.json` and only change `acpKeys`.

### [x] 5. Documentation

- `README.md` (catalog-mode paragraph, in English and Portuguese): replace the description of the option with "os agentes legados são mantidos sozinhos por 14 dias depois da atualização, só para as contas que já existiam, e depois saem do `acp.json`; apagar uma linha antiga remove só a linha". Remove "turn the option off" and "reinicie a IDE" from the step about turning it off, and keep the note that Air only reads the `acp.json` at startup. Adjust the Known limitations bullet in both languages (the second agent without an icon disappears after the deadline).
- `docs/api.md`: lines ~14, ~21 and ~37, without the option; say that `--legacy` is valid until the deadline.
- `docs/architecture.md`: line ~48 and lines ~149-152: remove the **Settings** bullet and `LegacyAgentsSetting`; describe `LegacyAgentsPolicy` (14-day window in `state.json`, new installation rule, accounts that already exist).
- `docs/adr/015-legacy-agents-for-pre-catalog-chats.md`: add the section `## Update 2026-12-16` with the new decision (no option, 14-day window, only existing accounts, `LegacyAgentsPolicy`) and mark the items of the **Decision** about the option and `shouldResync` as superseded; in the **Consequences**, replace "turns the option off" with "leave on their own after 14 days" and record that adding or renaming an account no longer creates a legacy agent.
- `docs/manual-test.md`: lines ~27, ~374 and ~381 ("... or removed when **Keep the agents...** is off") become "... or removed after the 14-day window"; in A22, step 2 stays as it is, step 5 is kept and step 6 becomes "to see the deadline expire, edit `legacyAgents.until` in `~/.cc-agents-seats-for-air/state.json` to a past date and restart the IDE: the keys leave `acp.json`".
- `CHANGELOG.md`, `[Unreleased]`: `### Changed` with "The Settings option **Keep the agents of chats made before catalog mode** is gone. The legacy agents that let you delete old chat rows are now kept automatically for 14 days after the update, only for accounts that already existed, and then removed."

### [x] 6. Run the Validation Commands (automatic; manual steps 1-4 are left to the user)

## Validation Commands

```bash
export JAVA_HOME="<JDK 27>"
./gradlew :shared:test :bridge:test test -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"
./gradlew build -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"

# nothing of the old option may remain in the code or in the bundles
grep -rIn "LegacyAgentsSetting\|settings.legacyAgents" src shared bridge --include=*.kt --include=*.properties --include=*.xml
```

The `grep` must not return anything. After `bumpBuild`, build and installation, on the owner's machine (read only on the Air data):

```bash
python3 -I -c 'import json,os;d=json.load(open(os.path.expanduser("~/.cc-agents-seats-for-air/state.json")));print(d.get("legacyAgents"))'
python3 -I -c 'import json,os;print(list(json.load(open(os.path.expanduser("~/.jetbrains/acp.json"))).get("agent_servers",{})))'
```

1. After the first start: `legacyAgents.until` is 14 days ahead, `profiles` lists the two accounts, and the `acp.json` has the two legacy keys. Restart the IDE if the warning appears.
2. The 5 old rows in Air (`acp.claude-code-codebit` and `acp.claude-code-personal`) have **Delete…** enabled again, and the log shows `session/delete legacy ... transcript kept`.
3. In **Settings** the **Keep the agents of chats made before catalog mode** checkbox no longer exists.
4. Edit `legacyAgents.until` to a past date and restart: the keys leave the `acp.json` and the agent menu shows only the two with an icon.

## Notes

- **Why not make it configurable.** I found no reason. The two I would consider (someone who never had old chats does not want the extra agent, and someone who already cleared the list wants to turn it off) are solved by the new installation rule and by the deadline. The cost is accepted: whoever does not delete the rows within 14 days goes back to having rows with no way to delete them (only **Archive**).
- **The 14 days are a chosen number**, not a requirement. It is the constant `LegacyAgentsPolicy.RETENTION_DAYS`; changing it changes nothing else.
- **Reopen the window by hand** (for example for the 5 remaining rows, if the deadline expires first): delete the `legacyAgents` field of `~/.cc-agents-seats-for-air/state.json` and restart the IDE; this reopens the window for the existing accounts.
- **Partly resolves** finding F-A03 of the review: adding an account no longer creates a legacy agent or a restart warning, because only the accounts in the window get in. Renaming an old account during the window still replaces the legacy key with the new name and shows the warning, and the rows of the old name become orphans (limitation recorded in ADR-015).
- **Does not resolve** finding F-A01 (the first write inside `AgentCatalogEngine.activate()` does not warn), nor F-A02 (corrupted `profiles.json`); they remain as Needs Verification.
- This change is a new version: after it is implemented, run `bumpBuild` in its own call and generate the zip (AGENTS.md). 0.1.27, already published, still has the checkbox.
- No new dependency. Edits with Haiku agents, according to the global rule; steps 1-4 touch files that are disjoint from the documentation steps, except `CcAgentsSeatsForAirEnvironment.kt` (step 2), which depends on step 1.

## Implementation note (2026-12-16)

Steps 1-5 done as planned; `:shared:test :bridge:test test build` passed (8 new tests in `LegacyAgentsPolicyTest`, 1 in `AcpJsonSyncTest`), and the validation `grep` no longer finds `LegacyAgentsSetting` or `settings.legacyAgents`. Two corrections to the plan: the F-A03 note said that renaming does not create a legacy agent, but the window is per account id, so the key follows the new name (documented in ADR-015); and `docs/api.md` gained the `legacyAgents` field of `state.json`. The files `LegacyAgentsSetting.kt` and its test were removed with `git rm`.
