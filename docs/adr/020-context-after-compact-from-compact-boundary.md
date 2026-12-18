# ADR-020: The context counter after /compact comes from compact_boundary

**Status:** Accepted
**Date:** 2026-12-18
**Feature:** context-stale-after-compact
**Spec:** [Archived spec](../../specs/archived/context-stale-after-compact/plan.md)

## Context

The bridge reports the context used (`usage_update.used`) from the `usage` of the last top-level `assistant` message. A `/compact` turn has no assistant message, so the usage_update that ends it repeated the size from before the compaction, and the Air counter stayed stale until the next real request.

Observed on Claude Code 2.1.352 (`claude -p "/compact" --continue --output-format stream-json --verbose`): `system/status`, `system/init`, `system/compact_boundary` with `compact_metadata` (`trigger`, `pre_tokens`, `post_tokens`, `cumulative_dropped_tokens`, `duration_ms`), a replayed `user` line, then a `result` with `num_turns: 0` and all-zero usage. There is no `assistant` line.

## Decision

`StreamJsonMapper` handles `system/compact_boundary`. It keeps `compact_metadata.post_tokens` in `postCompactTokens` and clears `lastAssistantUsage`. `resultUsage` reports the summed last assistant usage when there is one, else `postCompactTokens`, else 0. A top-level assistant message (never a subagent one) sets `lastAssistantUsage` again and clears `postCompactTokens`. The boundary itself sends no usage_update, because the result that ends the turn already does, and it is logged by trigger only.

## Alternatives Considered

- **Ask claude for the size after the compaction** (for example a `/context` turn): costs an extra turn and, in headless mode, extra metering. Rejected.
- **Estimate the size from the summary text:** not reliable. `post_tokens` is what Claude Code itself reports.
- **Send a usage_update from the boundary:** the cost accounting in `Session.sendResultUsage` is tied to results, so one more update per compaction adds no information. Rejected.

## Consequences

- The counter drops to the compacted size right after `/compact`, and also after an auto-compact when the turn has no later assistant message.
- A Claude Code version without `post_tokens` makes the counter show 0 after `/compact` until the next prompt. It never shows the stale value.
- A boundary that claude replays after `init` on a resumed process replaces a valid last usage with the old `post_tokens` until the next assistant message. This only affects a result without any assistant message and is accepted.

## Non-Obvious Constraints

- `post_tokens` was verified on Claude Code 2.1.352 only. Manual test A29 is the end-to-end check in Air.
- Only top-level assistant messages count; a subagent message (`parent_tool_use_id` set) measures its own context, not the chat's.
