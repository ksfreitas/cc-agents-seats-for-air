# Architecture: Conector do Air Claude Accounts

**Feature**: Conector com ícone do Claude, configurações no conector e renomeação para "Air Claude Accounts"
**Date**: 2026-12-13
**Branch**: `air-agent-connector`
**Specs**: [spec.md](spec.md)

## Summary

A pesquisa no código do Air 263.8311.190 mostrou que o card próprio e o ícone do Claude não estão ao alcance de um plugin de terceiros. Esta entrega faz o que a plataforma permite:

- renomeia o plugin para "Air Claude Accounts" em todo lugar, com migração automática da pasta de dados;
- põe as configurações dentro do grupo de configurações do Air;
- cria uma ação "Gerenciar contas" que abre essas configurações de qualquer lugar da IDE;
- registra o bloqueio do card e do ícone com as evidências, para quando a JetBrains abrir uma API.

## Technical Context

- **Language/Stack**: Kotlin 2.4, IntelliJ Platform Gradle Plugin 2.20.1, JDK 25 para o build (bytecode 21 em `shared` e `bridge`).
- **Key Dependencies**: `kotlinx-serialization-json` (API de árvore), plataforma IntelliJ 2026.2.
- **Storage**: arquivos JSON na pasta de dados do plugin (`profiles.json`, `projects.json`, `state.json`) e `~/.jetbrains/acp.json`.
- **Testing**: JUnit 5 em `:test`, `:shared:test` e `:bridge:test`.
- **Platform**: IntelliJ IDEA 2026.2 com Air (plugin `com.intellij.air`), em Windows, macOS e Linux.

## Technical Decisions

### Decision 1: Card próprio e ícone do Claude ficam fora desta entrega

**What**: Não registrar o agente pelos pontos de extensão do Air. Os agentes continuam no `acp.json`, com o ícone genérico do Air.

**Why**: Evidência lida no `air-plugin.jar!/META-INF/plugin.xml` e no código descompilado do Air 263.8311.190:

- **Visibilidade dos módulos.** Todos os módulos com os tipos necessários são declarados `<idea-plugin visibility="internal">` dentro de `<content namespace="jetbrains">`. A plataforma (`ModuleVisibilityKt.checkVisibilityAndReturnErrorMessage`) só deixa módulos do mesmo namespace dependerem deles. Os módulos são:
  - `intellij.air.backend.session.api`: ponto de extensão `com.intellij.air.agent`, `AgentDeclaration`, `createAgentPresentation`;
  - `intellij.air.backend.session.launch.api`: `com.intellij.air.agentCatalogContributor`;
  - `intellij.air.backend.session.acp`: descritores ACP;
  - `intellij.air.shared.session`: `AgentPresentation`;
  - `intellij.air.shared.core`: `AirSharedCoreIcons.Claude`;
  - `intellij.air.frontend.settings.api`: `com.intellij.air.settingsContributor`.
- **Ícone de agente ACP.** Vem do mapa privado `ACP_CATALOG_ICONS`, que só tem o Megachat. Os demais recebem `AllIcons.Toolwindows.ToolWindowMessages`, marcado como `STAND_IN`. O `acp.json` não tem campo de ícone.
- **Card de agente vindo de plugin.** Seria um card de terminal na seção Installed (`AgentsPageFileEditor.cliCards`), sem linha "Chat". O chat nativo só existe para ids do registro ACP oficial (`FOLDED_ACP_AGENTS`, `productionOfferedPrebundledAcpAgentIds`). Featured só aceita ids `acp.registry.*`.

**Alternatives Considered**:

- **Declarar um módulo próprio no namespace `jetbrains`.** Contorna o controle de visibilidade da plataforma e se passa pela JetBrains. Rejeitado.
- **Reflexão sobre o mapa `ACP_CATALOG_ICONS`.** O mapa é imutável, quebra a cada atualização e é proibido no Marketplace. Rejeitado.
- **Registro ACP próprio (`air.acp.registry.path`).** Substitui o catálogo oficial da pessoa, exige distribuir o agente como pacote do registro e pôr o logo da Anthropic num catálogo. Rejeitado.
- **Pedir à JetBrains um campo `icon` em `agent_servers` ou uma API pública para agentes de plugin.** É a única saída limpa. Fica como próximo passo, e quem decide se abre a solicitação é o usuário.

**Trade-offs**: O pedido principal do usuário (card e ícone) não é entregue. Em troca, o plugin continua funcionando nas próximas versões do Air sem depender de API interna.

### Decision 2: Renomeação completa para "Air Claude Accounts"

**What**: Trocar tudo o que diz Agent Seats.

| Item | Antes | Depois |
|---|---|---|
| Nome do plugin | Agent Seats | Air Claude Accounts |
| Id do plugin e raiz de pacotes | `br.com.ksfreitas.agentseats` | `br.com.ksfreitas.airclaudeaccounts` |
| Classes | `AgentSeats*` | `AirClaudeAccounts*` |
| Configurações do projeto | `ProjectSeatConfigurable` | `ProjectAccountConfigurable` |
| Bundle | `AgentSeatsBundle` | `AirClaudeAccountsBundle` |
| Jar do bridge | `agentseats-bridge.jar` | `air-claude-accounts-bridge.jar` |
| Projeto Gradle | `agent-seats` | `air-claude-accounts` (zip `air-claude-accounts-<versão>.zip`) |
| Variável de ambiente | `AGENTSEATS_IDE_PATH` | `AIR_CLAUDE_ACCOUNTS_IDE_PATH` |
| Pasta de dados | `~/.agentseats` | `~/.air-claude-accounts` |

**Why**: Pedido do usuário (US-008). O plugin ainda não foi publicado, então trocar o id não deixa ninguém com dois plugins além do próprio usuário, que remove o antigo uma vez.

**Alternatives Considered**: Manter o id antigo para atualizar por cima. Rejeitado, porque o usuário pediu o nome do projeto em todo lugar.

**Trade-offs**: Na primeira instalação o usuário precisa desinstalar o "Agent Seats" antigo. O README e o CHANGELOG avisam.

### Decision 3: Migração da pasta de dados ao resolver o caminho padrão

**What**: `AirClaudeAccountsPaths` ganha `resolveHome(userHome)`, usado como valor padrão de `home`:

1. Se `~/.air-claude-accounts` existe, usa essa pasta.
2. Senão, se `~/.agentseats` é uma pasta, tenta `Files.move(antiga, nova)`. Na mesma pasta pai, isso é um rename e leva junto `profiles/`, `state.json` e os links. Deu certo, usa a nova; falhou, por exemplo porque um bridge está com arquivo aberto, usa a antiga nesta execução e tenta de novo na próxima.
3. Senão, usa a nova.

**Why**: Plugin e bridge usam o mesmo construtor padrão, então a migração acontece no primeiro que rodar. O rename não abre nem lê arquivos de credenciais. Como o `state.json` vai junto, o `AcpJsonSync` reconhece as chaves antigas (`acpKeys`) e só reescreve `args` com o jar novo (FR-013). As chaves "Claude Code · <conta>" não mudam.

**Alternatives Considered**: Copiar e apagar, que lê arquivos de credenciais e falha no meio. Usar link simbólico, que deixa a pasta antiga para sempre. Ambos rejeitados.

**Trade-offs**: No macOS, o Claude Code guarda o login no Keychain com uma chave derivada da pasta de configuração. Mudar a pasta pode pedir novo login por conta. No Windows e no Linux, `.credentials.json` vai junto com a pasta. O CHANGELOG avisa.

### Decision 4: Configurações dentro do grupo do Air e ação "Gerenciar contas"

**What**:

- `applicationConfigurable` e `projectConfigurable` passam a usar `parentId="com.intellij.air.settings"`, o id da página de configurações do Air. A referência é só por string e não cria dependência de módulo interno.
- Nova ação `ManageAccountsAction`, no menu Tools e no Find Action, abre as configurações de contas.

**Why**: É o lugar mais perto do conector que a plataforma permite (Decisão 4 da spec: "todas acessíveis, com Settings como atalho e reserva"). Se o Air não estiver presente, a plataforma põe a página órfã no nível raiz.

**Trade-offs**: Não aparece dentro do card, que não existe para o plugin. A ação compensa no acesso rápido.

### Decision 5: Ícone do Claude no seletor por reflexão, experimental e ligado por padrão

**What**: Mesmo com a Decisão 1, o usuário escolheu em 2026-12-13 tentar por reflexão. `icons/ClaudeIconPatch.kt` roda em `AppLifecycleListener.appFrameCreated` quando a opção está ligada. Os passos:

1. Acha o `AcpAgentCatalogContributor` do Air pelo ponto de extensão `com.intellij.air.agentCatalogContributor`, que é API pública de `ExtensionsArea`.
2. Com o class loader dele, troca `AcpCatalogAgentDescriptorKt.ACP_CATALOG_ICONS` por um `ClaudeIconMap`, via `sun.misc.Unsafe`. O mapa responde `AirSharedCoreIcons.Claude` para os ids `acp.dynamic.<hex de "acp.Claude Code · ..." ou "acp.claude-code-...">` e repassa todo o resto ao original.
3. Esvazia o cache de descritores, para que os agentes sejam montados de novo com o ícone.

**Why**: Pedido explícito do usuário, que aceitou os custos.

**Trade-offs**: Quebra a cada atualização do Air. Impede publicação no Marketplace. Depende de API em remoção (`Unsafe`). Qualquer falha deixa o ícone genérico. Não há dependência de compilação dos módulos internos, então o plugin carrega mesmo que o Air mude.

Mudou para ligado por padrão na 0.1.6 porque o usuário nunca encontrou a caixa de seleção para ligar a opção.

## Architecture Overview

O fluxo não muda: o plugin grava os agentes no `acp.json`; o Air sobe o bridge (`java -jar air-claude-accounts-bridge.jar --profile <id>`); o bridge roda o `claude` oficial com a pasta de configuração da conta. Mudam só nomes, caminhos e o ponto de entrada das configurações.

### Component Structure

**New Files/Modules**:

- `src/main/kotlin/.../airclaudeaccounts/actions/ManageAccountsAction.kt`: ação que abre as configurações.
- `shared/src/test/.../AirClaudeAccountsPathsTest.kt`: casos novos da migração.

**Modified Files**: todos os arquivos com o nome antigo (Decisão 2). Além disso:

- `AirClaudeAccountsPaths.kt`: `resolveHome`.
- `plugin.xml`: `parentId`, a ação, nome, id e descrição.
- Bundles en e pt_BR: chaves da ação.
- AGENTS.md: regra de nomes atualizada com a decisão do usuário.
- README, CHANGELOG e `docs/manual-test.md`.

### Data Flow

Primeira execução depois da atualização: o `AirClaudeAccountsPaths()` do plugin, na inicialização, ou do bridge, no que vier primeiro, move `~/.agentseats` para `~/.air-claude-accounts`. Em seguida, a sincronização do `acp.json` substitui os `args` das chaves já conhecidas pelo novo jar.

## Implementation Approach

### User Story Mapping

- **US-001, US-002 e US-005** (card, ícone, chave do card): não implementáveis nesta versão do Air (Decisão 1). Ficam documentadas como bloqueadas.
- **US-003 e US-004** (configurações): Decisão 4, via `plugin.xml` e `ManageAccountsAction`. Teste manual.
- **US-006** (reserva): o modo `acp.json` já é o único modo, então nada a fazer.
- **US-007** (idiomas): chaves novas nos dois bundles; o `BundleParityTest` cobre.
- **US-008** (renomeação): Decisões 2 e 3, com testes de migração no `AirClaudeAccountsPathsTest`, a suíte inteira e a verificação por grep de que "agentseats" sumiu.

## Integration Points

- **Air:** `~/.jetbrains/acp.json` (inalterado) e o id de configurável `com.intellij.air.settings`, usado só como string.
- **Claude Code:** inalterado.

## Technical Constraints

- As regras de segurança do AGENTS.md continuam valendo.
- A migração nunca lê o conteúdo das pastas de configuração do Claude.

## Risks & Mitigations

| Risk | Impact | Mitigation |
|---|---|---|
| O rename da pasta falha com o bridge rodando | Usa a pasta antiga até a próxima execução | Tenta de novo a cada inicialização; não perde dados. |
| `parentId` do Air muda | Configurações vão para o nível raiz | A ação "Gerenciar contas" continua abrindo a página. |
| Login perdido no macOS | Novo login por conta | Aviso no CHANGELOG. |
| Plugin antigo instalado junto | Dois plugins gravando no `acp.json` | README pede para desinstalar o antigo; as chaves são as mesmas, então não duplica. |

## Open Questions

Nenhuma. O card e o ícone dependem da JetBrains (Decisão 1).

## Next Steps

1. `plan.md`.
2. Implementação por agentes Haiku.
