# Architecture: Usage widget as a per-chat bar graph

**Feature**: usage-widget-per-chat-graph **Date**: 2026-12-18 **Branch**: `usage-widget-per-chat-graph` **Specs**: [spec.md](spec.md)

## Summary

The status bar usage widget becomes a small custom component: the plugin's agent icon and two thin bars (5-hour on top, weekly below), filled by percent used. It follows the Air chat tab that is selected in its own project window: the selected tab gives a session id and an agent id, those give one account, and the widget shows that account's usage only. With no chat of this plugin selected, the widget hides.

## Technical Context

**Language/Stack**: Kotlin, IntelliJ Platform (`CustomStatusBarWidget`, Swing painting). **Key Dependencies**: `FileEditorManager` and `FileEditorManagerListener` (public platform API), reflection on public members of Air's chat tab class (already allowed by ADR-017 in `AirPromptInput.kt`). **Storage**: existing `usage/<profileId>.json`, `session-accounts.json`, `profiles.json`; nothing new is written. **Testing**: JUnit 4 (plugin), JUnit 5 (`shared`). **Platform**: IntelliJ IDEA 2026.2+ with Air.

## Technical Decisions

### Decision 1: The selected chat comes from the platform's editor selection
**What**: The widget subscribes to `FileEditorManagerListener.FILE_EDITOR_MANAGER` on its project's message bus and, on every `selectionChanged` and on every periodic tick, reads `FileEditorManager.selectedEditor?.file` on the EDT. **Why**: Air's chat tab is a `VirtualFile` opened in the editor area (`AgentThreadViewFileEditorProvider`), so selection events are standard, public and not `@ApiStatus.Internal`. Verified in the installed jars (IDE 263.9005.84). **Alternatives**: Air's own `AgentThreadViewTabSelectionService.getSelectedThreadViewTab()` StateFlow (Air-internal, needs coroutine glue and names more Air classes; rejected). **Trade-offs**: a chat hosted in Air's `air.chat` tool window may not be in the editor manager. The 20-second tick re-reads the selection, so the widget self-corrects; if the tool-window chat is never a selected editor, the widget hides (safe failure, FR-015). Needs a runtime check in the manual test.

### Decision 2: Tab identity is read by reflection in `AirPromptInput.kt` only
**What**: New `AirPromptInput.chatTabOf(file): AirChatTab?` returns `AirChatTab(sessionId, agentId)` for a chat tab (class `AgentThreadViewVirtualFile`) and null for any other file (Agents page, diffs, other Air pages all have other classes). The session id uses the existing `getAgentSessionId().getValue()` path. The agent id is the String returned by the public no-argument method whose name starts with `getAgentId` (Kotlin mangles the name of the value-class getter with a build-dependent hash, so the exact name is not hardcoded). **Why**: no new Air class name is added, so `ArchitectureRulesTest` stays valid; no `setAccessible`. **Trade-offs**: the agent id can be the bare catalog id (`cc-agents-seats-<slug>`) or carry a registry prefix (not decidable from the jars). The resolver therefore searches the id for the `cc-agents-seats-` prefix and uses the text from there on. A new-chat composer tab is the same class with no session id; the agent id alone identifies the account then.

### Decision 3: Account of a chat = switched account, else the agent's account
**What**: `ChatAccountResolver.profileOf(tab, ...)`: (1) if the tab has a session id and `session-accounts.json` has an entry for it, its `account` wins (chat switched in the Account selector); (2) otherwise the normalized agent id is looked up in a map agent id → profile id; (3) otherwise null, which hides the widget and logs one warning. **Why**: it is exactly how the bridge decides which account a chat runs on. The agent id map is built with `CatalogComposer.agentId` over the profiles in `profiles.json` order, the same function and order that publish the agents, so collision suffixes (`-2`) match.

### Decision 4: Read `session-accounts.json` through a small read-only class in `shared`
**What**: `shared/SessionAccountLookup.accountOf(sessionId)`. **Why**: the bridge's `SessionAccounts` is `internal` to the bridge module; moving it is a larger refactor than this feature needs. **Alternatives**: move the whole class to `shared` (more churn, moves its tests too). **Trade-offs**: the entry's JSON shape is now parsed in two places; it is one line (`sessions.<id>.account`) and documented in `docs/api.md`.

### Decision 5: Custom component, hidden by visibility
**What**: `UsageStatusBarWidget` implements `CustomStatusBarWidget`; its component (`UsageBarsComponent`) paints the icon and the bars and carries the tooltip. A hidden state sets the component invisible. **Why**: `StatusBarWidget.TextPresentation` can only show text. `StatusBarWidgetsManager` (to add or remove the widget) is not clearly public API. **Trade-offs**: the component must be checked in a real IDE (manual test), since status bar layout cannot be run headless.

### Decision 6: Thread model and ordering
**What**: Selection is read on the EDT (cheap reflection, no IO). File reads (`profiles.json`, `session-accounts.json`, usage file) run on a pooled thread, and the result goes back with `invokeLater`. A monotonically increasing sequence number is taken on the EDT per request; a result is applied only if its number is still the latest, so a slow read never overwrites a newer chat. **Why**: spec FR-007 (immediate) and the "no IO on the EDT" rule.

### Decision 7: Bars show percent used; warning colors on the bar
**What**: fill = used/100, clamped; a window past its reset time counts as 0 (existing rule). Level colors: blue normal, orange for `allowed_warning`, red for `rejected`, per window. The tooltip shows only the chat's account, with the existing line format. **Why**: owner decisions 1 and 4.

### Decision 8: Logo is the agent icon
**What**: `/agentIcon/cc-agents-seats.svg`, loaded with `IconLoader` and scaled to 16 px. **Why**: owner decision 5 (the icon seen in the chats); it is the plugin's own artwork, not Anthropic's or JetBrains' mark.

## Architecture Overview

Before: one text widget, global, showing the newest-updated account. After: per project window, a component driven by (selected tab → account → usage snapshot).

### Component Structure

**New Files:**
- `shared/src/main/kotlin/.../shared/SessionAccountLookup.kt` - read-only `accountOf(sessionId)`.
- `shared/src/test/kotlin/.../shared/SessionAccountLookupTest.kt` - tests.
- `src/main/kotlin/.../usage/UsageBars.kt` - pure bar model (fraction and level per window).
- `src/main/kotlin/.../usage/ChatAccountResolver.kt` - pure: agent id map, agent id normalization, `profileOf`.
- `src/main/kotlin/.../usage/UsageBarsComponent.kt` - Swing component: icon, two bars, tooltip, click.
- `src/test/kotlin/.../usage/UsageBarsTest.kt`, `ChatAccountResolverTest.kt`.

**Modified Files:**
- `src/main/kotlin/.../air/AirPromptInput.kt` - `AirChatTab`, `chatTabOf`.
- `src/main/kotlin/.../usage/UsageText.kt` - tooltip for one account; `usedAt` and `hasReset` become `internal`; `widgetText` removed.
- `src/main/kotlin/.../usage/UsageStatusBarWidget.kt` - becomes the custom widget with the selection flow.
- `src/test/kotlin/.../usage/UsageTextTest.kt` - adapted.
- Bundles (`CcAgentsSeatsForAirBundle.properties` and `_pt_BR`) - new widget name, remove `usage.widget.text` and `usage.widget.empty`, add `usage.tooltip.none`.
- `docs/manual-test.md`, `docs/architecture.md`, a new ADR - in `finalize`.

### Data Flow

Selection change or tick → EDT: `FileEditorManager.selectedEditor?.file` → `AirPromptInput.chatTabOf` → `AirChatTab?` (null: hide) → pooled thread: `SessionAccountLookup.accountOf(sessionId)`, `ProfileStore.load` for the agent id map, `ChatAccountResolver.profileOf` → profile id (null: hide, one warning) → `UsageStore.load(profileId)` → `UsageBars.model` and `UsageText.tooltipHtml` → EDT: apply if latest.

## Implementation Approach

**US-001** (bars + logo): `UsageBars`, `UsageBarsComponent`, widget. Tests: `UsageBarsTest`.
**US-002** (chat's account): `AirPromptInput.chatTabOf`, `SessionAccountLookup`, `ChatAccountResolver`, `UsageText.tooltipHtml`. Tests: resolver and lookup tests, tooltip tests.
**US-003** (instant update, hide): listener, sequence guard, visibility. Tests: manual (cannot run the status bar headless).
**US-004** (rename): bundles; checked by grep.

## Integration Points

Air's chat tab class (reflection, public members), `FileEditorManager`, `ProfileStore`, `CatalogComposer.agentId`, `UsageStore`, the bridge's writes of `usage/` and `session-accounts.json`.

## Technical Constraints

No `@ApiStatus.Internal`, no `setAccessible`, Air class names only in `AirPromptInput.kt`, comments in English, strings in both bundles, no IO on the EDT, no `@Serializable`.

## Risks & Mitigations

| Risk | Impact | Mitigation |
|------|--------|-----------|
| Agent id of a catalog agent carries a registry prefix or differs from `cc-agents-seats-<slug>` | Widget hides on every chat | Search for the plugin prefix inside the id; log the raw id once at debug level; manual test confirms |
| Tool-window chat not in the editor manager | Widget hides for those chats | Tick re-read; documented limit; manual test |
| Hidden custom component still takes status bar space | Visual gap | Manual test; fallback is to use `StatusBarWidgetsManager` |
| Air renames the tab methods | Widget hides, one warning | Safe failure (FR-015), same policy as ADR-017 |

## Open Questions

None. Two items are verified only in a running IDE and sit in the manual test: the real `getAgentId` value, and the hidden widget leaving no gap.

## Next Steps

1. `/codeadvisor-dev:plan` (see [plan.md](plan.md)).
