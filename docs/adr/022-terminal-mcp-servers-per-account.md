# ADR-022: Share the terminal's user-scope MCP servers with each account, without reading the file

**Status:** Accepted
**Date:** 2026-12-18
**Feature:** share-user-mcp-servers
**Spec:** [Archived spec](../../specs/archived/share-user-mcp-servers/spec.md)

## Context

Every account runs `claude` with its own `CLAUDE_CONFIG_DIR` (ADR-011 gave the default account one too). When that variable is set, `claude` no longer reads the user-scope MCP servers from `~/.claude.json`. A server added in the terminal with `claude mcp add` was therefore invisible to every account. A user reported this on issue #1: the IDE tools they knew as `mcp__rider__…` were missing, and the owner promised a Settings option that hands `~/.claude.json` to `claude` without reading or copying it.

`~/.claude.json` can hold `primaryApiKey` and the headers and environment of MCP servers. The hard rule in AGENTS.md forbids reading, copying, logging or transmitting credentials, so the plugin and the bridge must treat the file as opaque.

Checked with `claude` 2.1.352, using throwaway files and a config dir with no sign-in:

- A file shaped like `~/.claude.json` works as an `--mcp-config` file. Only its top-level `mcpServers` start; the per-project `mcpServers` under `projects` are ignored.
- Several files can follow one `--mcp-config`. When two define the same server name, the **last** file wins, and `--mcp-config` wins over the account's own user scope.
- A file that is missing, malformed or has **no top-level `mcpServers`** makes `claude` exit 1 with "Invalid MCP configuration", before any stdout line. Users who never ran `claude mcp add` probably have no such key.

## Decision

- **Pass the path, never read the file.** When the account's `useTerminalMcp` is on, the bridge adds `<user home>/.claude.json` as one more value of `--mcp-config`. Only `Files.isRegularFile`, `Files.size` and `Files.getLastModifiedTime` touch the file (`TerminalMcp`).
- **Order `--mcp-config <~/.claude.json> <generated file>`.** The generated file (permission server plus Air's servers) comes last, so a terminal server can't shadow the permission server or a server Air sent. The precedence is plugin and Air, then the terminal, then the account's own servers.
- **Silent retry, remembered until the file changes.** If a launch that carried the file exits non-zero before any stdout line, while a prompt turn is open and not cancelled, the bridge restarts the same turn once without it and remembers the rejection (path, size, mtime) in a per-process `TerminalMcpGate`. The rejected file is tried again only after its size or mtime changes. If the restart also fails early, the file wasn't the cause: the gate is cleared and the usual `process.exited` message is shown. The fingerprint is taken when the path is chosen, not when the exit is handled. The log line carries the exit code and the path, never the stderr tail.
- **Fix the launch race.** `Session.ensureProcess` makes the new runner current before `start()` returns and resets it if `start()` throws, so an exit at launch is seen by `onExit`. A write that fails because the process is already dead waits a short, bounded time for that exit.
- **Per-profile value.** `Profile.useTerminalMcp`, on by default (a missing or non-boolean value reads as true), is stored in `profiles.json`. The bridge reads it fresh on every turn, so a change applies at the next `claude` start, with no catalog recompose and no forced restart. It is ignored when the account has no `configDir`, because such an account already reads `~/.claude.json`.
- **Settings column.** The accounts table has a fourth column, "Terminal MCP" / "MCP do terminal", with a header tooltip. Edits are kept in maps apart from the rows and saved with Apply, in one write.
- **Remove `useIdeMcp`.** The global "IDE MCP tools" option had no consumer since the catalog-only connector (ADR-018). It is removed from Settings, the model, the store and the ACP entry. An old `profiles.json` that still has the key loads, and the key is left untouched.
- **Also refuse `.claude.json` in the diff preview.** `ToolCallMapper.existingText` refuses that file name, like the credentials file, so a `Write` tool call on a chat opened on the home folder can't read it.

## Alternatives Considered

- **Parse the file to check for `mcpServers`.** No failed start, but it reads a file that may hold a credential. Rejected by the hard rule.
- **Copy the `mcpServers` subtree into the run folder.** That copies secrets. Rejected.
- **`claude mcp list` against `~/.claude`.** Slow, it health-checks every server, and its output can carry secrets. Rejected.
- **Terminal file last on the command line.** Simpler to read, but a same-named server could replace the permission server.
- **Match the stderr text "Invalid MCP configuration".** Brittle across versions; the early non-zero exit with no stdout is enough.
- **A sticky rejection per session.** It would never pick up a server added later.
- **Show a warning in the chat.** The common cause, a file with no `mcpServers`, isn't an error, so the fallback is silent and logged once.
- **Add the value to the catalog entry or a bridge flag.** Either needs a catalog recompose and a restart of the Air agent.

## Consequences

- With the default on, every account's chat gets the terminal's user-scope servers under their own names. A server that signs in with OAuth asks for a sign-in once per account.
- Servers the terminal keeps per project inside `~/.claude.json` are still not shared. Project servers in `.mcp.json` always load.
- A user with no `mcpServers` key pays one failed `claude` start for each change of `~/.claude.json` (the terminal's `claude` rewrites it often), not one per chat. The cost has not been measured yet.
- A terminal server for the IDE next to Air's own `jetbrains_air_ide` shows the IDE tools twice. The user can turn the column off for that account.
- A scheduled account switch is applied by the silent restart, so the retried prompt runs on the new account, whose sign-in was not checked. The window is one failed start and needs a user action inside it.
- Each open chat starts its own `claude`, and each starts the terminal's stdio servers.
- The ADR-011 consequence that user-scope MCP servers don't reach any account no longer holds.

## Non-Obvious Constraints

- Never open, read, parse, copy or log `~/.claude.json`, and never log the stderr tail of a rejected start: it may quote the file.
- A file with no `mcpServers` key makes `claude` refuse to start, so a rejected launch must be survivable.
- `--strict-mcp-config` isn't used: the account's own servers and `.mcp.json` must keep loading.
- `CommandProbe` (the `/` menu probe) doesn't get `--mcp-config`.
- A throwaway home does not isolate the bridge in a manual test: Air starts it with only `-Dfile.encoding=UTF-8`, and it reads `user.home` from the JVM. See case A33 in `docs/manual-test.md`.
