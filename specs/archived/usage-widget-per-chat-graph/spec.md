# Feature Specification: Usage widget as a per-chat bar graph

**Feature Branch**: `usage-widget-per-chat-graph`
**Input**: Four screenshots plus notes from the owner, 2026-12-18 (Air prompt attachments `AIR_Screenshot_2026-12-18_16-32-42.png`, `..._16-33-16.png`, `..._16-33-43.png`, `..._16-34-57.png`). In short: show the status bar usage text as two small bars like Air's own meter, with the plugin logo; show only the usage of the account of the chat on screen, and hide the widget when no chat is shown; rename the widget in the status bar menu.

## Context and Understanding

Today the plugin adds a status bar widget ("Claude plan usage (CC Agents Seats for Air)") that prints a line of text, `Claude 5h 75% left · week 65% left`. Three things are off:

1. **Text, not a graph.** Air's own meter for its native agent is a small icon followed by two thin horizontal bars (5-hour window on top, weekly window below). The plugin's text looks out of place next to it.
2. **Wrong account.** The widget shows the account with the most recently updated usage file (`UsageStatusBarWidget.refresh`), whatever chat is on screen. The tooltip lists every account (Codebit Extra, Codebit, Personal). With several seats a user looking at a Personal chat can read Codebit numbers.
3. **Name.** The entry in the status bar widget menu reads "Claude plan usage (CC Agents Seats for Air)"; the owner wants "Claude Seat Usage", without the parenthesis.

Reading the first two screenshots together, the bars fill with the percentage **used** (75% left in 5h and 65% left in the week give bars about 25% and 35% full), so the data already available (utilization per window) is enough.

What the code already offers (verified in the repo):
- Usage is stored per account in `~/.cc-agents-seats-for-air/usage/<profileId>.json`, written by the bridge (`UsageStore`), refreshed by the plugin every 20 seconds. Fields: per-window utilization, reset time, status, and the cost of the account's last session. No chat id.
- The chat-to-account mapping lives only in the bridge: an agent is one account (`--profile`), and a chat switched to another account is recorded in `~/.cc-agents-seats-for-air/session-accounts.json`. The plugin never reads that file.
- The plugin does not observe which chat Air shows. The only plugin code that touches Air's tabs is `air/AirPromptInput.kt`: by reflection on public members of Air's chat tab class it finds the tab whose ACP session id equals a given id. It does not know which tab is selected. Air tabs are open files in the platform's `FileEditorManager`, so the standard selection events may expose the selected tab, but this has not been verified in the platform or Air jars.
- The plugin icon files (`META-INF/pluginIcon.svg`, `agentIcon/cc-agents-seats.svg`) exist; none is used by Kotlin code except the agent icon.

## Feature Description

Replace the text widget with a compact graph in the status bar, in the style of Air's own usage meter: the plugin logo on the left, then two thin horizontal bars, the top one for the 5-hour window and the bottom one for the weekly window, each filled in proportion to the percentage used. The widget follows the chat on screen: it shows the usage of the account that chat is using, updates at once when the user moves to another chat, and disappears when no chat is on screen. The tooltip shows only that account (name, 5-hour and weekly lines with reset time, status warning, last session cost, update time). The entry in the status bar widget menu is renamed "Claude Seat Usage".

## Requirements *(mandatory)*

### Proposed solution

- **US-001**: As a user with several Claude accounts in Air, I see my usage as two small bars next to the plugin logo, like the meter Air shows for its own agent, so I can read it at a glance.
- **US-002**: As a user, the bars and the tooltip describe the account of the chat I am looking at, not another account, so I know how much of that seat is left.
- **US-003**: As a user, when I click another chat the bars change right away; when no chat is on screen (Agents page, empty tool window, no Air tab selected) the widget is not shown.
- **US-004**: As a user, the widget appears in the status bar widget menu as "Claude Seat Usage".

### Functional Requirements

- **FR-001**: System MUST draw the widget as the plugin logo followed by two horizontal bars: top = 5-hour window, bottom = weekly window. Each bar is filled by the percentage used, from the utilization already reported by claude.
- **FR-002**: System MUST apply the existing reset rule to the bars: a window whose reset time has passed counts as 0% used.
- **FR-003**: System MUST show a missing value (no window reported yet for that account) as an empty bar with no fill, and MUST NOT show a number.
- **FR-004**: System MUST show the warning states on the bars: the 5-hour bar is red while that window is rejected and has not reset (limit reached), and orange while its status is "close to the limit"; the weekly bar follows the same rule for its own window. The tooltip keeps the status line. The "⚠ " text prefix goes away with the text.
- **FR-005**: System MUST use, as the widget logo, the icon that appears in the chats (the plugin's agent icon, `agentIcon/cc-agents-seats.svg`). It MUST NOT use Anthropic's or JetBrains' logos, nor Air's own meter icon (the asterisk in the screenshot looks like Anthropic's mark). [Design to confirm: whether the chats show one icon or one per account, and use the same one.]
- **FR-006**: System MUST show the usage of one account only: the account the displayed chat is using. This is the chat's current account (after a switch in the chat's Account selector), not the account of the agent it was opened under.
- **FR-007**: System MUST update the widget immediately when the displayed chat changes, without waiting for the 20-second refresh. The usage read for the new account uses the cached files and MUST NOT block the EDT.
- **FR-008**: System MUST hide the widget unless the selected tab is a chat of one of this plugin's accounts. It is hidden on the Agents page, with no tab selected, and on a chat of another agent; it shows again when such a chat is selected.
- **FR-009**: System MUST show in the tooltip only the displayed chat's account, with the same content as today for one account: name, 5-hour and weekly lines (plus other window types when present), status warning, last session cost, update time. The footer line about where the figures come from stays.
- **FR-010**: System MUST keep refreshing the displayed account's usage periodically, so a reset time that passes while the chat stays on screen is applied, and a new value written by the bridge appears. The 20-second refresh stays.
- **FR-011**: System MUST rename the widget's display name (the entry in the status bar widget menu, key `usage.widget.name`) to "Claude Seat Usage" in English and "Uso do Assento do Claude" in pt-BR, with no parenthesis.
- **FR-012**: System MUST keep every user-visible string in both bundles (`CcAgentsSeatsForAirBundle.properties` and `_pt_BR`), remove the keys that stop being used (`usage.widget.text`, `usage.widget.empty` if unused) and add the new ones.
- **FR-013**: System MUST keep the click on the widget opening the account settings.
- **FR-014**: System MUST NOT break the architecture rules: no Air internal modules, no `setAccessible`, and any new Air class name confined to `air/AirPromptInput.kt` (or a new decision recorded by the owner, as ADR-017 did for the prompt input). Process and file IO stay off the EDT.
- **FR-015**: System MUST hide the widget, and log one warning, when the displayed chat cannot be identified (for example Air changed its classes). It MUST NOT fall back to another account's figures.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: With three accounts at different usage levels, the widget shows the bars of the displayed chat's account only; in no state does it show figures of another account.
- **SC-002**: After clicking another chat, the bars show that chat's account within 1 second, with no wait for a periodic refresh.
- **SC-003**: With no chat displayed, the widget is not visible in the status bar; it is back within 1 second of displaying a chat.
- **SC-004**: The bar fill matches the percentage used in the tooltip to within one pixel of the bar's length, for the 5-hour and weekly windows.
- **SC-005**: A chat switched to another account through the Account selector shows the new account's usage within 20 seconds of the switch being applied (the periodic refresh; the switch itself is applied at the next prompt). Decided in the code review of 2026-12-18.
- **SC-006**: The status bar widget menu shows "Claude Seat Usage" (pt-BR: "Uso do Assento do Claude"); the old name is not found anywhere in the bundles or `plugin.xml` text.
- **SC-007**: Unit tests cover the percentage-to-bar mapping (including reset, missing value and values outside 0-100), and the existing `UsageTextTest` still passes after adapting it to the new text functions.

## Clarification Needed

1. **How does the widget know the displayed chat's account?** The plugin does not see Air's ACP traffic, only files. A displayed chat gives a session id (through Air's tab class, already used by `AirPromptInput`); the account of a session id comes from `session-accounts.json` (bridge-only today) or, when the chat has no entry there, from the agent the chat was opened under. The second part (which agent the tab belongs to) is not used anywhere today: the tab class has methods such as `getAgentId` and `getProfile` whose meaning is not verified. This is the technical core of the feature and needs a short experiment in `design`. It also covers how to tell "a chat of one of this plugin's accounts" from a chat of another agent (FR-008).

## Decisions

Answered by the owner on 2026-12-18:

1. Bars are filled by percent **used**.
2. "No chat displayed" means the selected tab is not a chat of one of this plugin's accounts (FR-008).
3. If the chat cannot be identified, hide the widget and log a warning (FR-015).
4. Warning states: red bar when the limit is reached, orange when close, plus the tooltip line (FR-004).
5. Logo: the icon that appears in the conversations (FR-005).
6. pt-BR menu name: "Uso do Assento do Claude" (FR-011).
7. Multi-window IDEs (not answered, accepted as recommended): each window follows the chat of its own status bar.

## Notes

- Item 4 of the request says "remove the parenthesis" only for the menu name (`usage.widget.name`); the status bar text and tooltip do not carry the plugin name today.
- `docs/manual-test.md:285` expects the widget to show the new account's usage after an account switch. That holds only by luck today (newest file wins); this feature makes it a rule.
- `session-accounts.json` is read only by the bridge and `SessionAccounts` is `internal` to the bridge module. Reading it from the plugin would mean moving that class to `shared` (design decision, not a requirement).
- Reading the selected tab through the platform's `FileEditorManager` (selection events) is the likely route to "the chat on screen" and to "no chat", but it is an inference from the code: it must be confirmed against the installed Air build (263.9005.84).
- The repo has an untracked, unrelated file `specs/context-stale-after-compact.md`; it is not part of this feature.
- The memory-file measurement of headless usage (`quota-headless-metering-open-question`) is unrelated to this display change.
