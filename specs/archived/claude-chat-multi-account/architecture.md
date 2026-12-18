# Architecture: Claude Code in the Air chat with multiple accounts

**Feature**: claude-chat-multi-account **Date**: 2026-12-13 **Branch**: `claude-chat-multi-account` **Specs**: [spec.md](spec.md), [contracts.md](contracts.md)

## Summary

A plugin for JetBrains IDEs, publicly named **Agent Seats**, registers one ACP agent per Claude account in Air. Each agent is its own process for the project (the *bridge*), started by Air through `~/.jetbrains/acp.json`. The bridge speaks ACP v1 with the Air chat and drives the official `claude` binary in programmatic mode (`-p` with stream-json), with `CLAUDE_CONFIG_DIR` pointing to the account's folder. Tool permissions return to the Air chat through a local MCP tool (`--permission-prompt-tool`). There is no Agent SDK, no third-party adapter and no access to credentials.

## Technical Context

**Language/Stack**: Kotlin (JVM 21 bytecode), IntelliJ Platform Gradle Plugin 2.20.x, Gradle 9.x (wrapper), JBR/JDK 25 to compile.
**Key Dependencies**: IntelliJ Platform 2026.2+ (`sinceBuild = 262`), `kotlinx-serialization-json` (only the `JsonElement` tree API, no compiler plugin), JDK `com.sun.net.httpserver` (local MCP server), JUnit 5 (bridge/shared) and JUnit 4 + `BasePlatformTestCase` (plugin).
**Storage**: JSON files in `~/.agentseats/` (profiles, projects, logs) and Air's entry in `~/.jetbrains/acp.json`. IDE UI state in `PersistentStateComponent` only for the IDE's own preferences.
**Testing**: pure unit tests in the bridge and in shared (mappings, protocol, files); lightweight platform tests in the plugin; manual end-to-end script in Air (SC-001 to SC-008).
**Platform**: Windows, macOS and Linux; any JetBrains IDE 2026.2+ with Air.

## Technical Decisions

### Decision 1: Own bridge speaking ACP v1, implemented by hand
**What**: A JVM process (`bridge`) implements the agent side of ACP v1 (JSON-RPC 2.0, one message per line on stdio), with only the methods and notifications that Air needs (see contracts.md).
**Why**: The spec requires path B (no Agent SDK). The v1 protocol is stable and small for the subset needed. Implementing it by hand over `JsonElement` avoids depending on SDKs 0.x that change fast (the Kotlin SDK is at 0.36 and v2 is in "Preview"), and keeps the code predictable and testable with fixed JSON.
**Alternatives Considered**: Official Kotlin SDK `com.agentclientprotocol:acp` (less code, but unstable API, license with conflicting information, and it requires coroutines); Java SDK `acp-core` (annotation-based API, same instability); ACP v2 (still in Preview, no stable date).
**Trade-offs**: More protocol code of our own; when v2 becomes stable, a migration will be needed (ACP's version negotiation lets us answer `1` to a client that asks for `2`).

### Decision 2: One long-running `claude -p` process per chat session
**What**: Each `session/new` creates a session with its own UUID; the first `session/prompt` starts `claude -p --input-format stream-json --output-format stream-json --verbose --include-partial-messages --session-id <uuid>`. The following prompts go through the stdin of the same process. If the process dies, is cancelled or needs another permission mode, the next prompt restarts it with `--resume <uuid>`.
**Why**: It is the documented programmatic mode, it accepts several turns in one process and preserves the context. Restarting with `--resume` gives cancellation and mode switching in a portable way (Java does not send SIGINT on Windows).
**Alternatives Considered**: One process per prompt with `--resume` (simpler, but slow for each message and loses warm MCP servers); the SDK's internal control protocol (`control_request`), not documented for the CLI.
**Trade-offs**: Cancelling ends the process; the session continues through `--resume`, but the cancelled turn stays incomplete in the history, as in the terminal.

### Decision 3: Permissions through `--permission-prompt-tool` with an MCP HTTP server built into the bridge
**What**: The bridge starts a minimal MCP server (Streamable HTTP, JSON responses) on `127.0.0.1`, on a random port, with a random token in the `Authorization` header. It exposes an `approve` tool. `claude` receives this server through `--mcp-config` and `--permission-prompt-tool mcp__agentseats__approve`. Each call becomes a `session/request_permission` in Air, and the user's choice comes back as `{"behavior":"allow"...}` or `{"behavior":"deny"...}`.
**Why**: It is the documented mechanism for deciding permissions in programmatic mode; the server inside the bridge avoids extra processes and inter-process communication.
**Alternatives Considered**: `PermissionRequest` hook (requires a hook process that would need to talk to the bridge); `--permission-mode bypassPermissions` (insecure); separate stdio MCP server (one more process and one more channel).
**Trade-offs**: The exact format of the tool input is not documented; the bridge reads the fields defensively (`tool_name`, `input`, optional `tool_use_id`) and logs the real shape for adjustment.

### Decision 4: One config directory per account, with selective sharing
**What**: The "default" profile uses `~/.claude` (without `CLAUDE_CONFIG_DIR`), reusing the login that already exists. Each additional profile has `~/.agentseats/profiles/<id>/claude` as its `CLAUDE_CONFIG_DIR`. In this folder, the plugin creates:
- `CLAUDE.md` with `@~/.claude/CLAUDE.md` (import), to share the global instructions;
- directory links (junction on Windows, symlink on macOS and Linux) to `skills/`, `agents/`, `commands/` and `plugins/` from `~/.claude`;
- and the bridge passes `--settings ~/.claude/settings.json`, to share settings and enabled plugins.

Login (`.credentials.json` or Keychain per folder), `.claude.json`, `projects/` and the history stay separate.
**Why**: `CLAUDE_CONFIG_DIR` is the documented mechanism for several accounts and relocates credentials, sessions and settings. Imports and links share without copying and without touching credentials (Decision 3 of the spec).
**Alternatives Considered**: Copying files (gets out of date); file hardlinks (break when Claude Code writes with an atomic rename); `CLAUDE_CODE_OAUTH_TOKEN` per profile (would require the plugin to store tokens, which the spec forbids).
**Trade-offs**: If the link fails (permissions, file system), the profile works without the shared item and the plugin warns. Adjustments made with `/config` inside an additional profile stay only in that profile.

### Decision 5: Registration in Air through the documented `acp.json`, without internal APIs
**What**: The plugin keeps in `~/.jetbrains/acp.json` one entry per profile plus one entry "Automatic (per project)". Each entry has `command` = the java of the IDE's own runtime and `args` = `-jar <plugin>/bridge/agentseats-bridge.jar --profile <id> --locale <tag>`. The plugin only changes the keys it created itself (list stored in `~/.agentseats/state.json`), preserves the rest of the file and writes atomically, with a backup.
**Why**: It is the documented way to add agents to Air. The extension points `com.intellij.air.*` and `com.intellij.platform.acp.*` exist, but they are internal (`@Internal`) and would break Marketplace review and compatibility.
**Alternatives Considered**: Extension point `com.intellij.air.agent` (internal, not documented); packaging the bridge as a native executable (requires a build per platform).
**Trade-offs**: Air may require restarting the IDE to see new agents; the plugin warns with a "Restart" action. If the runtime path changes (IDE update), the startup sync corrects the `acp.json`.

### Decision 6: Account per project with the "Automatic" agent
**What**: Air has no public API to preselect a tab's agent. So the plugin also registers "Claude Code · Automatic". On receiving `session/new` with the `cwd`, that agent uses the profile pinned to the project or, without one, the last profile used there. The pinned-profile agents record "last used" for the `cwd` on each session. The project's pinned profile is chosen in the plugin's project settings.
**Why**: It meets FR-013 without depending on Air's internal APIs.
**Alternatives Considered**: Forcing the selection in the Air chat (no API); asking in the chat which account to use (friction on every session).
**Trade-offs**: The suggestion applies to the "Automatic" agent; the pinned-profile agents remain available for explicit choice.

### Decision 7: Login and status through the official `claude auth` commands
**What**: Signing in runs `claude auth login` with the profile's `CLAUDE_CONFIG_DIR`, showing the output in a dialog with the clickable link (the browser opens through Claude Code itself). Signing out runs `claude auth logout`. The state comes from `claude auth status` (JSON: `authMethod`, `loginExpiresAt`, `configDirectory`) and from the exit code.
**Why**: The login ends in Anthropic's flow, and the plugin never sees credentials (FR-008).
**Alternatives Considered**: Opening a tab in the IDE terminal (the terminal API is still experimental); reading the credentials file to know the state (forbidden).
**Trade-offs**: If the login requires pasting a code in the terminal, the dialog has a field that writes to the process's stdin; if it still fails, the dialog offers to copy the command to run in the terminal.

### Decision 8: Languages through the IDE's mechanism
**What**: The plugin uses `DynamicBundle` with `messages/AgentSeatsBundle.properties` (English) and `AgentSeatsBundle_pt_BR.properties`. The bridge receives the IDE's language tag (`DynamicBundle.getLocale()`) as an argument and uses its own `ResourceBundle` for the texts that appear in the chat (permission options, warnings).
**Why**: Decision 4 of the spec: always follow the IDE's language and conventions.
**Trade-offs**: Changing the IDE language only reaches the bridge after the next `acp.json` sync (done at startup and when the settings are saved).

### Decision 9: JSON through the tree API only
**What**: All JSON (ACP, stream-json, MCP, files) uses `JsonElement`, `buildJsonObject` and `Json.parseToJsonElement`, without `@Serializable`.
**Why**: It removes the need for the serialization compiler plugin and avoids a conflict with the version that the IntelliJ platform already ships; in the plugin the library is `compileOnly` (it comes from the platform), and in the bridge it goes inside the jar.
**Trade-offs**: More verbose reading code, offset by helper functions in `shared`.

### Decision 10: Build with the IDE runtime and an optional local platform
**What**: Gradle 9.x wrapper. The build runs with `JAVA_HOME` on JBR 25. The platform dependency uses `local(<caminho>)` when the `platformLocalPath` property (or the `AGENTSEATS_IDE_PATH` variable) is set, and `intellijIdea(platformVersion)` otherwise (CI and other machines).
**Why**: This machine has neither a JDK nor Gradle; the IDE's JBR 25 works, and using the installed IDE avoids downloading about 1.5 GB.
**Trade-offs**: The local build compiles against 2026.3.1 while `sinceBuild` is 262; the compatibility check (`verifyPlugin`) against 2026.2 is left for CI or before publication.

## Architecture Overview

**Before**: the Air chat only accepts Claude through JetBrains AI or an API key; the subscription only works in the terminal, and several accounts require switching logins.

**After**: Air lists the agents "Claude Code · <profile>" and "Claude Code · Automatic". Each chat tab starts (or reuses) a bridge, which starts an official `claude` with the account's folder. Text, reasoning, tool calls and diffs appear in the native chat; permission requests appear in Air's permission UI.

### Component Structure

**New Files/Modules** (Gradle project with three modules; root = plugin):

- `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/wrapper/*`, `gradlew`, `gradlew.bat`: plugin build, includes `shared` and `bridge`; `prepareSandbox` copies the bridge jar to `<plugin>/bridge/`.
- `shared/` (pure Kotlin, JUnit 5)
  - `shared/src/main/kotlin/br/com/ksfreitas/agentseats/shared/AgentSeatsPaths.kt`: paths (`~/.agentseats`, profiles, logs, `state.json`, `~/.jetbrains/acp.json`).
  - `.../shared/JsonFiles.kt`: atomic reading and writing with a file lock; `JsonElement` helpers.
  - `.../shared/Profile.kt`: profile model and conversion from/to JSON.
  - `.../shared/ProfileStore.kt`: CRUD of `profiles.json`.
  - `.../shared/ProjectProfileStore.kt`: `projects.json` (pinned profile and last used, by normalized `cwd`).
  - `.../shared/ClaudeLocator.kt`: finds the `claude` executable and reads the version.
  - `.../shared/AuthStatus.kt`: runs and interprets `claude auth status` (used by the plugin and the bridge).
- `bridge/` (pure Kotlin, JUnit 5, single jar with dependencies)
  - `bridge/src/main/kotlin/br/com/ksfreitas/agentseats/bridge/Main.kt`: arguments, logs and assembly of the components.
  - `.../bridge/acp/AcpConnection.kt`: line-by-line JSON-RPC reading and writing, dispatch, outgoing requests with id.
  - `.../bridge/acp/AcpAgent.kt`: handlers for `initialize`, `session/new`, `session/prompt`, `session/cancel`, `session/set_mode`.
  - `.../bridge/acp/AcpUpdates.kt`: builders for the `session/update` messages.
  - `.../bridge/claude/ClaudeCommand.kt`: builds the argv and env of `claude`.
  - `.../bridge/claude/ClaudeProcess.kt`: starts, writes to stdin, reads stdout line by line, stops (`ClaudeRunner` interface for tests).
  - `.../bridge/claude/StreamJsonMapper.kt`: stream-json events → ACP updates (pure function with state per turn).
  - `.../bridge/claude/ToolCallMapper.kt`: tool name → `kind`, title, `locations` and diff content.
  - `.../bridge/permission/McpPermissionServer.kt`: HTTP MCP server (`initialize`, `tools/list`, `tools/call`).
  - `.../bridge/permission/PermissionBroker.kt`: `approve` call → `session/request_permission` → decision; memory of "always allow" per session.
  - `.../bridge/session/Session.kt`, `SessionManager.kt`: state per session (profile, cwd, mode, process, current turn).
  - `.../bridge/i18n/BridgeMessages.kt` + `bridge/src/main/resources/i18n/bridge.properties`, `bridge_pt_BR.properties`.
- `src/main/kotlin/br/com/ksfreitas/agentseats/` (plugin)
  - `AgentSeatsBundle.kt`: message bundle.
  - `profiles/ProfileService.kt`: application service over `ProfileStore`; creates the default profile on first run.
  - `profiles/ConfigDirLinker.kt`: creates the profile folder, the `CLAUDE.md` with import and the shared links.
  - `claude/ClaudeCli.kt`: finds `claude`, checks the version, `auth status`, `auth login`, `auth logout`.
  - `acp/AcpJsonSync.kt`: merges the plugin's entries into `acp.json`.
  - `settings/AgentSeatsConfigurable.kt`: the Settings > Tools > Agent Seats page (profile table, add, rename, remove, sign in, sign out, status, `claude` path, IDE MCP option).
  - `settings/ProjectSeatConfigurable.kt`: the project's pinned profile.
  - `settings/LoginDialog.kt`: `claude auth login` output, link and code field.
  - `startup/AgentSeatsStartup.kt`: at startup, syncs `acp.json` and warns if `claude` is missing or outdated.
  - `notifications/AgentSeatsNotifier.kt`.
  - `src/main/resources/META-INF/plugin.xml`, `META-INF/pluginIcon.svg`, `messages/AgentSeatsBundle.properties`, `messages/AgentSeatsBundle_pt_BR.properties`.
- `README.md`, `LICENSE` (Apache-2.0), `CHANGELOG.md`, `.gitignore`, `AGENTS.md` (project conventions).

**Modified Files:** none (new project).

### Component Relationships

```
IDE (plugin) ──writes──▶ ~/.agentseats/{profiles,projects,state}.json ◀──reads/writes── bridge
     │                                                                                ▲
     └──writes──▶ ~/.jetbrains/acp.json ──▶ Air starts ──▶ java -jar bridge.jar ──────┘
                                                               │  ACP v1 (stdio)
                                                               ▼
                                         claude -p (CLAUDE_CONFIG_DIR of the profile)
                                                               │ MCP HTTP 127.0.0.1
                                                               ▼
                                         McpPermissionServer (inside the bridge)
```

- The plugin and the bridge share only the `shared` module and the files in `~/.agentseats`.
- The bridge does not depend on the IDE; it receives everything through arguments, the files and ACP.

### Data Flow

**Prompt (US-001, US-003):**
1. Air sends `session/prompt` with content blocks.
2. The bridge converts text, `resource_link` and `resource` into a `{"type":"user",...}` line and writes it to the stdin of the session's `claude` (starting it if needed).
3. For each line of stdout: `stream_event` with `text_delta` becomes `agent_message_chunk`; `thinking_delta` becomes `agent_thought_chunk`; `tool_use` blocks of `assistant` messages become `tool_call`; `tool_result` of `user` messages become `tool_call_update` (`completed` or `failed`).
4. The `result` event ends the turn: the bridge answers the `session/prompt` with the mapped `stopReason`.

**Permission (FR-008 from the user's point of view, Decision 3):**
1. `claude` calls `mcp__agentseats__approve` over HTTP.
2. The `PermissionBroker` associates it with the pending `tool_call` (by `tool_use_id`, or by the last `tool_use` with the same name and input) and sends `session/request_permission` with the options allow once, always allow in this session and reject.
3. The choice comes back as the tool result; "always allow" applies to that tool in the session from then on.
4. Cancelling the session answers `cancelled` and denies.

**Cancellation:** `session/cancel` ends the `claude` process, answers pending permissions with a refusal and the ongoing `session/prompt` with `cancelled`; the next prompt restarts with `--resume`.

**Login (US-005):** Settings → Sign in → `claude auth login` with `CLAUDE_CONFIG_DIR` → Anthropic's browser → `claude auth status` confirms → table updates.

**Account per project (US-006):** the "Automatic" agent receives the `cwd` in `session/new` → `ProjectProfileStore` returns the pinned profile, or the last used one, or the default → the session proceeds with that profile; pinned-profile agents record "last used".

## Implementation Approach

### User Story Mapping

**US-001: Chat with the subscription without a terminal**: Files: whole `bridge` module, `AcpJsonSync`. Key: `AcpAgent`, `ClaudeProcess`, `StreamJsonMapper`, `PermissionBroker`. Dependencies: `claude` ≥ 2.1.318 installed. Testing: unit tests for mapping and protocol with fixed JSON; fake `claude` process; manual script in Air.

**US-002: Register accounts with a name**: Files: `ProfileStore`, `ProfileService`, `ConfigDirLinker`, `AgentSeatsConfigurable`. Testing: unit tests of store and linker (temporary folder); lightweight test of the settings page.

**US-003: Simultaneous tabs per account**: Files: `AcpJsonSync` (one entry per profile), `SessionManager` (several sessions per bridge). Testing: sync unit test; manual SC-001.

**US-004: See the account of the tab**: Files: `AcpJsonSync` (name of the agent "Claude Code · <profile>"), `AcpAgent` (initial notice on the "Automatic" agent with the chosen profile). Testing: unit; manual.

**US-005: Sign in and out through the official login**: Files: `ClaudeCli`, `LoginDialog`, `AgentSeatsConfigurable`. Testing: unit test of the `auth status` parser; manual with a real login.

**US-006: Account suggested per project**: Files: `ProjectProfileStore`, `ProjectSeatConfigurable`, `AcpAgent` (the "Automatic" agent). Testing: resolution unit tests.

**US-007: Interface in English and Portuguese**: Files: plugin and bridge bundles. Testing: test that compares the keys of the two files of each bundle (SC-005).

## Integration Points

- **JetBrains Air**: only through the documented `acp.json` and the ACP v1 protocol; no internal API.
- **Claude Code CLI**: documented flags `-p`, `--input-format/--output-format stream-json`, `--verbose`, `--include-partial-messages`, `--session-id`, `--resume`, `--permission-mode`, `--permission-prompt-tool`, `--mcp-config`, `--settings`; commands `auth login|logout|status`; variable `CLAUDE_CONFIG_DIR`.
- **IDE MCP**: when Air sends `mcpServers` in `session/new` (option `use_idea_mcp`), the bridge passes them on to `claude` in the same `--mcp-config`.
- **IntelliJ Platform**: `applicationConfigurable`, `projectConfigurable`, services, `postStartupActivity`, `notificationGroup`, `DynamicBundle`, `GeneralCommandLine`, `BrowserUtil`.

## Technical Constraints

- Never read, copy, log or transmit credentials or tokens; the bridge log masks the MCP server token.
- Run only the `claude` installed by the user, without changing the binary or removing login methods; no Agent SDK or `claude-agent-acp`.
- Public name without "Claude", "Anthropic", "Air", "JetBrains", "IntelliJ" or "Plugin", up to 30 characters: **Agent Seats** (id `br.com.ksfreitas.agentseats`). Texts may say that the plugin "runs Claude Code".
- No `@Internal` platform APIs (`verifyPlugin` fails on them).
- The MCP server listens only on `127.0.0.1` and requires the token.
- The bridge's stdout carries only ACP; logs go to `~/.agentseats/logs/` and stderr.
- Comments in English; interface texts only in the bundles.

## Risks & Mitigations

| Risk | Impact | Mitigation |
|---|---|---|
| Air negotiates only ACP v2 | The bridge does not connect | Phase 1 is a skeleton that records Air's real `initialize`; version negotiation allows answering `1`. If Air refuses, the migration to v2 comes before the other phases. |
| Format of the `--permission-prompt-tool` input not documented | Permissions wrongly matched | Defensive reading; log of the real format; early manual test (broker phase). |
| Air does not apply `acp.json` without restarting | Friction when creating a profile | Notification with a "Restart the IDE" action. |
| Directory link failing (Windows without junction, different file system) | Skills or plugins not shared in a profile | Warning in the plugin; the profile keeps working. |
| `claude auth login` requires an interactive terminal | Login through the dialog fails | Code field in the dialog; alternative of copying the command. |
| Changes in the stream-json format | Incomplete mapping | Unknown types are ignored and logged; tests with recorded real samples. |
| Air does not pass `env` to the agent | Wrong profile | The bridge does not depend on `env`: profile and language go in `args`. |
| Many `claude` processes open | Memory | One process per active session, ended when the session closes or the bridge ends. |
| Interpretation of Anthropic's terms | Publication blocked | Rules of Decision 2 of the spec; written confirmation before publishing. |

## Open Questions

None that blocks the plan. Items to confirm during implementation, already covered by risks and phases: the ACP version that Air negotiates, the real format of the permission tool input and whether Air requires a restart after editing `acp.json`.

## Next Steps

1. Review this architecture.
2. Resolve any open questions.
3. Run `/codeadvisor-dev:plan`.
