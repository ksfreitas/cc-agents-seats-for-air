# Architecture: Share the terminal's user-scope MCP servers with each account

**Feature**: Share user-scope MCP servers **Date**: 2026-12-18 **Branch**: `share-user-mcp-servers` **Specs**: [spec.md](spec.md), [contracts.md](contracts.md)

## Summary

Each profile gets a boolean, `useTerminalMcp`, on by default. Settings shows it as a checkbox column in the accounts table and saves it on Apply. When the value is on, the bridge puts the path `<user home>/.claude.json` in front of its own generated file on the existing `--mcp-config` flag. `claude` then loads the terminal's user-scope servers under their own names. The plugin never opens the file. If `claude` rejects it, which it does when the file has no `mcpServers` key, the bridge restarts the turn once without that path and remembers the rejection until the file changes. The dead global option `useIdeMcp` is removed.

## Technical Context

**Language/Stack**: Kotlin. IntelliJ Platform plugin (root), pure Kotlin `shared` module, standalone JVM bridge (`bridge`).
**Key Dependencies**: `kotlinx-serialization-json` tree API, IntelliJ `ListTableModel`/`ColumnInfo`/`JBTable`, Claude Code CLI 2.1.352 (`--mcp-config <configs...>`).
**Storage**: `~/.cc-agents-seats-for-air/profiles.json`, through `ProfileStore` (`JsonFiles.update`, atomic and locked).
**Testing**: JUnit 5 in `shared` and `bridge` (`ProfileStoreTest`, `ClaudeCommandTest`, `SessionManagerTest` with `FakeFactory`/`FakeRunner`). JUnit 4 in the plugin (`AccountTableRulesTest`, `ProfileOperationsTest`, `AcpJsonSyncTest`, `BundleParityTest`, `BundleKeysInCodeTest`).
**Platform**: macOS, Windows, Linux. The terminal's file is `user.home/.claude.json` everywhere.

## Feasibility results (`claude` 2.1.352, throwaway files, fresh unsigned config dir)

| Case | Observed |
|---|---|
| A file shaped like `~/.claude.json` (extra top-level keys, `projects[...]`) | Loads. Only the top-level `mcpServers` start. `projects[*].mcpServers` are ignored. |
| `--mcp-config a b` and `--mcp-config a --mcp-config b` | Both load every file. |
| Same server name in two files | One server starts, from the **last** file listed. |
| Same name in `--mcp-config` and in the account's own `.claude.json` | The `--mcp-config` one wins. The account's one doesn't start. |
| File missing, malformed, or without `mcpServers` | `Error: Invalid MCP configuration: …` on stderr, exit 1, before any stdout. No server starts, and the chat can't start. |
| One entry of unknown type next to a valid one | The bad entry is skipped, with a warning in the debug log only. The valid one starts. |

## Technical Decisions

### Decision 1: Pass the path, never read the file
**What**: The bridge adds `<user home>/.claude.json` as one more value of `--mcp-config`. It only checks the file with `Files.isRegularFile` and reads its size and mtime as metadata. It never opens the file.
**Why**: This is FR-006 and the owner's public promise on issue #1. `~/.claude.json` can hold `primaryApiKey` and server secrets (headers, env). Claude Code already knows how to read it.
**Alternatives Considered**: (a) Parse the file just to check that `mcpServers` is an object. Deterministic, with no failed start, but it reads a file that may hold a credential, which breaks the hard rule. (b) Copy the `mcpServers` subtree into the run directory. That copies secrets. (c) `claude mcp list` against `~/.claude`. Slow, it health-checks every server, and its output can carry secrets.
**Trade-offs**: Without a read, the bridge can't know in advance whether `claude` will accept the file. Decision 3 pays for that.

### Decision 2: Argument order `--mcp-config <~/.claude.json> <generated file>`
**What**: The terminal's file comes first and the bridge's generated file (`run/<session>-mcp.json`, holding the permission server plus Air's servers) comes last. Both go after a single `--mcp-config`, and `--permission-prompt-tool` follows them.
**Why**: The last file wins on a name clash. Putting the generated file last means a terminal server can never replace the plugin's permission server (`cc-agents-seats-for-air`), which would hijack the permission prompts, or a server Air sent. The resulting precedence is plugin/Air > terminal > the account's own user scope. D5 asks for it to be documented, and the README will say it.
**Alternatives Considered**: Terminal file last. It is simpler to read in argv, but a same-named server could replace the permission tool.

### Decision 3: Retry once without the path, and remember the rejection until the file changes
**What**: A claude start that included the terminal path can exit with a non-zero code before writing any stdout line while a prompt turn is running. In that case the bridge records a rejection keyed by the file's (size, mtime) fingerprint and restarts `claude` for the same turn without the path, writing the same prompt line again. As long as the fingerprint stays the same, later starts in this bridge process skip the path, without trying first. If the retry also exits early with no output, the file wasn't the cause (for example a signed-out account), so the bridge clears the rejection and reports the exit as today (`process.exited`).
**Why**: With D1, every account is on by default. Users who never ran `claude mcp add` probably have no `mcpServers` key, so their first start would fail. The retry keeps their chats working (FR-007). The fingerprint makes them pay one fast failed start (exit within about a second) per change of the file, not one per chat. The terminal's `claude` rewrites that file often, so after any change the path gets tried again, and a server added later is picked up.
**Alternatives Considered**: (a) Matching the stderr text `Invalid MCP configuration`. Brittle across versions, and the early exit with no stdout is enough. (b) A sticky rejection per session. It would never pick up a server added later. (c) A warning in the chat. The common cause (no key) isn't an error, so the fallback is silent and one log line records it.
**Trade-offs**: A rare unrelated early crash costs one extra start. The double-failure rule undoes the wrong rejection.

### Decision 4: Fix the launch race the retry depends on
**What**: `Session.ensureProcess` must make the new runner current (`runner = started`) **before** `started.start(...)` returns, and clear it if `start` throws.
**Why**: Today `runner` is assigned after `start()`. `onExit` ignores an exit whose owner isn't the current runner. A `claude` that dies at launch (Decision 3's case, which now happens in normal use) can exit inside that gap. Its exit is then dropped, and `writeLine` throws `IllegalStateException` out of `runTurn`.
**Alternatives Considered**: Handling only the `IllegalStateException` in `runTurn`. That leaves the exit code unknown and the `onExit` cleanup skipped.

### Decision 5: Per-profile field, read fresh on every turn
**What**: `Profile.useTerminalMcp: Boolean = true`, stored as the profile key `useTerminalMcp`. A missing key reads as `true` (D1). The bridge takes it from the `profiles.json` that `runPreflight` already reads on each turn: `config.find(account.id)?.useTerminalMcp`, falling back to the session's snapshot. It doesn't use the `Profile` snapshot held by the `Session`.
**Why**: D4 says the value reaches open chats at their next `claude` start. The snapshot changes only on an account switch.
**Alternatives Considered**: A new CLI flag on the bridge, or a field in the catalog entry. Either one needs a catalog recompose and a restart of the Air agent.

### Decision 6: Skip it when `configDir == null`
**What**: The terminal path is added only when the account has its own `CLAUDE_CONFIG_DIR`, the same gate as `--settings` in `userSettingsArgs`.
**Why**: A legacy profile with no `configDir` already runs against `~/.claude` and reads `~/.claude.json` itself. Passing the file again would duplicate every server.

### Decision 7: Table checkbox saved on Apply, with values kept apart from rows
**What**: A fourth `ColumnInfo<Row, Boolean>` overrides `getColumnClass` (Boolean), `isCellEditable` (true), `valueOf` and `setValue`, plus `getTooltipText` for the header tooltip, with a narrow fixed width. Values live in two maps keyed by profile id, `savedTerminalMcp` and `pendingTerminalMcp`, not in `Row`. Status checks replace rows asynchronously (`replaceRow`, `showChecking`) and would otherwise lose a pending edit. `isModified()` returns `super.isModified() || pending != saved`. `apply()` saves the changed entries in one `ProfileStore` write. `reset()` drops the pending map through `reload(bindValues = true)`.
**Why**: D3 says save on Apply. The table has no DSL binding, so the page's `isModified` can't see the column without this.
**Alternatives Considered**: Saving at once, like the toolbar actions. Rejected by D3.

### Decision 8: Remove `useIdeMcp`
**What**: Delete the Settings checkbox, its two bundle keys, `ProfilesConfig.useIdeMcp`, `ProfileStore.setUseIdeMcp`, `ProfileOperations/ProfileService.setUseIdeMcp`, the `useIdeMcp` write in `withProfiles`, and `AcpAgentEntry.useIdeMcp` with its `use_idea_mcp` output and test. An existing key in `profiles.json` is left there, because `withProfiles` keeps unknown root keys, and is ignored.
**Why**: D6. The option has had no effect since the catalog-only connector.

### Decision 9: The command probe stays as it is
**What**: `CommandProbe` gets no `--mcp-config`.
**Why**: FR-011. The probe already ignores Air's servers too. MCP prompts in the `/` menu are a separate topic.

## Architecture Overview

**Before.** Every account runs `claude` with its own `CLAUDE_CONFIG_DIR`, so only the account's own servers, `.mcp.json` and the generated file (permission server plus Air's servers) are loaded. The terminal's user-scope servers are never seen. Settings has a global "IDE MCP tools" checkbox that no code reads.

**After.** On each turn, `runPreflight` reads `profiles.json` and keeps the account's `useTerminalMcp`. When `ensureProcess` builds the launch, it asks `TerminalMcp.configPath(...)` for the path. The answer is null when the value is off, the account has no `configDir`, the file doesn't exist, or the gate holds a rejection with the same fingerprint. `ClaudeCommand.build` emits `--mcp-config [terminal] generated`. If that start dies before any output, `onExit` finishes the turn with an internal "retry without terminal MCP" outcome instead of the user message. `runTurn` then records the rejection, starts `claude` again without the path and writes the same prompt line once more.

### Component Structure

**New Files/Modules:**
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/claude/TerminalMcp.kt`: the pure helper `configPath(wanted, configDir, userHome, gate)` and the class `TerminalMcpGate`. The gate is thread-safe, holds one rejected `(path, size, mtime)` fingerprint, and offers `usable(path)`, `reject(path)` and `clear()`. It reads only file metadata.
- `bridge/src/test/kotlin/.../bridge/claude/TerminalMcpTest.kt`: tests for the gate and `configPath`.

**Modified Files:**
- `shared/.../shared/Profile.kt`: `useTerminalMcp: Boolean = true` in `Profile`, in `toJson` and in `fromJson` (missing means `true`). `useIdeMcp` comes out of `ProfilesConfig`.
- `shared/.../shared/ProfileStore.kt`: new `setUseTerminalMcp(values: Map<String, Boolean>)`, which edits the raw profile objects as `rename` does and keeps unknown fields. `setUseIdeMcp` and the `useIdeMcp` lines in `withProfiles` and `parse` are removed.
- `src/main/.../profiles/ProfileOperations.kt` and `ProfileService.kt`: `setUseTerminalMcp(values)` replaces `setUseIdeMcp`. There is no `syncAgents()` call, because the catalog doesn't carry the value and the bridge reads it each turn.
- `src/main/.../settings/CcAgentsSeatsForAirConfigurable.kt`: the new column, the saved/pending maps, `isModified`/`apply`/`reset`, and the KDoc at :58. The `useIdeMcp` checkbox and its state fields go.
- `src/main/.../acp/AcpJsonSync.kt`: the `useIdeMcp` field and the `use_idea_mcp` output are removed.
- `bridge/.../claude/ClaudeCommand.kt`: `build` gets `terminalMcpConfig: Path? = null`. When it is set, it goes right after `--mcp-config`, before the generated file.
- `bridge/.../session/Session.kt`: `runPreflight` keeps the account's `useTerminalMcp`; `ensureProcess` passes the path and assigns `runner` before `start` (Decision 4); `onLine` records "output seen" for the current runner; `onExit` adds the early-failure branch; `runTurn` retries once.
- `bridge/.../session/SessionManager.kt`: owns one `TerminalMcpGate` per bridge process and hands it to each `Session`.
- Bundles `CcAgentsSeatsForAirBundle(.properties|_pt_BR)`: add `settings.column.terminalMcp` ("Terminal MCP" / "MCP do terminal") and `settings.column.terminalMcp.tooltip`; remove `settings.useIdeMcp` and `settings.useIdeMcp.comment`.
- Tests: `ProfileStoreTest`, `ClaudeCommandTest`, `SessionManagerTest`, `ProfileOperationsTest`, `AccountTableRulesTest`, `AcpJsonSyncTest`, and the positional `ProfilesConfig(...)`/`Profile(...)` calls the field changes shift.
- Docs: `README.md` (EN :43, :171; pt-BR :270, :398), `docs/api.md` (:24, :86 and the profile fields), `docs/architecture.md` (the MCP data flow). The ADR is written at `/codeadvisor-dev:finalize`.

### Component Relationships

```
Settings table ──Apply──▶ ProfileService.setUseTerminalMcp ──▶ ProfileOperations ──▶ ProfileStore (profiles.json)
                                                                                         │ read each turn
Air ─session/new(mcpServers)─▶ Bridge Session.runPreflight ◀────────────────────────────┘
                                   │ useTerminalMcp
                                   ▼
                    TerminalMcp.configPath(gate, configDir, userHome)
                                   ▼
            ClaudeCommand.build: --mcp-config [~/.claude.json] run/<id>-mcp.json --permission-prompt-tool …
                                   ▼
                    ClaudeProcess ─early exit, no stdout─▶ Session.onExit ─▶ runTurn: gate.reject + one retry
```

### Data Flow

- **US-001, a new chat with the value on.** Preflight reads `useTerminalMcp = true`. The gate holds no rejection, the file exists and `configDir != null`. `claude` starts with both configs and connects to the terminal's servers under their names (`mcp__rider__…`).
- **US-004, no `mcpServers` key.** The first start exits 1 with no stdout. The gate records the fingerprint, and the same turn restarts without the path and answers normally. Later chats in this bridge skip the path until the file changes.
- **US-002, the value turned off.** Apply writes `useTerminalMcp: false` for that profile. The next preflight sees it, and the next `claude` start of that account (a new chat, an account switch or a setting change) leaves the path out. A running process keeps its servers (D4).
- **US-003.** The table shows the stored value, or the pending value while it isn't applied yet.

## Implementation Approach

### User Story Mapping

**US-001: The terminal's servers under their own names**: `Profile`, `ProfileStore`, `TerminalMcp`, `ClaudeCommand.build`, `Session` (preflight, `ensureProcess`). Tests: `ClaudeCommandTest` (argv order, both paths, absent when null), `TerminalMcpTest` (null when off, when `configDir == null`, when the file is missing, when rejected; usable again after the mtime or size changes), `SessionManagerTest` (a launch carries the path when the profile has the value on and a `.claude.json` exists in a temp user home).

**US-002: Off for one account**: `ProfileStore.setUseTerminalMcp`, `ProfileOperations`, `ProfileService`, the Settings column. Tests: `ProfileStoreTest` (the setter changes only the given ids, keeps unknown fields, and the value survives a reload; a missing key reads as true; a legacy file with `useIdeMcp` still loads), `ProfileOperationsTest`, `SessionManagerTest` (the value off, so the launch has no path).

**US-003: Visible in the table**: `CcAgentsSeatsForAirConfigurable`, bundles. Tests: there is no Configurable test today. Put the pending and saved map logic (diff, isModified) in a small pure helper in `AccountTableRules.kt` and cover it in `AccountTableRulesTest`. `BundleParityTest` and `BundleKeysInCodeTest` cover the keys. Check by hand in `runIde`.

**US-004: Nothing breaks without the file or the key**: `TerminalMcpGate`, the `Session` retry, Decision 4. Tests in `SessionManagerTest` with `FakeRunner`:
- The first launch with the path exits 1 with no stdout. A second launch has no path, gets the same prompt line, and the turn ends normally with no `process.exited` text.
- The next session skips the path.
- Both launches fail early: `process.exited` is shown and the gate is cleared.
- An exit after some output gives no retry (today's behavior).
- An exit without the path gives no retry.
- A cancelled turn gives no retry.

## Integration Points

- **Claude Code CLI**: `--mcp-config <configs...>` (several values, last wins), and its early validation exit. Contract in contracts.md.
- **profiles.json**: shared by the plugin (writer) and the bridge (reader on each turn). The new per-profile key is in contracts.md.
- **Air**: unchanged. Air's `mcpServers` still arrive in `session/new` and stay in the generated file.
- **Catalog**: unchanged. The value isn't part of the catalog entry, so the toggle triggers no recompose.

## Technical Constraints

- AGENTS.md hard rules: never read credentials. The bridge and plugin never open `~/.claude.json` (FR-006). Only `Files.isRegularFile`, `Files.size` and `Files.getLastModifiedTime` may touch it.
- Never log the stderr tail of the rejected start verbatim, since it may quote parts of the file. Log only "terminal MCP config rejected by claude (exit N); retrying without it" and the path.
- JSON through the tree API only. No `@Serializable`.
- Process calls never run on the EDT. Apply already runs saves through `runSave` on a pooled thread. Keep it that way.
- Every new string goes in both plugin bundles. The bridge adds no user-visible string.
- Don't use `--strict-mcp-config`.

## Risks & Mitigations

| Risk | Impact | Mitigation |
|---|---|---|
| A future `claude` changes how `--mcp-config` handles several values, or the clash rule | Servers missing, or the permission tool shadowed | Decision 2 orders the files so the generated one wins under last-wins. `ClaudeCommandTest` pins the argv. The manual test re-checks a clash. |
| The first start fails for every user without a `mcpServers` key | About 1 s of extra latency on the first chat after each change of `~/.claude.json` | The fingerprint gate (Decision 3). Measure during the manual test. If it's noticeable, revisit with the owner. |
| An unrelated early crash is taken for a rejection | One extra start, and the servers are skipped wrongly | The double-failure rule clears the gate. Any change to the file clears it too. |
| The terminal writes `~/.claude.json` while `claude` reads it at start (partial file) | One rejected start | The same retry path handles it. |
| OAuth MCP servers need a sign-in per account | Some servers show as needing auth | Documented in the tooltip and README (FR-010). |
| Duplicate IDE tools (a terminal `rider` server plus Air's `jetbrains_air_ide`) | Extra context tokens | Documented. The user can turn the value off per account. |
| A header tooltip through `ColumnInfo.getTooltipText` may not show with `JBTable` | The limits are invisible | Check in `runIde`. The fallback is a short comment under the table that points to the column. |

## Open Questions

None. The owner settled D1 to D6 on 2026-12-18. Decision 3 (silent retry, at the cost of one failed start) refines FR-007 and is recorded in the spec.

## Next Steps

1. Review this architecture.
2. Resolve any open questions.
3. Run `/codeadvisor-dev:plan`.
