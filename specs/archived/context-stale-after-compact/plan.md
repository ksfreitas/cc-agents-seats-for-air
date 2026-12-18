# Bug: Context counter is stale after /compact

## Bug Description

In the Air chat, the context counter under the input (for example "453k of 1M") should drop after the user runs `/compact`. It does not: after one or two `/compact` calls the counter still shows the size from before the compaction (453k in the report). It only corrects itself after the next normal prompt.

Expected: right after `/compact` finishes, the counter shows the size of the compacted context (the summary plus what Claude Code keeps), for example 8k of 1M.

Actual: the counter keeps the pre-compact value.

## Problem Statement

The bridge computes `usage_update.used` only from the `usage` of the last top-level `assistant` message. A `/compact` turn produces no assistant message, so the bridge reports the value of the last assistant message before the compaction, which is the old, large context.

## Solution Statement

Read the size after compaction from the `compact_boundary` system line, which carries `compact_metadata.post_tokens`, and use it as the context used by the next result when no assistant message has arrived since the boundary. Any later top-level assistant message takes over again, so a normal turn (and an auto-compact in the middle of a turn) keeps its current behaviour.

## Steps to Reproduce

1. In Air, open a chat on any account and exchange enough messages to have a visible context size (the counter shows it).
2. Type `/compact` and send it. Wait for "Compacted".
3. Look at the counter: it still shows the size before the compaction.

Observed on the wire (Claude Code 2.1.352, `claude -p "/compact" --continue --output-format stream-json --verbose`), in this order:

1. `system/status` (`compacting`), then `system/status` with `compact_result: "success"`
2. `system/init`
3. `system/compact_boundary` with `"compact_metadata":{"trigger":"manual","pre_tokens":27894,"post_tokens":8135,"cumulative_dropped_tokens":19759,"duration_ms":7134}`
4. a replayed `user` line with `<local-command-stdout>Compacted </local-command-stdout>`
5. `result` with `num_turns: 0` and `usage` all zero. No `assistant` line at all.

The bridge log confirms the boundary is currently dropped: `ignored system subtype=compact_boundary` (`~/.cc-agents-seats-for-air/logs/bridge-*.log`).

## Root Cause Analysis

`StreamJsonMapper.mapAssistant` sets `lastAssistantUsage` only for top-level assistant messages (`StreamJsonMapper.kt:471`). `resultUsage` (`StreamJsonMapper.kt:614`) sums that value for `usage_update.used`. After `/compact` no assistant message arrives, so `lastAssistantUsage` still holds the last pre-compact request, and the `usage_update` sent with the compact result repeats the old size. `mapSystem` hits the `else` branch for `compact_boundary` and ignores it, so the new size that Claude Code reports is thrown away.

## Relevant Files

- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/StreamJsonMapper.kt`: `mapSystem` (add the `compact_boundary` case), `mapAssistant` (clear the post-compact size), `resultUsage` (use it), plus the `lastAssistantUsage` field next to it.
- `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/StreamJsonMapperTest.kt`: regression tests; existing `ResultUsage` assertions at lines 98, 205, 228, 245 and 443 must keep passing.
- `bridge/src/test/resources/` (fixtures read by `fixture(...)`): add a small `compact.jsonl` fixture with the lines listed above, in the style of the existing `.jsonl` files there.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/session/Session.kt:1071` (`sendResultUsage`): read only; it already forwards `used` and `size` unchanged.

### New Files

- A `compact.jsonl` fixture under the bridge test resources (check the exact directory used by `fixture(...)` in `StreamJsonMapperTest.kt`).

## Step by Step Tasks

### 1. Keep the post-compact size in the mapper

In `StreamJsonMapper.kt`:

- Add `private var postCompactTokens: Long? = null` next to `lastAssistantUsage`, with a comment in English: the context size that Claude Code reports right after a compaction, used until the next top-level assistant message.
- In `mapSystem`, add a `"compact_boundary"` case before `else`: read `compact_metadata.post_tokens` (use the existing `number(...)`/`tokens`-style helpers; a missing or non-numeric value means null), set `postCompactTokens` to it and set `lastAssistantUsage = null` so the pre-compact usage is never reported again. Log `compact_boundary trigger=<trigger>` without any content, instead of the current "ignored" line.
- In `mapAssistant`, when `parent == null`, also set `postCompactTokens = null` (a real request now measures the context).
- In `resultUsage`, compute `used` as the summed `lastAssistantUsage` when present, else `postCompactTokens`, else 0.

Do not emit a `usage_update` from the boundary itself: the `result` that ends the turn already sends it, and Session's cost accounting is tied to results.

### 2. Regression tests

In `StreamJsonMapperTest.kt`:

- A manual compact: an assistant line with usage that sums to a large value, then the `compact_boundary` (`post_tokens` 8135), then a `result`; assert `ResultUsage.used == 8135`, not the old sum.
- An auto compact mid-turn: boundary, then an assistant line with new usage, then `result`; assert `used` is the new assistant sum, not `post_tokens`.
- A boundary without `post_tokens`: assert `used == 0` (the old value must not leak) and that nothing throws.
- Keep the existing assertions unchanged.

### 3. Run the validation commands

## Validation Commands

```bash
# Before the fix: the new tests fail (used keeps the pre-compact sum). After: they pass.
./gradlew :bridge:test --tests '*StreamJsonMapperTest*'
./gradlew :bridge:test :shared:test
# Real check of the wire format, in a scratch directory outside the repo (tiny cost):
mkdir -p /tmp/compact-probe && cd /tmp/compact-probe \
  && claude -p "say ok" --model haiku --output-format stream-json --verbose >/dev/null \
  && claude -p "/compact" --continue --model haiku --output-format stream-json --verbose | grep compact_boundary
# Clean up afterwards: rm -rf /tmp/compact-probe ~/.claude/projects/-private-tmp-compact-probe
```

Then, in the IDE, install the new build (`bumpBuild` first, in its own call, as AGENTS.md requires), run `/compact` in a chat and check that the counter drops to the compacted size.

## Notes

- `post_tokens` was verified on Claude Code 2.1.352 only. If a future version drops it, the counter shows 0 after `/compact` instead of a stale value, and the next prompt corrects it; this is acceptable and covered by the missing-field test.
- On a resumed session, Claude Code may replay an old `compact_boundary` after `init` (the log shows this at session start). The value it sets is replaced by the first assistant message of the next turn, so it only affects a result that has no assistant message, which is the case it is meant for.
- No new dependency and no user-visible string, so the i18n bundles are untouched.
- Out of scope: the cost accounting, the window size (`size`) and the `/compact` command itself.
- As implemented: the regression tests build their stream-json lines inline in `StreamJsonMapperTest.kt`, so no `compact.jsonl` fixture exists. Code review added tests for a subagent line, an assistant line without usage, a string `post_tokens`, missing metadata and the log line, plus the CHANGELOG entry and manual test A29. Decision: ADR-020.
