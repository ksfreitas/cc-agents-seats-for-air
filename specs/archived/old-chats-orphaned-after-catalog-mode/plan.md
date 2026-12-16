# Bug: Conversas antigas duplicadas, sem ícone e impossíveis de apagar depois do modo catálogo

## Bug Description

Depois de atualizar para a 0.1.24/0.1.25 (commit 9ba6100, "List each account as an Air agent via a local catalog"), a lista de chats do Air mostra:

- **Linhas antigas sem ícone**: todas as conversas criadas antes da atualização aparecem com o ícone genérico de lista, e não com o ícone do agente.
- **Duplicatas**: uma conversa antiga aparece duas vezes, uma linha sem ícone (a antiga) e outra com o ícone do plugin (a importada pelo agente novo). Exemplo real: "Fix duplicate Air chat rows for the default Claude account" em `local:19c90414-…` (agente `acp.claude-code-codebit`) e em `local:40fa1756-…` (agente `acp.registry.cc-agents-seats-default`, `importedExistingSession: true`), as duas com o mesmo `agentSessionId` `7f32541d-…`.
- **Delete desabilitado**: no menu de contexto de uma linha antiga, **Delete…** fica cinza. Só **Archive** funciona.

Esperado: cada conversa aparece uma vez, e qualquer linha da lista pode ser apagada.
Obtido: as linhas antigas viram lixo permanente na lista. Pior: quando o usuário apaga a linha nova (com ícone), a bridge apaga o transcrito (`session/delete` em `bridge-personal-3d5a.log` às 13:03:58Z removeu e061f411, 96feacc8 e 6fc5cee9), e a linha antiga continua lá, órfã, sem poder ser apagada.

## Problem Statement

No modo catálogo, o plugin remove do `~/.jetbrains/acp.json` os agentes que ele mesmo tinha registrado ("Claude Code · Personal", "Claude Code · Codebit"…). O Air guarda cada linha da lista ligada ao id do agente que a criou (`association.namespaceId` em `…/acp/projects/<hash>/threads/local%3A<uuid>/summary.json`), e para essas linhas o id é `acp.claude-code-<nome>`, derivado da chave do `acp.json`. Esse agente deixou de existir, então o Air não tem ícone para ele nem como executar `session/delete`. Enquanto isso, o agente novo do catálogo (`acp.registry.cc-agents-seats-<perfil>`) lista pelo `session/list` os mesmos transcritos, e o Air os importa como linhas novas. O plugin não oferece nenhum caminho para remover as linhas antigas.

## Solution Statement

O plugin não pode mexer nos arquivos internos do Air (AGENTS.md). A correção é devolver ao Air, com as **mesmas chaves antigas**, um agente "legado" por conta no `acp.json` enquanto o modo catálogo estiver ativo. Assim cada linha antiga volta a ter um agente, e o Air habilita o Delete. O agente legado roda a mesma bridge com a nova flag `--legacy`, que a deixa só com o necessário para limpar a lista:

- `initialize` anuncia as mesmas capacidades (`sessionCapabilities.delete` e `list`), para o Air habilitar o Delete;
- `session/list` responde uma lista vazia, para o agente legado não criar linhas;
- `session/delete` responde `{}` **sem apagar nenhum transcrito**, então o Air remove só a linha antiga, e a conversa continua na linha nova do agente do catálogo;
- `session/new`, `session/load`, `session/resume` e `session/prompt` respondem um erro localizado que manda usar o agente de mesmo nome com o ícone do plugin.

Uma opção nas configurações, **Manter os agentes das conversas antigas** (ligada por padrão, visível só com o modo catálogo), controla esses agentes. Depois de limpar a lista, o usuário a desliga e reinicia a IDE, e as entradas legadas saem do `acp.json`.

## Steps to Reproduce

1. Com a 0.1.21 (modo `acp.json`) instalada, abra um projeto e crie duas ou três conversas com "Claude Code · Personal" no Air.
2. Atualize para a 0.1.25 e reinicie a IDE. O modo catálogo liga, o `~/.jetbrains/acp.json` fica `{"agent_servers": {}}` e o `state.json` fica com `"acpKeys": []`.
3. Em **Agents**, clique em **Install** na conta e abra a lista de chats do projeto.
4. As conversas antigas aparecem sem ícone e também, com ícone, como linhas importadas pelo agente novo.
5. Clique com o botão direito numa linha sem ícone: **Delete…** está desabilitado.
6. Apague a linha com ícone da mesma conversa: o transcrito some, e a linha sem ícone continua na lista sem poder ser apagada.

Para confirmar no disco (só leitura), conte as linhas por agente:

```bash
python3 -I -c 'import json,glob,collections,os;c=collections.Counter(json.load(open(f)).get("association",{}).get("namespaceId","?") for f in glob.glob(os.path.expanduser("~/Library/Caches/JetBrains/IntelliJIdea2026.3/acp/projects/*/threads/*/summary.json")));[print(n,k,bytes.fromhex(k.split(".")[-1]).decode() if k.startswith("acp.dynamic.") else "") for k,n in c.most_common()]'
```

As linhas em `acp.claude-code-*` são as órfãs.

## Root Cause Analysis

1. `CcAgentsSeatsForAirEnvironment.clearAcpJson()` (`src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/CcAgentsSeatsForAirEnvironment.kt:93-94`) chama `AcpJsonSync.sync(emptyList())` sempre que o modo catálogo está ativo ou iniciando: em `syncAgents()` (`:73`) e em `AgentCatalogEngine.activate()` (`catalog/AgentCatalogEngine.kt:238`). Isso remove do `acp.json` todas as chaves gravadas antes e grava `acpKeys: []` no `state.json` (`acp/AcpJsonSync.kt:105-107`). A lista das chaves antigas se perde, e só dá para reconstruí-la pelos nomes atuais dos perfis (`NAME_PREFIX + profile.name`, `AcpJsonSync.kt:160`).
2. O Air identifica o agente de cada linha por `association.namespaceId = acp.dynamic.<hex>`. Nas linhas antigas o hex decodifica para `acp.claude-code-codebit` / `acp.claude-code-personal`, um slug da chave do `acp.json`. O agente do catálogo usa outro id, `acp.registry.cc-agents-seats-<perfil>` (`catalog/CatalogComposer.kt:88-103`, `:126`). Nada no plugin liga um id ao outro (não existe migração).
3. Sem o agente, o Air não consegue iniciar o processo para mandar `session/delete` e por isso desabilita o Delete. Também não tem ícone, porque o ícone vem do agente.
4. A bridge do agente do catálogo é a mesma de antes (o commit 9ba6100 não tocou em `bridge/`). Seu `session/list` (`bridge/…/acp/AcpAgent.kt:146-167`) devolve todos os transcritos do perfil para o `cwd`, e o Air importa como linhas novas os que já tinha sob o id antigo. É daí que vem a duplicata.
5. O risco estava previsto (`specs/archived/air-plugin-only-connector/architecture.md:311`, `docs/adr/014-air-catalog-connector.md:45`, `README.md:143`), mas o desenho supôs que as conversas antigas iam "sumir da lista de recentes". Na prática elas continuam na lista, sem dono.

O sintoma "não dá para apagar" é a consequência direta do item 1. Recolocar no `acp.json` as chaves antigas devolve o dono às linhas, e o comportamento `--legacy` impede que esse dono crie mais duplicatas ou apague transcritos em uso pelas linhas novas.

## Relevant Files

- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/BridgeArgs.kt`: nova flag `--legacy`, sem valor.
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/acp/AcpAgent.kt`: registro dos handlers no modo legado (`register()`, `:77-91`).
- `bridge/src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/Main.kt`: registrar `legacy=` na linha de início do log (`:24-27`).
- `bridge/src/main/resources/i18n/bridge.properties` e `bridge_pt_BR.properties`: a mensagem de erro do agente legado.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/acp/AcpJsonSync.kt`: `legacyEntries(...)` e o argumento `--legacy` em `bridgeArgs`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/CcAgentsSeatsForAirEnvironment.kt`: `clearAcpJson()` passa a gravar as entradas legadas quando a opção está ligada.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/settings/CcAgentsSeatsForAirConfigurable.kt`: caixa de seleção nova abaixo de **Show the accounts as connectors in Air** (`:205`) e sincronização ao aplicar. **Atenção**: o arquivo já tem uma alteração não commitada do usuário, que precisa ser preservada.
- `src/main/resources/messages/CcAgentsSeatsForAirBundle.properties` e `CcAgentsSeatsForAirBundle_pt_BR.properties`: os textos da opção.
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/acp/AcpJsonSyncTest.kt`, `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/BridgeArgsTest.kt`, `bridge/src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/bridge/acp/AcpAgentFlowTest.kt`: testes de regressão.
- `README.md` (inglês `:143`, `:170`; português `:359`, `:386`), `CHANGELOG.md` (`[Unreleased]`), `docs/adr/014-air-catalog-connector.md` (`:45`), `docs/manual-test.md`: documentação.

### New Files

- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/catalog/LegacyAgentsSetting.kt`: a preferência `cc-agents-seats-for-air.legacyAgents` (ligada por padrão), no mesmo molde de `catalog/CatalogSetting.kt`.

## Step by Step Tasks

### [x] 1. Bridge: flag `--legacy`

- Em `BridgeArgs`, acrescentar `val legacy: Boolean = false` ao data class. Em `parse`, tratar `--legacy` antes da checagem de valor: `legacy = true; index += 1; continue`. As outras flags continuam exigindo valor.
- Atualizar o KDoc de `parse` (comentário em inglês).
- `BridgeArgsTest`: `--profile p --legacy` e `--legacy --profile p` dão `legacy = true`; sem a flag, `false`; `--legacy` seguido de `--locale pt-BR` continua lendo o locale.

### [x] 2. Bridge: handlers do modo legado

- Em `AcpAgent.register()`, quando `args.legacy` for verdadeiro, registrar só:
  - `initialize`: o mesmo `initialize(params)` de hoje (mesmas capacidades, inclusive `sessionCapabilities.delete` e `list`);
  - `authenticate`: `{}`;
  - `session/list`: valida `cwdParam(params)` e responde `{"sessions": []}`, com log `session/list legacy count=0`;
  - `session/delete`: valida `sessionIdParam(params)`, **não chama** `sessions.deleteSession` e responde `{}`, com log `session/delete legacy sessionId=<id> transcript kept`;
  - `session/new`, `session/load`, `session/resume`, `session/prompt`: `throw AcpError(AcpErrorCodes.INVALID_REQUEST, messages.get("legacy.agent.readOnly"))`;
  - `session/cancel`: notificação ignorada.
  Os outros métodos ficam sem handler (a conexão já responde METHOD_NOT_FOUND). O caminho normal (`args.legacy == false`) não muda.
- `Main.kt`: incluir `legacy=${parsed.legacy}` na linha `bridge … starting`.
- `bridge.properties`: `legacy.agent.readOnly=This agent only keeps the chats made before catalog mode, so you can delete them from Air''s list. To continue a chat or start a new one, use the agent with the same name that has the plugin icon.`
- `bridge_pt_BR.properties`: `legacy.agent.readOnly=Este agente só mantém as conversas criadas antes do modo catálogo, para que você possa apagá-las da lista do Air. Para continuar uma conversa ou abrir uma nova, use o agente de mesmo nome que tem o ícone do plugin.`
- `AcpAgentFlowTest`, com uma bridge `--legacy` e um transcrito `<uuid>.jsonl` no perfil:
  - `initialize` anuncia `sessionCapabilities.delete`;
  - `session/list` devolve `sessions` vazio mesmo com o transcrito presente;
  - `session/delete` com esse uuid responde `{}`, e o arquivo continua no disco, assim como a entrada em `session-accounts.json`;
  - `session/new` responde erro `-32600` com a mensagem localizada (en e pt-BR).

### [x] 3. Plugin: entradas legadas no `acp.json`

- `AcpJsonSync.bridgeArgs(profileId, bridgeJar, localeTag, legacy: Boolean = false)`: com `legacy`, acrescenta `"--legacy"` ao fim. O catálogo (`CatalogComposer`) continua chamando sem o parâmetro.
- `AcpJsonSync.legacyEntries(config, javaPath, bridgeJar, localeTag)`: uma entrada por perfil, com a **mesma chave** de `desiredEntries` (`NAME_PREFIX + profile.name`), `args = bridgeArgs(..., legacy = true)` e `useIdeMcp = false`. O KDoc (em inglês) explica que a chave precisa ser idêntica à antiga, porque o Air deriva dela o id `acp.claude-code-<slug>` gravado nas linhas antigas.
- Novo `catalog/LegacyAgentsSetting.kt`: `object LegacyAgentsSetting { const val KEY = "cc-agents-seats-for-air.legacyAgents"; var enabled: Boolean }`, com padrão `true`, igual a `CatalogSetting`.
- `CcAgentsSeatsForAirEnvironment.clearAcpJson()`:
  - com `LegacyAgentsSetting.enabled` e `bridgeJar() != null`: carrega os perfis como em `syncAcpJson()` e chama `AcpJsonSync(paths).sync(legacyEntries(...))`, devolvendo o `changed` real. O Air só vê as entradas novas depois de reiniciar, então o aviso "reinicie a IDE" (`startup/CcAgentsSeatsForAirStartup.kt:33`) precisa aparecer;
  - caso contrário: o comportamento de hoje, `sync(emptyList()).copy(changed = false)`.
  - Atualizar o KDoc de `clearAcpJson()` e de `syncAgents()` (o trecho "An emptying sync reports changed = false").
  - Como `sync` grava as chaves legadas em `acpKeys`, o retorno ao modo `acp.json` (fallback ou opção do catálogo desligada) as substitui pelas entradas normais, que têm as mesmas chaves, e desligar a opção legada as remove. Nenhuma outra mudança em `AcpJsonSync.sync` é necessária.
- `AcpJsonSyncTest`:
  - `legacyEntries` tem as mesmas chaves de `desiredEntries`, args terminando em `--legacy` e `use_idea_mcp = false`;
  - `sync(legacyEntries)` seguido de `sync(emptyList())` remove as chaves e deixa os servidores de terceiros;
  - `sync(legacyEntries)` seguido de `sync(desiredEntries)` troca os args sem duplicar chaves e sem mudar a posição delas.

### [x] 4. Plugin: opção nas configurações

- Em `CcAgentsSeatsForAirConfigurable`, logo abaixo da caixa do modo catálogo (`:205`), uma caixa ligada a `LegacyAgentsSetting.enabled` com o texto `settings.legacyAgents` e o comentário `settings.legacyAgents.comment`, habilitada só quando a caixa do catálogo está marcada (`enabledIf`). Antes de editar, ler o `git diff` do arquivo e preservar a alteração do usuário.
- No `apply`, se a opção mudou e o modo catálogo está ativo: em thread de pool (nunca na EDT), `CcAgentsSeatsForAirEnvironment.syncAgents()` e, se `changed`, `CcAgentsSeatsForAirNotifier.agentsUpdated(null)` (o aviso de reinício que já existe). Guardar o valor lido no `reset`, como `savedCatalogMode`.
- Bundle (`CcAgentsSeatsForAirBundle.properties`):
  - `settings.legacyAgents=Keep the agents of chats made before catalog mode`
  - `settings.legacyAgents.comment=Lets you delete the old chat rows that show no icon in Air’s chat list. Deleting one removes only the row; the conversation stays under the account’s agent with the icon. Turn this off once the list is clean, then restart the IDE.`
- Bundle pt-BR (`CcAgentsSeatsForAirBundle_pt_BR.properties`):
  - `settings.legacyAgents=Manter os agentes das conversas criadas antes do modo catálogo`
  - `settings.legacyAgents.comment=Permite apagar as linhas antigas, sem ícone, da lista de chats do Air. Apagar uma delas remove só a linha; a conversa continua no agente da conta que tem o ícone. Desligue quando a lista estiver limpa e reinicie a IDE.`

### [x] 5. Documentação

- `README.md`, seção Catalog mode (`:143`) e a equivalente em português (`:359`): trocar "Air may not reopen them…" pela explicação das linhas antigas sem ícone, do agente legado com o mesmo nome, de como apagar essas linhas (apagar só remove a linha), da opção para desligá-lo e da necessidade de reiniciar a IDE.
- `README.md`, Known limitations (`:170`, `:386`): mencionar que o seletor de agentes mostra um segundo "Claude Code · <conta>", sem ícone, enquanto a opção estiver ligada.
- `CHANGELOG.md`, `[Unreleased]` → `### Fixed`: "Chats made before catalog mode could not be deleted from Air's list and showed twice, once with no icon. …"
- `docs/adr/014-air-catalog-connector.md:45`: substituir a consequência pela decisão do agente legado (`--legacy`, list vazia, delete sem apagar transcrito, opção desligável).
- `docs/manual-test.md`: caso novo com os passos de "Steps to Reproduce" e o resultado esperado (Delete habilitado, linha some, transcrito fica, a linha com ícone continua abrindo a conversa).

### [x] 6. Verificação (automática; o teste manual A22 fica com o usuário)

- Rodar os "Validation Commands".
- Teste manual na IDE com os dados reais do usuário (a lista da captura de tela), seguindo o caso novo de `docs/manual-test.md`.

Nota da implementação (2026-12-16): passos 1-5 feitos como planejado. Na revisão entraram três ajustes: `apply()` não sincroniza a opção legada quando o modo catálogo mudou no mesmo apply, porque o start/stop do catálogo já regrava o `acp.json` com a opção nova (evita duas sincronizações sem ordem); o teste de delete legado ganhou um controle positivo (uma bridge normal lista o mesmo transcrito); e a frase sobre Archive saiu do README. `:shared:test :bridge:test test build` passaram com a IDE local. O caso manual é o A22 de `docs/manual-test.md`.

## Validation Commands

macOS (no Windows, `.\gradlew.bat` e o `JAVA_HOME` do AGENTS.md):

```bash
export JAVA_HOME="<JDK 27>"
./gradlew test :shared:test :bridge:test -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"
./gradlew build -PplatformLocalPath="/Applications/IntelliJ IDEA.app/Contents"
```

Reproduzir antes e depois (só leitura nos dados do Air):

```bash
# Antes da correção: acp.json vazio, acpKeys vazio
cat ~/.jetbrains/acp.json
python3 -I -c 'import json,os;print(json.load(open(os.path.expanduser("~/.cc-agents-seats-for-air/state.json"))).get("acpKeys"))'

# Linhas por agente no Air (rodar antes e depois de apagar as antigas)
python3 -I -c 'import json,glob,collections,os;c=collections.Counter(json.load(open(f)).get("association",{}).get("namespaceId","?") for f in glob.glob(os.path.expanduser("~/Library/Caches/JetBrains/IntelliJIdea2026.3/acp/projects/*/threads/*/summary.json")));[print(n,k,bytes.fromhex(k.split(".")[-1]).decode() if k.startswith("acp.dynamic.") else "") for k,n in c.most_common()]'
```

Depois da correção, com `bumpBuild`, build, instalação e reinício:

1. `~/.jetbrains/acp.json` tem "Claude Code · Codebit" e "Claude Code · Personal" com `--legacy` no fim dos args, e `state.json` tem essas chaves em `acpKeys`.
2. Reinicie a IDE mais uma vez se o Air tiver lido o `acp.json` antes do plugin gravá-lo (o aviso de reinício aparece).
3. Numa linha sem ícone, **Delete…** está habilitado. Apagar remove a linha. O log `~/.cc-agents-seats-for-air/logs/bridge-<perfil>.log` mostra `session/delete legacy … transcript kept`, e o `.jsonl` continua em `profiles/<perfil>/claude/projects/<cwd>/`.
4. O contador por agente mostra zero linhas em `acp.claude-code-*` depois de apagar todas, e a linha com ícone da mesma conversa ainda abre e responde.
5. Desligue a opção e reinicie: as chaves saem do `acp.json` e o seletor de agentes mostra só os agentes do catálogo.

## Notes

- **Decisão pendente do usuário.** A pergunta sobre quanto tempo os agentes legados ficam expirou sem resposta. A spec segue a opção recomendada: uma caixa nas configurações, ligada por padrão. As alternativas eram "sempre no modo catálogo, sem opção" e "só até o próximo reinício". Trocar é simples, porque basta mudar o padrão e retirar a caixa.
- **Contornos fora de alcance.** Apagar as linhas diretamente nos arquivos do Air (`acp/projects/*/threads`, `air/session-identities`) resolveria sem agente extra, mas são dados internos do Air, e o AGENTS.md proíbe depender deles. Enquanto a correção não sai, **Archive** já tira as linhas da vista.
- **A validar no primeiro teste manual** (passo 3 da validação):
  - se o Air aceita um agente do `acp.json` e um do catálogo com o mesmo nome de exibição. Se houver conflito, a saída é usar uma chave cujo slug continue igual, por exemplo `Claude Code - Personal` (hífen no lugar de " · "), porque o slug observado (`claude-code-personal`) colapsa a pontuação. Confirmar o slug antes;
  - se um `session/list` vazio faz o Air descartar sozinho as linhas antigas. Se fizer, ótimo: a limpeza fica automática e nada mais muda.
- **Limitações conhecidas da correção.**
  - Conta renomeada depois da atualização: a chave legada segue o nome novo, e as linhas do nome antigo continuam órfãs. As chaves antigas já se perderam no `state.json` (`acpKeys: []`), então não há como recuperá-las sem ler os dados do Air.
  - Conta removida (como "Codebit Extra", presente no `acp.json.bak` e sem perfil hoje): não ganha agente legado, e as linhas dela só saem com Archive.
- **Linhas da integração nativa do Air** (namespace `claude`, 218 registros) são outro problema, já documentado em `README.md:170`, e ficam fora deste bug.
- Nenhuma dependência nova.
- Segue a regra global: as edições ficam com agentes Haiku, com briefing por arquivo. Os passos 1-2 (bridge) e 3-4 (plugin) podem rodar em paralelo. O passo 5 depende do texto final dos bundles.
