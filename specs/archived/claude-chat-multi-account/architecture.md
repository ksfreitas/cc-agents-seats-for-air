# Architecture: Claude Code no chat do Air com várias contas

**Feature**: claude-chat-multi-account **Date**: 2026-12-13 **Branch**: `claude-chat-multi-account` **Specs**: [spec.md](spec.md), [contracts.md](contracts.md)

## Summary

Um plugin para IDEs JetBrains, chamado publicamente **Agent Seats**, registra no Air um agente ACP por conta do Claude. Cada agente é um processo próprio do projeto (a *bridge*), iniciado pelo Air via `~/.jetbrains/acp.json`. A bridge fala ACP v1 com o chat do Air e dirige o binário oficial `claude` em modo programático (`-p` com stream-json), com `CLAUDE_CONFIG_DIR` apontando para a pasta da conta. As permissões de ferramentas voltam ao chat do Air por uma ferramenta MCP local (`--permission-prompt-tool`). Não há Agent SDK, adaptador de terceiros nem acesso a credenciais.

## Technical Context

**Language/Stack**: Kotlin (JVM 21 bytecode), IntelliJ Platform Gradle Plugin 2.20.x, Gradle 9.x (wrapper), JBR/JDK 25 para compilar.
**Key Dependencies**: IntelliJ Platform 2026.2+ (`sinceBuild = 262`), `kotlinx-serialization-json` (só a API de árvore `JsonElement`, sem plugin de compilação), JDK `com.sun.net.httpserver` (servidor MCP local), JUnit 5 (bridge/shared) e JUnit 4 + `BasePlatformTestCase` (plugin).
**Storage**: arquivos JSON em `~/.agentseats/` (perfis, projetos, logs) e a entrada do Air em `~/.jetbrains/acp.json`. Estado de UI da IDE em `PersistentStateComponent` só para preferências da própria IDE.
**Testing**: testes unitários puros na bridge e no shared (mapeamentos, protocolo, arquivos); testes leves da plataforma no plugin; roteiro manual de ponta a ponta no Air (SC-001 a SC-008).
**Platform**: Windows, macOS e Linux; qualquer IDE JetBrains 2026.2+ com Air.

## Technical Decisions

### Decision 1: Bridge própria falando ACP v1, implementada à mão
**What**: Um processo JVM (`bridge`) implementa o lado agente do ACP v1 (JSON-RPC 2.0, uma mensagem por linha no stdio), só com os métodos e notificações de que o Air precisa (ver contracts.md).
**Why**: A spec exige o caminho B (sem Agent SDK). O protocolo v1 é estável e pequeno para o subconjunto necessário. Implementar à mão sobre `JsonElement` evita depender de SDKs 0.x que mudam rápido (o SDK Kotlin está em 0.36 e o v2 em "Preview"), e mantém o código previsível e testável com JSON fixo.
**Alternatives Considered**: SDK Kotlin oficial `com.agentclientprotocol:acp` (menos código, mas API instável, licença com informação conflitante e exige corrotinas); SDK Java `acp-core` (API por anotações, mesma instabilidade); ACP v2 (ainda em Preview, sem data de estável).
**Trade-offs**: Mais código de protocolo próprio; quando o v2 virar estável, será preciso migrar (a negociação de versão do ACP permite responder `1` a um cliente que pede `2`).

### Decision 2: Um processo `claude -p` longo por sessão do chat
**What**: Cada `session/new` cria uma sessão com UUID próprio; o primeiro `session/prompt` inicia `claude -p --input-format stream-json --output-format stream-json --verbose --include-partial-messages --session-id <uuid>`. Os prompts seguintes vão pelo stdin do mesmo processo. Se o processo morrer, for cancelado ou precisar de outro modo de permissão, o próximo prompt o reinicia com `--resume <uuid>`.
**Why**: É o modo programático documentado, aceita vários turnos num processo e preserva o contexto. Reiniciar com `--resume` dá cancelamento e troca de modo de forma portátil (o Java não envia SIGINT no Windows).
**Alternatives Considered**: Um processo por prompt com `--resume` (mais simples, porém lento a cada mensagem e perde servidores MCP aquecidos); protocolo de controle interno do SDK (`control_request`), não documentado para o CLI.
**Trade-offs**: Cancelar encerra o processo; a sessão continua pelo `--resume`, mas o turno cancelado fica incompleto no histórico, como no terminal.

### Decision 3: Permissões via `--permission-prompt-tool` com servidor MCP HTTP embutido na bridge
**What**: A bridge sobe um servidor MCP mínimo (Streamable HTTP, respostas JSON) em `127.0.0.1`, porta aleatória, com token aleatório no cabeçalho `Authorization`. Ele expõe uma ferramenta `approve`. O `claude` recebe esse servidor por `--mcp-config` e `--permission-prompt-tool mcp__agentseats__approve`. Cada chamada vira um `session/request_permission` no Air, e a escolha do usuário volta como `{"behavior":"allow"...}` ou `{"behavior":"deny"...}`.
**Why**: É o mecanismo documentado para decidir permissões em modo programático; o servidor dentro da bridge dispensa processos extras e comunicação entre processos.
**Alternatives Considered**: Hook `PermissionRequest` (exige um processo de hook que precisaria falar com a bridge); `--permission-mode bypassPermissions` (inseguro); servidor MCP stdio separado (mais um processo e mais um canal).
**Trade-offs**: O formato exato da entrada da ferramenta não está documentado; a bridge lê os campos de forma defensiva (`tool_name`, `input`, `tool_use_id` opcional) e registra a forma real no log para ajuste.

### Decision 4: Uma pasta de configuração por conta, com compartilhamento seletivo
**What**: O perfil "padrão" usa `~/.claude` (sem `CLAUDE_CONFIG_DIR`), aproveitando o login que já existe. Cada perfil adicional tem `~/.agentseats/profiles/<id>/claude` como `CLAUDE_CONFIG_DIR`. Nessa pasta, o plugin cria:
- `CLAUDE.md` com `@~/.claude/CLAUDE.md` (import), para compartilhar as instruções globais;
- links de diretório (junction no Windows, symlink no macOS e Linux) para `skills/`, `agents/`, `commands/` e `plugins/` de `~/.claude`;
- e a bridge passa `--settings ~/.claude/settings.json`, para compartilhar configurações e plugins habilitados.

Login (`.credentials.json` ou Keychain por pasta), `.claude.json`, `projects/` e o histórico ficam separados.
**Why**: `CLAUDE_CONFIG_DIR` é o mecanismo documentado para várias contas e realoca credenciais, sessões e configurações. Imports e links compartilham sem copiar e sem tocar em credenciais (Decision 3 da spec).
**Alternatives Considered**: Copiar arquivos (desatualiza); hardlinks de arquivo (quebram quando o Claude Code grava com renomeação atômica); `CLAUDE_CODE_OAUTH_TOKEN` por perfil (exigiria o plugin guardar tokens, proibido pela spec).
**Trade-offs**: Se o link falhar (permissões, sistema de arquivos), o perfil funciona sem o item compartilhado e o plugin avisa. Ajustes feitos por `/config` dentro de um perfil adicional ficam só nele.

### Decision 5: Registro no Air pelo `acp.json` documentado, sem APIs internas
**What**: O plugin mantém no `~/.jetbrains/acp.json` uma entrada por perfil mais uma entrada "Automático (por projeto)". Cada entrada tem `command` = java do runtime da própria IDE e `args` = `-jar <plugin>/bridge/agentseats-bridge.jar --profile <id> --locale <tag>`. O plugin só altera as chaves que ele mesmo criou (lista guardada em `~/.agentseats/state.json`), preserva o resto do arquivo e escreve de forma atômica, com backup.
**Why**: É a forma documentada de adicionar agentes ao Air. Os extension points `com.intellij.air.*` e `com.intellij.platform.acp.*` existem, mas são internos (`@Internal`) e quebrariam a revisão do Marketplace e a compatibilidade.
**Alternatives Considered**: Extension point `com.intellij.air.agent` (interno, não documentado); empacotar a bridge como executável nativo (exige build por plataforma).
**Trade-offs**: O Air pode exigir reiniciar a IDE para ver agentes novos; o plugin avisa com uma ação "Reiniciar". Se o caminho do runtime mudar (atualização da IDE), a sincronização da inicialização corrige o `acp.json`.

### Decision 6: Conta por projeto com o agente "Automático"
**What**: O Air não tem API pública para pré-selecionar o agente de uma aba. Por isso o plugin registra também "Claude Code · Automático". Ao receber `session/new` com o `cwd`, esse agente usa o perfil fixado para o projeto ou, sem ele, o último perfil usado ali. Os agentes de perfil fixo gravam "último usado" para o `cwd` a cada sessão. O perfil fixo do projeto é escolhido nas configurações de projeto do plugin.
**Why**: Atende ao FR-013 sem depender de APIs internas do Air.
**Alternatives Considered**: Forçar a seleção no chat do Air (sem API); perguntar no chat qual conta usar (atrito a cada sessão).
**Trade-offs**: A sugestão vale para o agente "Automático"; os agentes de perfil fixo continuam disponíveis para escolha explícita.

### Decision 7: Login e estado pelos comandos oficiais `claude auth`
**What**: Entrar executa `claude auth login` com o `CLAUDE_CONFIG_DIR` do perfil, mostrando a saída num diálogo com o link clicável (o navegador abre pelo próprio Claude Code). Sair executa `claude auth logout`. O estado vem de `claude auth status` (JSON: `authMethod`, `loginExpiresAt`, `configDirectory`) e do código de saída.
**Why**: O login termina no fluxo da Anthropic, e o plugin nunca vê credenciais (FR-008).
**Alternatives Considered**: Abrir uma aba do terminal da IDE (API do terminal ainda experimental); ler o arquivo de credenciais para saber o estado (proibido).
**Trade-offs**: Se o login exigir colar um código no terminal, o diálogo tem um campo que escreve no stdin do processo; se ainda assim falhar, o diálogo oferece copiar o comando para rodar no terminal.

### Decision 8: Idiomas pelo mecanismo da IDE
**What**: O plugin usa `DynamicBundle` com `messages/AgentSeatsBundle.properties` (inglês) e `AgentSeatsBundle_pt_BR.properties`. A bridge recebe a tag de idioma da IDE (`DynamicBundle.getLocale()`) por argumento e usa `ResourceBundle` próprio para os textos que aparecem no chat (opções de permissão, avisos).
**Why**: Decision 4 da spec: seguir sempre o idioma e as convenções da IDE.
**Trade-offs**: Mudar o idioma da IDE só chega à bridge depois da próxima sincronização do `acp.json` (feita na inicialização e ao salvar as configurações).

### Decision 9: JSON só pela API de árvore
**What**: Todo JSON (ACP, stream-json, MCP, arquivos) usa `JsonElement`, `buildJsonObject` e `Json.parseToJsonElement`, sem `@Serializable`.
**Why**: Dispensa o plugin de compilação de serialização e evita conflito com a versão que a plataforma IntelliJ já traz; no plugin a biblioteca é `compileOnly` (vem da plataforma), e na bridge vai dentro do jar.
**Trade-offs**: Código de leitura mais verboso, compensado por funções auxiliares no `shared`.

### Decision 10: Build com o runtime da IDE e plataforma local opcional
**What**: Wrapper do Gradle 9.x. O build roda com `JAVA_HOME` no JBR 25. A dependência da plataforma usa `local(<caminho>)` quando a propriedade `platformLocalPath` (ou a variável `AGENTSEATS_IDE_PATH`) está definida, e `intellijIdea(platformVersion)` caso contrário (CI e outras máquinas).
**Why**: Esta máquina não tem JDK nem Gradle; o JBR 25 da IDE serve, e usar a IDE instalada evita baixar cerca de 1,5 GB.
**Trade-offs**: O build local compila contra a 2026.3.1 enquanto o `sinceBuild` é 262; a verificação de compatibilidade (`verifyPlugin`) contra a 2026.2 fica para o CI ou antes da publicação.

## Architecture Overview

**Antes**: o chat do Air só aceita o Claude por JetBrains AI ou chave de API; a assinatura só funciona no terminal, e várias contas exigem trocar o login.

**Depois**: o Air lista agentes "Claude Code · <perfil>" e "Claude Code · Automático". Cada aba de chat inicia (ou reaproveita) uma bridge, que inicia um `claude` oficial com a pasta da conta. Texto, raciocínio, chamadas de ferramenta e diffs aparecem no chat nativo; pedidos de permissão aparecem na UI de permissão do Air.

### Component Structure

**New Files/Modules** (projeto Gradle com três módulos; raiz = plugin):

- `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/wrapper/*`, `gradlew`, `gradlew.bat`: build do plugin, inclui `shared` e `bridge`; `prepareSandbox` copia o jar da bridge para `<plugin>/bridge/`.
- `shared/` (Kotlin puro, JUnit 5)
  - `shared/src/main/kotlin/br/com/ksfreitas/agentseats/shared/AgentSeatsPaths.kt`: caminhos (`~/.agentseats`, perfis, logs, `state.json`, `~/.jetbrains/acp.json`).
  - `.../shared/JsonFiles.kt`: leitura e escrita atômica com trava de arquivo; auxiliares de `JsonElement`.
  - `.../shared/Profile.kt`: modelo do perfil e conversão de/para JSON.
  - `.../shared/ProfileStore.kt`: CRUD de `profiles.json`.
  - `.../shared/ProjectProfileStore.kt`: `projects.json` (perfil fixo e último usado por `cwd` normalizado).
  - `.../shared/ClaudeLocator.kt`: localiza o executável `claude` e lê a versão.
  - `.../shared/AuthStatus.kt`: executa e interpreta `claude auth status` (usado pelo plugin e pela bridge).
- `bridge/` (Kotlin puro, JUnit 5, jar único com dependências)
  - `bridge/src/main/kotlin/br/com/ksfreitas/agentseats/bridge/Main.kt`: argumentos, logs e montagem dos componentes.
  - `.../bridge/acp/AcpConnection.kt`: leitura e escrita JSON-RPC por linha, despacho, requisições de saída com id.
  - `.../bridge/acp/AcpAgent.kt`: handlers `initialize`, `session/new`, `session/prompt`, `session/cancel`, `session/set_mode`.
  - `.../bridge/acp/AcpUpdates.kt`: construtores dos `session/update`.
  - `.../bridge/claude/ClaudeCommand.kt`: monta argv e env do `claude`.
  - `.../bridge/claude/ClaudeProcess.kt`: inicia, escreve no stdin, lê o stdout por linha, encerra (interface `ClaudeRunner` para testes).
  - `.../bridge/claude/StreamJsonMapper.kt`: eventos stream-json → atualizações ACP (função pura com estado por turno).
  - `.../bridge/claude/ToolCallMapper.kt`: nome da ferramenta → `kind`, título, `locations` e conteúdo diff.
  - `.../bridge/permission/McpPermissionServer.kt`: servidor MCP HTTP (`initialize`, `tools/list`, `tools/call`).
  - `.../bridge/permission/PermissionBroker.kt`: chamada `approve` → `session/request_permission` → decisão; memória de "permitir sempre" por sessão.
  - `.../bridge/session/Session.kt`, `SessionManager.kt`: estado por sessão (perfil, cwd, modo, processo, turno atual).
  - `.../bridge/i18n/BridgeMessages.kt` + `bridge/src/main/resources/i18n/bridge.properties`, `bridge_pt_BR.properties`.
- `src/main/kotlin/br/com/ksfreitas/agentseats/` (plugin)
  - `AgentSeatsBundle.kt`: bundle de mensagens.
  - `profiles/ProfileService.kt`: serviço de aplicação sobre `ProfileStore`; cria o perfil padrão na primeira execução.
  - `profiles/ConfigDirLinker.kt`: cria a pasta do perfil, o `CLAUDE.md` com import e os links compartilhados.
  - `claude/ClaudeCli.kt`: localiza o `claude`, confere a versão, `auth status`, `auth login`, `auth logout`.
  - `acp/AcpJsonSync.kt`: mescla as entradas do plugin no `acp.json`.
  - `settings/AgentSeatsConfigurable.kt`: página Configurações > Ferramentas > Agent Seats (tabela de perfis, adicionar, renomear, remover, entrar, sair, estado, caminho do `claude`, opção de MCP da IDE).
  - `settings/ProjectSeatConfigurable.kt`: perfil fixo do projeto.
  - `settings/LoginDialog.kt`: saída do `claude auth login`, link e campo de código.
  - `startup/AgentSeatsStartup.kt`: na inicialização, sincroniza o `acp.json` e avisa se o `claude` falta ou está desatualizado.
  - `notifications/AgentSeatsNotifier.kt`.
  - `src/main/resources/META-INF/plugin.xml`, `META-INF/pluginIcon.svg`, `messages/AgentSeatsBundle.properties`, `messages/AgentSeatsBundle_pt_BR.properties`.
- `README.md`, `LICENSE` (Apache-2.0), `CHANGELOG.md`, `.gitignore`, `AGENTS.md` (convenções do projeto).

**Modified Files:** nenhum (projeto novo).

### Component Relationships

```
IDE (plugin) ──escreve──▶ ~/.agentseats/{profiles,projects,state}.json ◀──lê/grava── bridge
     │                                                                             ▲
     └──escreve──▶ ~/.jetbrains/acp.json ──▶ Air inicia ──▶ java -jar bridge.jar ──┘
                                                               │  ACP v1 (stdio)
                                                               ▼
                                         claude -p (CLAUDE_CONFIG_DIR do perfil)
                                                               │ MCP HTTP 127.0.0.1
                                                               ▼
                                         McpPermissionServer (dentro da bridge)
```

- O plugin e a bridge compartilham só o módulo `shared` e os arquivos em `~/.agentseats`.
- A bridge não depende da IDE; recebe tudo por argumentos, pelos arquivos e pelo ACP.

### Data Flow

**Prompt (US-001, US-003):**
1. O Air envia `session/prompt` com blocos de conteúdo.
2. A bridge converte texto, `resource_link` e `resource` numa linha `{"type":"user",...}` e escreve no stdin do `claude` da sessão (iniciando-o se preciso).
3. A cada linha do stdout: `stream_event` com `text_delta` vira `agent_message_chunk`; `thinking_delta` vira `agent_thought_chunk`; blocos `tool_use` de mensagens `assistant` viram `tool_call`; `tool_result` de mensagens `user` viram `tool_call_update` (`completed` ou `failed`).
4. O evento `result` encerra o turno: a bridge responde ao `session/prompt` com o `stopReason` mapeado.

**Permissão (FR-008 do ponto de vista do usuário, Decision 3):**
1. O `claude` chama `mcp__agentseats__approve` por HTTP.
2. O `PermissionBroker` associa ao `tool_call` pendente (por `tool_use_id`, ou pelo último `tool_use` com mesmo nome e entrada) e envia `session/request_permission` com as opções permitir uma vez, permitir sempre nesta sessão e recusar.
3. A escolha volta como resultado da ferramenta; "permitir sempre" passa a valer para aquela ferramenta na sessão.
4. Cancelamento da sessão responde `cancelled` e nega.

**Cancelamento:** `session/cancel` encerra o processo do `claude`, responde as permissões pendentes com recusa e o `session/prompt` em curso com `cancelled`; o próximo prompt reinicia com `--resume`.

**Login (US-005):** Configurações → Entrar → `claude auth login` com `CLAUDE_CONFIG_DIR` → navegador da Anthropic → `claude auth status` confirma → tabela atualiza.

**Conta por projeto (US-006):** agente "Automático" recebe `cwd` no `session/new` → `ProjectProfileStore` devolve o perfil fixo, ou o último usado, ou o padrão → a sessão segue com esse perfil; agentes fixos gravam "último usado".

## Implementation Approach

### User Story Mapping

**US-001: Chat com a assinatura sem terminal**: Files: módulo `bridge` inteiro, `AcpJsonSync`. Key: `AcpAgent`, `ClaudeProcess`, `StreamJsonMapper`, `PermissionBroker`. Dependencies: `claude` ≥ 2.1.318 instalado. Testing: unitários de mapeamento e protocolo com JSON fixo; processo `claude` falso; roteiro manual no Air.

**US-002: Cadastrar contas com nome**: Files: `ProfileStore`, `ProfileService`, `ConfigDirLinker`, `AgentSeatsConfigurable`. Testing: unitários de store e linker (pasta temporária); teste leve da página de configurações.

**US-003: Abas simultâneas por conta**: Files: `AcpJsonSync` (uma entrada por perfil), `SessionManager` (várias sessões por bridge). Testing: unitário de sync; manual SC-001.

**US-004: Ver a conta da aba**: Files: `AcpJsonSync` (nome do agente "Claude Code · <perfil>"), `AcpAgent` (aviso inicial no "Automático" com o perfil escolhido). Testing: unitário; manual.

**US-005: Entrar e sair pelo login oficial**: Files: `ClaudeCli`, `LoginDialog`, `AgentSeatsConfigurable`. Testing: unitário do parser de `auth status`; manual com login real.

**US-006: Conta sugerida por projeto**: Files: `ProjectProfileStore`, `ProjectSeatConfigurable`, `AcpAgent` (agente "Automático"). Testing: unitários de resolução.

**US-007: Interface em inglês e português**: Files: bundles do plugin e da bridge. Testing: teste que compara as chaves dos dois arquivos de cada bundle (SC-005).

## Integration Points

- **JetBrains Air**: só pelo `acp.json` documentado e pelo protocolo ACP v1; nenhuma API interna.
- **Claude Code CLI**: flags documentadas `-p`, `--input-format/--output-format stream-json`, `--verbose`, `--include-partial-messages`, `--session-id`, `--resume`, `--permission-mode`, `--permission-prompt-tool`, `--mcp-config`, `--settings`; comandos `auth login|logout|status`; variável `CLAUDE_CONFIG_DIR`.
- **MCP da IDE**: quando o Air envia `mcpServers` no `session/new` (opção `use_idea_mcp`), a bridge os repassa ao `claude` no mesmo `--mcp-config`.
- **Plataforma IntelliJ**: `applicationConfigurable`, `projectConfigurable`, serviços, `postStartupActivity`, `notificationGroup`, `DynamicBundle`, `GeneralCommandLine`, `BrowserUtil`.

## Technical Constraints

- Nunca ler, copiar, gravar em log ou transmitir credenciais ou tokens; o log da bridge mascara o token do servidor MCP.
- Rodar só o `claude` instalado pelo usuário, sem alterar o binário nem remover métodos de login; nada de Agent SDK nem `claude-agent-acp`.
- Nome público sem "Claude", "Anthropic", "Air", "JetBrains", "IntelliJ" ou "Plugin", com até 30 caracteres: **Agent Seats** (id `br.com.ksfreitas.agentseats`). Textos podem dizer que o plugin "roda o Claude Code".
- Sem APIs `@Internal` da plataforma (o `verifyPlugin` falha nelas).
- O servidor MCP escuta só em `127.0.0.1` e exige o token.
- O stdout da bridge carrega só ACP; logs vão para `~/.agentseats/logs/` e stderr.
- Comentários em inglês; textos de interface só nos bundles.

## Risks & Mitigations

| Risk | Impact | Mitigation |
|---|---|---|
| O Air negociar só ACP v2 | A bridge não conecta | Fase 1 é um esqueleto que registra o `initialize` real do Air; a negociação permite responder `1`. Se o Air recusar, a migração para v2 entra antes das demais fases. |
| Formato da entrada de `--permission-prompt-tool` não documentado | Permissões mal associadas | Leitura defensiva; log da forma real; teste manual cedo (fase do broker). |
| Air não aplicar o `acp.json` sem reiniciar | Atrito ao criar perfil | Notificação com ação "Reiniciar a IDE". |
| Link de diretório falhar (Windows sem junction, sistema de arquivos diferente) | Skills ou plugins não compartilhados num perfil | Aviso no plugin; o perfil continua funcional. |
| `claude auth login` exigir terminal interativo | Login pelo diálogo falha | Campo de código no diálogo; alternativa de copiar o comando. |
| Mudanças no formato do stream-json | Mapeamento incompleto | Tipos desconhecidos são ignorados e registrados; testes com amostras reais gravadas. |
| Air não repassar `env` ao agente | Perfil errado | A bridge não depende de `env`: perfil e idioma vão em `args`. |
| Muitos processos `claude` abertos | Memória | Um processo por sessão ativa, encerrado quando a sessão fecha ou a bridge termina. |
| Interpretação dos termos da Anthropic | Publicação bloqueada | Regras da Decision 2 da spec; confirmação por escrito antes de publicar. |

## Open Questions

Nenhuma que bloqueie o plano. Itens a confirmar durante a implementação, já cobertos por riscos e fases: a versão ACP que o Air negocia, a forma real da entrada da ferramenta de permissão e se o Air exige reiniciar após editar o `acp.json`.

## Next Steps

1. Review this architecture.
2. Resolve any open questions.
3. Run `/codeadvisor-dev:plan`.
