# Feature Specification: Conector do Agent Seats no Air, com ícone do Claude

**Feature Branch**: `air-agent-connector`
**Input**: Pedido do usuário no chat do Claude Code em 2026-12-13, com capturas da tela Agents do Air: transformar o Agent Seats num conector próprio, com o ícone do Claude e com as configurações dentro dele.

## Context and Understanding

Hoje o Agent Seats (feature `claude-chat-multi-account`) registra os agentes gravando entradas em `~/.jetbrains/acp.json`, uma por conta mais o "Automático". Pelas capturas de 2026-12-13, o resultado no Air é:

- **Seletor de sessão:** os agentes aparecem como "Claude Code · Automatic" e "Claude Code · Personal", com o ícone genérico que o Air dá a agentes ACP personalizados, não com o ícone do Claude.
- **Tela Agents (Manage Agents):** nenhum card do Agent Seats. Os cards ficam em três seções:
  - Featured: Junie, Claude, Codex e GitHub Copilot, cada um com chave liga/desliga e linhas "Chat" e "Terminal".
  - Installed: agentes do registro ACP já instalados.
  - Available: catálogo do registro ACP.
- **Configurações:** ficam longe do agente. A lista de contas, o login e o caminho do `claude` estão em Settings > Tools, e a conta do projeto fica nas configurações do projeto.

O usuário quer que o Agent Seats apareça como um conector, igual aos cards da tela Agents:

1. um card próprio com o ícone do Claude;
2. o ícone do Claude também no seletor de sessão;
3. as configurações do plugin acessíveis de dentro desse card.

O usuário já tinha pedido isso três vezes antes desta spec.

**O que já se sabe do Air** (pesquisa local nos jars do IntelliJ IDEA 2026.2, Air 263.8311.190, em 2026-12-13):

- Os agentes nativos (claude, codex, junie, github-copilot, opencode, pi) se registram pelo ponto de extensão `com.intellij.air.agent`, declarado em `air-plugin.jar!/META-INF/plugin.xml`. A declaração de cada agente traz um nome e um ícone (Swing `Icon`) do tipo próprio (`OWN`) ou substituto (`STAND_IN`).
- Esse ponto de extensão e as classes dele são API interna (`@ApiStatus.Internal`) de uma versão EAP. Podem mudar a cada atualização do Air.
- A lista Featured é fixa no código do Air. Nenhum plugin entra nela.
- A tela Agents aceita um único provedor de gerenciamento, o de ACP. Um segundo provedor deixa a tela sem nenhum, então esse caminho está fechado.
- Existe o ponto de extensão `com.intellij.air.settingsContributor`, com descrição e configurações por agente. Pode ser o caminho para as configurações dentro do card, mas não foi testado.
- O `acp.json` não tem chave de ícone. Agentes vindos dele sempre recebem o ícone substituto.
- Ainda não foi verificado:
  - se um agente registrado por esse ponto de extensão ganha card na tela Agents, e em qual seção;
  - se ele pode reaproveitar o chat ACP nativo do Air.

**Regras do projeto que continuam valendo** (AGENTS.md):

- só o binário oficial `claude`, sem modificações;
- nada de Claude Agent SDK nem `claude-agent-acp`;
- login só por `claude auth login`;
- nenhuma credencial lida, copiada ou registrada em log;
- nenhuma chamada de processo na EDT.

A regra do AGENTS.md que proíbe "Claude" em ícones públicos colide com este pedido. O usuário decidiu usar o ícone do Claude; ver a Clarification 6.

## Feature Description

O Agent Seats passa a ser um agente de primeira classe no Air:

- **Card:** aparece na tela Agents com o ícone do Claude, o nome do conector, uma chave liga/desliga e uma linha por conta, mais a linha "Automático".
- **Seletor de sessão:** cada conta aparece com o ícone do Claude.
- **Configurações no card:**
  - cadastrar, renomear e remover contas;
  - entrar e sair de cada conta pelo fluxo oficial (`claude auth login`);
  - ver o estado do login de cada conta;
  - apontar o `claude` usado;
  - escolher a conta do projeto atual.
- **Chat:** tudo o que já funciona continua igual (chat nativo, várias contas em paralelo, modo Automático, permissões, skills em `/` e `$`).

Se a versão instalada do Air não tiver mais a API interna usada, o plugin volta sozinho para o modo atual pelo `acp.json` e avisa a pessoa. Ela não fica sem os agentes.

## Requirements *(mandatory)*

### Proposed solution

- **US-001**: Como usuário, quero ver um card do Agent Seats na tela Agents do Air, com o ícone do Claude, para reconhecer e gerenciar o conector como os outros agentes.
- **US-002**: Como usuário, quero que cada agente de conta e o Automático apareçam com o ícone do Claude no seletor de sessão.
- **US-003**: Como usuário, quero gerenciar as contas (cadastrar, renomear, remover, entrar, sair, ver o estado do login) de dentro do card, sem abrir Settings.
- **US-004**: Como usuário, quero escolher no card a conta do projeto atual, usada pelo modo Automático.
- **US-005**: Como usuário, quero ligar e desligar o conector pela chave do card. Desligado, os agentes dele somem do seletor.
- **US-006**: Como usuário, quero continuar usando o plugin caso uma atualização do Air quebre a API interna: o plugin volta ao modo pelo `acp.json` e me avisa.
- **US-007**: Como usuário, quero toda a interface nova em inglês e em português do Brasil, conforme o idioma da IDE.

### Functional Requirements

- **FR-001**: O sistema MUST registrar o conector no Air de modo que ele tenha card próprio na tela Agents, numa seção que não seja Featured (ver Clarification 1).
- **FR-002**: O card MUST mostrar o ícone do Claude, o nome do conector, a chave liga/desliga e uma linha por conta, mais a linha "Automático" (ver Clarifications 2 e 3).
- **FR-003**: Os agentes do conector MUST aparecer no seletor de sessão com o ícone do Claude.
- **FR-004**: O ícone do Claude MUST ser obtido em tempo de execução do próprio Air, sem embutir o arquivo do logo no plugin. Se o Air não o oferecer, o sistema MUST usar um ícone próprio do Agent Seats (ver Clarification 6).
- **FR-005**: O card MUST dar acesso a todas as configurações do plugin: lista de contas com cadastrar, renomear e remover; entrar e sair por `claude auth login`; estado do login; caminho do `claude`; conta do projeto atual (ver Clarification 4).
- **FR-006**: Abrir uma conversa por um agente do conector MUST usar o chat nativo do Air e manter tudo o que já funciona:
  - uma conta por agente e várias contas em paralelo;
  - modo Automático;
  - pedidos de permissão;
  - skills em `/` e `$`;
  - anúncio da conta usada.
- **FR-007**: Quando o registro nativo funcionar, o sistema MUST evitar agentes duplicados no seletor (ver Clarification 7).
- **FR-008**: Se a API interna do Air não existir ou falhar ao carregar, o sistema MUST voltar a registrar os agentes pelo `acp.json` e mostrar uma notificação explicando o motivo.
- **FR-009**: O sistema MUST continuar seguindo as regras de segurança do AGENTS.md:
  - binário oficial sem modificações;
  - sem SDK nem `claude-agent-acp`;
  - login só pelo fluxo oficial;
  - nenhuma credencial lida ou registrada;
  - nenhum processo na EDT.
- **FR-010**: Todos os textos novos MUST existir em inglês e em português do Brasil.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Depois de instalar o zip e reiniciar o Air, o card do Agent Seats aparece na tela Agents com o ícone do Claude, sem nenhuma edição manual.
- **SC-002**: No seletor de sessão, 100% dos agentes do Agent Seats aparecem com o ícone do Claude, e nenhum aparece em dobro.
- **SC-003**: Cadastrar uma conta nova e iniciar o login dela leva no máximo 4 cliques a partir da tela Agents, sem abrir Settings.
- **SC-004**: O roteiro manual de `docs/manual-test.md` e todos os testes automáticos passam iguais aos de antes da mudança: chat, várias contas, Automático, permissões e skills.
- **SC-005**: Num Air sem a API interna (simulado em teste), os agentes continuam disponíveis pelo `acp.json` e a pessoa recebe uma única notificação.
- **SC-006**: Nenhum texto novo da interface fica sem tradução em inglês e em português do Brasil.

## Decisões do usuário (2026-12-13)

- **Seção do card:** a seção que o Air der a agentes de plugin (Clarification 1, opção A).
- **Nome do card:** "Claude Code - Air Claude Accounts" (Clarification 2).
- **Formato:** um card com uma linha por conta mais "Automático" (Clarification 3, opção A).
- **Configurações:** todas acessíveis pelo card, com a página em Settings como atalho e reserva (Clarification 4, opção A).
- **Reserva:** volta automática ao `acp.json` (Clarification 5, opção A).
- **Ícone:** o ícone do Claude lido do Air em tempo de execução, com ícone próprio como reserva; exceção registrada no AGENTS.md; sem Marketplace sem autorização por escrito da Anthropic (Clarification 6, opção A).
- **Duplicatas:** sem entradas no `acp.json` enquanto o registro nativo funcionar (Clarification 7, opção A).
- **Nome do projeto:** o plugin passa a se chamar só "Air Claude Accounts", em todo lugar visível, no identificador, nos pacotes e na pasta de dados (US-008).
  - O usuário escreveu "Air Cloud Accounts" e, na mesma mensagem, "Air Claude Accounts". Vale o segundo, que é o nome do repositório (`air-claude-accounts`).
  - "Agent Seats" sai de tudo.
- **Autonomia:** o usuário pediu para seguir com design, plano e implementação até o fim, tomando as decisões sem esperar respostas.

### Requisitos acrescentados pela renomeação

- **US-008**: Como usuário, quero que o plugin se chame só "Air Claude Accounts" em todo lugar, inclusive na pasta de dados.
- **FR-011**: O nome "Agent Seats" MUST sair de todos os textos visíveis, do nome do plugin, do identificador do plugin, dos pacotes, do nome do jar do bridge e da pasta de dados.
- **FR-012**: A pasta de dados MUST passar a ser `~/.air-claude-accounts`. Na primeira execução, se `~/.agentseats` existir e a pasta nova não, o sistema MUST mover a pasta antiga para a nova sem ler nem alterar arquivos de credenciais, mantendo os logins das contas.
- **FR-013**: As entradas do `acp.json` gravadas pela versão antiga (bridge `agentseats-bridge.jar`) MUST ser reconhecidas e removidas ou substituídas, sem deixar duplicatas.

## Clarification Needed

Todas respondidas em 2026-12-13; ver "Decisões do usuário".

1. **Seção do card.** Featured é fixa no código do Air. O card deve ir para a seção que o Air der a agentes registrados por plugin (provavelmente Installed)? Recomendado: aceitar essa seção.
2. **Nome do card.** "Claude Code (Agent Seats)", "Agent Seats" ou outro? Recomendado: "Claude Code · Agent Seats", que segue o padrão dos agentes atuais.
3. **Formato do card.** Recomendado: um card só, com uma linha por conta mais "Automático". A alternativa é um card por conta.
4. **Configurações.** Recomendado: o card abre todas as configurações e a página em Settings continua existindo como atalho, porque serve de reserva se a API interna mudar. A alternativa é tirar a página de Settings.
5. **Reserva pelo `acp.json`.** Recomendado: voltar sozinho ao modo atual quando a API interna faltar, como descrito em FR-008.
6. **Ícone do Claude.** O usuário pediu o ícone do Claude e isso contraria a regra de ícones do AGENTS.md. Recomendado:
   - usar o ícone do Claude que o próprio Air já traz, lido em tempo de execução, e um ícone próprio quando ele não existir;
   - atualizar o AGENTS.md para registrar a exceção;
   - não publicar no Marketplace com esse ícone sem autorização por escrito da Anthropic.
7. **Agentes do `acp.json` quando o registro nativo funciona.** Recomendado: remover as entradas do Agent Seats do `acp.json` para não duplicar o seletor, e recriá-las só no modo de reserva.

## Notes

- **Risco técnico principal:** ainda não se sabe se o ponto de extensão `com.intellij.air.agent` deixa um plugin reaproveitar o chat ACP nativo do Air ou se exige montar a sessão do zero. A pesquisa foi interrompida a pedido do usuário. O `/codeadvisor-dev:design` deve fechar esse ponto primeiro. Se não der para reaproveitar o chat, o escopo cresce bastante.
- **Seção do card:** também precisa ser confirmado no design se um agente registrado por plugin ganha card e em qual seção. Os nativos ganham card porque estão na lista fixa.
- **API interna:** muda sem aviso. O design precisa isolar o uso dela num módulo pequeno, carregado de forma opcional, para que uma quebra não derrube o plugin.
- **Marketplace:** costuma recusar plugins que usam API interna. Até haver API pública, a distribuição tende a ser pelo zip.
- **Configurações no card:** `com.intellij.air.settingsContributor` é o candidato. Se ele não servir, o card pode ganhar um item no menu "⋮" que abre um diálogo do plugin.
