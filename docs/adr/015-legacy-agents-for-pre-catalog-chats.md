# ADR-015: Legacy acp.json agents keep the pre-catalog chat rows deletable

**Status:** Accepted
**Date:** 2026-12-16
**Feature:** old-chats-orphaned-after-catalog-mode
**Spec:** [Archived spec](../../specs/archived/old-chats-orphaned-after-catalog-mode/plan.md)

## Context

ADR-014 moved the accounts from `~/.jetbrains/acp.json` to a local catalog and, in catalog mode, removes the plugin's entries from `acp.json`. Air binds each saved chat row to the id of the agent that created it: `association.namespaceId` in `<Air cache>/acp/projects/<hash>/threads/local%3A<uuid>/summary.json` is `acp.dynamic.` plus the hex of the agent id. Rows made in `acp.json` mode carry `acp.claude-code-<name>` (for example `acp.claude-code-personal`); the catalog agent is `acp.registry.cc-agents-seats-<profile>`.

Seen on 2026-12-16 after updating to 0.1.25: the old rows showed no icon, Delete was disabled for them (only Archive worked), and the same conversation appeared twice, because the catalog agent's `session/list` listed the same transcripts and Air imported them as new rows (two rows with one `agentSessionId`, the second with `importedExistingSession: true`). Deleting the new row removed the transcript, and the old row stayed, orphaned and undeletable. The 0.1.25 `clearAcpJson` had also written `acpKeys: []` to `state.json`, so the old keys were no longer recorded.

## Decision

- While the catalog mode is on and the Settings option **Keep the agents of chats made before catalog mode** is on (the default, `LegacyAgentsSetting`), `CcAgentsSeatsForAirEnvironment.clearAcpJson()` writes one legacy agent per account into `acp.json` instead of emptying it. Its key is the same as before (`Claude Code · <name>`, `AcpJsonSync.NAME_PREFIX` plus the profile name), because Air derives the old agent id from the key. `AcpJsonSync.legacyEntries` builds them; they run the bridge with `--legacy` as the last argument. (superseded, see Update 2026-12-16)
- The bridge with `--legacy` (`BridgeArgs.legacy`, `AcpAgent.registerLegacy`) answers only `initialize` (same capabilities, so Air enables Delete), `authenticate`, an empty `session/list`, a `session/delete` that deletes no transcript and answers `{}`, and ignores `session/cancel`. `session/new`, `session/load`, `session/resume` and `session/prompt` answer error -32600 with the localized message `legacy.agent.readOnly`, which points to the agent with the plugin icon. Deleting an old row therefore removes only Air's row; the conversation stays under the catalog agent.
- `AcpJsonSync.syncForCatalogMode(legacy)` is the testable core: a non-null list is synced and reports the real `changed` (Air reads `acp.json` only at start, so the restart notice applies); null removes the plugin's entries and reports `changed = false`.
- Turning the option on or off rewrites `acp.json` and shows the restart notice when it changed (`LegacyAgentsSetting.shouldResync`). When the catalog mode changes in the same apply, only the catalog start or stop writes `acp.json`. (superseded, see Update 2026-12-16)
- The option is off in practice with the catalog mode off: in `acp.json` mode the normal entries are written as before. (superseded, see Update 2026-12-16)

## Alternatives Considered

- **Delete or edit Air's own files** (`acp/projects/*/threads`, `air/session-identities`). Passed over: they are Air's internal data, and AGENTS.md forbids depending on Air internals.
- **Keep the normal agents in `acp.json` next to the catalog agents.** Passed over: the old agent would list the same transcripts again, and a delete through it would remove a transcript that the new rows still use.
- **Give the catalog agent the old id, or migrate the rows to the new id.** Passed over: the catalog ids live in Air's `acp.registry.` namespace and Air offers no API to move rows.
- **Do nothing and tell the user to use Archive.** Passed over: Archive hides a row but does not delete it, and the rows stay as clutter.

## Consequences

- While the option is on, Air's agent picker shows a second `Claude Code · <account>` without icon, used only for the old rows. The user turns the option off once the list is clean and restarts the IDE. (superseded, see Update 2026-12-16)
- Air reads `acp.json` only at IDE start, so the legacy agents appear after a restart.
- An account renamed after the update gets a legacy key with the new name; the rows of the old name stay orphaned, because the old keys were already lost from `state.json`. An account removed before the update (for example "Codebit Extra") has no legacy agent, and its rows can only be archived.
- Adding or renaming an account in catalog mode also writes a legacy entry for it, with no old rows, and shows the restart notice. (superseded, see Update 2026-12-16)
- If the first legacy write happens in `AgentCatalogEngine.activate()` (for example when the catalog mode is switched on in Settings) the result of `clearAcpJson` is dropped and no restart notice is shown. At IDE start the startup `syncAgents()` normally writes it first and notifies.
- With a corrupt `profiles.json` in catalog mode, a failed legacy sync leaves the old normal entries in `acp.json`; the catalog cannot compose without the profiles either, so this corner is narrow.

## Non-Obvious Constraints

- The agent id Air derives from a key is a slug (`Claude Code · Personal` becomes `acp.claude-code-personal`). The key must stay identical to the old one, or the legacy agent does not own the old rows.
- Not verified without Air: that Air accepts an `acp.json` agent and a catalog agent with the same display name, and whether an empty `session/list` makes Air drop the old rows by itself. Manual case A22 in `docs/manual-test.md` checks the first.
- The rows of Air's built-in Claude Code integration (namespace `claude`) are a different problem, described in the README Known limitations, and this decision does not cover them.
- Related: [ADR-014](014-air-catalog-connector.md).

## Update 2026-12-16

- The Settings option **Keep the agents of chats made before catalog mode** and `LegacyAgentsSetting` (with `shouldResync`) are removed, and the IDE setting `cc-agents-seats-for-air.legacyAgents` is cleared at startup. The legacy agents are no longer optional.
- `LegacyAgentsPolicy` (package `acp`) opens one window of `RETENTION_DAYS = 14` days the first time the legacy agents are written. It opens only if the default profile is more than one hour old (or its `createdAt` cannot be read); on a fresh install the window is expired at once. The window is stored in `state.json` as `legacyAgents` (`until`, `profiles`) and is opened only once.
- Only the accounts that exist when the window opens keep a legacy agent. An account added later gets none, and no restart notice is shown for it. A renamed account keeps its place in the window, so its legacy key takes the new name while the window is open.
- When the window ends, the legacy agents leave `acp.json` at the next IDE start. Deleting the `legacyAgents` field of `state.json` and restarting the IDE opens a new window for the accounts that exist then.

- Superseded in part by [ADR-016](016-legacy-agents-automatic-window.md): the Settings option is gone and the window is automatic.
- Superseded by [ADR-018](018-catalog-only-connector.md): the plugin no longer writes legacy agents and removes them from `acp.json`; the bridge keeps `--legacy` for one transition.
