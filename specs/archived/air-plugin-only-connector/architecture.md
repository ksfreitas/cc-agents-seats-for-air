# Architecture: Conector próprio no Air só pelo plugin, via catálogo ACP local

**Feature**: air-plugin-only-connector **Date**: 2026-12-15 **Branch**: `air-plugin-only-connector` **Specs**: [spec.md](spec.md), [contracts.md](contracts.md)

## Summary

O plugin passa a montar um catálogo ACP local: o catálogo oficial assinado da JetBrains, com a assinatura conferida, mais uma entrada por conta. A chave `air.acp.registry.path` do Registry da IDE passa a apontar para ele.

Cada entrada é uma distribuição `binary`:

- o `archive` é um zip mínimo, servido por um servidor HTTP do próprio plugin, ligado só em 127.0.0.1;
- o `cmd` é absoluto e aponta para o java da IDE;
- os `args` rodam a bridge atual com `--profile <id>`.

O mesmo servidor entrega o ícone próprio.

Na mesma entrega, o plugin fica limpo para o Marketplace:

- sai o `ClaudeIconPatch` e as duas classes de listener que só existiam para ele;
- sai a API interna `PluginManagerCore.getPlugin`;
- saem as APIs depreciadas que o verificador apontar;
- o `verifyPlugin` passa a cobrir a 2026.2.6 e a 2026.3 mais recente.

Tudo que depende de comportamento não documentado do Air fica atrás de um spike (fase 1 do plano). Se o spike falhar, o plugin continua no `acp.json`, e a parte do Marketplace é entregue do mesmo jeito.

## Technical Context

- **Language/Stack:** Kotlin 2.4.21, IntelliJ Platform Gradle Plugin 2.20.1. O plugin compila contra a IntelliJ IDEA 2026.2.5 (`sinceBuild = 262`), com toolchain JDK 27.
- **Módulos:**
  - raiz (plugin);
  - `shared` (caminhos e perfis);
  - `bridge` (processo ACP, sem dependência da plataforma).
- **Key Dependencies:**
  - `org.bouncycastle:bcpg-jdk18on`, nova, embutida no plugin, só para conferir a assinatura OpenPGP do catálogo oficial;
  - JSON pela API de árvore do kotlinx (regra do AGENTS.md);
  - `com.sun.net.httpserver` do JDK para o servidor local.
- **Storage:** tudo em `~/.cc-agents-seats-for-air/catalog/`:
  - `official/registry.zip`: última cópia oficial validada;
  - `registry-<hash>.json`: catálogo mesclado;
  - `cc-agents-seats.zip`: o archive mínimo;
  - `icon.svg`;
  - `catalog-state.json`.
- **Testing:**
  - JUnit 4 no plugin e JUnit 5 em `shared`;
  - `CcAgentsSeatsForAirPaths(userHome = tmp)` para isolar o disco;
  - `.\gradlew.bat verifyPlugin` contra 2026.2.6 e 2026.3;
  - roteiro manual em `docs/manual-test.md`.
- **Platform:** JetBrains Air 263.8311.190 ou mais nova, dentro da IntelliJ IDEA. Windows, macOS e Linux.

## Fatos do Air que o design usa (inspeção de 2026-12-15)

| Fato | Evidência | Status |
|---|---|---|
| `air.acp.registry.path` tem precedência sobre URL, nightly e região, e é relido quando o valor muda (`RegistryValueListener`) | `AcpRegistryConfigurationState.readConfiguration`, descrição da chave | confirmado no bytecode |
| O Air não observa o arquivo; só relê quando a chave muda | string "The ACP catalog does not watch a file" | confirmado |
| A chave substitui o catálogo, sem mesclar | descrição "Override..." | inferido |
| Formato: topo `version`, `agents` e `environments` opcional; agente com `id`, `name`, `version`, `description` e `distribution` obrigatórios; `ignoreUnknownKeys` | `AcpExternalRegistry.serializer` | confirmado |
| `distribution.local` não é lido do catálogo; só `binary` e `npx` | `Distribution$$serializer` | confirmado |
| Em `binary`, um `cmd` absoluto é aceito, e o `sha256` é opcional | `AcpDistributionResolver`, `BinaryTarget` | confirmado |
| Agente de catálogo precisa estar instalado (archive baixado) para rodar | `runnableInstalledAgent` | confirmado |
| Ícone baixado por `HttpRequests`; SVG com `currentColor` é recolorido para claro e escuro | `AcpRegistryIconCacheManager` | confirmado |
| `file:` e `data:` não são aceitos para o ícone | ausência de strings | inferido |
| O id completo é `acp.registry.<id>`; agente fora da Featured ganha card em Installed ou Available com linha Chat | `agentsPageLayout` | inferido |
| O ZIP assinado tem `registry.json`, `registry.json.asc` e `keys.gpg`; a chave mestra da JetBrains é pública (`JETBRAINS_DOWNLOADS_PGP_MASTER_PUBLIC_KEY`, KEYS em download.jetbrains.com) | `bundle.rs`, `JetBrainsPgpConstants` | confirmado (strings) |
| O Air não exige `authMethods` para abrir o chat | só pede login depois de erro de autenticação | inferido |

## Technical Decisions

### Decision 1: catálogo local mesclado, ativado pela chave do Registry

- **What:** o plugin grava `registry-<hash>.json`, com o catálogo oficial inteiro mais as entradas das contas. Grava também `air.acp.registry.path` pela API pública `com.intellij.openapi.util.registry.Registry`.
- **Why:** é o único caminho sem reflexão e sem PR em terceiros que dá card, chat nativo e ícone.
- **Hash no nome do arquivo:** o Air só relê o catálogo quando o valor da chave muda. Por isso cada conteúdo novo ganha um nome novo e a chave passa a apontar para ele. Os arquivos antigos são apagados.
- **Alternatives Considered:**
  - `air.acp.registry.url` apontando para o servidor local: daria o mesmo resultado, mas a URL também é usada pela política da organização.
  - Escrever no `acp-registry-installed-overlay.json` interno do Air: é arquivo privado, então foi rejeitado.
  - PR no registro oficial: o usuário recusou.
- **Trade-offs:** a chave não é documentada. O plugin isola esse uso numa classe e cai para o `acp.json` se a chave sumir.

### Decision 2: distribuição `binary` com `cmd` absoluto e archive mínimo servido localmente

- **What:** para a plataforma atual (`windows-x86_64`, `darwin-aarch64` e assim por diante), `archive` é `http://127.0.0.1:<porta>/cc-agents-seats/<versão>/agent.zip` e `sha256` é o hash desse zip. O `cmd` é o java da IDE (caminho absoluto), e os `args` são os mesmos de hoje no `acp.json`. O zip tem só um `README.txt`.
- **Why:**
  - a distribuição `local` não é lida do catálogo;
  - o Air exige instalar o archive antes de rodar;
  - um `cmd` absoluto dispensa colocar a bridge dentro do zip, e o jar continua sendo o do plugin instalado.
- **Alternatives Considered:**
  - Pôr o jar da bridge dentro do archive: duplica o jar a cada versão e exige um java dentro do zip.
  - `npx`: exige publicar no npm, o que o usuário recusou.
- **Trade-offs:** a pessoa clica em Install uma vez por conta, na seção Available, e a SC-001 foi ajustada para isso. O spike testa se `"bundled": true` dispensa esse clique; se dispensar, o plugin usa.

### Decision 3: servidor HTTP próprio em loopback, não o servidor embutido da IDE

- **What:** um `com.sun.net.httpserver.HttpServer` ligado só a `127.0.0.1`, numa porta escolhida pelo sistema e reaproveitada entre sessões. A porta fica salva em `catalog-state.json`; se estiver ocupada, outra é escolhida e o catálogo é regravado. O servidor responde só `GET` em dois caminhos fixos (o zip e o ícone), sem listar arquivos e sem ler nada que venha do pedido. Ele sobe e desce junto com um serviço de aplicação.
- **Why:** não depende do servidor embutido estar ligado, das regras de origem dele, nem de API da plataforma.
- **Alternatives Considered:** `com.intellij.httpRequestHandler` no servidor embutido (porta 63342): é API pública, mas o usuário pode desligar esse servidor e as regras de acesso mudam entre versões.
- **Trade-offs:** uma porta a mais em loopback, e o conteúdo é público e estático. Se a porta mudar, os ícones já guardados pelo Air continuam valendo, porque o cache usa id e versão.

### Decision 4: base oficial = ZIP assinado, conferido com BouncyCastle embutido

- **What:**
  1. Baixar `https://resources.jetbrains.com/agentclientprotocol/registry.zip` pelo `HttpRequests` da plataforma.
  2. Conferir que as subchaves de `keys.gpg` estão certificadas pela chave mestra da JetBrains, embutida como constante pública no plugin.
  3. Conferir `registry.json.asc` contra `registry.json` com essas subchaves.
  4. Só então usar o conteúdo. A última cópia válida fica em `official/registry.zip`.
- **Atualização:** na partida, a cada 6 horas e sob demanda em Settings.
- **Why:** decisão 3 do usuário: tão seguro quanto o Air hoje.
- **Alternatives Considered:**
  - Usar o BouncyCastle da plataforma (`intellij.libraries.bouncy.castle.pgp`): o módulo é `visibility="internal"`, então foi rejeitado.
  - Usar o verificador `download-pgp-verifier` da plataforma: não se sabe se é público, então foi rejeitado.
- **Trade-offs:**
  - O zip do plugin cresce cerca de 1,5 MB.
  - Se o carregador de classes da plataforma vier antes do plugin para `org.bouncycastle`, há risco de conflito de versão. O spike cobre isso.
  - Sem cópia válida (primeira partida sem rede), o modo catálogo não liga e o `acp.json` continua.

### Decision 5: quando ligar, desligar e devolver a chave

- **Liga** em `AppLifecycleListener.appFrameCreated` (público) e quando a opção é ligada em Settings. Só liga se:
  - a chave existe (`Registry.getAll()` tem `air.acp.registry.path`);
  - `air.acp.registry.path` e `air.acp.registry.url` estão no valor padrão, ou o valor atual é um arquivo do próprio plugin (pasta `catalog/`);
  - existe cópia oficial válida;
  - o servidor local subiu.
- **Desliga e devolve a chave ao padrão:**
  - em `AppLifecycleListener.appWillBeClosed`, a cada fechamento, para que desinstalar o plugin, que só termina no reinício, não deixe o Air preso no catálogo do plugin;
  - em `dispose()` do serviço, no descarregamento dinâmico;
  - ao desligar a opção em Settings.

  Essa troca substitui o `DynamicPluginListener`, que foi a origem dos problemas críticos.
- **Why:** FR-009 e FR-010, sem API instável.
- **Trade-offs:** a cada partida, o Air carrega primeiro o catálogo oficial e troca segundos depois, quando o frame abre. Conversas abertas de um agente do plugin podem aparecer indisponíveis por um instante.

### Decision 6: uma entrada por conta, sem duplicar no seletor

- **What:**
  - `id`: `cc-agents-seats-<profileId saneado>` (só `[a-z0-9-]`; o id completo fica `acp.registry.cc-agents-seats-<...>`).
  - `name`: `Claude Code · <nome da conta>`, o nome de hoje.
  - `description`: diz que o agente roda o Claude Code CLI do usuário com aquela conta e que o plugin não tem ligação com a Anthropic.
  - `version`: a versão do plugin.
  - `authors`, `license` e `website`: os do plugin.

  Com o modo catálogo ativo, `AcpJsonSync.sync(emptyList())` remove as entradas do plugin no `acp.json`. Quando o modo é desligado, elas voltam.
- **Why:** decisão 1 do usuário e FR-007. As conversas continuam porque a bridge associa a conversa ao `--profile`, não ao nome do agente no Air.
- **Trade-offs:** o Air vê ids novos, então a lista de conversas recentes do Air pode não reabrir sozinha uma conversa antiga. A conversa continua acessível pela lista de sessões da bridge (`session/list`).

### Decision 7: ícone próprio monocromático

- **What:** `src/main/resources/agentIcon/cc-agents-seats.svg`, 16x16, só com `currentColor`, desenhado a partir do `pluginIcon.svg` sem nenhuma marca de terceiros. O servidor local entrega o arquivo, e o Air o recolore para os temas claro e escuro.
- **Why:** decisão 2 do usuário e regra de logos do AGENTS.md.

### Decision 8: limpeza para o Marketplace

- **Remover o patch:** `icons/ClaudeIconPatch.kt`, `icons/ClaudeIconMap.kt`, `icons/ClaudeIconSetting.kt`, `startup/ClaudeIconAppListener.kt`, `startup/ClaudeIconPluginListener.kt`, a caixa de seleção em Settings, as chaves de bundle e as entradas no `plugin.xml`. A exceção sai do AGENTS.md.
- **Trocar `PluginManagerCore.getPlugin`** (`CcAgentsSeatsForAirEnvironment.kt:35`) por `PluginManager.getPluginByClass(CcAgentsSeatsForAirEnvironment::class.java)`, que é público.
- **APIs depreciadas e experimentais:** a fonte da verdade é o relatório do `verifyPlugin`. Cada item vai para um equivalente público não depreciado que exista na 2026.2. Quando não houver, o item fica e o motivo vai para o ADR. Candidatos já vistos:
  - `Application.restart()`;
  - `executeOnPooledThread`, em 14 pontos de Configurable e LoginDialog;
  - `com.intellij.util.Consumer` e `TextPresentation` no widget;
  - `createWidget(project)`.
- **Configuração do `verifyPlugin`:** `pluginVerification.ides` passa a listar explicitamente a IntelliJ IDEA 2026.2.6 e a 2026.3 mais recente. `failureLevel` passa a incluir `COMPATIBILITY_PROBLEMS`, `INTERNAL_API_USAGES` e `INVALID_PLUGIN`.
- **Build de publicação:** passa a usar sempre `platformVersion` (2026.2.5). O `.class` da 0.1.20 citava métodos que só existem na 263, o que indica um build feito contra a IDE local. O `buildPlugin` passa a falhar se `platformLocalPath` estiver definido junto com `-Prelease`.
- **Why:** decisões 6, 7 e 8 do usuário; US-007 e US-008.

### Decision 9: sem `authMethods` nesta entrega

- **What:** a bridge continua com `authMethods: []`.
- **Why:** o Air não exige `authMethods` para abrir o chat, o login continua em Settings, e declarar login por terminal exigiria tratar erros de autenticação na bridge, o que fica fora do escopo. O spike confirma.

## Architecture Overview

**Antes:**

1. `CcAgentsSeatsForAirStartup` chama `syncAgents()`, que grava uma entrada por conta no `~/.jetbrains/acp.json`.
2. O Air mostra essas entradas como agentes personalizados, com ícone genérico.
3. O `ClaudeIconPatch` troca esse ícone por reflexão.

**Depois:**

1. Um serviço de aplicação, `AgentCatalogService`, é dono do modo catálogo. Ao abrir o frame, ele sobe o `LocalCatalogServer` e pede ao `OfficialCatalogFetcher` a última cópia oficial validada (do disco ou da rede).
2. O `CatalogComposer` monta o JSON mesclado e grava `registry-<hash>.json`.
3. O `AirRegistryKey` aponta a chave para esse arquivo, e o Air relê o catálogo.
4. A conta aparece em Available. A pessoa clica em Install, o Air baixa o zip do servidor local, e a conta passa para Installed com linha Chat.
5. Abrir o chat roda `java -jar <bridge> --profile <id>`, a mesma bridge de hoje.
6. Se qualquer condição falhar, o serviço não liga. O `syncAgents()` continua gravando no `acp.json` como hoje, e o plugin avisa uma vez.

### Component Structure

**New Files/Modules** (pacote `br.com.ksfreitas.ccagentsseatsforair.catalog`, plugin raiz):

- `AgentCatalogService.kt`: serviço de aplicação (`@Service`, `Disposable`). Liga e desliga o modo catálogo, guarda o estado, reage a mudanças de conta e ao timer de 6 h e decide a reserva. É o único ponto que chama `AirRegistryKey`.
- `AirRegistryKey.kt`: isola o uso da chave. Funções: `isAvailable()`, `isFreeOrOurs(catalogDir)`, `point(path)` e `reset()`.
- `OfficialCatalogFetcher.kt`: baixa o ZIP oficial, chama o `SignedRegistryVerifier`, guarda a última cópia válida e devolve o `registry.json` como `JsonObject`.
- `SignedRegistryVerifier.kt`: conferência OpenPGP com BouncyCastle. Recebe bytes de `registry.json`, `.asc` e `keys.gpg` e devolve verdadeiro ou falso. Não acessa rede nem disco.
- `JetBrainsMasterKey.kt`: constante com a chave mestra pública da JetBrains, em ASCII armor, com o fingerprint conferido no teste.
- `CatalogComposer.kt`: função pura. Recebe o oficial, as contas, a porta, os caminhos do java e do jar, a plataforma e a versão, e devolve o JSON mesclado. Remove do oficial qualquer id que comece com `cc-agents-seats-`.
- `LocalCatalogServer.kt`: o `HttpServer` em loopback, que serve o zip e o ícone.
- `AgentArchive.kt`: gera o zip mínimo de forma determinística (mesma data e mesma ordem), para o `sha256` ser estável.
- `CatalogPlatform.kt`: converte `os.name` e `os.arch` na chave de plataforma do catálogo.
- `CatalogAppListener.kt`: `AppLifecycleListener` com `appFrameCreated` (liga) e `appWillBeClosed` (devolve a chave).

**Também novos:**

- `src/main/resources/agentIcon/cc-agents-seats.svg`.
- Testes: `CatalogComposerTest`, `SignedRegistryVerifierTest` (com fixtures de chave e assinatura de teste geradas em tempo de teste pelo BouncyCastle), `AgentArchiveTest`, `CatalogPlatformTest`, `AirRegistryKeyTest` (lógica de "livre ou nosso" com um provedor de valores falso) e `LocalCatalogServerTest`.
- `docs/adr/014-air-catalog-connector.md`.

**Modified Files:**

- `CcAgentsSeatsForAirEnvironment.kt`:
  - `bridgeJar()` passa a usar `PluginManager.getPluginByClass`;
  - `syncAgents()` passa a perguntar ao `AgentCatalogService` se o modo catálogo está ativo. Se estiver, grava a lista vazia no `acp.json` e manda o serviço recompor.
- `profiles/ProfileOperations.kt`: nada muda, porque o caminho continua sendo `syncAgents()`.
- `startup/CcAgentsSeatsForAirStartup.kt`: tira a aplicação do ícone (l.28).
- `settings/CcAgentsSeatsForAirConfigurable.kt`:
  - troca a caixa do ícone pela opção "Mostrar as contas como conectores no Air", com o estado atual (ativo, ou o motivo da reserva) e o botão "Atualizar catálogo";
  - troca `executeOnPooledThread` conforme o relatório do verificador.
- `settings/LoginDialog.kt`, `usage/UsageStatusBarWidget.kt`, `usage/UsageStatusBarWidgetFactory.kt` e `notifications/CcAgentsSeatsForAirNotifier.kt`: APIs depreciadas, conforme o relatório do verificador.
- `notifications/CcAgentsSeatsForAirNotifier.kt`: novas notificações `catalogEnabled` (primeira vez), `catalogFallback(reason)` e `catalogSkippedForeignRegistry`.
- `messages/CcAgentsSeatsForAirBundle(_pt_BR).properties`: chaves novas, e as de `settings.claudeIcon` saem.
- `META-INF/plugin.xml`:
  - sai o `DynamicPluginListener`;
  - o `AppLifecycleListener` aponta para `CatalogAppListener`;
  - a descrição do plugin ganha o texto do conector e do servidor local.
- `build.gradle.kts`: dependência `bcpg-jdk18on`, `pluginVerification` explícito e trava de release contra `platformLocalPath`.
- `AGENTS.md`: tira a exceção do ícone; registra a regra da chave do catálogo e do servidor local; corrige o link para `specs/archived/claude-chat-multi-account/`.
- `docs/architecture.md`, `docs/manual-test.md` e `README.md`: descrevem o modo catálogo e a reserva.

**Removed Files:** os cinco arquivos de ícone e listener da Decision 8.

### Component Relationships

- `CatalogAppListener` e `CcAgentsSeatsForAirConfigurable` chamam o `AgentCatalogService`.
- `AgentCatalogService` usa:
  - `OfficialCatalogFetcher`, que usa o `SignedRegistryVerifier` com a `JetBrainsMasterKey`;
  - `LocalCatalogServer`, que serve o `AgentArchive` e o ícone;
  - `CatalogComposer`;
  - `AirRegistryKey`;
  - `CcAgentsSeatsForAirNotifier`.
- `CcAgentsSeatsForAirEnvironment.syncAgents()` consulta o serviço para decidir entre catálogo e `acp.json`. A bridge não muda.

### Data Flow

**Ligar (US-001 a US-003):**

1. No `appFrameCreated`, o serviço roda numa thread de fundo (`AppExecutorUtil`). Se `AirRegistryKey.isAvailable()` falhar, o serviço não liga e avisa a reserva (`no-key`).
2. Se `isFreeOrOurs()` falhar, o serviço não liga e avisa `foreign-registry` (FR-010).
3. `OfficialCatalogFetcher.latest()` traz o oficial validado, da rede ou da cópia em disco. Sem nenhum dos dois, o serviço não liga e avisa `no-official`.
4. `LocalCatalogServer.start(portaSalva)` devolve a porta. `AgentArchive` gera o zip e calcula o `sha256`.
5. `CatalogComposer.compose(...)` devolve o JSON, que vira `registry-<sha do conteúdo>.json`.
6. `AirRegistryKey.point(arquivo)` aponta a chave, o `acp.json` é esvaziado das entradas do plugin e os arquivos antigos são apagados.

**Conta muda:** `ProfileOperations` chama `syncAgents()`. Com o modo ativo, o serviço recompõe e aponta a chave para o arquivo novo.

**Timer de 6 h ou botão Atualizar:** baixa o oficial. Se o hash mudou, recompõe.

**Desligar (fechamento, descarregamento ou opção desligada):** `AirRegistryKey.reset()` e `LocalCatalogServer.stop()`. Se a opção foi desligada, `syncAgents()` volta a gravar no `acp.json`.

## Implementation Approach

### User Story Mapping

- **US-001 (contas como conectores):**
  - componentes: `CatalogComposer`, `AgentCatalogService`, `AirRegistryKey`, `LocalCatalogServer`, `AgentArchive` e o ícone;
  - depende do spike;
  - testes: unitários do composer e do archive, e roteiro manual.
- **US-002 (chat nativo):** a bridge não muda. A entrada leva os mesmos `args` de hoje. Teste: roteiro manual SC-001 a SC-008 já existente.
- **US-003 (catálogo oficial completo e atualizado):**
  - componentes: `OfficialCatalogFetcher`, `SignedRegistryVerifier` e o timer;
  - testes: verifier com chave de teste; composer preserva todas as entradas e `environments`;
  - teste manual: comparar a contagem de agentes com e sem o plugin.
- **US-004 (devolver ao desligar ou desinstalar):** `CatalogAppListener.appWillBeClosed`, `dispose()` e a opção em Settings. Testes: `AirRegistryKeyTest` e o roteiro manual de desinstalação.
- **US-005 (reserva com aviso):** decisões de reserva no serviço e no Notifier. Testes: unitário do serviço com dependências falsas para cada motivo.
- **US-006 (não passar por cima de configuração alheia):** `AirRegistryKey.isFreeOrOurs`. Teste unitário.
- **US-007 (sem API privada):** remoções da Decision 8. Teste: grep no CI de teste (`ArchitectureRulesTest`) proibindo `sun.misc.Unsafe`, `setAccessible` e `com.intellij.air` no código.
- **US-008 (verificação limpa):** limpeza da Decision 8 e configuração do `verifyPlugin`. Teste: `.\gradlew.bat verifyPlugin` sem problemas de compatibilidade nem API interna.

## Integration Points

- **Air:**
  - a chave do Registry `air.acp.registry.path`;
  - o formato do catálogo (ver [contracts.md](contracts.md));
  - o download do archive e do ícone por HTTP em loopback;
  - a instalação feita pelo próprio Air.
- **JetBrains:** `https://resources.jetbrains.com/agentclientprotocol/registry.zip` e a chave mestra pública de downloads.
- **Plataforma (públicas):** `Registry`, `RegistryValue`, `AppLifecycleListener`, `PluginManager.getPluginByClass`, `HttpRequests`, `AppExecutorUtil`, `PropertiesComponent` e `Disposer`.
- **Código atual:** `AcpJsonSync`, `CcAgentsSeatsForAirEnvironment`, `ProfileStore`/`ProfileOperations`, `CcAgentsSeatsForAirNotifier` e o Configurable.

## Technical Constraints

- **Regras do AGENTS.md:**
  - JSON só pela API de árvore;
  - nenhum processo nem rede na EDT;
  - textos nos dois bundles;
  - comentários em inglês;
  - nenhuma credencial lida;
  - nenhum logo de terceiros.
- **Nada do Air no código:** nenhuma classe do pacote `com.intellij.air`, nem por string de reflexão. A única ligação com o Air são os nomes das chaves do Registry.
- **Faixa de versões:** o código compila e passa no `verifyPlugin` da 2026.2.6 em diante, mesmo onde o Air não existe (lá, o modo catálogo simplesmente não liga).
- **Servidor local:** só em 127.0.0.1 e só `GET` nos dois caminhos fixos.
- **Distribuição:** o catálogo mesclado só acrescenta entradas. As oficiais seguem byte a byte iguais ao JSON validado, menos a reserialização.

## Risks & Mitigations

| Risk | Impact | Mitigation |
|---|---|---|
| O Air recusa archive por `http://127.0.0.1` | O modo catálogo não funciona | Spike da fase 1. Plano B: `"bundled": true` ou URL `https://` com certificado local (fora de escopo). Se falhar, a feature fica só com a parte do Marketplace |
| A chave mescla em vez de substituir, ou muda de nome | Agentes duplicados ou o modo não liga | Spike, `isAvailable()` e reserva para o `acp.json` |
| A política da organização tem precedência sobre `path` | As contas somem | `isFreeOrOurs` não enxerga a política. Documentar; a opção em Settings permite voltar ao `acp.json` |
| Conflito de versão do BouncyCastle com o da plataforma | Falha na conferência e o modo não liga | Spike carrega a classe e confere a origem (`codeSource`); se houver conflito, relocar o pacote com shadow |
| O plugin é desinstalado sem fechar a IDE normalmente (queda) | O Air fica com a chave apontando para um arquivo que sumiu | O arquivo continua em `~/.cc-agents-seats-for-air`, e o README ensina a limpar a chave em Help > Find Action > Registry |
| Pessoas sem rede na primeira partida | O modo não liga | Reserva `no-official`; tenta de novo no timer |
| As conversas antigas ficam ligadas aos ids do `acp.json` | Somem da lista de recentes do Air | Continuam pela lista de sessões da bridge; documentado no README |
| Primeiro uso exige Install por conta | Um clique a mais | Notificação de primeira vez explica o passo; o spike testa `bundled` |

## Open Questions

Nenhuma de produto. As técnicas abaixo são respondidas pelo spike da fase 1, cada uma com um caminho já decidido:

1. Archive e ícone por `http://127.0.0.1` funcionam. Se não funcionarem, a feature para na parte do Marketplace e o ADR registra o motivo.
2. `"bundled": true` dispensa o Install. Se dispensar, passa a ser usado.
3. A chave substitui o catálogo e é aplicada sem reiniciar. Se não, a reserva vale e o ADR registra.
4. O card mostra a linha Chat.
5. O BouncyCastle embutido carrega sem conflito.

## Next Steps

1. Run `/codeadvisor-dev:plan`.
