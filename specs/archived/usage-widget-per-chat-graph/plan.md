# Plan: Usage widget as a per-chat bar graph

Specs: [spec.md](spec.md), [architecture.md](architecture.md). Branch: `usage-widget-per-chat-graph`.

## Phase 1: Building blocks (independent, parallel)

- [x] **T1** `shared`: add `SessionAccountLookup` (`accountOf(sessionId): String?`, read-only, never throws on file content) and `SessionAccountLookupTest` (JUnit 5): entry found, missing entry, missing file, corrupt file, malformed entry. (US-002)
- [x] **T2** `AirPromptInput.kt`: add `internal data class AirChatTab(val sessionId: String?, val agentId: String?)` and `fun chatTabOf(file: VirtualFile?): AirChatTab?`. Null for null or non-chat files. Session id through the existing `getAgentSessionId().getValue()`. Agent id through the public no-argument method named `getAgentId*` returning String. Never throws; one warning when both ids are unreadable on a chat tab. No new Air class name. (US-002)
- [x] **T3** `usage`: `UsageText` (tooltip for one account, `internal` `usedAt` and `hasReset`, drop `widgetText`), adapt `UsageTextTest`, bundle keys in both languages (widget name, remove two keys, add `usage.tooltip.none`). (US-002, US-004)
- [x] **T4** `usage`: new `UsageBars` and `ChatAccountResolver` with `UsageBarsTest` and `ChatAccountResolverTest`. (US-001, US-002)
- [x] **T5** `usage`: new `UsageBarsComponent`, and `UsageStatusBarWidget` rewritten as the custom widget with the selection flow of Decision 6. (US-001, US-003)

## Phase 2: Verify (orchestrator)

- [x] **T6** Build and run the tests of `shared`, `bridge` and the plugin; fix compile errors between the pieces; review the diff.
- [x] **T7** Grep: the old widget name is gone from the bundles; every `usage.*` key exists in both bundles; `ArchitectureRulesTest` passes.

## Phase 3: Review and close (orchestrator, with the skills the owner named)

- [x] **T8** `/ks-codereview`, then fix the findings.
- [ ] **T9** `/codeadvisor-dev:finalize` (ADR, `docs/architecture.md`, `docs/manual-test.md`, archive the spec).
- [ ] **T10** `/codeadvisor-dev:fix-idea-diagnostics`, then `/codeadvisor-git:commit`.
