# Contracts: Own connector in Air only through the plugin

## Data Models

### Merged catalog (`~/.cc-agents-seats-for-air/catalog/registry-<sha256-12>.json`)

**Purpose:** the file that `air.acp.registry.path` points to.

**Rules:**

- **Top level:** is the object of the validated official `registry.json`, with all fields preserved (`version`, `agents`, `environments` and any unknown field).
- **`agents`:**
  - all official entries, in the original order, except those whose id starts with `cc-agents-seats-`;
  - then one entry per account, in the order of `profiles.json`.
- **File name:** the first 12 hexadecimal digits of the SHA-256 of the final content, in UTF-8 and without BOM.

**Entry per account:**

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
        "sha256": "<64 hex of agent.zip>",
        "cmd": "C:\\Program Files\\JetBrains\\IntelliJ IDEA 2026.2\\jbr\\bin\\java.exe",
        "args": ["-Dfile.encoding=UTF-8", "-jar", "<pluginPath>\\bridge\\cc-agents-seats-for-air-bridge.jar", "--profile", "work", "--locale", "pt-BR"]
      }
    }
  }
}
```

**Validation, done by `CatalogComposer` and covered by tests:**

- **`id`:** `cc-agents-seats-` plus the profile id in lowercase, with any character outside `[a-z0-9-]` replaced by `-`, without repeated `-` and not at the end. If two profiles generate the same id, the second and later ones get the suffix `-2`, `-3` and so on.
- **`name`:** `AcpJsonSync.NAME_PREFIX` (`Claude Code · `) plus the account name. The description comes from the bundle in the IDE's language.
- **`version`:** the plugin version. If it is SemVer with a suffix (`0.2.0-beta`), the suffix is kept.
- **Platform:** only the key of the current platform (`windows-x86_64`, `windows-aarch64`, `darwin-aarch64`, `darwin-x86_64`, `linux-x86_64`, `linux-aarch64`). On an unknown platform, catalog mode does not turn on (reason `unsupported-platform`).
- **`cmd`:** the absolute path of the IDE's java (`CcAgentsSeatsForAirEnvironment.javaExecutable()`).
- **`args`:** the same as `AcpJsonSync.desiredEntries`.
- **`bundled`:** only added with value `true` if the phase 1 spike shows that it removes the need for Install.

### State (`~/.cc-agents-seats-for-air/catalog/catalog-state.json`)

```json
{ "version": 1, "port": 51234, "catalogFile": "registry-3f2a9c1b7d4e.json", "officialSha256": "<hex>", "officialFetchedAt": "2026-12-15T21:00:00Z", "firstRunNoticeShown": true }
```

### Preferences (`PropertiesComponent`, application level)

- `cc-agents-seats-for-air.catalogMode`: boolean, default `true`.
- The old key `cc-agents-seats-for-air.claudeIcon` is deleted on the first start of the new version.

## Integration Contracts

### Local server (`LocalCatalogServer`)

- **Bind:** `127.0.0.1`, on the saved port or on `0` (chosen by the system). It does not listen on `0.0.0.0` or on IPv6.
- **Routes:**
  - `GET /cc-agents-seats/<version>/agent.zip`: `200`, `application/zip`, with the bytes of the archive.
  - `GET /cc-agents-seats/<version>/icon.svg`: `200`, `image/svg+xml`, with the icon.
  - Any other path, a version different from the current one, or a method other than `GET`: `404` (or `405` for a wrong method), with no body.
- **Security:** it does not read the body, query or headers to decide anything; the paths are compared by exact equality, without building a file path from the URL.

### Archive (`AgentArchive`)

- **Content:** a zip with a single entry, `README.txt` (UTF-8), which explains that the agent runs the plugin's bridge.
- **Determinism:** fixed date (1980-01-01) and `DEFLATED` compression. The `sha256` changes only when the text changes.

### Official catalog (`OfficialCatalogFetcher`)

- **Source:** `GET https://resources.jetbrains.com/agentclientprotocol/registry.zip`, through `HttpRequests`, with a 30 s timeout.
- **Required entries in the zip:** `registry.json`, `registry.json.asc` and `keys.gpg`. If any is missing, the copy is invalid.
- **Check (`SignedRegistryVerifier`):**
  1. Load the `JetBrainsMasterKey`.
  2. Load `keys.gpg`.
  3. Accept only signing subkeys with a valid certification from the master key.
  4. Verify the detached signature `registry.json.asc` over the exact bytes of `registry.json`.
  5. Any failure results in an invalid copy, which is neither used nor saved.
- **Persistence:** the valid copy goes to `catalog/official/registry.zip`, written atomically (temporary file, then `ATOMIC_MOVE`).
- **Network failure:** uses the last valid copy on disk. If there is none, the reason is `no-official`.

### Registry key (`AirRegistryKey`)

| Operation | Rule |
|---|---|
| `isAvailable()` | `Registry.getAll()` contains `air.acp.registry.path` |
| `isFreeOrOurs(dir)` | `air.acp.registry.url` is empty, and `air.acp.registry.path` is empty or is a file inside `dir` |
| `point(file)` | `Registry.get("air.acp.registry.path").setValue(file.toAbsolutePath().toString())` |
| `reset()` | if the current value is inside `dir`, `resetToDefault()`; otherwise, does nothing |

## State Transitions

```
[Off] --option on + frame open--> [Starting]
[Starting] --no key-----------------> [Fallback(no-key)]
[Starting] --foreign origin---------> [Fallback(foreign-registry)]
[Starting] --no valid official------> [Fallback(no-official)]
[Starting] --unknown platform------> [Fallback(unsupported-platform)]
[Starting] --server does not start--> [Fallback(server)]
[Starting] --all ok----------------> [Active]
[Active] --account changes / new official--> [Active] (new file + key updated)
[Active] --option turned off----------> [Off] (key reset, acp.json rewritten)
[Active] --close IDE / unload-> [Off] (key reset)
[Fallback(*)] --6 h timer / Refresh Catalog button / option turned on again--> [Starting]
```

In `Off` and in `Fallback(*)`, `syncAgents()` writes the accounts to `acp.json`, as today. In `Active`, it writes the empty list.
