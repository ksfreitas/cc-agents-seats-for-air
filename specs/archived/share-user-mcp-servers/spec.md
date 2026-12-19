# Feature Specification: Share the terminal's user-scope MCP servers with each account

**Feature Branch**: `share-user-mcp-servers`
**Input**: GitHub issue #1 ("IDE's MCP tools 'not connected'") and the owner's reply on it, plus the owner's request on 2026-12-18: make this a per-account switch, shown as a new checkbox column in the Settings "Claude accounts" table, on by default.

## Context and Understanding

Each account runs `claude` with its own `CLAUDE_CONFIG_DIR` (ADR-004). Since ADR-011 this includes the default account, which now has its own folder (`profiles/default/claude`). When `CLAUDE_CONFIG_DIR` is set, `claude` no longer reads the user-scope MCP servers stored in `~/.claude.json`, the file the terminal uses. So a server added in the terminal with `claude mcp add` (for example a `rider` server) does not exist for any account. The owner confirmed this with `claude mcp get <server>`: found as "User config" without the variable, "No MCP server named …" with an account's folder.

The reporter of issue #1 has skills written for the terminal tool names (`mcp__rider__…`). Through this plugin those names are missing. The agent only reaches the IDE tools through Air's own server (`mcp__jetbrains_air_ide__*`), sometimes only through its `execute_tool` router, so the skills don't match without a nudge. `claude-agent-acp` keeps the original names because it runs against the plain `~/.claude` setup.

The plugin already shares other parts of the terminal setup with every account: `~/.claude/settings.json` by `--settings`, and the skills, agents, commands and plugins folders by link (ADR-001, ADR-011). MCP servers are the missing piece. README.md:43 and ADR-011 record their loss as a known consequence, without a remedy.

In the owner's reply on the issue, the remedy is to hand the path of `~/.claude.json` to `claude` with `--mcp-config`. The plugin and the bridge never open, copy or log that file. This request turns the switch into a per-account choice, on by default, shown directly in the accounts table.

## Feature Description

In Settings, the "Claude accounts" table gets a fourth column holding a checkbox for each account, the default account included. When it is checked, that account's chats can use the MCP servers the user configured for the terminal (user scope, `~/.claude.json`), under their original names. The skills, prompts and habits written for the terminal then work in Air without changes. When it is unchecked, the account sees only its own servers and the ones Air sends, as today.

A per-account choice lets the user keep the terminal's servers away from an account, for example a work account that must not get personal servers, or the reverse.

Known limits, which the user-facing text should state:

- Only user-scope servers are shared. Local-scope servers (`projects[<path>].mcpServers` inside `~/.claude.json`) are not. Project servers in the repository's `.mcp.json` are unaffected, because `claude` reads them on its own.
- An MCP server that signs in with OAuth keeps its tokens per config folder. Each account has to sign in to such a server once, in its own session. The plugin cannot and must not copy those tokens.
- The plugin does not read the file, so it cannot list, count or check the servers it shares.

## Requirements *(mandatory)*

### Proposed solution

- **US-001**: As a user who added MCP servers in the terminal, I want my accounts to see them in Air under the same names, so that my skills and prompts work without changes.
- **US-002**: As a user with several accounts, I want to turn this off for a specific account, so that the terminal's servers don't reach an account where I don't want them.
- **US-003**: As a user opening Settings, I want to see at a glance, in the accounts table, which accounts get the terminal's servers.
- **US-004**: As a user without a `~/.claude.json`, or with no user-scope servers in it, I want everything to keep working as before, with no error.

### Functional Requirements

- **FR-001**: The Settings "Claude accounts" table MUST show a fourth column with an editable checkbox per account, the default account included. The header MUST read "Terminal MCP" (pt-BR "MCP do terminal"), and a tooltip on the header MUST explain where the servers come from (`~/.claude.json`, user scope) and the limits in FR-010 (decision D2).
- **FR-002**: The checkbox MUST be on for new accounts and for accounts that already exist when the user upgrades: a missing value means on (decision D1).
- **FR-003**: The choice MUST be stored per account in `profiles.json` and survive IDE restarts and plugin upgrades. Older files without the field MUST load without error and get the decided default.
- **FR-004**: When an account's checkbox is on and the user's `~/.claude.json` exists, each `claude` chat process of that account MUST receive that file's servers in addition to the account's own servers, Air's servers and the plugin's permission server. The terminal's server names MUST be kept.
- **FR-005**: When the checkbox is off, or the file does not exist, the account MUST behave exactly as today.
- **FR-006**: The plugin and the bridge MUST NOT open, read, copy, parse, log or transmit `~/.claude.json`. They only pass its path to `claude` (AGENTS.md hard rules; the file may contain an API key and server secrets).
- **FR-007**: The checkbox MUST NOT stop a chat from working, even when `~/.claude.json` is missing, unreadable, malformed or has no `mcpServers` key. In those cases the chat MUST run without the terminal's servers. The fallback is silent in the chat and leaves one line in the bridge log, because the common case (no `mcpServers` key: the user never added a server in the terminal) is not an error, and the plugin cannot tell the cases apart without reading the file (FR-006). (Refined in /design after the feasibility check.)
- **FR-008**: A change to the checkbox MUST reach new chats and, for chats that are already open, the next start of their `claude` process (account switch, setting change, bridge restart). The plugin MUST NOT restart open chats to apply it (decision D4).
- **FR-009**: The checkbox MUST be saved on Apply, like the other checkboxes on the page: toggling it marks the page modified, and Reset/Cancel discard it (decision D3).
- **FR-010**: The user-facing text (the header tooltip of FR-001) MUST state the limits: user scope only, and per-account OAuth sign-in for servers that need it. It MUST be in both bundles (`CcAgentsSeatsForAirBundle.properties` and `_pt_BR`).
- **FR-011**: The command-menu probe (`CommandProbe`) MUST stay as it is unless the design shows that MCP-provided prompts must appear in the `/` menu. [Open for /design]
- **FR-013**: The "Give the agent the IDE's MCP tools" option MUST be removed from Settings and from the code that only serves it (D6). Older `profiles.json` files with `useIdeMcp` MUST still load.
- **FR-012**: README.md:43 and the related ADR text MUST be updated, because they currently say the terminal's MCP servers don't reach any account.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: With a user-scope server `X` added in the terminal and the checkbox on, a new chat on any account lists `X` among its MCP servers, and its tools are called `mcp__X__…`.
- **SC-002**: With the checkbox off for an account, a new chat on that account does not list `X`, and other accounts are unaffected.
- **SC-003**: With `~/.claude.json` absent, chats start and work on every account whatever the checkbox says.
- **SC-004**: A search of the code and the bridge logs shows no read, copy or log of `~/.claude.json` content. Only its path appears.
- **SC-005**: The choice for each account is still there after an IDE restart. A `profiles.json` written by version 0.1.40 loads without error and shows the decided default.
- **SC-006**: Issue #1's scenario works: a skill that calls `mcp__rider__…` succeeds through an account without any nudge, provided the `rider` server is user-scope in the terminal.

## Clarification Needed

None. All questions are settled; see Decisions.

## Decisions

Recorded on 2026-12-18 with the owner.

- **D1 (Q1)**: On by default for every account, existing ones included.
- **D2 (Q2)**: Column header "Terminal MCP" / "MCP do terminal", with an explanatory tooltip on the header.
- **D3 (Q3)**: Saved on Apply.
- **D4 (Q4)**: New chats, plus open chats at the next start of their `claude` process. No forced restart.
- **D6 (Q6)**: The owner learned the option has no effect and did not object to the recommendation, so it applies: remove the "Give the agent the IDE's MCP tools" option in this feature (checkbox, bundle keys, `ProfileStore`/`ProfilesConfig` field and setter, README.md and docs/api.md text). A `profiles.json` that still has `useIdeMcp` MUST load without error; the stale key may be left in the file.
- **D5 (Q5)**: When the same server name is defined in two places, `claude`'s own precedence decides. The rule is documented after the feasibility check; the plugin does not detect conflicts, because it does not read the file.

## Notes

- **Feasibility check (done in /design, 2026-12-18).** Results are in architecture.md. In short: a file shaped like `~/.claude.json` loads, and only its top-level `mcpServers` are used. Several paths after one `--mcp-config` all load, and the last one wins on a name clash. `--mcp-config` beats the account's own user scope. A missing or malformed file, or one with no `mcpServers` key, makes `claude` refuse to start (exit 1), hence the fallback in FR-007.
- **Do not use `--strict-mcp-config`.** It would drop the account's own servers and the repository's `.mcp.json`.
- **Location of "the terminal's" file.** It is `<user home>/.claude.json`. The bridge already strips any inherited `CLAUDE_CONFIG_DIR` (`ClaudeLocator.environmentFor`), so a user who sets that variable globally in the terminal is an edge case. Decide in /design whether to follow it or document the limitation.
- **Duplicate IDE tools.** If the terminal's `~/.claude.json` has an IDE server (for example `rider`) and Air also sends its own (`jetbrains_air_ide`), the agent sees both sets. That is what issue #1 asks for, but it costs context tokens. Mention it in the tooltip or the README.
- **The existing IDE MCP option has no effect (verified 2026-12-18).** `useIdeMcp` ("Give the agent the IDE's MCP tools") is still shown and saved in `profiles.json`, but it is read only by the Settings page. Its only consumer was the `use_idea_mcp` field of the `acp.json` entries (`AcpJsonSync.kt:31`). Since the move to the local catalog, production calls `AcpJsonSync.sync(emptyList())` (`CcAgentsSeatsForAirEnvironment.kt:79`), and neither the catalog entry (`CatalogComposer.agentEntry`) nor the bridge carries the flag. The IDE tools still reach the agent: Air sends its own `jetbrains_air_ide` server in `session/new`, and the bridge forwards it (this discovery session, running on an account through the plugin, has the `mcp__jetbrains_air_ide__*` tools). Unchecking the option therefore removes nothing. README.md:171 and docs/api.md:24 still describe it as if it worked. Removed by D6.
- **Table today.** The table (`CcAgentsSeatsForAirConfigurable.kt:75-88`) has three read-only `ColumnInfo<Row, String>` columns and no editable cells anywhere in the plugin. The new column is the first in-table editor. Rows are replaced asynchronously when the sign-in status check returns (`:546-568`), so the edited value must not be lost when a row is replaced.
- **Precedent.** `plugin-skills-missing-on-non-default-profiles` and ADR-001/011 share the terminal setup by reference (a flag or a link) and never by copying. This feature follows that pattern.
- **Issue #1 follow-up.** The owner promised the reporter an update on the issue after the implementation.
