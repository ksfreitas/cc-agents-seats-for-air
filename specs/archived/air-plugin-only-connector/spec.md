# Feature Specification: Conector próprio no Air só pelo plugin, via catálogo ACP local

**Feature Branch**: `air-plugin-only-connector`
**Input**: Pedido do usuário no chat do Claude Code em 2026-12-15, com captura da tela Agents do Air: fazer o plugin aparecer como um conector igual aos do catálogo (Amp, Auggie, Cline...), sem usar API privada e sem depender de PR em repositórios de terceiros, como o registro ACP no GitHub. Na mesma data o usuário pediu para incluir a correção dos problemas que a verificação de compatibilidade do JetBrains Marketplace apontou na versão 0.1.20 (captura da tela "Compatibility verification").

## Context and Understanding

Hoje cada conta vira uma entrada em `~/.jetbrains/acp.json` ("Claude Code · <nome>"). Os limites desse modelo estão no [ADR-005](../../docs/adr/005-air-agent-connector.md):

- **Sem card.** Agentes do `acp.json` não ganham card na tela Agents.
- **Sem chat nativo.** O Air só dá o chat nativo a ids do registro ACP (`acp.registry.*`).
- **Ícone genérico.** O ícone vem de um mapa privado. O `ClaudeIconPatch` troca esse mapa por reflexão e `sun.misc.Unsafe`, e essa é a única API privada do projeto. Ela quebra a cada atualização do Air e impede publicar no Marketplace.

Os conectores da tela Agents vêm do registro ACP oficial. Entrar nele pelo caminho normal exige um PR no repositório público do registro. O usuário não quer depender disso.

**O que se descobriu no Air 263.8311.190** (inspeção dos jars em 2026-12-15, só leitura):

- **Chaves que trocam a origem do catálogo.** O Air declara duas chaves do Registry da IDE, lidas por `AcpRegistryConfigurationState` com listener e, portanto, aplicadas sem reiniciar:
  - `air.acp.registry.path`: um arquivo JSON local, com a maior precedência;
  - `air.acp.registry.url`: uma URL de JSON ou de ZIP assinado.
- **Escrita pela API pública.** As chaves pertencem a um módulo interno, mas um plugin pode gravá-las pela API pública `Registry`, que é da plataforma, sem reflexão.
- **Substitui o catálogo.** Pelas descrições e mensagens de erro, a chave troca a origem do catálogo, não mescla. Isso ainda não foi confirmado no bytecode.
- **Tipo de distribuição `local`.** O catálogo aceita uma distribuição `local`, com `cmd` absoluto, além de `binary` e `npx`. Com ela, a bridge que o plugin já instala pode virar a entrada do catálogo, sem publicar binário em lugar nenhum.
- **Ícone por string.** Cada entrada tem um campo `icon` em texto, hoje uma URL de SVG que o Air guarda em cache.
- **Prefixo `acp.registry.`.** Os ids do catálogo ganham esse prefixo, e o chat nativo depende dele, segundo o ADR-005.
- **Origem padrão.** O padrão é um ZIP assinado com OpenPGP em `resources.jetbrains.com`; também existe um JSON no CDN do ACP. O Air guarda o catálogo em `%LOCALAPPDATA%\JetBrains\acp-agents\registry.json`.
- **Sem ponto de extensão público.** Nenhum ponto de extensão público serve para acrescentar um agente ou uma origem de catálogo; todos os de agente e catálogo são internos.

**A direção:** o plugin monta um catálogo local, com o catálogo oficial completo mais as entradas dele, e aponta `air.acp.registry.path` para esse arquivo. Os agentes passam a ser agentes de registro, com card, chat nativo e ícone próprio, sem reflexão e sem PR em terceiros.

**Ressalva honesta:** `air.acp.registry.path` não é API privada em código, mas também não é documentado. A JetBrains pode renomear ou remover a chave numa atualização, por isso o plano exige uma reserva.

**Verificação do Marketplace da versão 0.1.20 (2026-12-15):**

| IDE | Resultado | Achados |
|---|---|---|
| IntelliJ IDEA 2026.2.6 (262.13037.15) | Critical | 2 problemas de compatibilidade, 4 usos de API depreciada, 4 de API experimental, 1 de API interna, 1 uso interno ignorado |
| IntelliJ IDEA 2026.3.2 EAP (263.9005.22) | Warnings | 4 usos de API depreciada, 8 de API experimental, 1 de API interna, 1 uso interno ignorado |
| IntelliJ IDEA 2026.3.2 EAP (execução na IDE) | Success | nenhum problema |

- **Os dois problemas críticos** são chamadas a métodos que não existem na 2026.2.6: `DynamicPluginListener.beforePluginsUnloaded()` e `DynamicPluginListener.pluginsUnloaded()`, nas versões sem parâmetros.
- **As APIs experimentais** são `DynamicPluginListener.beforePluginsLoaded()` e `pluginsLoaded()`.
- **A origem provável dos três itens** é `startup/ClaudeIconPluginListener.kt`, a única classe que implementa `DynamicPluginListener`. O código-fonte só sobrescreve `beforePluginUnload`. Mesmo assim, o `.class` compilado cita os métodos sem parâmetros: o compilador Kotlin parece gerar membros para os métodos padrão da interface. A hipótese ainda não foi confirmada com `javap`.
- **Ligação com esta feature.** Essa classe existe só para desfazer o `ClaudeIconPatch`. Se a Clarification 6 for aceita, ela sai junto com o patch.
- **API interna (candidata mais forte):** `PluginManagerCore.getPlugin(...)` em `CcAgentsSeatsForAirEnvironment.kt:35`. A spec arquivada `rename-to-cc-agents-seats-for-air` registra o `verifyPlugin` falhando nessa mesma chamada.
- **APIs depreciadas (candidatas, não confirmadas):**
  - `Application.restart()` em `CcAgentsSeatsForAirNotifier.kt`;
  - `executeOnPooledThread` em `CcAgentsSeatsForAirConfigurable.kt` e `LoginDialog.kt`;
  - `com.intellij.util.Consumer` e `TextPresentation` em `UsageStatusBarWidget.kt`;
  - `createWidget(project)` em `UsageStatusBarWidgetFactory.kt`.
- **Configuração do build:** o plugin compila contra a 2026.2.5 (`sinceBuild = 262`, sem `untilBuild`). O verificador local é `.\gradlew.bat verifyPlugin` (`pluginVerification { ides { recommended() } }`), e não faz parte do `build`.

**Regras do AGENTS.md que continuam valendo:**

- só o binário oficial `claude`, sem SDK nem `claude-agent-acp`;
- login só por `claude auth login`;
- nenhuma credencial lida ou registrada;
- nenhum processo na EDT;
- textos em inglês e português do Brasil.

## Feature Description

Com o plugin instalado, as contas do usuário aparecem na tela Agents do Air como conectores de verdade:

- com card;
- com ícone próprio;
- com a linha "Chat" do chat nativo;
- com o mesmo comportamento de hoje: várias contas, permissões, skills, retomada de conversa.

Os outros agentes do catálogo oficial continuam lá, atualizados como antes. O plugin não precisa de nada publicado fora dele: nem PR no registro, nem pacote npm, nem binário em release.

Se a versão do Air deixar de aceitar o catálogo local, o plugin volta sozinho para o `acp.json` e avisa a pessoa. Desinstalar ou desligar o plugin devolve o Air ao catálogo oficial.

## Requirements *(mandatory)*

### Proposed solution

- **US-001**: Como usuário, quero ver minhas contas como conectores na tela Agents do Air, com card e ícone, como os agentes do catálogo.
- **US-002**: Como usuário, quero abrir conversas pelo chat nativo do Air nesses conectores, com tudo o que já funciona hoje.
- **US-003**: Como usuário, quero continuar vendo e instalando os demais agentes do catálogo oficial, sempre atualizados.
- **US-004**: Como usuário, quero que desligar, desinstalar ou atualizar o plugin devolva o Air ao catálogo oficial, sem sobras.
- **US-005**: Como usuário, quero que o plugin volte ao modo pelo `acp.json` e me avise se uma atualização do Air quebrar o catálogo local.
- **US-006**: Como usuário, quero que o plugin não passe por cima de uma configuração de catálogo que eu ou minha organização já tenhamos feito.
- **US-007**: Como mantenedor, quero tirar a única API privada do projeto (`ClaudeIconPatch`), para o plugin poder ir ao Marketplace (ver Clarification 6).
- **US-008**: Como mantenedor, quero que a verificação de compatibilidade do Marketplace passe sem problemas críticos e sem API interna em todas as versões suportadas, para o plugin ser aceito e instalável em todas elas.

### Functional Requirements

- **FR-001**: O sistema MUST gerar um catálogo ACP local com todas as entradas do catálogo oficial mais as entradas do plugin, no formato que o Air lê (ver Clarifications 1 e 3).
- **FR-002**: As entradas do plugin MUST rodar a bridge já instalada com o plugin, sem publicação externa. O design trocou a distribuição `local` por `binary` com `cmd` absoluto e archive servido em loopback, porque o Air não lê `local` do catálogo (ver [architecture.md](architecture.md), Decision 2).
- **FR-003**: O sistema MUST apontar a chave `air.acp.registry.path` para o catálogo local pela API pública `Registry` da plataforma, sem reflexão.
- **FR-004**: O sistema MUST atualizar o catálogo local quando o catálogo oficial mudar, quando as contas mudarem e quando o plugin for atualizado. O usuário não pode ficar com agentes de terceiros desatualizados por causa do plugin.
- **FR-005**: As entradas do plugin MUST ter ícone próprio (ver Clarification 2) e nomes que não se passem por produto oficial da Anthropic.
- **FR-006**: Abrir uma conversa por um conector do plugin MUST manter o comportamento atual:
  - uma conta por conversa e várias contas em paralelo;
  - pedidos de permissão;
  - skills em `/` e `$`;
  - retomada de conversa;
  - anúncio da conta usada.
- **FR-007**: Enquanto o catálogo local estiver ativo, o sistema MUST tirar do `acp.json` as entradas dele, para não duplicar agentes no seletor.
- **FR-008**: Se a chave não existir, se o Air rejeitar o catálogo ou se os agentes do plugin não aparecerem, o sistema MUST desfazer a troca, voltar ao `acp.json` e mostrar uma única notificação.
- **FR-009**: Ao desligar ou descarregar o plugin, o sistema MUST devolver a chave ao valor anterior, com o Air no catálogo oficial.
- **FR-010**: Se `air.acp.registry.path` ou `air.acp.registry.url` já tiverem valor definido por outra fonte, ou se houver política de organização, o sistema MUST não tocar na configuração e MUST usar o `acp.json` (ver Clarification 4).
- **FR-011**: O sistema MUST continuar seguindo as regras de segurança do AGENTS.md.
- **FR-012**: Todos os textos novos MUST existir em inglês e em português do Brasil.
- **FR-013**: O plugin MUST não ter nenhum problema de compatibilidade no Plugin Verifier em todas as versões da faixa declarada (`sinceBuild` até a mais recente), inclusive as chamadas sem parâmetros a `DynamicPluginListener` (ver Clarification 8).
- **FR-014**: O plugin MUST não usar API interna da plataforma. Isso começa por `PluginManagerCore.getPlugin`, que deve ser trocado por um equivalente público.
- **FR-015**: O plugin SHOULD trocar as APIs depreciadas e experimentais apontadas pelo verificador por equivalentes estáveis, sempre que houver um. Quando não houver, o motivo MUST ficar registrado.
- **FR-016**: A verificação local (`verifyPlugin`) MUST cobrir as mesmas versões que o Marketplace verifica, no mínimo a menor versão suportada e a EAP mais recente, para os problemas aparecerem antes da publicação.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Depois de instalar o zip, sem nenhuma edição manual, cada conta aparece na tela Agents com card e ícone próprio. Depois de no máximo um clique em Install por conta, o card mostra a linha "Chat" (ajuste do design: o Air exige instalar agentes de catálogo).
- **SC-002**: A lista de agentes de terceiros na tela Agents tem as mesmas entradas e versões que o Air mostra sem o plugin.
- **SC-003**: O roteiro de `docs/manual-test.md` e todos os testes automáticos passam como antes: chat, várias contas, permissões, skills e retomada.
- **SC-004**: Depois de desinstalar o plugin, `air.acp.registry.path` volta ao valor anterior e o Air mostra o catálogo oficial sem reiniciar, ou no máximo com um reinício.
- **SC-005**: Num Air sem a chave (simulado em teste), os agentes continuam disponíveis pelo `acp.json`, com uma única notificação.
- **SC-006**: O código do plugin não tem nenhum uso de reflexão sobre classes do Air nem de `sun.misc.Unsafe` (se a Clarification 6 for aceita).
- **SC-007**: Na próxima versão enviada ao Marketplace, a verificação não tem nenhum resultado Critical. Também não há nenhum uso de API interna em nenhuma das IDEs verificadas, e o `verifyPlugin` local dá o mesmo resultado.
- **SC-008**: O número de usos de API depreciada e experimental cai a zero, ou cada uso restante tem o motivo registrado.

## Decisões do usuário (2026-12-15)

O usuário pediu o plano sem mudar nenhuma resposta, e todas as recomendações foram aceitas:

1. **Formato:** um card por conta, como hoje.
2. **Ícone:** ícone próprio do plugin, monocromático.
3. **Base do catálogo:** o mesmo ZIP assinado que o Air usa, com a assinatura OpenPGP conferida.
4. **Origem já configurada:** o plugin não mexe, fica no `acp.json` e avisa.
5. **Padrão:** ligado, com aviso na primeira vez e opção de desligar em Settings.
6. **`ClaudeIconPatch`:** removido, junto com a exceção no AGENTS.md.
7. **Marketplace:** preparação completa (verificação limpa, sem API privada, sem marca de terceiros no nome e no ícone). O envio fica com o usuário.
8. **Faixa de versões:** a 2026.2 continua suportada, com o código corrigido para as duas versões.

## Clarification Needed

Todas respondidas em 2026-12-15; ver "Decisões do usuário".

1. **Formato dos conectores.** Hoje há um agente por conta. Recomendado (A): um card por conta, como hoje, sem mudar como a pessoa escolhe a conta. Alternativa (B): um card só, com a conta escolhida dentro do chat, o que exige mudar a bridge.
2. **Ícone.** O catálogo exige ícone próprio. Recomendado (A): um ícone próprio do plugin, monocromático. Alternativas: (B) apontar o campo `icon` para o ícone do Claude que o Air já guarda em cache, com o mesmo problema de marca do ADR-005; (C) manter o `ClaudeIconPatch` só para o ícone.
3. **Fonte do catálogo oficial.** A base do catálogo local precisa vir de algum lugar.
   - (A, recomendado) Baixar o mesmo ZIP assinado que o Air usa e conferir a assinatura OpenPGP antes de usar. Fica tão seguro quanto hoje.
   - (B) Baixar o JSON do CDN do ACP por HTTPS, sem assinatura. É mais simples, mas perde a verificação que o Air faz no ZIP.
   - (C) Copiar o cache que o Air já baixou (`acp-agents\registry.json`). É o mais simples, mas depende de um arquivo interno do Air e pode ficar velho.
4. **Configuração já existente.** Recomendado (A): se a pessoa ou a organização já tiverem definido outra origem de catálogo, o plugin não mexe e fica no `acp.json`, com um aviso. Alternativa (B): mesclar com a origem definida.
5. **Ligado por padrão?** Trocar a origem do catálogo da IDE é invasivo. Recomendado (A): ligado por padrão, com notificação na primeira vez e opção de desligar em Settings, porque o modo atual já é o padrão e a pessoa não achou a opção do ícone antes. Alternativa (B): desligado até a pessoa ativar.
6. **`ClaudeIconPatch`.** Recomendado (A): remover, junto com a exceção registrada no AGENTS.md, porque o catálogo local já dá o ícone. Alternativa (B): manter só no modo de reserva pelo `acp.json`.
7. **Marketplace.** O plugin já está no Marketplace com o id 37394 (https://plugins.jetbrains.com/plugin/37394-cc-agents-seats-for-air; versões em `/edit/versions`), e a versão 0.1.20 já passou pela verificação. Recomendado (A): a feature inclui a preparação completa: verificação limpa (US-008), sem API privada (US-007) e sem marca de terceiros no nome e no ícone. O envio em si fica com o usuário. Alternativa (B): só a verificação limpa, sem tratar nome e ícone.
8. **Faixa de versões.** O plugin declara suporte a partir da 2026.2 (`sinceBuild = 262`), e é na 2026.2.6 que estão os problemas críticos. Ainda não se confirmou se o Air existe e funciona na 2026.2. As versões vistas até aqui são todas 263.
   - (A, recomendado) Manter a 2026.2 e corrigir o código para rodar nas duas. Com a Clarification 6 aceita, a classe que causa os problemas sai.
   - (B) Subir `sinceBuild` para a primeira versão 263 com Air, o que reduz o que precisa ser testado.

## Notes

- **Primeiro passo do `/codeadvisor-dev:design`: confirmar no Air, com um catálogo de teste à mão, os pontos abaixo.** Se algum falhar, a direção muda.
  1. `air.acp.registry.path` substitui o catálogo e é aplicado sem reiniciar.
  2. A distribuição `local` com `cmd` absoluto e `args` funciona.
  3. O campo `icon` aceita um arquivo local ou uma URL `file:`.
  4. O agente ganha card e linha "Chat" fora da lista Featured.
  5. O Air exige `authMethods` no `initialize` para agentes do catálogo. A bridge hoje não declara nenhum; o tipo `terminal` com `claude auth login` encaixaria.
- **Ids dos conectores.** Os ids ganham o prefixo `acp.registry.`. Conversas antigas ficaram ligadas aos ids do `acp.json`, então o design precisa decidir como elas continuam acessíveis.
- **Organização.** O Air tem política de organização (JCP) que também define o catálogo. A precedência entre ela e `air.acp.registry.path` não foi confirmada.
- **Instalação pelo Air.** O Air registra instalados em `%APPDATA%\JetBrains\acp-agents\installed.json`. Não se sabe se uma entrada `local` precisa aparecer ali ou se o Air a trata como já instalada.
- **Verificação do Marketplace.** O design deve:
  - confirmar com `javap` de onde vêm as chamadas a `beforePluginsUnloaded()` e `pluginsUnloaded()`;
  - rodar `verifyPlugin` para obter a lista exata das 4 APIs depreciadas e da API interna, porque a captura não as mostra;
  - conferir se `DynamicBundle` conta como API interna.

  A versão 0.1.21 está só com o número trocado em `gradle.properties`, ainda sem commit.
- **Risco de manutenção.** A chave não é documentada. O código que mexe nela deve ficar isolado e ser fácil de desligar.
- Specs relacionadas: [air-agent-connector (arquivada)](../archived/air-agent-connector/spec.md), [claude-chat-multi-account (arquivada)](../archived/claude-chat-multi-account/).
