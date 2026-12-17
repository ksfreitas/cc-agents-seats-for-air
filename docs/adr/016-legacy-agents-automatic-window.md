# ADR-016: Legacy agents run on an automatic 14-day window, with no Settings option

**Status:** Accepted
**Date:** 2026-12-16
**Feature:** remove-legacy-agents-option
**Spec:** [Archived spec](../../specs/archived/remove-legacy-agents-option/plan.md)

## Context

ADR-015 kept one legacy `acp.json` agent per account behind the Settings option **Keep the agents of chats made before catalog mode**, on by default, so Air could delete the chat rows it saved under the old agent ids. The owner asked to remove the option and, if old rows exist, only allow removing them or remove the duplicates automatically.

Seen on 2026-12-16 with 0.1.27: the legacy `session/delete` worked (24 calls in the bridge logs), but turning the option off left 5 old rows in Air (3 under `acp.claude-code-codebit`, 2 under `acp.claude-code-personal`) with no way to delete them. Air also called the legacy `session/list` 543 times, always empty, and did not drop any row, so an empty list does not clean the old rows. The rows are Air's own data, which AGENTS.md forbids depending on, so the plugin cannot remove them itself.

## Decision

- The Settings option, `LegacyAgentsSetting` and its keys are removed. The startup activity unsets the old IDE preference `cc-agents-seats-for-air.legacyAgents`.
- `LegacyAgentsPolicy` (package `acp`) decides on its own which accounts keep a legacy agent while the catalog mode is on. A window opens once, the first time it is asked: for 14 days (`RETENTION_DAYS`) when the default profile's `createdAt` is more than one hour old, missing or unreadable, which means the plugin was in use and Air may hold old rows; already expired (until = now) on a fresh install.
- The window covers only the accounts that existed when it opened, so an account added later gets no legacy agent. It is kept in `state.json` under `legacyAgents` (`until`, `profiles`), next to `acpKeys`.
- `LegacyAgentsPolicy.write` saves the window only when no readable one is there, inside the atomic `JsonFiles.update`, so two concurrent first calls agree on one window.
- `CcAgentsSeatsForAirEnvironment.clearAcpJson()` writes the legacy entries of the covered accounts and reports the real `changed` (Air reads `acp.json` at start, so the restart notice applies). When the window is closed it removes the plugin's entries with `changed = false`.
- Deleting the `legacyAgents` field, or writing an `until` that is not a full UTC instant such as `2020-01-01T00:00:00Z`, opens a new window at the next start.

## Alternatives Considered

- **Keep the option.** Passed over: the two reasons to keep it (a fresh install has no old rows; the user wants to switch the agents off after cleaning) are covered by the fresh-install rule and by the expiry.
- **Keep the legacy agents always on in catalog mode.** Passed over: the picker would show a second agent without icon for good.
- **Delete the duplicate rows automatically.** Passed over: the rows are Air's internal data, and an empty `session/list` does not make Air drop them.
- **Open the window only for the keys in `acpKeys`.** Passed over: 0.1.25 and 0.1.26 emptied `acpKeys`, so an installation like the owner's would get no legacy agent for the rows it still has.

## Consequences

- Rows not deleted within the 14 days can no longer be deleted; only **Archive** hides them. The window can be opened again by deleting the `legacyAgents` field and restarting the IDE.
- The window opens the first time the catalog mode writes the legacy agents. A user whose first catalog start fell back to `acp.json` (for example offline) gets the 14 days from the first start in which catalog mode works.
- While the window is open, Air's agent picker shows a second `Claude Code · <account>` without icon for each covered account; the legacy agents leave `acp.json` at the first IDE start after the window.
- Renaming a covered account during the window moves its legacy key to the new name and shows the restart notice; the rows of the old name stay orphaned (as in ADR-015).
- Not changed: if the first legacy write happens inside `AgentCatalogEngine.activate()` (for example when the catalog mode is switched on in Settings) no restart notice is shown, and a corrupt `profiles.json` leaves the old normal entries in `acp.json`.

## Non-Obvious Constraints

- The one-hour rule relies on `Profile.createdAt` being set only when the profile is created (`ProfileStore` does not rewrite it).
- Air reads `acp.json` only at IDE start, so the legacy agents appear, and disappear, at a restart.
- ADR-015 describes the legacy bridge mode (`--legacy`); its Settings option and `shouldResync` are superseded by this ADR.

- Superseded by [ADR-018](018-catalog-only-connector.md): `LegacyAgentsPolicy` and the 14-day window are removed, and the `legacyAgents` field of `state.json` is dropped on the next sync.
