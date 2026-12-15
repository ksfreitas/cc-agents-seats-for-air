# Contracts: Claude Code no chat do Air com várias contas

Todos os JSON são lidos e escritos com a API de árvore do `kotlinx-serialization-json` (`JsonElement`), em UTF-8. Campos desconhecidos são preservados ao reescrever arquivos e ignorados ao ler mensagens.

## Data Models

### Arquivos em `~/.agentseats/` (`AgentSeatsPaths.home`)

`home = <user.home>/.agentseats`. Subpastas: `profiles/<id>/claude` (CLAUDE_CONFIG_DIR do perfil), `logs/`, `run/` (arquivos temporários de sessão, permissão só do dono).

#### `profiles.json` — perfis e preferências globais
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
Regras:
- `id`: `^[a-z0-9-]{1,48}$`, imutável; gerado como slug do nome (minúsculas, sem acentos, não alfanuméricos → `-`, máx. 40) + `-` + 4 hex aleatórios. O perfil `default` sempre existe e não pode ser removido.
- `name`: sem espaços nas pontas, 1 a 40 caracteres, sem `·`, único sem diferenciar maiúsculas.
- `configDir`: `null` significa `~/.claude` (não define `CLAUDE_CONFIG_DIR`); caminho absoluto com `/`.
- `claudePath`: `null` = localizar automaticamente (ver ClaudeLocator).
- `defaultProfileId`: perfil usado pelo agente Automático quando o projeto não tem fixo nem último.
- Arquivo ausente: criar com o perfil `default` (nome vindo do bundle do plugin).

#### `projects.json` — conta por projeto
```json
{
  "version": 1,
  "projects": {
    "c:/users/me/github/vitalis": { "pinned": "ksfreitas-4f2a", "last": "ksfreitas-4f2a", "updatedAt": "2026-12-13T12:10:00Z" }
  }
}
```
- Chave = caminho normalizado: absoluto, `toRealPath()` quando existe, separador `/`, sem `/` final; no Windows, tudo em minúsculas.
- Resolução do agente Automático: `pinned` se existir e o perfil existir → senão `last` se o perfil existir → senão `defaultProfileId`.
- Agentes de perfil fixo gravam `last` no `session/new`.

#### `state.json` — controle do plugin
```json
{ "version": 1, "acpKeys": ["Claude Code · Pessoal", "Claude Code · KSFREITAS", "Claude Code · Automático"] }
```
- Lista das chaves de `agent_servers` que o plugin criou; só elas são alteradas ou removidas.

#### Escrita e concorrência (`JsonFiles`)
- Ler: arquivo ausente → valor padrão; JSON inválido → renomear para `<arquivo>.corrupt-<timestamp>` e usar o padrão.
- Escrever: trava exclusiva em `<arquivo>.lock` (`FileChannel.lock`), gravar `<arquivo>.tmp`, `Files.move(ATOMIC_MOVE, REPLACE_EXISTING)` (fallback sem ATOMIC_MOVE).
- Atualização = `update(path) { old -> new }` sob a mesma trava.

### Entrada no `~/.jetbrains/acp.json`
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
- Nome do agente: `"Claude Code · " + profile.name`; Automático: `"Claude Code · " + bundle(acp.agent.auto)` (`Automatic` / `Automático`).
- `command`: `<java.home>/bin/java` (`java.exe` no Windows) do runtime da IDE.
- `use_idea_mcp` = `profiles.json.useIdeMcp`.
- Sincronizar: ler o arquivo (ausente → `{}`); remover as chaves de `state.acpKeys` que não estão mais na lista desejada; escrever as desejadas; preservar todas as demais chaves e campos; backup `acp.json.bak` antes da primeira alteração em cada sincronização; atualizar `state.acpKeys`. Só escrever se o conteúdo mudou; retornar `changed: Boolean`.

## API Contracts

### Linha de comando da bridge
```
java -jar agentseats-bridge.jar --profile <id|auto> [--locale <BCP47>] [--home <path>]
```
- `--home` só para testes (padrão `~/.agentseats`).
- Saída: stdout só ACP; logs em `<home>/logs/bridge-<profile>.log` (rotação simples: >5 MB → `.1`) e stderr.

### ACP v1 (bridge = agente; transporte stdio, uma mensagem JSON por linha, sem quebras internas)

Erros JSON-RPC: `-32700` parse, `-32600` requisição inválida, `-32601` método desconhecido, `-32602` parâmetros inválidos, `-32603` erro interno.

**initialize**
Request: `{"jsonrpc":"2.0","id":0,"method":"initialize","params":{"protocolVersion":1,"clientCapabilities":{...},"clientInfo":{...}}}`
Response (sempre `protocolVersion: 1`):
```json
{"jsonrpc":"2.0","id":0,"result":{
  "protocolVersion":1,
  "agentCapabilities":{"loadSession":false,"promptCapabilities":{"image":false,"audio":false,"embeddedContext":true},"mcpCapabilities":{"http":true,"sse":true}},
  "authMethods":[],
  "agentInfo":{"name":"agent-seats","title":"Agent Seats","version":"<versão>"}
}}
```
Registrar no log o `params` recebido (versão e capacidades do Air).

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
- `cwd` ausente ou relativo → `-32602`.
- Resolve o perfil (fixo ou Automático) nesse momento e grava `last` em `projects.json`. Perfil inexistente → `-32602` com mensagem i18n.
- O `sessionId` também é o `--session-id` do `claude`.

**session/prompt**
Request params: `{"sessionId":"...","prompt":[ContentBlock...]}`. Response: `{"stopReason":"end_turn|max_tokens|max_turn_requests|refusal|cancelled"}`.
- Sessão desconhecida → `-32602`. Prompt com outro em andamento na mesma sessão → `-32603` ("turn already running").
- Conversão do prompt para o texto da mensagem do `claude`:
  - `{"type":"text","text":t}` → `t`
  - `{"type":"resource_link","uri":u,"name":n}` → `@<caminho>` se `u` é `file://` (converter para caminho do sistema), senão `[n](u)`
  - `{"type":"resource","resource":{"uri":u,"text":t}}` → bloco `\n<file path="<caminho>">\n` + `t` + `\n</file>\n`
  - Outros tipos → ignorados (log).
  - Blocos unidos com `\n\n`.

**session/cancel** (notificação) `{"sessionId":"..."}` — ver Session state.

**session/set_mode** `{"sessionId":"...","modeId":"default|acceptEdits|plan"}` → `{}`; envia `current_mode_update`. Modo inválido → `-32602`.

**Notificações session/update enviadas** (`{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"...","update":{...}}}`):
- `{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"..."}}`
- `{"sessionUpdate":"agent_thought_chunk","content":{"type":"text","text":"..."}}`
- `{"sessionUpdate":"tool_call","toolCallId":"<tool_use id>","title":"...","kind":"...","status":"pending","content":[...],"locations":[{"path":"..."}],"rawInput":{...}}`
- `{"sessionUpdate":"tool_call_update","toolCallId":"...","status":"in_progress|completed|failed","content":[...]}` (`content` opcional; quando enviado substitui o anterior)
- `{"sessionUpdate":"plan","entries":[{"content":"...","priority":"medium","status":"pending|in_progress|completed"}]}`
- `{"sessionUpdate":"current_mode_update","currentModeId":"..."}`
- Conteúdo de tool_call: `{"type":"diff","path":"...","oldText":"..."|null,"newText":"..."}` ou `{"type":"content","content":{"type":"text","text":"..."}}`.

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
Respostas: `{"outcome":{"outcome":"selected","optionId":"allow_once"}}` → permitir; `allow_always` → permitir e lembrar o `tool_name` na sessão; `reject_once`, `cancelled`, erro ou qualquer outra coisa → negar.

### Comando do `claude` (`ClaudeCommand`)
```
<claudePath> -p
  --input-format stream-json --output-format stream-json --verbose --include-partial-messages
  (--session-id <uuid> | --resume <uuid>)
  --permission-mode <default|acceptEdits|plan>
  --mcp-config <home>/run/<uuid>-mcp.json
  --permission-prompt-tool mcp__agentseats__approve
  [--settings <user.home>/.claude/settings.json]      # só se configDir != null e o arquivo existir
```
- Diretório de trabalho: `cwd` da sessão.
- Env: herdado, mais `CLAUDE_CONFIG_DIR=<configDir>` quando `configDir != null`; remover `CLAUDE_CONFIG_DIR` herdado quando `configDir == null`. Nunca definir `ANTHROPIC_API_KEY` nem tokens.
- `--session-id` no primeiro início; `--resume` nos reinícios.

### Linha de entrada (stdin do `claude`)
```json
{"type":"user","message":{"role":"user","content":[{"type":"text","text":"<texto convertido>"}]},"parent_tool_use_id":null}
```

### Mapeamento stream-json → ACP (`StreamJsonMapper`)
| Evento do `claude` | Ação |
|---|---|
| `{"type":"system","subtype":"init",...}` | log (`session_id`, `model`, `claude_code_version`, `mcp_servers`) |
| `{"type":"stream_event","event":{"type":"message_start","message":{"id":M}}}` | marca mensagem M como transmitida |
| `stream_event` `content_block_delta` com `delta.type=="text_delta"` | `agent_message_chunk` com `delta.text` |
| `stream_event` `content_block_delta` com `delta.type=="thinking_delta"` | `agent_thought_chunk` com `delta.thinking` |
| outros `stream_event` | ignorar |
| `{"type":"assistant","message":{"id":M,"content":[...]}}` | para cada bloco: `text`/`thinking` só se M não foi transmitida (mesmos chunks); `tool_use` → `tool_call` (ver tabela de ferramentas), uma vez por `id` |
| `{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":T,"content":C,"is_error":E}]}}` | `tool_call_update` T com `status` `failed` se E, senão `completed`; conteúdo de texto (C string, ou concatenação dos blocos `text`) truncado em 4000 caracteres, só para kinds `execute`, `search`, `fetch`, `think`, `other` |
| `{"type":"result","subtype":S,"is_error":E,...}` | fim do turno → `stopReason` |
| `{"type":"system","subtype":"api_retry"|...}` | log |
| linha não-JSON ou tipo desconhecido | log, ignorar |

`stopReason`: `S=="success"` → `end_turn`; `error_max_turns` → `max_turn_requests`; outros erros → `agent_message_chunk` com texto i18n `turn.error` + `S`, depois `end_turn`; processo terminou sem `result` → `agent_message_chunk` i18n `process.exited` (código de saída + últimas 20 linhas do stderr, sem tokens) e `end_turn`; turno cancelado → `cancelled`.

### Ferramentas do Claude → tool_call (`ToolCallMapper`)
| `name` | `kind` | `title` | `content` / `locations` |
|---|---|---|---|
| `Read` | `read` | `Read <file_path relativo ao cwd>` | locations `[{path:file_path}]` |
| `Edit` | `edit` | `Edit <rel>` | diff `{path:file_path, oldText:old_string, newText:new_string}` |
| `MultiEdit` | `edit` | `Edit <rel>` | um diff por item de `edits` |
| `Write` | `edit` | `Write <rel>` | diff `{path, oldText: conteúdo atual do arquivo se existir e < 1 MB, senão null, newText: content}` |
| `NotebookEdit` | `edit` | `Edit <rel de notebook_path>` | locations |
| `Bash` | `execute` | `description` ou `command` (máx. 120 caracteres) | content texto `` ```\n<command>\n``` `` |
| `Glob`, `Grep` | `search` | `<name>: <pattern>` | — |
| `WebFetch` | `fetch` | `Fetch <url>` | — |
| `WebSearch` | `fetch` | `Search: <query>` | — |
| `Task`, `Agent` | `think` | `description` ou `Task` | — |
| `TodoWrite` | (não emite tool_call) | — | emite `plan`: `todos[].content` → `content`, `status` mapeado (`pending`, `in_progress`, `completed`) |
| `ExitPlanMode` | `switch_mode` | i18n `tool.exitPlan` | content texto com `plan` |
| `mcp__<srv>__<tool>` | `other` | `<srv>: <tool>` | — |
| qualquer outro | `other` | `name` | — |

Todos incluem `rawInput` = `input`. Caminhos em `locations` e diffs são absolutos.

## Integration Contracts

### Servidor MCP de permissão (`McpPermissionServer`)
- Escuta `127.0.0.1:<porta livre>`, rota única `POST /mcp`. Token: 32 bytes aleatórios em hex. `Authorization` diferente de `Bearer <token>` → 401. `GET`/`DELETE` → 405. Corpo não-JSON → 400.
- Arquivo `--mcp-config` (`<home>/run/<uuid>-mcp.json`, apagado ao fim da sessão):
```json
{"mcpServers":{
  "agentseats":{"type":"http","url":"http://127.0.0.1:<porta>/mcp","headers":{"Authorization":"Bearer <token>"}},
  "<nome do Air>":{"command":"...","args":[...],"env":{"K":"V"}}
}}
```
  Servidores do Air (`session/new.mcpServers`): stdio `{name,command,args,env:[{name,value}]}` → `{"command","args","env":{name:value}}`; http/sse `{type,name,url,headers:[{name,value}]}` → `{"type","url","headers":{}}`. Nome `agentseats` do Air é ignorado.
- JSON-RPC (resposta `Content-Type: application/json`):
  - `initialize` → `{"protocolVersion":<o pedido, se em ["2025-11-25","2025-06-18","2025-03-26"], senão "2025-06-18">,"capabilities":{"tools":{}},"serverInfo":{"name":"agentseats","version":"<versão>"}}`
  - notificações (sem `id`, ex.: `notifications/initialized`) → HTTP 202 sem corpo
  - `ping` → `{}`
  - `tools/list` → `{"tools":[{"name":"approve","description":"Asks the user in the IDE chat whether a tool call may run.","inputSchema":{"type":"object","properties":{"tool_name":{"type":"string"},"input":{"type":"object"},"tool_use_id":{"type":"string"}},"required":["tool_name","input"]}}]}`
  - `tools/call` `{"name":"approve","arguments":{...}}` → bloqueia até a decisão e responde `{"content":[{"type":"text","text":"<decisão>"}]}`, com `<decisão>` = `{"behavior":"allow","updatedInput":<input>}` ou `{"behavior":"deny","message":"<i18n perm.denied>"}`
  - outro método → erro `-32601`
- Leitura defensiva de `arguments`: `tool_name` (ou `toolName`), `input` (ou `tool_input`), `tool_use_id` (ou `toolUseId`); registrar no log as chaves recebidas (não os valores).
- Associação ao tool_call: por `tool_use_id`; sem ele, o tool_call mais recente da sessão com o mesmo nome ainda sem resultado; sem nenhum, criar um tool_call novo com id `perm-<n>`.
- Se `tool_name` está em "permitir sempre" da sessão → permitir sem perguntar.

### `ClaudeLocator` (shared)
Ordem: `profiles.json.claudePath` (se executável) → `PATH` (`claude`, no Windows `claude.exe`, `claude.cmd`) → `~/.local/bin/claude[.exe]` → `~/.claude/local/claude[.exe]`. Não encontrado → `null`.

### `claude --version`
Saída `"<x.y.z> (Claude Code)"`; versão mínima **2.1.318**. Menor ou ilegível → aviso.

### `claude auth status` (env do perfil)
- Saída JSON (padrão), campos usados: `authMethod`, `loginExpiresAt` (string ISO ou número epoch ms; pode ser `null`), `configDirectory`.
- Estado: código de saída ≠ 0 ou `authMethod == "none"` → `DISCONNECTED`; `loginExpiresAt` no passado → `EXPIRED`; senão `CONNECTED` com `authMethod`. Falha ao executar ou JSON inválido → `UNKNOWN`.
- A bridge consulta antes de iniciar o `claude` de uma sessão (cache de 60 s por perfil); se não estiver `CONNECTED`, responde ao prompt com `agent_message_chunk` i18n `profile.notConnected` (nome do perfil e o caminho Configurações > Ferramentas > Agent Seats) e `end_turn`.

### `claude auth login` / `claude auth logout`
- Executados com o env do perfil, sem argumentos extras. O diálogo mostra a saída, torna URLs clicáveis (`BrowserUtil.browse`), oferece um campo que envia texto + `\n` ao stdin e, ao terminar, consulta `auth status`. Tempo máximo do login: 10 min.

## State Transitions

**Sessão (bridge)**
- `Idle` --session/prompt--> `Running`
- `Running` --result--> `Idle`
- `Running` --session/cancel--> `Cancelling` --(processo encerrado; permissões pendentes negadas; prompt responde `cancelled`)--> `Idle` (processo `Dead`)
- `Running` --processo terminou sem result--> `Idle` (processo `Dead`)

**Processo `claude` da sessão**
- `NotStarted` --primeiro prompt--> `Alive` (`--session-id`)
- `Alive` --cancel / morte / modo alterado em `Idle`--> `Dead`
- `Dead` --próximo prompt--> `Alive` (`--resume`)
- `set_mode` durante `Running` → aplicar quando o turno terminar (encerrar e reiniciar no próximo prompt).
- Fim da bridge (stdin do ACP fechou) → encerrar todos os processos e apagar arquivos de `run/`.

**Login do perfil (plugin)**
- `DISCONNECTED` --Entrar--> `LOGGING_IN` --auth status ok--> `CONNECTED`
- `LOGGING_IN` --falha/cancelado/tempo--> `DISCONNECTED`
- `CONNECTED` --Sair--> `DISCONNECTED`
- `CONNECTED` --expirou--> `EXPIRED` --Entrar--> `LOGGING_IN`
