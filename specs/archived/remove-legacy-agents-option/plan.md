# Chore: Remover a opção "Keep the agents of chats made before catalog mode" e deixar os agentes legados automáticos

## Chore Description

A 0.1.27 trouxe, em **Settings > AI > Air > CC Agents Seats for Air**, a opção **Keep the agents of chats made before catalog mode** (`LegacyAgentsSetting`, ligada por padrão). Ela decide se o plugin grava no `~/.jetbrains/acp.json` um agente "legado" por conta, que permite apagar as linhas antigas da lista de chats do Air (ADR-015). O pedido é tirar essa opção da tela: se houver algo antigo, o plugin só deve permitir remover, ou remover sozinho os duplicados.

**O que é possível.** Remover os duplicados sozinho não é possível: as linhas são dados internos do Air (`acp/projects/*/threads`, `air/session-identities`), e o AGENTS.md proíbe depender deles. Também não adianta responder uma lista vazia: nos logs da bridge o Air chamou `session/list` no agente legado 543 vezes, sempre vazio, e 5 linhas antigas continuam na lista. Só o `session/delete` do agente legado as remove, e ele funcionou (24 chamadas `session/delete legacy` nos logs de 2026-12-16).

**Decisão.** Sem opção, o plugin passa a gerir os agentes legados sozinho, com três regras:
1. **Só para quem pode ter linhas antigas.** Ficam só as contas que já existiam antes desta atualização. Uma instalação nova não ganha agente legado, e uma conta criada depois também não.
2. **Com prazo.** Depois de 14 dias eles saem do `acp.json` sozinhos, no próximo início da IDE. Não é preciso desligar nada.
3. **Sem opção.** A chave `cc-agents-seats-for-air.legacyAgents` do IDE é apagada.

**Como o plugin sabe se a instalação é antiga.** Na primeira vez que o modo catálogo grava os agentes legados, ele compara o `createdAt` do perfil padrão (`profiles.json`) com o relógio: se o perfil tem mais de 1 hora, o plugin já era usado, e a janela de 14 dias é aberta. Se tem menos, é instalação nova e a janela nasce já vencida. A janela fica gravada no `state.json`, para valer uma única vez. Esse critério não depende da ordem em que o `profiles.json` é criado no início da IDE.

**Estado atual da máquina do dono (motivo do cuidado com o prazo).** Os agentes legados foram desligados pela opção, o `acp.json` está vazio, e ainda restam 5 linhas antigas no Air (3 de `acp.claude-code-codebit`, 2 de `acp.claude-code-personal`), sem como apagar. Com a regra acima, a primeira partida da nova versão abre a janela (o perfil padrão é de 2026-12-13 ou anterior), grava os agentes legados e mostra o aviso de reinício.

## Relevant Files

- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/catalog/LegacyAgentsSetting.kt`: a preferência a remover (inclusive `shouldResync`).
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/catalog/LegacyAgentsSettingTest.kt`: testa só `shouldResync`; sai junto.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/settings/CcAgentsSeatsForAirConfigurable.kt`: a caixa de seleção (linha após `catalogBox`), `savedLegacyAgents`, `applyLegacyAgents`, `catalogModeChanged` em `apply()` e os imports que só eles usam (`Cell`, `selected`, `LegacyAgentsSetting`, `CcAgentsSeatsForAirNotifier`). Volta à forma anterior à 0.1.27: `checkBox(CatalogTexts.mode())...` direto, e `apply()` com `super.apply(); applyCatalogMode()`.
- `src/main/resources/messages/CcAgentsSeatsForAirBundle.properties` e `CcAgentsSeatsForAirBundle_pt_BR.properties`: chaves `settings.legacyAgents` e `settings.legacyAgents.comment`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/CcAgentsSeatsForAirEnvironment.kt`: `clearAcpJson()` (hoje lê `LegacyAgentsSetting.enabled`) passa a usar a política.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/acp/AcpJsonSync.kt`: `legacyEntries`, `bridgeArgs(..., legacy)` e `syncForCatalogMode` ficam como estão. O `state.json` já preserva campos desconhecidos: `JsonObject(old + jsonOf("version" to 1, "acpKeys" to keys))` (linha ~106).
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/startup/CcAgentsSeatsForAirStartup.kt`: apagar a preferência antiga, no molde do `unsetValue("cc-agents-seats-for-air.claudeIcon")` (linha ~27).
- `shared/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/shared/JsonFiles.kt`: `JsonFiles.update` (atômico, com trava) grava a janela. `Profile.createdAt` e `ProfilesConfig` vêm de `Profile.kt` e `ProfileStore.kt`.
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/acp/AcpJsonSyncTest.kt`: teste de que o `sync` preserva o campo novo do `state.json`.
- Documentação: `README.md` (parágrafo do modo catálogo e bullet de Known limitations, em inglês e português), `docs/api.md` (linhas ~14, ~21, ~37), `docs/architecture.md` (linhas ~48 e ~149-152), `docs/adr/015-legacy-agents-for-pre-catalog-chats.md`, `docs/manual-test.md` (linhas ~27, ~374, ~381 e o caso A22), `CHANGELOG.md` (`[Unreleased]`).

### New Files

- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/acp/LegacyAgentsPolicy.kt`: a política (pura) e o acesso à janela no `state.json`.
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/acp/LegacyAgentsPolicyTest.kt`: testes da política.

## Step by Step Tasks

### [x] 1. Política dos agentes legados (nova)

Em `acp/LegacyAgentsPolicy.kt` (comentários em inglês), um `object LegacyAgentsPolicy`:
- `const val RETENTION_DAYS = 14L` e `MIN_PROFILE_AGE = Duration.ofHours(1)`.
- `data class Window(val until: Instant, val profileIds: Set<String>)`.
- Função pura `fun select(stored: Window?, config: ProfilesConfig, now: Instant): Selection`, com `data class Selection(val window: Window, val profiles: List<Profile>)`:
  - `stored == null`: abre a janela. O perfil padrão (`config.profiles` com `isDefault`) com `createdAt` parseável e anterior a `now - MIN_PROFILE_AGE`, ou com `createdAt` que não dá para interpretar, abre `Window(now + 14 dias, todos os ids)`; senão `Window(now, ids)` (já vencida).
  - com a janela (guardada ou recém-aberta): se `now < until`, `profiles` são os perfis de `config.profiles` cujo id está em `profileIds`, na ordem do config; se não, lista vazia. Uma conta criada depois da abertura não entra, e uma removida some.
- Acesso ao arquivo, na mesma classe ou numa classe pequena do mesmo arquivo: `read(paths): Window?` e `write(paths, window)` sobre `paths.stateFile`, usando `JsonFiles.update(paths.stateFile, { jsonOf("version" to 1, "acpKeys" to emptyList<String>()) })` e o campo `"legacyAgents"` (`{"until": "<ISO-8601>", "profiles": [...]}`), sem tocar nos demais campos. Um campo ausente ou malformado conta como "sem janela".
- Função de conveniência `fun entriesFor(paths, config, now, javaPath, bridgeJar, localeTag): List<AcpAgentEntry>`: lê a janela, chama `select`, grava a janela quando ela é nova, e devolve `AcpJsonSync.legacyEntries(config.copy(profiles = selection.profiles), javaPath, bridgeJar, localeTag)` (lista vazia sem perfis).

### [x] 2. Usar a política em `clearAcpJson()`

Em `CcAgentsSeatsForAirEnvironment.clearAcpJson()`: sem `bridgeJar()`, continua o `syncForCatalogMode(null)` sem carregar perfis (como hoje). Com o jar, dentro do mesmo `syncWith { ... }`: carregar o `ProfilesConfig`, chamar `LegacyAgentsPolicy.entriesFor(...)` com `Instant.now()`, e `AcpJsonSync(paths).syncForCatalogMode(entries.takeIf { it.isNotEmpty() })`. Remover o import e o uso de `LegacyAgentsSetting`. Atualizar o KDoc de `clearAcpJson()` e de `syncAgents()` (já citam a opção).

### [x] 3. Tirar a opção das configurações

- `CcAgentsSeatsForAirConfigurable.kt`: remover o `lateinit var catalogBox`, a linha da caixa **Keep the agents...** (com o `enabledIf`), `savedLegacyAgents` (declaração e atribuição em `reset()`), `applyLegacyAgents`, o `catalogModeChanged` e a chamada em `apply()`, e os imports que ficarem sem uso. O resto do arquivo não muda.
- Bundles: apagar `settings.legacyAgents` e `settings.legacyAgents.comment` nos dois arquivos.
- Apagar `LegacyAgentsSetting.kt` e `LegacyAgentsSettingTest.kt`.
- `CcAgentsSeatsForAirStartup.kt`: ao lado da linha do `claudeIcon`, adicionar `PropertiesComponent.getInstance().unsetValue("cc-agents-seats-for-air.legacyAgents")` com o comentário "Removes the setting of the dropped legacy agents option."

### [x] 4. Testes de regressão

- `LegacyAgentsPolicyTest` (JUnit 4, arquivos em pasta temporária como `AcpJsonSyncTest`):
  1. sem janela e perfil padrão criado há 3 dias: abre a janela de 14 dias e seleciona todos os perfis;
  2. sem janela e perfil padrão criado há 5 minutos: janela já vencida, nenhum perfil;
  3. sem janela e `createdAt` ilegível: abre a janela de 14 dias;
  4. janela ativa: só os perfis guardados, na ordem do config; um perfil novo fica de fora e um removido some;
  5. janela vencida (`now >= until`): nenhum perfil;
  6. `entriesFor` grava a janela uma única vez: a segunda chamada devolve o mesmo `until` (relógio avançado) e não reabre;
  7. as entradas devolvidas têm a mesma chave de `desiredEntries` e `--legacy` no fim dos args.
- `AcpJsonSyncTest`: um `sync` e um `syncForCatalogMode(null)` depois de gravada a janela preservam o campo `legacyAgents` do `state.json` e só mexem em `acpKeys`.

### [x] 5. Documentação

- `README.md` (parágrafo do modo catálogo, inglês e português): trocar a descrição da opção por "os agentes legados são mantidos sozinhos por 14 dias depois da atualização, só para as contas que já existiam, e depois saem do `acp.json`; apagar uma linha antiga remove só a linha". Remover "turn the option off" e "reinicie a IDE" do passo de desligar, e manter a observação de que o Air só lê o `acp.json` no início. Ajustar o bullet de Known limitations nas duas línguas (o segundo agente sem ícone some depois do prazo).
- `docs/api.md`: linhas ~14, ~21 e ~37, sem a opção; dizer que o `--legacy` vale pelo prazo.
- `docs/architecture.md`: linha ~48 e as linhas ~149-152: remover o bullet **Settings** e o `LegacyAgentsSetting`; descrever `LegacyAgentsPolicy` (janela de 14 dias no `state.json`, regra de instalação nova, contas já existentes).
- `docs/adr/015-legacy-agents-for-pre-catalog-chats.md`: adicionar a seção `## Update 2026-12-16` com a decisão nova (sem opção, janela de 14 dias, só contas existentes, `LegacyAgentsPolicy`) e marcar como substituídos os itens do **Decision** sobre a opção e o `shouldResync`; nas **Consequences**, trocar "turns the option off" por "saem sozinhos depois de 14 dias" e registrar que adicionar ou renomear uma conta já não cria agente legado.
- `docs/manual-test.md`: linhas ~27, ~374 e ~381 ("... or removed when **Keep the agents...** is off") passam a "... or removed after the 14-day window"; no A22, o passo 2 vale como está, o passo 5 mantém-se e o passo 6 vira "para ver o prazo vencer, edite `legacyAgents.until` em `~/.cc-agents-seats-for-air/state.json` para uma data passada e reinicie a IDE: as chaves saem do `acp.json`".
- `CHANGELOG.md`, `[Unreleased]`: `### Changed` com "The Settings option **Keep the agents of chats made before catalog mode** is gone. The legacy agents that let you delete old chat rows are now kept automatically for 14 days after the update, only for accounts that already existed, and then removed."

### [x] 6. Executar os Validation Commands (automáticos; os passos manuais 1-4 ficam com o usuário)

## Validation Commands

```bash
export JAVA_HOME="<JDK 27>"
./gradlew :shared:test :bridge:test test -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"
./gradlew build -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"

# nada da opção antiga pode sobrar no código nem nos bundles
grep -rIn "LegacyAgentsSetting\|settings.legacyAgents" src shared bridge --include=*.kt --include=*.properties --include=*.xml
```

O `grep` não pode devolver nada. Depois de `bumpBuild`, build e instalação, na máquina do dono (só leitura nos dados do Air):

```bash
python3 -I -c 'import json,os;d=json.load(open(os.path.expanduser("~/.cc-agents-seats-for-air/state.json")));print(d.get("legacyAgents"))'
python3 -I -c 'import json,os;print(list(json.load(open(os.path.expanduser("~/.jetbrains/acp.json"))).get("agent_servers",{})))'
```

1. Depois da primeira partida: `legacyAgents.until` fica 14 dias à frente, `profiles` lista as duas contas, e o `acp.json` tem as duas chaves legadas. Reinicie a IDE se o aviso aparecer.
2. As 5 linhas antigas do Air (`acp.claude-code-codebit` e `acp.claude-code-personal`) voltam a ter **Delete…** habilitado, e o log mostra `session/delete legacy ... transcript kept`.
3. Em **Settings** não existe mais a caixa **Keep the agents of chats made before catalog mode**.
4. Edite `legacyAgents.until` para uma data passada e reinicie: as chaves saem do `acp.json` e o menu de agentes mostra só os dois com ícone.

## Notes

- **Por que não deixar configurável.** Não achei motivo. Os dois que consideraria (quem nunca teve chats antigos não quer o agente extra, e quem já limpou a lista quer desligar) são resolvidos pela regra da instalação nova e pelo prazo. O custo é aceito: quem não apagar as linhas em 14 dias volta a ter linhas sem como apagar (só **Archive**).
- **Os 14 dias são um número escolhido**, não uma exigência. É a constante `LegacyAgentsPolicy.RETENTION_DAYS`; trocar não muda mais nada.
- **Reabrir a janela à mão** (por exemplo para as 5 linhas restantes, se o prazo vencer antes): apagar o campo `legacyAgents` do `~/.cc-agents-seats-for-air/state.json` e reiniciar a IDE reabre a janela para as contas existentes.
- **Resolve em parte** o achado F-A03 da revisão: adicionar uma conta já não cria agente legado nem aviso de reinício, porque só as contas da janela entram. Renomear uma conta antiga durante a janela ainda troca a chave legada pelo nome novo e mostra o aviso, e as linhas do nome antigo ficam órfãs (limitação registrada no ADR-015).
- **Não resolve** o achado F-A01 (a primeira escrita dentro de `AgentCatalogEngine.activate()` não avisa), nem o F-A02 (`profiles.json` corrompido); seguem como Needs Verification.
- Esta mudança é uma versão nova: depois de implementada, rode `bumpBuild` em chamada própria e gere o zip (AGENTS.md). A 0.1.27, já publicada, continua com a caixa.
- Nenhuma dependência nova. Edições com agentes Haiku, conforme a regra global; os passos 1-4 mexem em arquivos disjuntos dos passos de documentação, exceto `CcAgentsSeatsForAirEnvironment.kt` (passo 2), que depende do passo 1.

## Implementation note (2026-12-16)

Passos 1-5 feitos como planejado; `:shared:test :bridge:test test build` passaram (8 testes novos em `LegacyAgentsPolicyTest`, 1 em `AcpJsonSyncTest`), e o `grep` de validação não encontra mais `LegacyAgentsSetting` nem `settings.legacyAgents`. Duas correções do plano: a nota F-A03 dizia que renomear não cria agente legado, mas a janela é por id de conta, então a chave segue o nome novo (documentado no ADR-015); e `docs/api.md` ganhou o campo `legacyAgents` do `state.json`. Os arquivos `LegacyAgentsSetting.kt` e o teste dele foram removidos com `git rm`.
