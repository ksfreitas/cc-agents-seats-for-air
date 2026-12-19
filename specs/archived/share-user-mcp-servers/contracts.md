# Contracts: Share the terminal's user-scope MCP servers with each account

## Data Models

### Profile (`profiles.json` → `profiles[]`)

**Purpose**: One Claude account. The new key controls whether that account's chats get the terminal's user-scope MCP servers.

**Attributes**:

| Key | Type | Required | Default when missing | Notes |
|---|---|---|---|---|
| `id` | string | yes | — | unchanged |
| `name` | string | yes | — | unchanged |
| `configDir` | string or null | no | null | unchanged |
| `createdAt` | string | no | `""` | unchanged |
| `useTerminalMcp` | boolean | no | `true` | **new**. A value that isn't a boolean also reads as `true`. |

Unknown keys of a profile object are kept on every write, as today.

**Example JSON**:
```json
{
  "version": 1,
  "claudePath": null,
  "promptSuggestions": false,
  "profiles": [
    { "id": "default", "name": "Personal", "configDir": "/Users/u/.cc-agents-seats-for-air/profiles/default/claude", "createdAt": "2026-12-15T10:00:00Z", "useTerminalMcp": true },
    { "id": "work-1a2b", "name": "Work", "configDir": "/Users/u/.cc-agents-seats-for-air/profiles/work-1a2b/claude", "createdAt": "2026-12-16T09:00:00Z", "useTerminalMcp": false }
  ]
}
```

### Top level (`profiles.json`)

- `useIdeMcp` is **no longer written or read**. A file that has it loads without error, and the key stays in the file untouched.

## Integration Contracts

### Claude Code CLI: `--mcp-config`

- **Input**: `--mcp-config <terminal> <generated>`. Both are absolute paths, after a single flag, with the terminal path first. `<terminal>` = `<user.home>/.claude.json`. It is present only when all of these hold:
  - the profile's `useTerminalMcp` is true;
  - the profile has a `configDir`;
  - the file is a regular file;
  - the gate holds no rejection with the same `(size, mtime)`.
- **Behavior relied on** (verified with 2.1.352):
  - Only the top-level `mcpServers` of each file is used, and other top-level keys are ignored.
  - On a name clash, the file listed last wins.
  - `--mcp-config` servers win over the account's own user scope.
- **Error format**: an invalid, missing or `mcpServers`-less file gives `Error: Invalid MCP configuration:\n<detail>` on stderr and exit code 1, before any stdout line. The bridge relies only on "non-zero exit with no stdout line", never on the text.

### Bridge: retry outcome (internal)

- `Session.onExit(owner, code, tail)` treats an exit as a terminal-MCP rejection when all of these hold:
  - `owner` is the current runner and was launched with the terminal path;
  - it produced no stdout line;
  - `code != 0`;
  - a prompt turn is open and not cancelled.

  It then finishes the turn with an internal outcome and sends no `process.exited` text.
- `runTurn` handles that outcome once per turn: `gate.reject(path)`, a new start without the path, and the same prompt line written again. If that second start also exits early with no stdout, the normal `process.exited` message is sent and `gate.clear()` runs.

## State Transitions

Per bridge process, `TerminalMcpGate`:

```
Clear --start with path exits early, no stdout--> Rejected(size, mtime)
Rejected(fp) --file size or mtime differs from fp--> (usable; path tried again on next start)
Rejected(fp) --retry without path also exits early--> Clear
```

Per profile, `useTerminalMcp` in Settings:

```
Saved(v) --user toggles cell--> Pending(!v)   [page modified]
Pending  --Apply--> Saved(!v)                  [profiles.json written; next claude start uses it]
Pending  --Reset/Cancel--> Saved(v)
```
