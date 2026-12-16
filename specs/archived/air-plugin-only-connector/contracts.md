# Contracts: Conector próprio no Air só pelo plugin

## Data Models

### Catálogo mesclado (`~/.cc-agents-seats-for-air/catalog/registry-<sha256-12>.json`)

**Propósito:** o arquivo para o qual `air.acp.registry.path` aponta.

**Regras:**

- **Topo:** é o objeto do `registry.json` oficial validado, com todos os campos preservados (`version`, `agents`, `environments` e qualquer campo desconhecido).
- **`agents`:**
  - todas as entradas oficiais, na ordem original, menos as de id iniciado por `cc-agents-seats-`;
  - em seguida, uma entrada por conta, na ordem de `profiles.json`.
- **Nome do arquivo:** os 12 primeiros dígitos hexadecimais do SHA-256 do conteúdo final, em UTF-8 e sem BOM.

**Entrada por conta:**

```json
{
  "id": "cc-agents-seats-work",
  "name": "Claude Code · Work",
  "version": "0.2.0",
  "description": "Runs your own Claude Code CLI with the account \"Work\". Not affiliated with Anthropic.",
  "authors": ["Cássio de Freitas e Silva"],
  "license": "proprietary",
  "website": "https://plugins.jetbrains.com/plugin/37394-cc-agents-seats-for-air",
  "icon": "http://127.0.0.1:51234/cc-agents-seats/0.2.0/icon.svg",
  "distribution": {
    "binary": {
      "windows-x86_64": {
        "archive": "http://127.0.0.1:51234/cc-agents-seats/0.2.0/agent.zip",
        "sha256": "<64 hex do agent.zip>",
        "cmd": "C:\\Program Files\\JetBrains\\IntelliJ IDEA 2026.2\\jbr\\bin\\java.exe",
        "args": ["-Dfile.encoding=UTF-8", "-jar", "<pluginPath>\\bridge\\cc-agents-seats-for-air-bridge.jar", "--profile", "work", "--locale", "pt-BR"]
      }
    }
  }
}
```

**Validação, feita pelo `CatalogComposer` e coberta por testes:**

- **`id`:** `cc-agents-seats-` mais o id do perfil em minúsculas, com qualquer caractere fora de `[a-z0-9-]` trocado por `-`, sem `-` repetido nem no fim. Se dois perfis gerarem o mesmo id, o segundo em diante ganha o sufixo `-2`, `-3` e assim por diante.
- **`name`:** `AcpJsonSync.NAME_PREFIX` (`Claude Code · `) mais o nome da conta. A descrição vem do bundle no idioma da IDE.
- **`version`:** a versão do plugin. Se for SemVer com sufixo (`0.2.0-beta`), mantém o sufixo.
- **Plataforma:** só a chave da plataforma atual (`windows-x86_64`, `windows-aarch64`, `darwin-aarch64`, `darwin-x86_64`, `linux-x86_64`, `linux-aarch64`). Em plataforma desconhecida o modo catálogo não liga (motivo `unsupported-platform`).
- **`cmd`:** o caminho absoluto do java da IDE (`CcAgentsSeatsForAirEnvironment.javaExecutable()`).
- **`args`:** os mesmos de `AcpJsonSync.desiredEntries`.
- **`bundled`:** só é acrescentado com valor `true` se o spike da fase 1 mostrar que ele dispensa o Install.

### Estado (`~/.cc-agents-seats-for-air/catalog/catalog-state.json`)

```json
{ "version": 1, "port": 51234, "catalogFile": "registry-3f2a9c1b7d4e.json", "officialSha256": "<hex>", "officialFetchedAt": "2026-12-15T21:00:00Z", "firstRunNoticeShown": true }
```

### Preferências (`PropertiesComponent`, nível de aplicação)

- `cc-agents-seats-for-air.catalogMode`: booleano, padrão `true`.
- A chave antiga `cc-agents-seats-for-air.claudeIcon` é apagada na primeira partida da versão nova.

## Integration Contracts

### Servidor local (`LocalCatalogServer`)

- **Bind:** `127.0.0.1`, na porta salva ou em `0` (escolhida pelo sistema). Não escuta em `0.0.0.0` nem em IPv6.
- **Rotas:**
  - `GET /cc-agents-seats/<versão>/agent.zip`: `200`, `application/zip`, com os bytes do archive.
  - `GET /cc-agents-seats/<versão>/icon.svg`: `200`, `image/svg+xml`, com o ícone.
  - Outro caminho, versão diferente da atual ou método diferente de `GET`: `404` (ou `405` para método), sem corpo.
- **Segurança:** não lê corpo, query nem cabeçalhos para decidir nada; os caminhos são comparados por igualdade exata, sem montar caminho de arquivo a partir da URL.

### Archive (`AgentArchive`)

- **Conteúdo:** um zip com uma única entrada, `README.txt` (UTF-8), que explica que o agente roda a bridge do plugin.
- **Determinismo:** data fixa (1980-01-01) e compressão `DEFLATED`. O `sha256` só muda quando o texto muda.

### Catálogo oficial (`OfficialCatalogFetcher`)

- **Fonte:** `GET https://resources.jetbrains.com/agentclientprotocol/registry.zip`, pelo `HttpRequests`, com timeout de 30 s.
- **Entradas obrigatórias no zip:** `registry.json`, `registry.json.asc` e `keys.gpg`. Se faltar alguma, a cópia é inválida.
- **Conferência (`SignedRegistryVerifier`):**
  1. Carregar a `JetBrainsMasterKey`.
  2. Carregar `keys.gpg`.
  3. Aceitar só subchaves de assinatura com certificação válida da chave mestra.
  4. Verificar a assinatura destacada `registry.json.asc` sobre os bytes exatos de `registry.json`.
  5. Qualquer falha resulta em cópia inválida, que não é usada nem gravada.
- **Persistência:** a cópia válida vai para `catalog/official/registry.zip`, com gravação atômica (arquivo temporário e depois `ATOMIC_MOVE`).
- **Falha de rede:** usa a última cópia válida em disco. Se não houver nenhuma, o motivo é `no-official`.

### Chave do Registry (`AirRegistryKey`)

| Operação | Regra |
|---|---|
| `isAvailable()` | `Registry.getAll()` contém `air.acp.registry.path` |
| `isFreeOrOurs(dir)` | `air.acp.registry.url` está vazia, e `air.acp.registry.path` está vazia ou é um arquivo dentro de `dir` |
| `point(file)` | `Registry.get("air.acp.registry.path").setValue(file.toAbsolutePath().toString())` |
| `reset()` | se o valor atual está dentro de `dir`, `resetToDefault()`; senão, não faz nada |

## State Transitions

```
[Off] --opção ligada + frame aberto--> [Starting]
[Starting] --sem chave--------------> [Fallback(no-key)]
[Starting] --origem alheia----------> [Fallback(foreign-registry)]
[Starting] --sem oficial válido-----> [Fallback(no-official)]
[Starting] --plataforma desconhecida-> [Fallback(unsupported-platform)]
[Starting] --servidor não sobe------> [Fallback(server)]
[Starting] --tudo ok----------------> [Active]
[Active] --conta muda / oficial novo--> [Active] (arquivo novo + chave atualizada)
[Active] --opção desligada----------> [Off] (chave resetada, acp.json regravado)
[Active] --fechar IDE / descarregar-> [Off] (chave resetada)
[Fallback(*)] --timer 6 h / botão Atualizar / opção religada--> [Starting]
```

Em `Off` e em `Fallback(*)`, o `syncAgents()` grava as contas no `acp.json`, como hoje. Em `Active`, ele grava a lista vazia.
