# ADR-018: The local catalog is the only way the accounts reach Air; acp.json is only cleaned

**Status:** Accepted
**Date:** 2026-12-17
**Feature:** catalog-only-connector
**Spec:** [Archived spec](../../specs/archived/catalog-only-connector/plan.md)

## Context

After 0.1.30, Air's agent picker showed three items for two accounts: `Claude Code · Codebit` with Air's generic icon, plus one agent per account with the plugin icon. The generic item was the legacy `acp.json` agent (`--legacy`) that ADR-015 and ADR-016 keep for 14 days after the update, so Air can delete the chat rows made before catalog mode. `state.json` held the window (`legacyAgents.until` = 2026-12-30), and nothing in Settings or Air could remove it before then. The owner could not get rid of it.

The plugin also kept two registration methods (ADR-014): the local catalog, and `acp.json` when the Settings option **Show the accounts as connectors in Air** was off or the catalog could not start. On 2026-12-17 the owner asked that the option stop existing and that the catalog be the only method.

## Decision

- **Catalog always on.** `CatalogSetting`, the checkbox and the `CatalogDeps.enabled()` gate are removed. The startup activity unsets the old IDE preference `cc-agents-seats-for-air.catalogMode` (`clearObsoletePreferences`, next to the earlier `claudeIcon` and `legacyAgents` keys).
- **No fallback.** When the catalog cannot start, the engine enters `CatalogState.Failed(FailureReason)` (renamed from `Fallback`/`FallbackReason`). It stops the server, hands the key back as before (not for `NO_KEY` or `FOREIGN_REGISTRY`), and notifies once per IDE session. It writes nothing to `acp.json`. The texts say the accounts are not in Air and how to retry: **Refresh Catalog** in Settings, or the 6-hour timer, which now retries from `Off` and `Failed`.
- **acp.json is only cleaned.** `CcAgentsSeatsForAirEnvironment.syncAgents()` always runs `clearAcpJson()`, which is `AcpJsonSync.sync(emptyList())`. It removes the keys recorded in `state.json` `acpKeys`, keeps third-party keys, drops the `legacyAgents` field, and reports the real `changed`, so the restart notice shows once when something was removed. The notice text now says that old agents were removed.
  - Only the startup activity and the profile operations run it. `AgentCatalogEngine.activate()` no longer does: its result was dropped, so it could swallow the restart notice by winning the race against the startup sync.
- **No needless touches of acp.json.** With nothing recorded in `acpKeys`, `sync(emptyList())` does not read `acp.json` at all, so another tool's broken copy raises no warning. With nothing to write and no `agent_servers` key, or no file, it writes nothing and reports `changed = false`.
- **Legacy agents removed from the plugin.** `LegacyAgentsPolicy`, `AcpJsonSync.desiredEntries`, `legacyEntries`, `syncForCatalogMode`, `syncAcpJson` and the `legacy` parameter of `bridgeArgs` are gone, together with the `bridgeMissing` notice; the catalog's `NO_BRIDGE` reason covers that case.
- **The bridge keeps `--legacy` for one transition.** Only its KDoc changed. On the first start after the update, Air may read `acp.json` before the plugin cleans it and still start an old legacy entry.

## Alternatives Considered

- **Keep the legacy agents until the 14-day window ends.** Passed over: that was the behavior the owner could not get rid of.
- **Keep the option, off by default, or keep the fallback without the option.** Passed over: the owner asked for a single method.
- **Remove the bridge's `--legacy` mode now.** Passed over: the bridge exits with code 2 on an unknown argument, so an entry that Air read before the cleanup would show as a failing agent until the restart.
- **Keep the cleanup in `activate()` and make it report `changed`.** Passed over: with no writer left, the call is redundant, since the startup activity and every account change already clean.
- **Remove leftover `Claude Code · ` entries by name prefix as well.** Passed over: it could remove a third-party entry. Removal stays by recorded key only.

## Consequences

- Chat rows made before catalog mode that are still in Air can again only be archived, not deleted: the legacy agent that deleted them is gone (ADR-015).
- When the catalog cannot start, the accounts are not in Air at all until a later start works. This happens without `air.acp.registry.path`, with another registry source configured, on an unsupported platform, with no bridge jar, with no verified official catalog, or when the local server fails.
- The first start after the update removes the legacy entry and shows the restart notice once. Air drops the agent after that restart.
- `AcpJsonSync.sync` keeps its general placement logic, but production only calls it with an empty list; the non-empty form is exercised by tests.
- The Settings page keeps the catalog status line and **Refresh Catalog**. Apply no longer starts or stops the catalog.
- Uninstalling the plugin still does not clean `acp.json`. After any start with this version, nothing of the plugin's is left there.

## Non-Obvious Constraints

- Air reads `acp.json` only at IDE start (ADR-015, ADR-016), so a removal needs one restart. A catalog change reaches Air at once.
- Removal works only for keys recorded in `state.json` `acpKeys`. If `state.json` was lost or quarantined, an old entry counts as third-party and stays.
- `--legacy` in the bridge can be removed once no installation can still have a 0.1.27 to 0.1.30 entry in `acp.json`.
- Supersedes in part [ADR-005](005-air-agent-connector.md) and [ADR-014](014-air-catalog-connector.md) (the `acp.json` mode and fallback, and the Settings option), [ADR-015](015-legacy-agents-for-pre-catalog-chats.md) and [ADR-016](016-legacy-agents-automatic-window.md) (the legacy agents and their window).
