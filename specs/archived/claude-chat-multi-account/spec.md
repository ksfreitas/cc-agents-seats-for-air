# Feature Specification: Claude no chat do Air com várias contas

**Feature Branch**: `claude-chat-multi-account`
**Input**: Pedido do usuário no chat do Claude Code em 2026-12-13: usar o Claude no JetBrains Air pela interface da IDE em vez do terminal, alternar rápido entre contas com uma aba por conta e ter a interface em inglês e português.

## Context and Understanding

O JetBrains Air (plugin "Air in IDEs", embutido nas IDEs JetBrains a partir da 2026.3 e substituto do AI Assistant, que deixa de receber suporte em 2027-01-08) oferece duas formas de usar o Claude:

- **Chat**: aceita só JetBrains AI ou chave de API da Anthropic. Segundo a JetBrains, a assinatura do Claude não funciona ali porque o chat usa uma integração via SDK, e os termos da Anthropic não permitem assinaturas nesse caso ([Air: Claude subscription](https://www.jetbrains.com/help/air/air-in-ides-claude-subscription.html)).
- **Terminal**: roda o Claude Code numa aba de editor e aceita login com a assinatura, mas a interação é a do terminal.

O usuário tem duas contas do Claude, uma pessoal e outra profissional, e quer:

1. conversar com o Claude pela interface de chat da IDE usando a própria assinatura, sem a tela do terminal;
2. ter abas abertas ao mesmo tempo, cada uma presa a uma conta, para tocar projetos pessoais e profissionais em paralelo;
3. trocar de conta rápido;
4. ter a interface do plugin em inglês e em português.

Hoje, para usar duas contas é preciso sair e entrar de novo (`/login`) ou manter terminais separados, e nenhuma das duas formas dá a interface de chat da IDE.

**Restrição de termos** (verificada em [Claude Code: Legal and compliance](https://code.claude.com/docs/en/legal-and-compliance) em 2026-12-13):

- **Permitido:** a pessoa entrar com a própria assinatura no binário do Claude Code sem modificações.
- **Proibido:** quem desenvolve produtos oferecer o login do Claude.ai, encaminhar requisições de terceiros por credenciais de plano, ou coletar, guardar ou intermediar credenciais e tokens de sessão do Claude.ai. O login precisa terminar no fluxo da própria Anthropic.
- **Limites dos planos:** os limites anunciados dos planos Pro, Max e Ultra pressupõem "uso comum e individual do Claude Code e do Agent SDK".
- **Conta Team:** segue os Commercial Terms.

Por isso a feature roda o binário oficial, nunca toca em credenciais e segue as regras de distribuição da Decision 2.

## Feature Description

Um plugin para IDEs JetBrains com Air que:

- registra no Air um agente "Claude" por conta configurada (por exemplo "Claude · Pessoal" e "Claude · KSFREITAS");
- usa o chat nativo do Air, sem janela de chat própria;
- roda o Claude Code instalado na máquina, sem modificações, com o login de cada conta isolado do das outras.

A pessoa abre uma aba de chat escolhendo a conta, mantém abas de contas diferentes abertas ao mesmo tempo e vê em cada aba qual conta está em uso. Um gerenciador de contas permite cadastrar, renomear, remover, entrar e sair de cada conta; entrar abre o fluxo oficial de login da Anthropic. Toda a interface do plugin existe em inglês e em português do Brasil.

O valor está em trabalhar em projetos pessoais e profissionais na mesma IDE, com a interface de chat (diffs, contexto do editor, histórico de sessões), sem misturar cobrança nem histórico entre as contas e sem o atrito de trocar de login.

## Requirements *(mandatory)*

### Proposed solution

- **US-001**: Como desenvolvedor, quero conversar com o Claude Code pela interface de chat da IDE usando minha assinatura, para não depender da interface de terminal.
- **US-002**: Como desenvolvedor com mais de uma conta do Claude, quero cadastrar cada conta com um nome meu (por exemplo "Pessoal" e "KSFREITAS"), para escolher entre elas sem decorar caminhos ou comandos.
- **US-003**: Como desenvolvedor, quero abrir uma aba de chat presa a uma conta e manter abas de contas diferentes abertas ao mesmo tempo, para tocar um projeto pessoal e um profissional em paralelo.
- **US-004**: Como desenvolvedor, quero ver em cada aba qual conta ela usa, para não gastar a cota da conta errada.
- **US-005**: Como desenvolvedor, quero entrar e sair de cada conta pelo login oficial da Anthropic dentro do plugin, sem abrir terminal.
- **US-006**: Como desenvolvedor, quero que o projeto aberto já sugira a conta certa, para não precisar escolher toda vez.
- **US-007**: Como desenvolvedor, quero a interface do plugin em inglês ou português.

### Functional Requirements

- **FR-001**: O sistema MUST permitir conversar com o Claude Code no chat nativo do Air, sem exibir a interface de terminal do Claude Code, registrando um agente por perfil.
- **FR-002**: O sistema MUST rodar o binário oficial do Claude Code instalado na máquina, sem modificá-lo nem desativar nenhum dos métodos de autenticação dele.
- **FR-003**: O sistema MUST permitir cadastrar, renomear e remover perfis de conta, cada um com nome de exibição.
- **FR-004**: O sistema MUST manter o login e o histórico de sessões de cada perfil isolados dos demais, de modo que entrar ou sair em um perfil não afete os outros, e MUST compartilhar entre os perfis as instruções globais (CLAUDE.md do usuário), as skills e os plugins do Claude Code.
- **FR-005**: O sistema MUST permitir sessões simultâneas de perfis diferentes na mesma janela da IDE, cada sessão presa ao perfil escolhido ao abri-la. (Emenda 2026-12-15: o seletor **Conta** pode mover a sessão para outro perfil; ver `specs/switch-chat-account.md`.)
- **FR-006**: O sistema MUST mostrar em cada aba ou sessão o nome do perfil em uso.
- **FR-007**: O sistema MUST permitir abrir uma nova sessão escolhendo o perfil em no máximo duas ações.
- **FR-008**: O sistema MUST iniciar o login de um perfil pelo fluxo oficial da Anthropic (navegador e `/login` do próprio Claude Code) e MUST NOT ler, copiar, guardar, registrar em log ou transmitir credenciais ou tokens de sessão.
- **FR-009**: O sistema MUST mostrar o estado de login de cada perfil (conectado, desconectado, expirado) e oferecer o login quando necessário.
- **FR-010**: O sistema MUST apresentar todos os textos da própria interface em inglês e em português do Brasil, seguindo sempre o idioma configurado na IDE (inglês quando o idioma da IDE não for nenhum dos dois), sem configuração de idioma própria.
- **FR-011**: O sistema MUST funcionar no Windows, no macOS e no Linux.
- **FR-014**: O sistema MUST seguir as diretrizes de interface e as convenções da plataforma JetBrains (componentes, configurações, notificações, internacionalização), sem padrões visuais próprios.
- **FR-012**: O sistema MUST avisar, sem bloquear, quando o Claude Code não estiver instalado ou estiver numa versão sem suporte, indicando como instalar ou atualizar.
- **FR-013**: O sistema MUST lembrar o último perfil usado em cada projeto e sugeri-lo ao abrir uma nova sessão, e MUST permitir fixar um perfil padrão por projeto.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Com dois perfis conectados a contas diferentes, duas sessões abertas ao mesmo tempo na mesma janela respondem cada uma pela sua conta, conferido pelo `/status` (ou equivalente) de cada sessão e pelo consumo de cada conta.
- **SC-002**: Abrir uma nova sessão num perfil já conectado leva no máximo 2 ações e menos de 5 segundos até o chat aceitar a primeira mensagem.
- **SC-003**: Uma inspeção do armazenamento, das configurações e dos logs do plugin não encontra nenhum token, cookie ou credencial do Claude.
- **SC-004**: O hash do binário do Claude Code é o mesmo antes e depois de instalar e usar o plugin.
- **SC-005**: 100% dos textos da interface do plugin têm versão em inglês e em português do Brasil.
- **SC-006**: Sair de um perfil não desconecta nenhum outro perfil, conferido pelo estado mostrado no gerenciador e por uma sessão aberta no outro perfil.
- **SC-007**: Instruções globais, skills e plugins adicionados ao Claude Code ficam disponíveis em todos os perfis sem passo extra.
- **SC-008**: Os critérios SC-001 a SC-006 passam no Windows, no macOS e no Linux.

## Clarification Needed

Nenhuma pendente. As decisões estão registradas abaixo.

## Decisions

Respostas do usuário em 2026-12-13:

1. **Interface:** chat nativo do Air, com um agente por perfil. Sem janela de chat própria.
2. **Distribuição:** pública (código aberto e JetBrains Marketplace), para que outras pessoas usem, sem violar os termos da Anthropic nem os da JetBrains. Revisado pelo usuário em 2026-12-13, depois da decisão inicial de uso pessoal. Regras obrigatórias:
   - rodar só o binário oficial `claude`, instalado pelo próprio usuário, sem modificá-lo nem desativar nenhum método de login dele;
   - cada usuário entra com a própria conta pelo fluxo da Anthropic; o plugin nunca lê, guarda, registra ou transmite credenciais e não paga, revende ou intermedeia uso;
   - nome, ícone e identificador do plugin sem "Claude", "Anthropic" ou marcas da JetBrains; o texto pode dizer que ele "roda o Claude Code";
   - README e página do Marketplace avisam que o plugin não é oficial nem endossado pela Anthropic ou pela JetBrains e que cada pessoa usa a própria conta, sujeita aos termos da Anthropic;
   - antes da publicação, pedir confirmação por escrito à Anthropic (contato indicado na página de termos para métodos de autenticação). A publicação depende dessa resposta; o desenvolvimento não.
3. **Isolamento:** login e histórico separados por perfil; instruções globais, skills e plugins compartilhados.
4. **Idioma e convenções:** sempre o padrão e as convenções da IDE; o idioma segue o da IDE, sem configuração própria.
5. **Perfil por projeto:** lembrar o último perfil usado em cada projeto e permitir fixar um padrão.
6. **Plataformas:** Windows, macOS e Linux.
7. **Conta profissional:** é do plano Team, e o usuário é o administrador ou já tem aprovação para esse uso.
8. **Ponte com o Claude Code (caminho B):** o plugin fala direto com o binário oficial `claude` pelo modo programático documentado (entrada e saída em stream-json), sem o Agent SDK e sem o adaptador `claude-agent-acp`. O lado que conversa com o chat do Air (ACP) é implementado pelo próprio projeto. Motivos: o login da assinatura funciona com o `claude` oficial, e o desenho se encaixa no "produto que roda o Claude Code sem modificações" que os termos da Anthropic permitem, servindo tanto para uso pessoal quanto para uma eventual publicação.

## Notes

- **Risco técnico principal:** com o caminho B (Decision 8), a ponte própria precisa cobrir o que o adaptador pronto faria: mensagens, pedidos de permissão de ferramentas, diffs de edição e retomada de sessão. O design precisa confirmar quais partes do modo programático do `claude` são documentadas e estáveis, principalmente o pedido de permissão.
- **Isolamento de contas:** o Claude Code guarda configuração e credenciais num diretório de configuração que pode ser trocado por variável de ambiente. Isso indica que cada perfil pode ter o próprio diretório. O design precisa confirmar em cada plataforma onde fica o token (no macOS ele pode ir para o Keychain, e não para o diretório) e como compartilhar CLAUDE.md, skills e plugins entre diretórios diferentes (Decision 3).
- **Agentes personalizados no Air:** o Air aceita agentes ACP personalizados pelo `acp.json` (`C:\Users\<usuário>\.jetbrains\acp.json`, chave `agent_servers`), mas exige reiniciar a IDE depois de editar. Isso afeta o FR-007 se cadastrar um perfil exigir uma nova entrada.
- **Estabilidade:** a documentação do Air diz que ele está "em desenvolvimento ativo"; a API de plugins e o formato do `acp.json` podem mudar.
- **Postura de uso:** a feature parte do binário sem modificações e do login pelo fluxo da Anthropic. Qualquer decisão que se afaste disso (pedir token, guardar credencial, usar o Agent SDK) precisa ser revista contra os termos.
- **Nome:** o repositório `air-claude-accounts` foi criado antes da decisão de publicar; o nome público do plugin e do repositório publicado não pode conter "Claude" nem "Air" (ver Decision 2).
- **Convenções KSFREITAS:** comentários em inglês; strings em português marcadas com `// I18N`.
