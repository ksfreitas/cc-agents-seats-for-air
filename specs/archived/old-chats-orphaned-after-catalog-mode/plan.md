# Bug: Old chats duplicated, without icon and impossible to delete after catalog mode

## Bug Description

After updating to 0.1.24/0.1.25 (commit 9ba6100, "List each account as an Air agent via a local catalog"), the Air chat list shows:

- **Old rows without icon**: all conversations created before the update appear with the generic list icon, not with the agent icon.
- **Duplicates**: an old conversation appears twice, one row without icon (the old one) and another with the plugin icon (the one imported by the new agent). Real example: "Fix duplicate Air chat rows for the default Claude account" in `local:19c90414-…` (agent `acp.claude-code-codebit`) and in `local:40fa1756-…` (agent `acp.registry.cc-agents-seats-default`, `importedExistingSession: true`), both with the same `agentSessionId` `7f32541d-…`.
- **Delete disabled**: in the context menu of an old row, **Delete…** is greyed out. Only **Archive** works.

Expected: each conversation appears once, and any row in the list can be deleted.
Actual: the old rows become permanent junk in the list. Worse: when the user deletes the new row (with icon), the bridge deletes the transcript (`session/delete` in `bridge-personal-3d5a.log` at 13:03:58Z removed e061f411, 96feacc8 and 6fc5cee9), and the old row stays there, orphaned, and cannot be deleted.

## Problem Statement

In catalog mode, the plugin removes from `~/.jetbrains/acp.json` the agents it had registered itself ("Claude Code · Personal", "Claude Code · Codebit"…). Air stores each list row linked to the id of the agent that created it (`association.namespaceId` in `…/acp/projects/<hash>/threads/local%3A<uuid>/summary.json`), and for these rows the id is `acp.claude-code-<name>`, derived from the key in `acp.json`. That agent no longer exists, so Air has no icon for it and no way to run `session/delete`. Meanwhile, the new catalog agent (`acp.registry.cc-agents-seats-<profile>`) lists the same transcripts through `session/list`, and Air imports them as new rows. The plugin offers no way to remove the old rows.

## Solution Statement

The plugin cannot touch Air's internal files (AGENTS.md). The fix is to give Air back, under the **same old keys**, one "legacy" agent per account in `acp.json` while catalog mode is active. This way each old row has an agent again, and Air enables Delete. The legacy agent runs the same bridge with the new flag `--legacy`, which leaves it only with what is needed to clean up the list:

- `initialize` announces the same capabilities (`sessionCapabilities.delete` and `list`), so Air enables Delete;
- `session/list` responds with an empty list, so the legacy agent does not create rows;
- `session/delete` responds `{}` **without deleting any transcript**, so Air removes only the old row, and the conversation stays on the new row of the catalog agent;
- `session/new`, `session/load`, `session/resume` and `session/prompt` respond with a localized error that tells the user to use the agent with the same name and the plugin icon.

A setting, **Keep the agents of the old chats** (on by default, visible only with catalog mode), controls these agents. After cleaning up the list, the user turns it off and restarts the IDE, and the legacy entries leave `acp.json`.

## Steps to Reproduce

1. With 0.1.21 (`acp.json` mode) installed, open a project and create two or three conversations with "Claude Code · Personal" in Air.
2. Update to 0.1.25 and restart the IDE. Catalog mode turns on, `~/.jetbrains/acp.json` becomes `{"agent_servers": {}}` and `state.json` gets `"acpKeys": []`.
3. In **Agents**, click **Install** for the account and open the project's chat list.
4. The old conversations appear without icon, and also, with icon, as rows imported by the new agent.
5. Right-click a row without icon: **Delete…** is disabled.
6. Delete the row with icon of the same conversation: the transcript disappears, and the row without icon stays in the list and cannot be deleted.

To confirm on disk (read only), count the rows per agent:

```bash
python3 -I -c 'import json,glob,collections,os;c=collections.Counter(json.load(open(f)).get("association",{}).get("namespaceId","?") for f in glob.glob(os.path.expanduser("~/Library/Caches/JetBrains/IntelliJIdea2026.3/acp/projects/*/threads/*/summary.json")));[print(n,k,bytes.fromhex(k.split(".")[-1]).decode() if k.startswith("acp.dynamic.") else "") for k,n in c.most_common()]'
```

The rows in `acp.claude-code-*` are the orphans.

## Root Cause Analysis

1. `CcAgentsSeatsForAirEnvironment.clearAcpJson()` (`src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/CcAgentsSeatsForAirEnvironment.kt:93-94`) calls `AcpJsonSync.sync(emptyList())` whenever catalog mode is active or starting up: in `syncAgents()` (`:73`) and in `AgentCatalogEngine.activate()` (`catalog/AgentCatalogEngine.kt:238`). This removes from `acp.json` all the keys written before and writes `acpKeys: []` to `state.json` (`acp/AcpJsonSync.kt:105-107`). The list of old keys is lost, and it can only be rebuilt from the current profile names (`NAME_PREFIX + profile.name`, `AcpJsonSync.kt:160`).
2. Air identifies each row's agent by `association.namespaceId = acp.dynamic.<hex>`. In the old rows the hex decodes to `acp.claude-code-codebit` / `acp.claude-code-personal`, a slug of the key in `acp.json`. The catalog agent uses another id, `acp.registry.cc-agents-seats-<profile>` (`catalog/CatalogComposer.kt:88-103`, `:126`). Nothing in the plugin links one id to the other (there is no migration).
3. Without the agent, Air cannot start the process to send `session/delete`, so it disables Delete. It also has no icon, because the icon comes from the agent.
4. The catalog agent's bridge is the same as before (commit 9ba6100 did not touch `bridge/`). Its `session/list` (`bridge/…/acp/AcpAgent.kt:146-167`) returns all the transcripts of the profile for the `cwd`, and Air imports as new rows those it already had under the old id. That is where the duplicate comes from.
5. The risk was foreseen (`specs/archived/air-plugin-only-connector/architecture.md:311`, `docs/adr/014-air-catalog-connector.md:45`, `README.md:143`), but the design assumed the old conversations would "disappear from the recent list". In practice they stay in the list, without an owner.

The "cannot delete" symptom is the direct consequence of item 1. Putting the old keys back into `acp.json` gives the rows their owner back, and the `--legacy` behavior prevents that owner from creating more duplicates or deleting transcripts in use by the new rows.

## Relevant Files

- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/BridgeArgs.kt`: new flag `--legacy`, with no value.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/acp/AcpAgent.kt`: registration of the handlers in legacy mode (`register()`, `:77-91`).
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/Main.kt`: log `legacy=` on the startup line of the log (`:24-27`).
- `bridge/src/main/resources/i18n/bridge.properties` and `bridge_pt_BR.properties`: the error message of the legacy agent.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/acp/AcpJsonSync.kt`: `legacyEntries(...)` and the `--legacy` argument in `bridgeArgs`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/CcAgentsSeatsForAirEnvironment.kt`: `clearAcpJson()` starts writing the legacy entries when the setting is on.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/settings/CcAgentsSeatsForAirConfigurable.kt`: new checkbox below **Show the accounts as connectors in Air** (`:205`) and sync on apply. **Attention**: the file already has an uncommitted change by the user, which must be preserved.
- `src/main/resources/messages/CcAgentsSeatsForAirBundle.properties` and `CcAgentsSeatsForAirBundle_pt_BR.properties`: the texts of the setting.
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/acp/AcpJsonSyncTest.kt`, `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/BridgeArgsTest.kt`, `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/acp/AcpAgentFlowTest.kt`: regression tests.
- `README.md` (English `:143`, `:170`; Portuguese `:359`, `:386`), `CHANGELOG.md` (`[Unreleased]`), `docs/adr/014-air-catalog-connector.md` (`:45`), `docs/manual-test.md`: documentation.

### New Files

- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/catalog/LegacyAgentsSetting.kt`: the preference `cc-agents-seats-for-air.legacyAgents` (on by default), using the same pattern as `catalog/CatalogSetting.kt`.

## Step by Step Tasks

### [x] 1. Bridge: `--legacy` flag

- In `BridgeArgs`, add `val legacy: Boolean = false` to the data class. In `parse`, handle `--legacy` before the value check: `legacy = true; index += 1; continue`. The other flags still require a value.
- Update the KDoc of `parse` (comment in English).
- `BridgeArgsTest`: `--profile p --legacy` and `--legacy --profile p` give `legacy = true`; without the flag, `false`; `--legacy` followed by `--locale pt-BR` still reads the locale.

### [x] 2. Bridge: legacy mode handlers

- In `AcpAgent.register()`, when `args.legacy` is true, register only:
  - `initialize`: the same `initialize(params)` as today (same capabilities, including `sessionCapabilities.delete` and `list`);
  - `authenticate`: `{}`;
  - `session/list`: validates `cwdParam(params)` and responds `{"sessions": []}`, with log `session/list legacy count=0`;
  - `session/delete`: validates `sessionIdParam(params)`, **does not call** `sessions.deleteSession` and responds `{}`, with log `session/delete legacy sessionId=<id> transcript kept`;
  - `session/new`, `session/load`, `session/resume`, `session/prompt`: `throw AcpError(AcpErrorCodes.INVALID_REQUEST, messages.get("legacy.agent.readOnly"))`;
  - `session/cancel`: notification ignored.
  Other methods get no handler (the connection already responds METHOD_NOT_FOUND). The normal path (`args.legacy == false`) does not change.
- `Main.kt`: include `legacy=${parsed.legacy}` in the `bridge … starting` line.
- `bridge.properties`: `legacy.agent.readOnly=This agent only keeps the chats made before catalog mode, so you can delete them from Air''s list. To continue a chat or start a new one, use the agent with the same name that has the plugin icon.`
- `bridge_pt_BR.properties`: `legacy.agent.readOnly=Este agente só mantém as conversas criadas antes do modo catálogo, para que você possa apagá-las da lista do Air. Para continuar uma conversa ou abrir uma nova, use o agente de mesmo nome que tem o ícone do plugin.`
- `AcpAgentFlowTest`, with a `--legacy` bridge and a transcript `<uuid>.jsonl` in the profile:
  - `initialize` announces `sessionCapabilities.delete`;
  - `session/list` returns empty `sessions` even with the transcript present;
  - `session/delete` with that uuid responds `{}`, and the file stays on disk, as does the entry in `session-accounts.json`;
  - `session/new` responds with error `-32600` and the localized message (en and pt-BR).

### [x] 3. Plugin: legacy entries in `acp.json`

- `AcpJsonSync.bridgeArgs(profileId, bridgeJar, localeTag, legacy: Boolean = false)`: with `legacy`, appends `"--legacy"` at the end. The catalog (`CatalogComposer`) keeps calling it without the parameter.
- `AcpJsonSync.legacyEntries(config, javaPath, bridgeJar, localeTag)`: one entry per profile, with the **same key** as `desiredEntries` (`NAME_PREFIX + profile.name`), `args = bridgeArgs(..., legacy = true)` and `useIdeMcp = false`. The KDoc (in English) explains that the key must be identical to the old one, because Air derives from it the id `acp.claude-code-<slug>` stored in the old rows.
- New `catalog/LegacyAgentsSetting.kt`: `object LegacyAgentsSetting { const val KEY = "cc-agents-seats-for-air.legacyAgents"; var enabled: Boolean }`, with default `true`, same as `CatalogSetting`.
- `CcAgentsSeatsForAirEnvironment.clearAcpJson()`:
  - with `LegacyAgentsSetting.enabled` and `bridgeJar() != null`: loads the profiles as in `syncAcpJson()` and calls `AcpJsonSync(paths).sync(legacyEntries(...))`, returning the real `changed`. Air only sees the new entries after a restart, so the "restart the IDE" notice (`startup/CcAgentsSeatsForAirStartup.kt:33`) must appear;
  - otherwise: today's behavior, `sync(emptyList()).copy(changed = false)`.
  - Update the KDoc of `clearAcpJson()` and of `syncAgents()` (the passage "An emptying sync reports changed = false").
  - Since `sync` records the legacy keys in `acpKeys`, the return to `acp.json` mode (fallback or catalog option turned off) replaces them with the normal entries, which have the same keys, and turning the legacy option off removes them. No other change to `AcpJsonSync.sync` is needed.
- `AcpJsonSyncTest`:
  - `legacyEntries` has the same keys as `desiredEntries`, args ending in `--legacy` and `use_idea_mcp = false`;
  - `sync(legacyEntries)` followed by `sync(emptyList())` removes the keys and leaves the third-party servers;
  - `sync(legacyEntries)` followed by `sync(desiredEntries)` swaps the args without duplicating keys and without changing their position.

### [x] 4. Plugin: option in settings

- In `CcAgentsSeatsForAirConfigurable`, right below the catalog mode checkbox (`:205`), a checkbox bound to `LegacyAgentsSetting.enabled` with the text `settings.legacyAgents` and the comment `settings.legacyAgents.comment`, enabled only when the catalog checkbox is checked (`enabledIf`). Before editing, read the file's `git diff` and preserve the user's change.
- In `apply`, if the option changed and catalog mode is active: on a pool thread (never on the EDT), `CcAgentsSeatsForAirEnvironment.syncAgents()` and, if `changed`, `CcAgentsSeatsForAirNotifier.agentsUpdated(null)` (the restart notice that already exists). Store the value read in `reset`, like `savedCatalogMode`.
- Bundle (`CcAgentsSeatsForAirBundle.properties`):
  - `settings.legacyAgents=Keep the agents of chats made before catalog mode`
  - `settings.legacyAgents.comment=Lets you delete the old chat rows that show no icon in Air’s chat list. Deleting one removes only the row; the conversation stays under the account’s agent with the icon. Turn this off once the list is clean, then restart the IDE.`
- Bundle pt-BR (`CcAgentsSeatsForAirBundle_pt_BR.properties`):
  - `settings.legacyAgents=Manter os agentes das conversas criadas antes do modo catálogo`
  - `settings.legacyAgents.comment=Permite apagar as linhas antigas, sem ícone, da lista de chats do Air. Apagar uma delas remove só a linha; a conversa continua no agente da conta que tem o ícone. Desligue quando a lista estiver limpa e reinicie a IDE.`

### [x] 5. Documentation

- `README.md`, Catalog mode section (`:143`) and the equivalent in Portuguese (`:359`): replace "Air may not reopen them…" with an explanation of the old rows without icon, of the legacy agent with the same name, of how to delete these rows (deleting only removes the row), of the option to turn it off, and of the need to restart the IDE.
- `README.md`, Known limitations (`:170`, `:386`): mention that the agent selector shows a second "Claude Code · <account>", without icon, while the option is on.
- `CHANGELOG.md`, `[Unreleased]` → `### Fixed`: "Chats made before catalog mode could not be deleted from Air's list and showed twice, once with no icon. …"
- `docs/adr/014-air-catalog-connector.md:45`: replace the consequence with the decision on the legacy agent (`--legacy`, empty list, delete without deleting the transcript, option can be turned off).
- `docs/manual-test.md`: new case with the steps from "Steps to Reproduce" and the expected result (Delete enabled, row disappears, transcript stays, the row with icon still opens the conversation).

### [x] 6. Verification (automatic; manual test A22 is left to the user)

- Run the "Validation Commands".
- Manual test in the IDE with the user's real data (the list in the screenshot), following the new case in `docs/manual-test.md`.

Implementation note (2026-12-16): steps 1-5 done as planned. In review three adjustments were made: `apply()` does not sync the legacy option when catalog mode changed in the same apply, because the catalog start/stop already rewrites `acp.json` with the new option (avoids two syncs with no order); the legacy delete test gained a positive control (a normal bridge lists the same transcript); and the sentence about Archive was removed from the README. `:shared:test :bridge:test test build` passed with the local IDE. The manual case is A22 in `docs/manual-test.md`.

## Validation Commands

macOS (on Windows, use `.\gradlew.bat` and the `JAVA_HOME` from AGENTS.md):

```bash
export JAVA_HOME="<JDK 27>"
./gradlew test :shared:test :bridge:test -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"
./gradlew build -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"
```

Reproduce before and after (read only on Air's data):

```bash
# Before the fix: acp.json empty, acpKeys empty
cat ~/.jetbrains/acp.json
python3 -I -c 'import json,os;print(json.load(open(os.path.expanduser("~/.cc-agents-seats-for-air/state.json"))).get("acpKeys"))'

# Rows per agent in Air (run before and after deleting the old ones)
python3 -I -c 'import json,glob,collections,os;c=collections.Counter(json.load(open(f)).get("association",{}).get("namespaceId","?") for f in glob.glob(os.path.expanduser("~/Library/Caches/JetBrains/IntelliJIdea2026.3/acp/projects/*/threads/*/summary.json")));[print(n,k,bytes.fromhex(k.split(".")[-1]).decode() if k.startswith("acp.dynamic.") else "") for k,n in c.most_common()]'
```

After the fix, with `bumpBuild`, build, install and restart:

1. `~/.jetbrains/acp.json` has "Claude Code · Codebit" and "Claude Code · Personal" with `--legacy` at the end of the args, and `state.json` has these keys in `acpKeys`.
2. Restart the IDE once more if Air read `acp.json` before the plugin wrote it (the restart notice appears).
3. On a row without icon, **Delete…** is enabled. Deleting removes the row. The log `~/.cc-agents-seats-for-air/logs/bridge-<profile>.log` shows `session/delete legacy … transcript kept`, and the `.jsonl` stays in `profiles/<profile>/claude/projects/<cwd>/`.
4. The per-agent counter shows zero rows in `acp.claude-code-*` after deleting all of them, and the row with icon of the same conversation still opens and replies.
5. Turn the option off and restart: the keys leave `acp.json` and the agent selector shows only the catalog agents.

## Notes

- **Pending decision from the user.** The question about how long the legacy agents stay timed out without an answer. The spec follows the recommended option: a checkbox in settings, on by default. The alternatives were "always in catalog mode, no option" and "only until the next restart". Changing it is simple, because you only need to change the default and remove the checkbox.
- **Workarounds out of reach.** Deleting the rows directly in Air's files (`acp/projects/*/threads`, `air/session-identities`) would solve it without an extra agent, but they are Air's internal data, and AGENTS.md forbids depending on them. While the fix is not out, **Archive** already removes the rows from view.
- **To validate in the first manual test** (step 3 of the validation):
  - whether Air accepts an agent from `acp.json` and one from the catalog with the same display name. If there is a conflict, the way out is to use a key whose slug stays the same, for example `Claude Code - Personal` (hyphen in place of " · "), because the observed slug (`claude-code-personal`) collapses the punctuation. Confirm the slug first;
  - whether an empty `session/list` makes Air discard the old rows by itself. If it does, great: the cleanup becomes automatic and nothing else changes.
- **Known limitations of the fix.**
  - Account renamed after the update: the legacy key follows the new name, and the rows with the old name stay orphaned. The old keys were already lost in `state.json` (`acpKeys: []`), so there is no way to recover them without reading Air's data.
  - Account removed (like "Codebit Extra", present in `acp.json.bak` and without a profile today): does not get a legacy agent, and its rows only leave with Archive.
- **Rows from Air's native integration** (namespace `claude`, 218 records) are another problem, already documented in `README.md:170`, and are outside this bug.
- No new dependencies.
- Follows the global rule: the edits go to Haiku agents, with a briefing per file. Steps 1-2 (bridge) and 3-4 (plugin) can run in parallel. Step 5 depends on the final text of the bundles.
