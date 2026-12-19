# Bug: Claude Code's next-prompt suggestion does not show in Air (issue #2)

## Bug Description

- Report: GitHub issue #2, "Show Claude Code's next-prompt suggestions" doesn't work, on Claude Code 2.1.345 and Air 263.8311.230 on Windows. The owner saw it work on macOS.
- Expected: with the option on, after a reply the chat input holds Claude Code's suggestion, all selected.
- Actual: the input stays empty.

## Root Cause Analysis

Diagnosed on 2026-12-19 on Windows 11 with claude 2.1.346.

1. claude does emit the message on Windows. Run with the bridge's flags (`-p --input-format stream-json --output-format stream-json --verbose --include-partial-messages --prompt-suggestions`, `CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=1`, input kept open), it printed `{"type":"prompt_suggestion","suggestion":...}` after the `result` of turns 2 and later, never after turn 1. Delay after the `result`: Opus 0.6 to 0.8 s; Haiku 1.2 s and 6.2 s.
2. The bridge dropped a suggestion that came more than 5 s after the `result` (`Session.SUGGESTION_WINDOW_MILLIS`), so the 6.2 s one was lost.
3. `AirPromptInput.fill` matched the Air tab only by the tab's own `getAgentSessionId()`. A chat started from Air's new-chat screen has no session id on its tab until Air resolves the tab (the same cause as the usage-widget bug fixed in f6e7265, ADR-021), so no tab matched and nothing was filled. This is the probable main cause, and it does not depend on the OS.
4. Ruled out on Windows: the claude version probe (`claude.exe --version` gives 2.1.346), and the file handoff from the bridge to the plugin (the suggestion tests pass on NTFS).

## Solution Statement

- Bridge: the window is 30 s. A new turn still makes a waiting suggestion stale (busy check and turn serial).
- Plugin: when no tab has the suggestion's session id as its own, `fill` collects the open chat tabs without a session id on the EDT, resolves them through Air's session catalog (`withCatalogSessionId`, `SessionDiscoveryState`) on a pooled thread (`catalogMatches`), and fills the match back on the EDT (`fillResolved`, `fillTabs`). A tab with its own id is never looked up in the catalog. A blank id counts as missing. The draft rule moved to the pure `applySuggestion`.
- Code review (`codereview.md`, same folder): 13 tasks, all done, covering tests for the fill rules, the catalog success path and the window edges, plus doc fixes.

## Validation

- Unit tests: AirPromptInputTest, ArchitectureRulesTest, ChatUsageResolverTest, SessionManagerTest. On Windows the full suite passes except one known, unrelated SessionManagerTest failure (a path separator comparison).
- Not yet verified at runtime: the catalog fill in Air (there was no Air on the machine), and whether Air 263.8311.230, the reporter's build, has `SessionDiscoveryState`. Manual test A24 step 12 covers it.

## Notes

- Decision records: ADR-017 "Update 2026-12-19" and ADR-021 (2026-12-19 line). AGENTS.md records that `fill` uses the catalog lookup.
