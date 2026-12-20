# ADR-024: Each account has a mascot color, chosen from a fixed palette

**Status:** Accepted
**Date:** 2026-12-19
**Feature:** profile-icon-color
**Spec:** [Archived spec](../../specs/archived/profile-icon-color/spec.md)

## Context

Every account the plugin registers in Air shows the same orange mascot, and so do the chat editor tabs and the usage widget. With two or more accounts, the agent picker, the chat tabs and the widget differ only by the text after "Claude Code ·". The widget does not show that text at all, and long chat tab titles hide it, so the user cannot tell at a glance which account a chat or a usage reading belongs to.

The mascot is one SVG with one fill, `#D97757`. Air caches agent icons by agent id and version, and a new URL with the same version is not downloaded again, so a new color needs a new catalog version. A chat tab cannot get its color from the catalog after an account switch, because the chat keeps its Air agent and session while its account changes ([ADR-007](007-switch-chat-account.md)).

## Decision

- **A fixed palette, stored by key.** `MascotColor` (in `shared`) has six named colors, in this order, which is also the order of automatic assignment: `orange` `#D4704F`, `blue` `#2F80ED`, `green` `#2B8C1A`, `purple` `#B852A8`, `rose` `#D63E6E`, `gray` `#8C8C8C`. There is no free color picker. Measured contrast runs from 3.14 to 4.40 against `#FFFFFF`, `#F7F8FA`, `#1E1F22` and `#2B2D30`, and the smallest CIEDE2000 distance between two colors is 8.6, under normal vision and under protanopia, deuteranopia and tritanopia (Machado 2009, severity 1.0). `MascotColorTest` checks both against the thresholds of 3:1 and 8.0. Orange moved from `#D97757` to `#D4704F`, because `#D97757` has 2.94:1 on `#F7F8FA`. The file stores the key, not the hex, so a hex can be tuned later without migrating files.
- **`iconColor` in `profiles.json`.** Each profile stores its key as `"iconColor"`. A missing, null, non-string or unknown value reads as `orange`, and the file is not rewritten just to add the field. `ProfileStore.add` gives a new account the first key that no other account uses, or `orange` when all six are taken. Two accounts may share a color, with no warning.
- **Picker through the catalog.** An orange account keeps the plugin version and `icon.svg`, so its catalog entry does not change. Any other color gets the version `<pluginVersion>+<key>` and the icon `icon-<key>.svg`, served by the local catalog server ([ADR-014](014-air-catalog-connector.md)). Air compares versions without everything from the first `+`, so the suffix is not an update (checked by static analysis of Air's jars, 2026-12-19).
- **Chat tab through a `FileIconPatcher`.** `ChatTabIconPatcher` recolors Air's own tab icon, so Air's overlays, such as the activity dot, keep working. It draws the icon with its own `RecoloredIcon`, and a filter maps the palette colors and `#D97757`, within a small tolerance, to the account's color and keeps the alpha. The color comes from an in-memory `AccountColorIndex`, which `ChatTabIconRefresher` keeps current: every 500 ms it checks the stamps of `profiles.json` and `session-accounts.json` on a pooled thread, reloads the index when one of them changed, and calls `updateFilePresentation` on the open plugin chats whose color changed. An account switch is meant to repaint the tab within about a second, with no reopen.
- **Usage widget.** The widget logo uses the same recolor filter, through `MascotIcons`, so it shows the color of the account the widget displays. The duplicated icon constant becomes one `MascotIcons.RESOURCE`.
- **Settings.** The color is a column of the accounts table, staged like the Terminal MCP column ([ADR-023](023-settings-changes-only-on-ok-apply.md)): it is saved only with OK or Apply, and Cancel discards it. Its tooltip says that the agent picker may update only after it is reopened.
- **Air contact.** The tab code reaches Air only through `AirPromptInput.kt`: the read-only `chatTabOf`, and `withCatalogSessionId` for tabs born in the new-chat screen. The AGENTS.md exception for that function now also covers the tab icon patcher and the refresher (owner request, 2026-12-19).
- Update 2026-12-20: when the user picks another account in the new-chat composer, Air updates the tab's launch profile, so the tab's agent id changes without any change in the watched files. The refresher therefore also checks, every 500 ms on the EDT and with getters only, the agent id and session id of the open plugin chats and starts a refresh round when one changes. The color kept per tab is tied to the agent id it was computed for, so a stale color is never shown for another agent.

## Alternatives Considered

- **Eight colors, the number the spec first gave.** Passed over: the seventh and eighth colors bring the smallest distance below 8 (gray and rose under deuteranopia, blue and purple under protanopia). Six colors pass both rules.
- **Okabe-Ito as it is.** Passed over: its yellow, sky blue and orange fail 3:1 on the light backgrounds.
- **A new agent id per color.** Passed over: it breaks every saved chat row (ADR-014).
- **Color only in the URL or a query string.** Passed over: Air's cache keys on the version, so the URL change is ignored.
- **A `FileIconProvider` ordered first.** Passed over: it would drop Air's activity dot and fight Air's own provider.
- **The catalog icon alone for tabs.** Passed over: it cannot show a switched chat's account, and its update waits for Air's refresh.
- **A `WatchService` on the data folder.** Passed over: it is a new mechanism that is unreliable on some filesystems, and the repo polls file stamps on purpose.
- **A color dialog behind a toolbar action.** Passed over: it costs one more click, and the color is not visible in the table.

## Consequences

- Each color change adds a folder to Air's icon cache, a few hundred bytes each. Air never prunes it, for any agent.
- The picker may show a new color only after it is reopened or the IDE restarts, and the settings page says so. The widget updates at once. The tabs are meant to update at once too, but that is not yet seen in a running Air.
- Existing accounts keep the `orange` key, but the mascot is slightly darker (`#D4704F`). An all-orange account list gives the same catalog bytes and file names as before, so Air sees no catalog change.
- Six colors instead of about eight is a deviation from the spec's FR-002, recorded here.
- The Air behaviors above come from static analysis of Air's jars. The checks in a running Air (T019, T024, T030 and T038 in the feature's plan) are still manual.

## Non-Obvious Constraints

- Air ignores a `+` suffix when it compares versions, but its icon cache folder keeps only the letters and digits. So `0.1.42+blue` is not an update, yet it gets its own folder and its own download.
- Air's tab icon comes from its own `FileIconProvider` (`AgentThreadViewFileIconProvider`, ordered first), so the patcher runs on top of it. That `updateFilePresentation` repaints Air's tab on its own is not yet seen in a running Air.
- `IconUtil.filterIcon` is scheduled for removal, and `IconLoader.filterIcon` takes an `@ApiStatus.Internal` supplier, which AGENTS.md forbids. That is why the plugin draws its own `RecoloredIcon`.
- The patcher reads memory only. File reads happen on the refresher's pooled thread, never on the EDT.
- The orange catalog entry keeps its version and file name, but `icon.svg` itself now serves `#D4704F`.
</content>
