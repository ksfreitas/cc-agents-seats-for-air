# Feature Specification: Per-account mascot color

**Feature Branch**: `main` (no feature branch, owner's choice)
**Input**: Owner request of 2026-12-19, with three screenshots: the Air agent picker ("Claude Code · Personal" / "Claude Code · Codebit"), the usage status bar widget, and a chat editor tab (mascot with Air's status dot). In short: let each Claude account pick the color of its mascot icon in the settings table, so the user can tell at a glance which account they are looking at.

## Context and Understanding

Every account the plugin registers in Air uses the same orange mascot (`src/main/resources/agentIcon/cc-agents-seats.svg`, fill `#D97757`). The catalog gives every account entry the same icon URL (`catalog/CatalogComposer.kt:133`), and the usage widget paints the same file (`usage/UsageBarsComponent.kt:137-140`). Air also shows that icon on each chat's editor tab. With two or more accounts, the picker, the chat tabs and the widget only differ by the text after "Claude Code ·", which the widget does not show at all and long chat tab titles hide. The user has to read the label, or cannot tell, to know which account a chat or a usage reading belongs to.

The settings page "Claude accounts" table (`settings/CcAgentsSeatsForAirConfigurable.kt`) already holds per-account settings (name, order, Terminal MCP), and stages every edit until OK or Apply (ADR-023). Accounts are stored in `~/.cc-agents-seats-for-air/profiles.json` (`shared/ProfileStore.kt`), which has no visual field today.

## Feature Description

Each account gets a mascot color, chosen in a new column of the accounts table. The mascot shown for that account, in the Air agent picker, on the editor tab of every chat of that account (and anywhere else Air shows that agent's icon) and in the usage widget while it shows that account, uses the chosen color. The colors come from a curated set that stays visible on both light and dark IDE themes and remains distinguishable for people with the common forms of color vision deficiency. The account name keeps appearing next to the icon wherever it does today, so color is an extra cue and never the only one.

## Requirements *(mandatory)*

### Proposed solution

- **US-001**: As a user with several Claude accounts, I pick a color for each account in Settings, so each account's mascot looks different.
- **US-002**: As a user opening the agent picker, I recognize the account by its mascot color before reading the label.
- **US-003**: As a user glancing at the status bar, I know which account the usage widget is showing from the mascot color.
- **US-006**: As a user with several chats open as editor tabs, I see from each tab's mascot color which account the chat runs on.
- **US-004**: As a user on a light or dark theme, or with color vision deficiency, I can still see and tell apart the mascot colors.
- **US-005**: As a user who upgrades the plugin, my accounts keep working and look as they did until I change a color.

### Functional Requirements

- **FR-001**: The accounts table MUST have a color column, showing each account's current color as a preview (the mascot or a swatch in that color) and letting the user change it.
- **FR-002**: The choice MUST be made from a fixed palette of named colors that includes an orange; there is no free color picker (D1). Design found that only six colors meet FR-003 and FR-004 together (architecture.md, Decision 1).
- **FR-003**: Every palette color MUST reach at least 3:1 contrast (WCAG 2.x non-text contrast) against the standard light and dark IDE editor and popup backgrounds, so a single color works on both themes.
- **FR-004**: The palette MUST be distinguishable under protanopia, deuteranopia and tritanopia simulation (for example, built on the Okabe-Ito set and checked with a simulator), and each color MUST have a name shown in the column (tooltip or label), so it is not identified by hue alone.
- **FR-005**: A color change MUST be staged like the other table edits: it takes effect only on OK or Apply, and Cancel discards it (ADR-023).
- **FR-006**: The color MUST be saved per account in `profiles.json`, with older files that lack it still loading. Unknown or invalid values MUST fall back to the default color.
- **FR-007**: The Air agent picker MUST show each account's mascot in its chosen color, still delivered only through the local catalog (AGENTS.md: no Air internals, no reflection).
- **FR-013**: The editor tab of every chat MUST show the mascot in the color of the chat's current account, including chats opened before the color change. When the user moves a chat to another account (switch-chat-account), its tab MUST show the new account's color immediately, with no reopen or restart; D4's fallback does not apply to this case (D6). Air's own overlays on the tab icon (for example the status dot) MUST keep working. This MUST also come only from the catalog icon, not from Air internals.
- **FR-008**: The usage widget MUST paint the mascot in the color of the account it is currently showing, and update when that account changes or its color is changed.
- **FR-009**: Every existing account MUST keep today's orange on upgrade. Each new account MUST get the first palette color no other account uses, or orange when all are taken (D2).
- **FR-010**: Two accounts MAY share a color, with no warning (D3).
- **FR-011**: After Apply, the new color SHOULD reach the picker, the chat tabs and the widget right away. If Air only refreshes catalog icons later, the change MAY wait until the picker is reopened or the IDE restarts, and the settings page MUST then say so (D4). The usage widget is the plugin's own and MUST update right away.
- **FR-012**: All new user-visible text (column header, color names, tooltips) MUST be in both plugin bundles.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: With two accounts set to different colors, the agent picker, the editor tabs of their chats and the usage widget show two different mascot colors, without the user reading any label.
- **SC-002**: An automated check confirms every palette color meets 3:1 contrast against the light and dark reference backgrounds.
- **SC-003**: An automated check confirms every pair of palette colors stays distinct under protanopia, deuteranopia and tritanopia simulation (a minimum color difference set in design).
- **SC-004**: A `profiles.json` written by version 0.1.42 loads without error or data loss, and its accounts show the expected default color.
- **SC-005**: Changing a color and pressing Cancel leaves `profiles.json` and every icon unchanged.

## Clarification Needed

None open. Owner decisions of 2026-12-19 (D1-D4 were offered with a recommended option and accepted as recommended):

- **D1 – Palette, not a free picker.** A fixed palette of about 8 named colors, including today's orange, so contrast and color-blind distinction can be checked by tests.
- **D2 – Default colors.** Existing accounts keep orange on upgrade; each new account gets the first unused palette color.
- **D3 – Repeated colors.** Allowed, with no warning.
- **D4 – Refresh timing.** Aim for an update right after Apply (for example a color-specific icon URL, since Air may cache by URL, see ADR-002). If Air only refreshes later, accept "after reopening the picker or restarting the IDE" and say so on the settings page.
- **D5 – Chat tab icon.** Added by the owner: the chat editor tab icon must also use the account's color (FR-013).
- **D6 – Account switch.** Added by the owner: switching a chat's account must update its tab icon at once (FR-013).

## Notes

- The mascot SVG is a single path with one fill color (`#D97757`), so a recolored copy per account is straightforward; today's orange already falls in the luminance band that works on both themes.
- Two code constants point at the same SVG (`catalog/AgentAssets.kt:8`, `usage/UsageBarsComponent.kt:137`); the design should give both one source of the recolored icon.
- The local catalog server only serves one shared icon path today (`catalog/LocalCatalogServer.kt:107-125`); per-account icons will need per-color or per-account paths, and `LocalCatalogServerTest.agentAssetsIconIsAWellFormedSvg` should cover every variant.
- The chat tab icon is drawn by Air, most likely from the same catalog icon of the chat's agent, with Air's status dot on top. The design must confirm this, and confirm when Air re-reads it for tabs that are already open, without touching Air internals (AGENTS.md). If Air cannot recolor open tabs, D4's fallback applies to them too.
- The settings page has no automated UI test; `docs/manual-test.md` "Settings screen" checklist needs new steps for the color column, and `README.md` should mention the option.
- Out of scope: per-account plugin icon (`META-INF/pluginIcon*.svg`), custom shapes or emoji, and coloring anything other than the mascot.
