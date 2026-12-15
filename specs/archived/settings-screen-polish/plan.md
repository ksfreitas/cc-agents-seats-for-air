# Chore: Acabamento da tela de configurações do plugin

## Chore Description

A tela **Settings > AI > Air > CC Agents Seats for Air** (`settings/CcAgentsSeatsForAirConfigurable.kt`) funciona, mas tem arestas. Esta chore reúne o que o usuário pediu e o acabamento que decorre disso. A captura de tela anexada (`AIR_Screenshot_2026-12-15_11-34-05.png`) mostra a tela como está: breadcrumb `AI › Air › CC Agents Seats for Air`, grupo "Claude accounts", barra com Add, Remove, Edit (desabilitado), Sign In, Sign Out, Refresh Status e Repair Sharing, e a tabela Name / Status / Sign-In Method com Codebit e Personal conectadas e Codebit Extra desconectada.

### 1. Caminho do menu na documentação

O usuário viu que o caminho do menu na doc não bate com a tela. O caminho real, pelo breadcrumb da captura, é `AI › Air › CC Agents Seats for Air` (dentro de Settings). A pesquisa achou estes pontos desatualizados ou inconsistentes, que viram a lista de correção:

- `CcAgentsSeatsForAirConfigurable.kt:50`: o KDoc diz `Settings > Tools > CC Agents Seats for Air`. É o caminho antigo, anterior ao grupo Air.
- `README.md:55` e `README.md:230` (seção "Upgrading from Agent Seats"): apontam a página `Air Claude Accounts`, nome que não existe mais. A página se chama `CC Agents Seats for Air`.
- `docs/manual-test.md:222`: idem, `Settings > AI > Air > Air Claude Accounts`.
- `plugin.xml:23` (change-notes): usa a notação `Settings | AI | Air | ...` e `Tools | Manage Claude Accounts`, diferente do `>` usado no resto do projeto e da doc.
- `ManageAccountsAction.kt:9`: o KDoc cita só "Tools menu or Find Action"; está certo, mas a doc deve dizer onde a ação fica (menu Tools, último item) de forma idêntica à do README.

A forma padrão passa a ser **Settings > AI > Air > CC Agents Seats for Air** (EN) e **Configurações > AI > Air > CC Agents Seats for Air** (PT), igual ao breadcrumb da captura. A entrada do menu Tools continua **Tools > Manage Claude Accounts** / **Ferramentas > Gerenciar contas do Claude**. O executor deve **conferir no IDE em execução** (`./gradlew runIde`) o caminho real do Settings e a posição da ação no menu Tools, e corrigir o padrão acima se o IDE mostrar outra coisa (ver Notes).

### 2. Reordenar contas (setas para cima e para baixo)

Hoje a barra tem `.disableUpDownActions()`. A ordem das contas em `profiles.json` define a ordem dos agentes no `acp.json` (`AcpJsonSync.desiredEntries` mapeia `config.profiles` na ordem), do seletor de conta no chat (bridge) e do tooltip do widget de uso. Falta permitir ao usuário mudar essa ordem:

- Botões **Move Up** e **Move Down** na barra, atuando na linha selecionada, com a seleção acompanhando a linha. Desabilitados na primeira linha (subir) e na última (descer), e sem seleção.
- A conta padrão (`Personal`) também pode ser movida; o id `default` não muda.
- A mudança de linha aparece na hora (otimista) e é gravada em `profiles.json` por uma thread de pool, em fila serial (um executor de 1 thread), para que cliques rápidos não gravem fora de ordem. Grava-se a **lista inteira de ids na ordem exibida** (`reorder(ids)`), não "mover um passo", assim a última gravação vence e fica idempotente. Falha na gravação: mostra erro e recarrega a lista do arquivo.
- A ordem deve chegar ao Air: o `AcpJsonSync.sync` hoje preserva a posição de chaves já existentes e compara o JSON por igualdade de mapa (que ignora ordem), então reordenar não escreveria nada. O sync passa a reordenar as chaves que o plugin gerencia dentro das mesmas posições, sem mexer nas posições dos servidores de terceiros, e a tratar "mesma lista, ordem diferente" como mudança. Quando muda, o `onAgentsChanged` avisa, como já acontece em add/remove/rename (o aviso diz para reiniciar a IDE).

### 3. Entrar e Sair habilitados conforme o estado

Hoje **Sign In…** e **Sign Out** ficam sempre habilitados. Regra pedida: conta conectada habilita só **Sign Out**; conta desconectada habilita só **Sign In…**. Definição completa, sobre a linha selecionada:

| Estado da linha | Sign In… | Sign Out |
| --- | --- | --- |
| sem seleção | desabilitado | desabilitado |
| `CONNECTED` (Signed in) | desabilitado | habilitado |
| `DISCONNECTED`, `EXPIRED`, `UNKNOWN` | habilitado | desabilitado |
| ainda verificando ("Checking…") | desabilitado | desabilitado |

`EXPIRED` e `UNKNOWN` ficam com Sign In porque o caminho para recuperar a conta é entrar de novo. Para isso a `Row` passa a guardar o `AuthState` (hoje guarda só o texto). A barra precisa atualizar quando o estado chega depois da verificação: `replaceRow`/`showChecking` chamam `ActivityTracker.getInstance().inc()` (API pública) para a barra reavaliar os botões, além da atualização por mudança de seleção, que o `ToolbarDecorator` já faz.

### 4. Acabamento adicional na tela

Decisões minhas, dentro do pedido "caprichar e melhorar o acabamento", todas pequenas e contidas na tela:

- **Remove desabilitado para a conta padrão.** Hoje o botão fica habilitado e mostra um aviso "não pode ser removida". Passa a ficar desabilitado (`setRemoveActionUpdate`) quando a linha é a conta padrão ou não há seleção. O aviso `settings.remove.defaultNotAllowed` continua como proteção dentro de `removeAccount()`.
- **A seleção sobrevive a recarregamentos.** Hoje `tableModel.items = ...` em `showChecking` perde a seleção a cada Refresh, add, rename e retorno do login. Passa a guardar o id da conta selecionada antes e restaurar depois. Na abertura da página (sem seleção anterior), seleciona a primeira linha, para os botões já refletirem uma conta.
- **Coluna "Sign-In Method" sem valor cru.** Quando o claude informa `none` ou nada, mostra `—` em vez de `none`. Constante no código, sem texto traduzível.
- **Dica sob a tabela** (nova chave `settings.profiles.comment`, EN e PT): "Changes to the account list apply to the Air agents after the IDE restarts." Alinha a tela com o aviso `notification.agentsUpdated` e explica por que a ordem só aparece no Air depois do restart.
- **Tooltips das novas setas** vêm do próprio `ToolbarDecorator` (nomes padrão da plataforma, já traduzidos pelo IDE); não criar chaves novas para elas.

Fora do escopo: mudar a janela de login, o campo do executável, a opção de ícone, o `RemoveAccountDialog` e qualquer texto fora desta tela.

## Relevant Files

- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/settings/CcAgentsSeatsForAirConfigurable.kt`: a tela. Remove `.disableUpDownActions()`, adiciona `setMoveUpAction`/`setMoveDownAction` com atualização de habilitação, `setRemoveActionUpdate`, ações de login/logout com `update(e)`, `Row` com `AuthState`, restauração da seleção, texto do método, dica sob a tabela, e o KDoc corrigido (linha 50, "Settings > Tools").
- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/ProfileStore.kt`: ganha `reorder(ids: List<String>)`. Segue o padrão de `rename`/`remove` (`JsonFiles.update`, `normalize`, `rawProfiles`, `withProfiles`): reordena os objetos da lista bruta preservando campos desconhecidos de cada perfil; ids desconhecidos são ignorados; perfis que não estão em `ids` (por exemplo criados por outra janela no meio) ficam no fim, na ordem atual; o perfil `default` continua existindo.
- `shared/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/ProfileStoreTest.kt`: testes de `reorder` (ver passo 2).
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/profiles/ProfileOperations.kt`: `reorder(ids)`: chama `store().reorder(ids)` e `syncAgents()`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/profiles/ProfileService.kt`: `reorder(ids)` delegando a `ops`, com KDoc.
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/profiles/ProfileOperationsTest.kt`: teste de que `reorder` grava a ordem e chama o `sync`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/acp/AcpJsonSync.kt`: `sync` reordena as chaves gerenciadas dentro das posições já ocupadas por elas (chaves de terceiros não se movem; chaves novas vão para o fim) e considera `changed` também a mudança só de ordem (comparar `servers.keys.toList()` com `merged.keys.toList()`, já que `JsonObject ==` ignora a ordem).
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/acp/AcpJsonSyncTest.kt`: testes de reordenação (ver passo 3).
- `src/main/resources/messages/CcAgentsSeatsForAirBundle.properties` e `CcAgentsSeatsForAirBundle_pt_BR.properties`: chave nova `settings.profiles.comment`. `BundleParityTest` e `BundleKeysInCodeTest` exigem paridade de chaves e que toda chave usada no código exista.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/actions/ManageAccountsAction.kt`: só o KDoc (alinha o texto com o caminho padrão).
- `src/main/resources/META-INF/plugin.xml`: change-notes do 0.1.x com a notação `|` (linha 23), alinhada ao `>`.
- `bridge/src/main/resources/i18n/bridge.properties` e `bridge_pt_BR.properties` (linhas 73 e 75) e `src/main/resources/messages/CcAgentsSeatsForAirBundle*.properties` (linha 15): já usam o caminho padrão; conferir e manter iguais. Não devem mudar, a menos que a conferência no IDE (passo 1) mostre outro caminho.
- `README.md` (EN e PT): linhas 55 e 230 (nome antigo da página); seção "Accounts and sharing" / "Contas e compartilhamento" (linhas 111 a 118 e 286 a 293): lista de ações da tabela passa a incluir **Move Up** / **Move Down** e a regra de Sign In / Sign Out; remover da lista `Remove…` a frase sobre a conta padrão só se o botão ficar desabilitado (manter "não pode ser removida"). `Status: ... (0.1.13)` fica como está (não faz parte desta chore).
- `docs/manual-test.md`: linha 222 (nome antigo), seção de Sign Out (SC-006, linha ~90) e as verificações de tradução (SC-005, linha 78); novo bloco de verificação da tela (ver passo 6).
- `docs/architecture.md` (linha 72) e `docs/adr/005-air-agent-connector.md` (linhas 21 e 43): só conferir o caminho; ADR é histórico e não se reescreve, então só `architecture.md` muda se divergir.
- `CHANGELOG.md`: entradas em `[Unreleased]`: Added (reordenar contas) e Changed (botões Sign In / Sign Out e Remove conforme o estado, seleção mantida, caminho do menu na documentação).
- `AGENTS.md`: sem mudança (regras relevantes: comentários em inglês; todo texto visível em bundle nos dois idiomas; sem API `@ApiStatus.Internal`; chamadas de processo nunca na EDT).

### New Files

Nenhum arquivo novo de código. Este plano fica em `specs/settings-screen-polish.md`.

## Step by Step Tasks

### 1. Confirmar o caminho do menu no IDE e consertar a documentação

- Subir `./gradlew runIde -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"` (ou o caminho local usado no projeto) e conferir: (a) o breadcrumb da página em Settings; (b) onde fica **Manage Claude Accounts** no menu Tools; (c) o texto real do menu em PT (`Ferramentas > Gerenciar contas do Claude`, vem de `action.br.com.ksfreitas.ccagentsseatsforair.ManageAccounts.text` no bundle PT).
- Padronizar, em todos os pontos listados em "Chore Description, item 1", para o que o IDE mostrar. Se confirmar `AI › Air › CC Agents Seats for Air`, usar **Settings > AI > Air > CC Agents Seats for Air** (EN) e **Configurações > AI > Air > CC Agents Seats for Air** (PT).
- Corrigir: KDoc `CcAgentsSeatsForAirConfigurable.kt:50`; `README.md` linhas 55 e 230; `docs/manual-test.md` linha 222; `plugin.xml` linha 23 (trocar `|` por `>`); ajustar o KDoc de `ManageAccountsAction.kt`.
- Procurar de novo com `grep -rnIE "Air Claude Accounts|Settings \||Settings > Tools" . --exclude-dir=build --exclude-dir=.git --exclude-dir=archived --exclude-dir=.idea` e conferir que só sobram menções históricas legítimas (nome do plugin antigo na seção de migração, `CHANGELOG.md` e `docs/adr/`).

### 2. `ProfileStore.reorder` e os testes dele

- `reorder(ids: List<String>)`: dentro de `JsonFiles.update`, `normalize` e `rawProfiles`; monta a nova lista: primeiro os objetos cujo `id` está em `ids`, na ordem de `ids` (ids repetidos e desconhecidos ignorados), depois os restantes na ordem atual; `withProfiles(root, novaLista)`. Não altera nenhum campo dos perfis.
- Testes em `ProfileStoreTest` (JUnit 5, `@TempDir`): ordem aplicada e persistida (recarregar e comparar); id desconhecido ignorado; perfil ausente da lista vai para o fim; campo desconhecido de um perfil é mantido; reordenar com arquivo corrompido lança `CorruptJsonException` e mantém o arquivo; a conta `default` pode ir para qualquer posição.

### 3. Ordem no `acp.json`

- Em `AcpJsonSync.sync`: construir `merged` mantendo as chaves de terceiros e as gerenciadas nas posições atuais, mas preenchendo as posições ocupadas pelas gerenciadas, em sequência, com as chaves de `entries` na ordem desejada; as que sobrarem (novas) entram no fim. `changed` passa a ser `newRoot != root || ordem das chaves mudou`. Manter o backup `acp.json.bak` e o resto como está.
- Testes em `AcpJsonSyncTest`: (a) trocar a ordem de dois perfis reescreve o arquivo e devolve `changed = true`; (b) um servidor de terceiros entre dois agentes do plugin permanece na posição; (c) sync repetido com a mesma ordem devolve `changed = false`; (d) campos desconhecidos de um agente (por exemplo `env`) sobrevivem à reordenação.

### 4. `ProfileOperations` e `ProfileService`

- `ProfileOperations.reorder(ids)`: `store().reorder(ids)` e `syncAgents()`. `ProfileService.reorder(ids)` delega, com KDoc em inglês.
- Teste em `ProfileOperationsTest`: adiciona duas contas, chama `reorder`, `load()` devolve a ordem nova e o `sync` fake foi chamado.

### 5. A tela (`CcAgentsSeatsForAirConfigurable.kt`)

- `Row`: acrescentar `authState: AuthState?`. `showChecking` cria as linhas com `authState = null` e `state = "Checking…"`; a verificação preenche `status?.state`.
- Linha selecionada ainda "verificando" é distinguida por um campo `checked: Boolean` (ou `authState == null && state == checking`); escolher uma forma só e documentar no KDoc da `Row`.
- Substituir `extraAction(...)` das ações de login e logout por uma variante com `enabledWhen: (Row?) -> Boolean` aplicada em `update(e)`: `e.presentation.isEnabled = enabledWhen(selectedRow())`. Sign In: linha existe, verificada e `authState != CONNECTED`. Sign Out: linha existe e `authState == CONNECTED`. Refresh e Repair continuam sempre habilitados.
- Setas: remover `.disableUpDownActions()`; `setMoveUpAction { moveSelected(-1) }`, `setMoveDownAction { moveSelected(+1) }`, mais `setMoveUpActionUpdate`/`setMoveDownActionUpdate` para desabilitar no topo, no fim e sem seleção. `moveSelected(delta)` roda na EDT: troca as linhas no `tableModel` (`exchangeRows`) mantendo a seleção na linha movida, atualiza `profiles` na nova ordem e enfileira a gravação no executor serial (`AppExecutorUtil.createBoundedApplicationPoolExecutor("CC Agents Seats for Air reorder", 1)`) com `ProfileService.getInstance().reorder(ids)`. Falha: `Messages.showErrorDialog` com a mensagem e `reload(bindValues = false)`. Um reload não deve reverter uma gravação ainda na fila: o reload roda no mesmo executor serial depois da gravação, ou `showChecking` descarta o resultado se houver gravação pendente (escolher o primeiro; é o mais simples e correto).
- `.setRemoveActionUpdate { selectedRow()?.profile?.isDefault == false }`.
- Seleção: em `showChecking`, guardar `selectedRow()?.profile?.id` antes de trocar `tableModel.items` e restaurar com `table.setRowSelectionInterval` depois; se não havia seleção e `bindValues` é true, selecionar a linha 0 quando existir.
- `ActivityTracker.getInstance().inc()` ao final de `replaceRow` e de `showChecking` (importar `com.intellij.ide.ActivityTracker`; API pública).
- Coluna de método: ao criar a linha de resultado, `method = status?.authMethod?.takeIf { it.isNotBlank() && !it.equals("none", ignoreCase = true) } ?: "—"`; linha "Checking…" fica com método vazio.
- Dica sob a tabela: no grupo, depois do `row { cell(decorator.createPanel()) }`, `row { comment(CcAgentsSeatsForAirBundle.message("settings.profiles.comment")) }`.
- Corrigir o KDoc da classe: `Settings > AI > Air > CC Agents Seats for Air`, e acrescentar que as contas podem ser reordenadas.
- Chave nova nos dois bundles, EN: `settings.profiles.comment=Changes to the account list apply to the Air agents after the IDE restarts.`; PT: `settings.profiles.comment=As mudanças na lista de contas valem para os agentes do Air depois que a IDE for reiniciada.` Respeitar as convenções dos bundles (acentos como no arquivo PT existente; reticências com `…`).

### 6. Documentação, manual de teste e changelog

- `README.md` EN e PT: na lista de ações da tabela (linhas 111 a 118 e 286 a 293), acrescentar **Move Up** / **Move Down** ("muda a posição da conta; a ordem vale também para a lista de agentes do Air, depois de reiniciar a IDE") e, em **Sign In…** e **Sign Out**, a frase da regra de habilitação (Sign In só para conta desconectada; Sign Out só para conta conectada). Em **Remove…**, dizer que fica desabilitado para a conta padrão.
- `docs/manual-test.md`: novo bloco curto "Settings screen" (EN, como o resto do arquivo) com os passos: (1) selecionar conta conectada, só Sign Out habilitado; (2) selecionar desconectada, só Sign In habilitado; (3) logo após Refresh, os dois desabilitados até a verificação terminar; (4) conta padrão selecionada, Remove desabilitado; (5) mover uma conta para cima e para baixo, a seleção a acompanha, o topo desabilita Move Up e o fim desabilita Move Down; (6) reiniciar a IDE e conferir a ordem na lista de agentes do Air e em `~/.jetbrains/acp.json`; (7) Refresh mantém a conta selecionada; (8) `none` aparece como `—`; (9) a dica sob a tabela existe em EN e em PT. Referenciar o bloco em SC-005 (strings) e SC-006 (sign out).
- `CHANGELOG.md` em `[Unreleased]`:
  - `### Added`: "The accounts table can be reordered with the Move Up and Move Down buttons. The order is also the order of the agents in Air, after a restart."
  - `### Changed`: "Sign In is enabled only for a signed-out account and Sign Out only for a signed-in one. Remove is disabled for the default account. The selected account stays selected after a refresh. The sign-in method column shows a dash instead of `none`. The settings page has a note about restarting the IDE. Documentation and the plugin change notes now use the same menu path as the settings page."
- Não alterar a versão (`pluginVersion`) nem `bumpBuild`; isso só vale quando se entrega um zip.

### 7. Rodar os comandos de validação

Executar os "Validation Commands" abaixo, corrigir o que falhar e rodar de novo até ficar tudo verde. Conferir à mão a tela no `runIde` com os casos do bloco novo do manual de teste (a captura de tela de referência mostra três contas: duas conectadas e uma desconectada, bom cenário para os passos 1 a 3).

## Validation Commands

Substituir `<IDE>` pela pasta de instalação do IDE (por exemplo `"/Applications/IntelliJ IDEA.app/Contents"`) ou usar `CC_AGENTS_SEATS_FOR_AIR_IDE_PATH`; JDK 25 (`JAVA_HOME` apontando para o `jbr` do IDE).

- `./gradlew :shared:test :bridge:test -PplatformLocalPath=<IDE>`: testes de `ProfileStore.reorder` e nenhuma regressão em `shared` e `bridge`.
- `./gradlew test -PplatformLocalPath=<IDE>`: testes do plugin, incluindo `AcpJsonSyncTest`, `ProfileOperationsTest`, `BundleParityTest` e `BundleKeysInCodeTest` (paridade EN/PT e chaves usadas no código).
- `./gradlew build -PplatformLocalPath=<IDE>`: compila tudo (plugin, shared, bridge) e roda as verificações do build.
- `grep -rnIE "Air Claude Accounts|Settings \||Settings > Tools" . --exclude-dir=build --exclude-dir=.git --exclude-dir=.gradle --exclude-dir=archived --exclude-dir=.idea`: só devem restar as menções históricas (seção de migração do README, `CHANGELOG.md`, `docs/adr/`).
- `grep -n "disableUpDownActions" src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/settings/CcAgentsSeatsForAirConfigurable.kt`: não pode retornar nada.
- Conferência manual no `./gradlew runIde -PplatformLocalPath=<IDE>` seguindo o bloco "Settings screen" do `docs/manual-test.md` (não há teste automatizado de UI no projeto).
- Rodar `/codeadvisor-dev:fix-idea-diagnostics` nos arquivos alterados antes do commit.

## Notes

- **Ponto não resolvido: qual caminho do menu o usuário viu como diferente.** O breadcrumb da captura (`AI › Air › CC Agents Seats for Air`) bate com o que o README já dizia (`Settings > AI > Air > CC Agents Seats for Air`). Os desencontros reais que a pesquisa achou são os listados no item 1 (KDoc "Settings > Tools", nome antigo "Air Claude Accounts" em dois lugares do README e no manual de teste, notação `|` no `plugin.xml`). Se o usuário estava se referindo ao caminho do menu **Tools > Manage Claude Accounts** (por exemplo, a ação não aparece em Tools no Air, ou aparece em outro menu), o passo 1 (conferência no `runIde`) é o que decide, e a doc e o `plugin.xml` seguem o que o IDE mostrar.
- A ordem só chega ao Air depois de reiniciar a IDE, como add, rename e remove hoje (o Air lê o `~/.jetbrains/acp.json` na partida). A dica sob a tabela e a mensagem de `notification.agentsUpdated` deixam isso explícito.
- Reordenar mexe em `~/.jetbrains/acp.json`: o `AcpJsonSync` já guarda `acp.json.bak` antes de escrever; a reordenação não toca nos servidores de terceiros nem em campos desconhecidos dos agentes do plugin.
- A API `ToolbarDecorator.setMoveUpAction` / `setRemoveActionUpdate` e `ActivityTracker` são públicas, em linha com a regra do `AGENTS.md` de não usar `@ApiStatus.Internal`. Se alguma delas se mostrar interna na plataforma 2026.2.5, trocar por uma `AnAction` própria na barra (`addExtraAction`) com ícones `AllIcons.Actions.MoveUp` / `MoveDown`, mantendo a mesma lógica.
- Regra global do usuário para a execução: o orquestrador não edita código; os agentes Haiku aplicam as edições dos passos 2 a 6 (com este plano como briefing mecânico, arquivos exatos e o antes/depois) e o orquestrador roda lint, testes e confere o diff. Edições no mesmo arquivo (`CcAgentsSeatsForAirConfigurable.kt`, `README.md`, os dois bundles) vão para um agente só.

## Implementation status

- [x] 1. Menu path fixed in the KDoc, README (EN and PT), `docs/manual-test.md`, `plugin.xml` and `ManageAccountsAction`. Not confirmed in `runIde`: the path follows the breadcrumb in the screenshot.
- [x] 2. `ProfileStore.reorder` with tests.
- [x] 3. `AcpJsonSync.sync` follows the order of the plugin keys, with tests.
- [x] 4. `ProfileOperations.reorder` and `ProfileService.reorder`, with tests.
- [x] 5. Settings screen: move up/down, Sign In/Sign Out by state, Remove disabled for the default account, selection kept, dash for `none`, note under the table.
- [x] 6. README, manual test ("Settings screen" section) and CHANGELOG.
- [ ] 7. `sh ./gradlew test :shared:test :bridge:test` and `build` pass. Manual check in `runIde` and `fix-idea-diagnostics` still pending.

Deviations: the platform methods are `setRemoveActionUpdater`, `setMoveUpActionUpdater` and `setMoveDownActionUpdater` (not `*ActionUpdate`). Review added a `moveEpoch` guard so a move made during a reload is not overwritten, and the claude lookup and status checks now run outside the serial reorder queue.
