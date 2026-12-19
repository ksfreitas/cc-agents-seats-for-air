# ADR-021: The usage widget is a bar graph that follows the selected chat

**Status:** Accepted
**Date:** 2026-12-18
**Feature:** usage-widget-per-chat-graph
**Spec:** [Archived spec](../../specs/archived/usage-widget-per-chat-graph/spec.md)

## Context

The status bar widget was a line of text (`Claude 5h 75% left · week 65% left`) that showed the account with the newest usage file, whatever chat was on screen, and a tooltip with every account. With several accounts, a user looking at one account's chat could read another account's numbers. Air's own meter for its native agent is an icon and two thin bars, and the owner asked for the same look, one account per chat, and a new menu name.

The plugin does not see Air's ACP traffic (only files cross from the bridge to the plugin), it does not observe which chat Air shows, and the account of a chat lives in the bridge (`session-accounts.json` after a switch, otherwise the agent's `--profile`).

## Decision

- **Look.** `UsageStatusBarWidget` is a `CustomStatusBarWidget`. `UsageBarsComponent` paints the agent icon (`agentIcon/cc-agents-seats.svg`, scaled to 16 px) and two bars: 5-hour window on top, weekly below, filled by percent used. Orange when the window status is `allowed_warning`, red when `rejected` (a rejected window with unknown utilization is drawn full), as long as the window has not reset. A window past its reset time counts as 0. The old `⚠` text prefix is gone.
- **Selected chat.** The widget listens to `FileEditorManagerListener.FILE_EDITOR_MANAGER` on its project and re-reads `FileEditorManager.selectedEditor?.file` on the EDT at every selection change and every 20 seconds. Both are public platform API. It also checks every 500 ms the last-modified time and size of session-accounts.json, profiles.json and the usage files (no content is read) and refreshes when one changed, so an account switch or new usage shows within about half a second (0.1.38).
- **Identity of the tab.** `AirPromptInput.chatTabOf(file)` returns `AirChatTab(sessionId, agentId)` for Air's chat tab class and null for any other file (see Update 2026-12-19). It uses only public members: `getAgentSessionId().getValue()` (as the prompt fill does) and the public no-argument String getter named `getAgentId` or `getAgentId-<suffix>` (Kotlin mangles the value-class getter, and the suffix depends on the Air build). No new Air class name was added for the tab; the session catalog class `SessionDiscoveryState` came later (see Update 2026-12-19). AGENTS.md records this as an extension of the ADR-017 exception, with no Settings option (owner decision of 2026-12-18). A tab that Air restored after an IDE restart is not resolved yet: its session id and its agent getter return null until the session loads. The agent id is then read from the second segment of the tab's `getPath()` (`4/<agentId>/<hash or single>/<tabKey>`), the id Air stores in the tab URL (seen as `acp.dynamic.<hex>` for a restored chat, see the next bullet). Added in 0.1.35.
- **Account of the chat.** `ChatUsageResolver` (pure) decides: (1) the `pending` account of the session's entry in `session-accounts.json`, when it names a known profile (scheduled in the chat's Account selector and not applied yet); else the entry's `account`, when it names a known profile (`SessionAccountLookup` in `shared`, read-only, mirrors the bridge's rule for a valid entry); (2) else the profile of the tab's agent id, through a map built with `CatalogComposer.agentId` over `profiles.json` in order (collision suffixes match the catalog); the id is searched for the `cc-agents-seats-` prefix, so a registry prefix does not matter (see Update 2026-12-19). Air may also name the agent `acp.dynamic.<hex>`, the UTF-8 of the real id in hex (seen in Air's `agent.xml` and in the tab path of a restored chat); that form is decoded first. Added in 0.1.36. A tab of another agent hides the widget silently. A plugin tab that matches no account hides it with one warning in the log per agent id (the warning names the id). The `pending` step was added in 0.1.37, together with the bridge keeping the scheduled account across restarts.
- **Threads.** Selection is read on the EDT. File reads run on a pooled thread. A sequence number, taken on the EDT per request, drops results of superseded requests. A failed refresh hides the widget and is logged once until a refresh succeeds, so the previous chat's figures never stay on screen.
- **Tooltip.** One account: name, window lines with status, cost of the last session, update time, footer. "No usage reported yet" when the account has no usage file.
- **Name.** The menu entry is "Claude Seat Usage" ("Uso do Assento do Claude" in pt-BR).

## Alternatives Considered

- **Air's own selection service** (`AgentThreadViewTabSelectionService`, a StateFlow): Air-internal, needs coroutine glue and names more Air classes. Rejected.
- **`StatusBarWidgetsManager` to add and remove the widget** instead of hiding the component: not clearly public API. Rejected.
- **Moving `SessionAccounts` from the bridge to `shared`:** larger refactor; a small read-only lookup that mirrors its validity rule was enough.
- **Falling back to the newest account when the chat is unknown:** shows another account's figures, which is the problem this change removes. Rejected.

## Consequences

- The widget is per project window and hidden when the selected tab is not a chat of this plugin.
- An account chosen in the chat's selector shows within about half a second, before the switch is applied at the next prompt.
- The plugin now depends on public members of Air's tab class (`getAgentSessionId`, `getAgentId*`, `getLocalSessionIdentity`) and on the public members of Air's session catalog (`SessionDiscoveryState`: `getInstance`, `getSessions`, `allSessions`, and the entries' `getLocalSessionIdentity` / `getAgentSessionId`) (see Update 2026-12-19). When Air changes the tab's members, the widget hides and one warning is logged; nothing else is affected.
- Until Air resolves a restored tab, its session id is unknown, so a chat that was moved to another account shows its origin account; the widget corrects itself at the next refresh once Air has loaded the chat.
- Update 2026-12-19: a tab born in Air's new-chat screen has no `getAgentSessionId()` until Air re-resolves it (in Air 263.9005.84 the field is written only in `updateFromSnapshot`, which is called on tab restore and resolution), so the widget kept the opening agent's account after the chat's Account was switched. The earlier assumption that the agent id alone identifies the account of a new-chat tab holds only until the first Account switch. When the tab has no session id, `AirPromptInput.withCatalogSessionId` reads it from Air's session catalog (`SessionDiscoveryState`, module `intellij.air.frontend.session.catalog.api`), matching the `SessionSummary` by the tab's local session identity. It uses public members only, is read-only, has no `setAccessible` and no `suspend` call, and logs one warning on failure; the tab's own id still wins. The owner delegated this decision to the assistant on 2026-12-19, which widens the 2026-12-18 exception. That the catalog fills the id early is still to be confirmed in runIde; if it does not, the fallback changes nothing. Plan and evidence: [archived plan](../../specs/archived/usage-widget-stuck-on-opening-account/plan.md). Since 2026-12-19 (issue #2), the prompt suggestion fill in `AirPromptInput.fill` also reads the same catalog for a tab without a session id, so a change in the catalog's members also stops the suggestion for those chats, with one warning; for that case this supersedes "nothing else is affected" above, so the change is not widget-only.

## Non-Obvious Constraints

- The stored agent id has the form `acp.registry.cc-agents-seats-<slug>` (seen in Air's `air-acp-capabilities.xml`), and the resolver searches for the `cc-agents-seats-` prefix; whether a chat in the `air.chat` tool window counts as a selected editor is still unverified. Manual test A30 is the end-to-end check.
- `ProfileService.load()` may write `profiles.json` when the default profile is missing; the widget calls it from its pooled thread every 20 seconds.
- Air uses at least three forms for the same agent: the bare catalog id, `acp.registry.<id>` and `acp.dynamic.<hex of acp.registry.<id>>`. The resolver accepts all three.
