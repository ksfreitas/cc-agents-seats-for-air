# Contracts: Claude Code in the Air chat with multiple accounts

All JSON is read and written with the `kotlinx-serialization-json` tree API (`JsonElement`), in UTF-8. Unknown fields are preserved when files are rewritten and ignored when messages are read.

## Data Models

### Files in `~/.agentseats/` (`AgentSeatsPaths.home`)

`home = <user.home>/.agentseats`. Subfolders: `profiles/<id>/claude` (CLAUDE_CONFIG_DIR of the profile), `logs/`, `run/` (temporary session files, owner-only permissions).

#### `profiles.json` — profiles and global preferences
```json
{
  "version": 1,
  "defaultProfileId": "default",
  "claudePath": null,
  "useIdeMcp": true,
  "profiles": [
    { "id": "default", "name": "Pessoal", "configDir": null, "createdAt": "2026-12-13T12:00:00Z" },
    { "id": "ksfreitas-4f2a", "name": "KSFREITAS", "configDir": "C:/Users/me/.agentseats/profiles/ksfreitas-4f2a/claude", "createdAt": "2026-12-13T12:05:00Z" }
  ]
}
```
Rules:
- `id`: `^[a-z0-9-]{1,48}$`, immutable; generated as a slug of the name (lowercase, no accents, non-alphanumeric characters → `-`, max. 40) + `-` + 4 random hex characters. The `default` profile always exists and cannot be removed.
- `name`: no spaces at the ends, 1 to 40 characters, no `·`, unique regardless of case.
- `configDir`: `null` means `~/.claude` (does not set `CLAUDE_CONFIG_DIR`); absolute path with `/`.
- `claudePath`: `null` = locate automatically (see ClaudeLocator).
- `defaultProfileId`: profile used by the Automatic agent when the project has neither a pinned nor a last-used profile.
- Missing file: create it with the `default` profile (name coming from the plugin bundle).

#### `projects.json` — account per project
```json
{
  "version": 1,
  "projects": {
    "c:/users/me/github/vitalis": { "pinned": "ksfreitas-4f2a", "last": "ksfreitas-4f2a", "updatedAt": "2026-12-13T12:10:00Z" }
  }
}
```
- Key = normalized path: absolute, `toRealPath()` when it exists, `/` separator, no trailing `/`; on Windows, everything in lowercase.
- Automatic agent resolution: `pinned` if it exists and the profile exists → otherwise `last` if the profile exists → otherwise `defaultProfileId`.
- Pinned-profile agents write `last` in `session/new`.

#### `state.json` — plugin control
```json
{ "version": 1, "acpKeys": ["Claude Code · Pessoal", "Claude Code · KSFREITAS", "Claude Code · Automático"] }
```
- List of the `agent_servers` keys that the plugin created; only those are changed or removed.

#### Writing and concurrency (`JsonFiles`)
- Reading: missing file → default value; invalid JSON → rename to `<file>.corrupt-<timestamp>` and use the default.
- Writing: exclusive lock on `<file>.lock` (`FileChannel.lock`), write `<file>.tmp`, `Files.move(ATOMIC_MOVE, REPLACE_EXISTING)` (fallback without ATOMIC_MOVE).
- Update = `update(path) { old -> new }` under the same lock.

### Entry in `~/.jetbrains/acp.json`
```json
{
  "agent_servers": {
    "Claude Code · KSFREITAS": {
      "command": "C:/Program Files/JetBrains/IntelliJ IDEA 2026.2/jbr/bin/java.exe",
      "args": ["-Dfile.encoding=UTF-8", "-jar", "C:/Users/me/AppData/Roaming/JetBrains/IntelliJIdea2026.3/plugins/agent-seats/bridge/agentseats-bridge.jar", "--profile", "ksfreitas-4f2a", "--locale", "pt-BR"],
      "use_idea_mcp": true,
      "use_custom_mcp": true
    },
    "Claude Code · Automático": {
      "command": "...java.exe",
      "args": ["-Dfile.encoding=UTF-8", "-jar", "...agentseats-bridge.jar", "--profile", "auto", "--locale", "pt-BR"],
      "use_idea_mcp": true,
      "use_custom_mcp": true
    }
  }
}
```
- Agent name: `"Claude Code · " + profile.name`; Automatic: `"Claude Code · " + bundle(acp.agent.auto)` (`Automatic` / `Automático`).
- `command`: `<java.home>/bin/java` (`java.exe` on Windows) of the IDE runtime.
- `use_idea_mcp` = `profiles.json.useIdeMcp`.
- Sync: read the file (missing → `{}`); remove the keys in `state.acpKeys` that are no longer in the desired list; write the desired ones; preserve all other keys and fields; backup `acp.json.bak` before the first change in each sync; update `state.acpKeys`. Only write if the content changed; return `changed: Boolean`.

## API Contracts

### Bridge command line
```
java -jar agentseats-bridge.jar --profile <id|auto> [--locale <BCP47>] [--home <path>]
```
- `--home` only for tests (default `~/.agentseats`).
- Output: stdout only ACP; logs in `<home>/logs/bridge-<profile>.log` (simple rotation: >5 MB → `.1`) and stderr.

### ACP v1 (bridge = agent; stdio transport, one JSON message per line, no internal line breaks)

JSON-RPC errors: `-32700` parse, `-32600` invalid request, `-32601` unknown method, `-32602` invalid parameters, `-32603` internal error.

**initialize**
Request: `{"jsonrpc":"2.0","id":0,"method":"initialize","params":{"protocolVersion":1,"clientCapabilities":{...},"clientInfo":{...}}}`
Response (always `protocolVersion: 1`):
```json
{"jsonrpc":"2.0","id":0,"result":{
  "protocolVersion":1,
  "agentCapabilities":{"loadSession":false,"promptCapabilities":{"image":false,"audio":false,"embeddedContext":true},"mcpCapabilities":{"http":true,"sse":true}},
  "authMethods":[],
  "agentInfo":{"name":"agent-seats","title":"Agent Seats","version":"<version>"}
}}
```
Log the `params` received (Air's version and capabilities).

**session/new**
Request params: `{"cwd":"/abs/path","mcpServers":[ ... ]}`
Response:
```json
{"sessionId":"<uuid v4>","modes":{"currentModeId":"default","availableModes":[
  {"id":"default","name":"<i18n mode.default>","description":"<i18n mode.default.desc>"},
  {"id":"acceptEdits","name":"<i18n mode.acceptEdits>","description":"<i18n mode.acceptEdits.desc>"},
  {"id":"plan","name":"<i18n mode.plan>","description":"<i18n mode.plan.desc>"}
]}}
```
- `cwd` missing or relative → `-32602`.
- Resolves the profile (pinned or Automatic) at that moment and writes `last` in `projects.json`. Nonexistent profile → `-32602` with an i18n message.
- The `sessionId` is also the `--session-id` of `claude`.

**session/prompt**
Request params: `{"sessionId":"...","prompt":[ContentBlock...]}`. Response: `{"stopReason":"end_turn|max_tokens|max_turn_requests|refusal|cancelled"}`.
- Unknown session → `-32602`. A prompt while another one is in progress in the same session → `-32603` ("turn already running").
- Conversion of the prompt to the text of the `claude` message:
  - `{"type":"text","text":t}` → `t`
  - `{"type":"resource_link","uri":u,"name":n}` → `@<path>` if `u` is `file://` (convert to the system path), otherwise `[n](u)`
  - `{"type":"resource","resource":{"uri":u,"text":t}}` → block `\n<file path="<path>">\n` + `t` + `\n</file>\n`
  - Other types → ignored (logged).
  - Blocks joined with `\n\n`.

**session/cancel** (notification) `{"sessionId":"..."}` — see Session state.

**session/set_mode** `{"sessionId":"...","modeId":"default|acceptEdits|plan"}` → `{}`; sends `current_mode_update`. Invalid mode → `-32602`.

**Notifications session/update sent** (`{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"...","update":{...}}}`):
- `{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"..."}}`
- `{"sessionUpdate":"agent_thought_chunk","content":{"type":"text","text":"..."}}`
- `{"sessionUpdate":"tool_call","toolCallId":"<tool_use id>","title":"...","kind":"...","status":"pending","content":[...],"locations":[{"path":"..."}],"rawInput":{...}}`
- `{"sessionUpdate":"tool_call_update","toolCallId":"...","status":"in_progress|completed|failed","content":[...]}` (`content` optional; when sent it replaces the previous one)
- `{"sessionUpdate":"plan","entries":[{"content":"...","priority":"medium","status":"pending|in_progress|completed"}]}`
- `{"sessionUpdate":"current_mode_update","currentModeId":"..."}`
- tool_call content: `{"type":"diff","path":"...","oldText":"..."|null,"newText":"..."}` or `{"type":"content","content":{"type":"text","text":"..."}}`.

**session/request_permission** (bridge → Air)
```json
{"jsonrpc":"2.0","id":<n>,"method":"session/request_permission","params":{
  "sessionId":"...",
  "toolCall":{"toolCallId":"...","title":"...","kind":"edit","status":"pending","content":[...],"rawInput":{...}},
  "options":[
    {"optionId":"allow_once","name":"<i18n perm.allowOnce>","kind":"allow_once"},
    {"optionId":"allow_always","name":"<i18n perm.allowAlways>","kind":"allow_always"},
    {"optionId":"reject_once","name":"<i18n perm.reject>","kind":"reject_once"}
  ]}}
```
Responses: `{"outcome":{"outcome":"selected","optionId":"allow_once"}}` → allow; `allow_always` → allow and remember the `tool_name` in the session; `reject_once`, `cancelled`, error or anything else → deny.

### `claude` command (`ClaudeCommand`)
```
<claudePath> -p
  --input-format stream-json --output-format stream-json --verbose --include-partial-messages
  (--session-id <uuid> | --resume <uuid>)
  --permission-mode <default|acceptEdits|plan>
  --mcp-config <home>/run/<uuid>-mcp.json
  --permission-prompt-tool mcp__agentseats__approve
  [--settings <user.home>/.claude/settings.json]      # only if configDir != null and the file exists
```
- Working directory: `cwd` of the session.
- Env: inherited, plus `CLAUDE_CONFIG_DIR=<configDir>` when `configDir != null`; remove the inherited `CLAUDE_CONFIG_DIR` when `configDir == null`. Never set `ANTHROPIC_API_KEY` or tokens.
- `--session-id` on the first start; `--resume` on restarts.

### Input line (stdin of `claude`)
```json
{"type":"user","message":{"role":"user","content":[{"type":"text","text":"<converted text>"}]},"parent_tool_use_id":null}
```

### Mapping stream-json → ACP (`StreamJsonMapper`)
| `claude` event | Action |
|---|---|
| `{"type":"system","subtype":"init",...}` | log (`session_id`, `model`, `claude_code_version`, `mcp_servers`) |
| `{"type":"stream_event","event":{"type":"message_start","message":{"id":M}}}` | marks message M as streamed |
| `stream_event` `content_block_delta` with `delta.type=="text_delta"` | `agent_message_chunk` with `delta.text` |
| `stream_event` `content_block_delta` with `delta.type=="thinking_delta"` | `agent_thought_chunk` with `delta.thinking` |
| other `stream_event` | ignore |
| `{"type":"assistant","message":{"id":M,"content":[...]}}` | for each block: `text`/`thinking` only if M was not streamed (same chunks); `tool_use` → `tool_call` (see the tools table), once per `id` |
| `{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":T,"content":C,"is_error":E}]}}` | `tool_call_update` T with `status` `failed` if E, otherwise `completed`; text content (C string, or concatenation of the `text` blocks) truncated to 4000 characters, only for kinds `execute`, `search`, `fetch`, `think`, `other` |
| `{"type":"result","subtype":S,"is_error":E,...}` | end of turn → `stopReason` |
| `{"type":"system","subtype":"api_retry"|...}` | log |
| non-JSON line or unknown type | log, ignore |

`stopReason`: `S=="success"` → `end_turn`; `error_max_turns` → `max_turn_requests`; other errors → `agent_message_chunk` with i18n text `turn.error` + `S`, then `end_turn`; process ended without `result` → `agent_message_chunk` i18n `process.exited` (exit code + last 20 lines of stderr, without tokens) and `end_turn`; cancelled turn → `cancelled`.

### Claude tools → tool_call (`ToolCallMapper`)
| `name` | `kind` | `title` | `content` / `locations` |
|---|---|---|---|
| `Read` | `read` | `Read <file_path relative to cwd>` | locations `[{path:file_path}]` |
| `Edit` | `edit` | `Edit <rel>` | diff `{path:file_path, oldText:old_string, newText:new_string}` |
| `MultiEdit` | `edit` | `Edit <rel>` | one diff per item of `edits` |
| `Write` | `edit` | `Write <rel>` | diff `{path, oldText: current file content if it exists and is < 1 MB, else null, newText: content}` |
| `NotebookEdit` | `edit` | `Edit <notebook_path relative to cwd>` | locations |
| `Bash` | `execute` | `description` or `command` (max. 120 characters) | text content `` ```\n<command>\n``` `` |
| `Glob`, `Grep` | `search` | `<name>: <pattern>` | — |
| `WebFetch` | `fetch` | `Fetch <url>` | — |
| `WebSearch` | `fetch` | `Search: <query>` | — |
| `Task`, `Agent` | `think` | `description` or `Task` | — |
| `TodoWrite` | (does not emit tool_call) | — | emits `plan`: `todos[].content` → `content`, `status` mapped (`pending`, `in_progress`, `completed`) |
| `ExitPlanMode` | `switch_mode` | i18n `tool.exitPlan` | text content with `plan` |
| `mcp__<srv>__<tool>` | `other` | `<srv>: <tool>` | — |
| any other | `other` | `name` | — |

All include `rawInput` = `input`. Paths in `locations` and diffs are absolute.

## Integration Contracts

### Permission MCP server (`McpPermissionServer`)
- Listens on `127.0.0.1:<free port>`, single route `POST /mcp`. Token: 32 random bytes in hex. `Authorization` other than `Bearer <token>` → 401. `GET`/`DELETE` → 405. Non-JSON body → 400.
- `--mcp-config` file (`<home>/run/<uuid>-mcp.json`, deleted at the end of the session):
```json
{"mcpServers":{
  "agentseats":{"type":"http","url":"http://127.0.0.1:<port>/mcp","headers":{"Authorization":"Bearer <token>"}},
  "<name from Air>":{"command":"...","args":[...],"env":{"K":"V"}}
}}
```
  Servers from Air (`session/new.mcpServers`): stdio `{name,command,args,env:[{name,value}]}` → `{"command","args","env":{name:value}}`; http/sse `{type,name,url,headers:[{name,value}]}` → `{"type","url","headers":{}}`. Name `agentseats` from Air is ignored.
- JSON-RPC (response `Content-Type: application/json`):
  - `initialize` → `{"protocolVersion":<the requested one, if it is in ["2025-11-25","2025-06-18","2025-03-26"], otherwise "2025-06-18">,"capabilities":{"tools":{}},"serverInfo":{"name":"agentseats","version":"<version>"}}`
  - notifications (no `id`, e.g. `notifications/initialized`) → HTTP 202 with no body
  - `ping` → `{}`
  - `tools/list` → `{"tools":[{"name":"approve","description":"Asks the user in the IDE chat whether a tool call may run.","inputSchema":{"type":"object","properties":{"tool_name":{"type":"string"},"input":{"type":"object"},"tool_use_id":{"type":"string"}},"required":["tool_name","input"]}}]}`
  - `tools/call` `{"name":"approve","arguments":{...}}` → blocks until the decision and answers `{"content":[{"type":"text","text":"<decision>"}]}`, with `<decision>` = `{"behavior":"allow","updatedInput":<input>}` or `{"behavior":"deny","message":"<i18n perm.denied>"}`
  - other method → error `-32601`
- Defensive reading of `arguments`: `tool_name` (or `toolName`), `input` (or `tool_input`), `tool_use_id` (or `toolUseId`); log the received keys (not the values).
- Association with the tool_call: by `tool_use_id`; without it, the most recent tool_call of the session with the same name that still has no result; with none, create a new tool_call with id `perm-<n>`.
- If `tool_name` is in the session's "always allow" → allow without asking.

### `ClaudeLocator` (shared)
Order: `profiles.json.claudePath` (if executable) → `PATH` (`claude`, on Windows `claude.exe`, `claude.cmd`) → `~/.local/bin/claude[.exe]` → `~/.claude/local/claude[.exe]`. Not found → `null`.

### `claude --version`
Output `"<x.y.z> (Claude Code)"`; minimum version **2.1.318**. Lower or unreadable → warning.

### `claude auth status` (profile env)
- JSON output (default), fields used: `authMethod`, `loginExpiresAt` (ISO string or epoch ms number; may be `null`), `configDirectory`.
- State: exit code ≠ 0 or `authMethod == "none"` → `DISCONNECTED`; `loginExpiresAt` in the past → `EXPIRED`; otherwise `CONNECTED` with `authMethod`. Failure to run or invalid JSON → `UNKNOWN`.
- The bridge checks before starting a session's `claude` (60 s cache per profile); if it is not `CONNECTED`, it answers the prompt with `agent_message_chunk` i18n `profile.notConnected` (profile name and the path Settings > Tools > Agent Seats) and `end_turn`.

### `claude auth login` / `claude auth logout`
- Run with the profile's env, with no extra arguments. The dialog shows the output, makes URLs clickable (`BrowserUtil.browse`), offers a field that sends text + `\n` to stdin and, when it ends, checks `auth status`. Maximum login time: 10 min.

## State Transitions

**Session (bridge)**
- `Idle` --session/prompt--> `Running`
- `Running` --result--> `Idle`
- `Running` --session/cancel--> `Cancelling` --(process ended; pending permissions denied; prompt answers `cancelled`)--> `Idle` (process `Dead`)
- `Running` --process ended without result--> `Idle` (process `Dead`)

**`claude` process of the session**
- `NotStarted` --first prompt--> `Alive` (`--session-id`)
- `Alive` --cancel / death / mode changed in `Idle`--> `Dead`
- `Dead` --next prompt--> `Alive` (`--resume`)
- `set_mode` during `Running` → apply when the turn ends (end and restart on the next prompt).
- Bridge end (ACP stdin closed) → end all processes and delete the files in `run/`.

**Profile login (plugin)**
- `DISCONNECTED` --Sign in--> `LOGGING_IN` --auth status ok--> `CONNECTED`
- `LOGGING_IN` --failure/cancelled/timeout--> `DISCONNECTED`
- `CONNECTED` --Sign out--> `DISCONNECTED`
- `CONNECTED` --expired--> `EXPIRED` --Sign in--> `LOGGING_IN`
