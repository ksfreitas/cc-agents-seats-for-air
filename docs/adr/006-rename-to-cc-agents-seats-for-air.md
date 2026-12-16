# ADR-006: The project is named CC Agents Seats for Air

**Status:** Accepted
**Date:** 2026-12-15
**Feature:** rename-to-cc-agents-seats-for-air
**Spec:** [Archived spec](../../specs/archived/rename-to-cc-agents-seats-for-air/plan.md)

## Context

The owner chose the name "CC Agents Seats for Air" on 2026-12-15. It replaces "Air Claude Accounts" (2026-12-13), which had replaced "Agent Seats" ([ADR-005](005-air-agent-connector.md)). The plugin is not published, so a new plugin id affects only the owner.

## Decision

The rename covers the display name, the plugin id, the Kotlin package, class and file names, bundles, Gradle project and artifact names, the data folder, internal ids (notification group, widget, action, MCP server, settings key) and the live documentation.

| Role | Old | New |
|---|---|---|
| Display name | `Air Claude Accounts` | `CC Agents Seats for Air` |
| Kebab name (Gradle project, zip, bridge jar, MCP server, data folder) | `air-claude-accounts` | `cc-agents-seats-for-air` |
| Plugin id and package root | `br.com.ksfreitas.airclaudeaccounts` | `br.com.ksfreitas.ccagentsseatsforair` |
| Class and file prefix | `AirClaudeAccounts` | `CcAgentsSeatsForAir` |
| Environment variable prefix | `AIR_CLAUDE_ACCOUNTS` | `CC_AGENTS_SEATS_FOR_AIR` |
| Data folder | `~/.air-claude-accounts` | `~/.cc-agents-seats-for-air` |

Decisions taken for the open points:

- **Data folder migration.** `~/.cc-agents-seats-for-air` is created at the first start by moving `~/.air-claude-accounts` if it exists, otherwise `~/.agentseats`. If a file in the old folder is open (Windows), the old folder keeps being used and the move is retried at the next start.
- **Strings that stay.** Agent names in `acp.json` ("Claude Code · <account>"), the action text "Manage Claude Accounts", the status bar text "Claude 5h X% · week Y%" and every `Claude*` class or file (`ClaudeIconPatch`, `ClaudeIconMap`, `ClaudeIconAppListener`, `ClaudeCli`, `ClaudeLocator`). They describe what runs, the official `claude` binary, not the product name. The three icon classes were removed on 2026-12-15; `ClaudeCli` and `ClaudeLocator` remain.
- **History is not rewritten.** Old CHANGELOG entries, `specs/**` and the "Upgrading from Agent Seats" section keep the old names.
- **Environment variable.** `AIR_CLAUDE_ACCOUNTS_IDE_PATH` becomes `CC_AGENTS_SEATS_FOR_AIR_IDE_PATH`, with no fallback (build time only).
- **Settings key.** The `PropertiesComponent` key `air-claude-accounts.claudeIcon` becomes `cc-agents-seats-for-air.claudeIcon` (the setting itself was removed on 2026-12-15).

## Alternatives Considered

The spec lists the decisions already taken for each open point, not the options that were passed over.

## Consequences

- The previous plugin (Air Claude Accounts) must be uninstalled first, because the plugin id differs.
- The saved Claude icon toggle resets to its default once. Accepted, because the plugin is not published.
- The owner must update the Windows user variable `AIR_CLAUDE_ACCOUNTS_IDE_PATH` if it is set.
- The configuration folder of each account moves with the data folder, and the account paths in `profiles.json` follow it (CHANGELOG, Unreleased).

## Non-Obvious Constraints

- Before any public release, the use of "CC" and "Claude Code" in the name must be confirmed with Anthropic (trademark), and "for Air" with the JetBrains Marketplace rules (AGENTS.md).
- Old specs and the old CHANGELOG entries keep the previous names on purpose, so do not "fix" them.
