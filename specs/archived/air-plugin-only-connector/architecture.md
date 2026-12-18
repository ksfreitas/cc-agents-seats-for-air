# Architecture: Own connector in Air only through the plugin, via local ACP catalog

**Feature**: air-plugin-only-connector **Date**: 2026-12-15 **Branch**: `air-plugin-only-connector` **Specs**: [spec.md](spec.md), [contracts.md](contracts.md)

## Summary

The plugin now builds a local ACP catalog: the official signed JetBrains catalog, with its signature verified, plus one entry per account. The IDE's `air.acp.registry.path` Registry key now points to it.

Each entry is a `binary` distribution:

- the `archive` is a minimal zip, served by an HTTP server of the plugin itself, bound only to 127.0.0.1;
- the `cmd` is absolute and points to the IDE's java;
- the `args` run the current bridge with `--profile <id>`.

The same server serves the plugin's own icon.

In the same delivery, the plugin is cleaned up for the Marketplace:

- the `ClaudeIconPatch` and the two listener classes that only existed for it are removed;
- the internal API `PluginManagerCore.getPlugin` is removed;
- the deprecated APIs that the verifier points out are removed;
- `verifyPlugin` now covers 2026.2.6 and the latest 2026.3.

Everything that depends on undocumented Air behavior sits behind a spike (phase 1 of the plan). If the spike fails, the plugin stays on `acp.json`, and the Marketplace part is delivered the same way.

## Technical Context

- **Language/Stack:** Kotlin 2.4.21, IntelliJ Platform Gradle Plugin 2.20.1. The plugin compiles against IntelliJ IDEA 2026.2.5 (`sinceBuild = 262`), with a JDK 27 toolchain.
- **Modules:**
  - root (plugin);
  - `shared` (paths and profiles);
  - `bridge` (ACP process, no platform dependency).
- **Key Dependencies:**
  - `org.bouncycastle:bcpg-jdk18on`, new, embedded in the plugin, used only to verify the OpenPGP signature of the official catalog;
  - JSON through the kotlinx tree API (AGENTS.md rule);
  - the JDK's `com.sun.net.httpserver` for the local server.
- **Storage:** everything in `~/.cc-agents-seats-for-air/catalog/`:
  - `official/registry.zip`: latest validated official copy;
  - `registry-<hash>.json`: merged catalog;
  - `cc-agents-seats.zip`: the minimal archive;
  - `icon.svg`;
  - `catalog-state.json`.
- **Testing:**
  - JUnit 4 in the plugin and JUnit 5 in `shared`;
  - `CcAgentsSeatsForAirPaths(userHome = tmp)` to isolate the disk;
  - `.\gradlew.bat verifyPlugin` against 2026.2.6 and 2026.3;
  - manual test script in `docs/manual-test.md`.
- **Platform:** JetBrains Air 263.8311.190 or newer, inside IntelliJ IDEA. Windows, macOS and Linux.

## Air facts the design uses (inspection of 2026-12-15)

| Fact | Evidence | Status |
|---|---|---|
| `air.acp.registry.path` takes precedence over URL, nightly and region, and is re-read when the value changes (`RegistryValueListener`) | `AcpRegistryConfigurationState.readConfiguration`, key description | confirmed in bytecode |
| Air does not watch the file; it only re-reads when the key changes | string "The ACP catalog does not watch a file" | confirmed |
| The key replaces the catalog, without merging | description "Override..." | inferred |
| Format: top level `version`, `agents` and optional `environments`; agent with required `id`, `name`, `version`, `description` and `distribution`; `ignoreUnknownKeys` | `AcpExternalRegistry.serializer` | confirmed |
| `distribution.local` is not read from the catalog; only `binary` and `npx` | `Distribution$$serializer` | confirmed |
| In `binary`, an absolute `cmd` is accepted, and `sha256` is optional | `AcpDistributionResolver`, `BinaryTarget` | confirmed |
| A catalog agent must be installed (archive downloaded) to run | `runnableInstalledAgent` | confirmed |
| Icon downloaded by `HttpRequests`; SVG with `currentColor` is recolored for light and dark themes | `AcpRegistryIconCacheManager` | confirmed |
| `file:` and `data:` are not accepted for the icon | absence of strings | inferred |
| The full id is `acp.registry.<id>`; an agent outside Featured gets a card in Installed or Available with a Chat row | `agentsPageLayout` | inferred |
| The signed ZIP has `registry.json`, `registry.json.asc` and `keys.gpg`; the JetBrains master key is public (`JETBRAINS_DOWNLOADS_PGP_MASTER_PUBLIC_KEY`, KEYS at download.jetbrains.com) | `bundle.rs`, `JetBrainsPgpConstants` | confirmed (strings) |
| Air does not require `authMethods` to open the chat | it only asks for login after an authentication error | inferred |

## Technical Decisions

### Decision 1: merged local catalog, enabled by the Registry key

- **What:** the plugin writes `registry-<hash>.json`, with the whole official catalog plus the account entries. It also writes `air.acp.registry.path` through the public API `com.intellij.openapi.util.registry.Registry`.
- **Why:** it is the only path, with no reflection and no PR to third parties, that gives a card, native chat and an icon.
- **Hash in the file name:** Air only re-reads the catalog when the key's value changes. So each new content gets a new name and the key starts pointing to it. Old files are deleted.
- **Alternatives Considered:**
  - `air.acp.registry.url` pointing to the local server: would give the same result, but the URL is also used by the organization's policy.
  - Writing to Air's internal `acp-registry-installed-overlay.json`: it is a private file, so it was rejected.
  - PR to the official registry: the user refused.
- **Trade-offs:** the key is not documented. The plugin isolates this use in one class and falls back to `acp.json` if the key disappears.

### Decision 2: `binary` distribution with an absolute `cmd` and a minimal archive served locally

- **What:** for the current platform (`windows-x86_64`, `darwin-aarch64` and so on), `archive` is `http://127.0.0.1:<porta>/cc-agents-seats/<versão>/agent.zip` and `sha256` is the hash of that zip. The `cmd` is the IDE's java (absolute path), and the `args` are the same as today in `acp.json`. The zip has only one `README.txt`.
- **Why:**
  - the `local` distribution is not read from the catalog;
  - Air requires installing the archive before it runs;
  - an absolute `cmd` means the bridge does not need to go inside the zip, and the jar is still the one from the installed plugin.
- **Alternatives Considered:**
  - Putting the bridge jar inside the archive: duplicates the jar in every version and requires a java inside the zip.
  - `npx`: requires publishing to npm, which the user refused.
- **Trade-offs:** the person clicks Install once per account, in the Available section, and SC-001 was adjusted for this. The spike tests whether `"bundled": true` removes that click; if it does, the plugin uses it.

### Decision 3: own HTTP server on loopback, not the IDE's built-in server

- **What:** a `com.sun.net.httpserver.HttpServer` bound only to `127.0.0.1`, on a port chosen by the system and reused across sessions. The port is saved in `catalog-state.json`; if it is busy, another one is chosen and the catalog is rewritten. The server answers only `GET` on two fixed paths (the zip and the icon), without listing files and without reading anything from the request. It starts and stops together with an application service.
- **Why:** it does not depend on the built-in server being on, on its origin rules, or on any platform API.
- **Alternatives Considered:** `com.intellij.httpRequestHandler` on the built-in server (port 63342): it is a public API, but the user can turn that server off and the access rules change between versions.
- **Trade-offs:** one more port on loopback, and the content is public and static. If the port changes, the icons Air has already stored keep working, because the cache uses id and version.

### Decision 4: official base = signed ZIP, verified with embedded BouncyCastle

- **What:**
  1. Download `https://resources.jetbrains.com/agentclientprotocol/registry.zip` through the platform's `HttpRequests`.
  2. Check that the subkeys in `keys.gpg` are certified by the JetBrains master key, embedded as a public constant in the plugin.
  3. Check `registry.json.asc` against `registry.json` with those subkeys.
  4. Only then use the content. The last valid copy is kept in `official/registry.zip`.
- **Update:** at startup, every 6 hours and on demand in Settings.
- **Why:** decision 3 from the user: as secure as Air is today.
- **Alternatives Considered:**
  - Use the platform's BouncyCastle (`intellij.libraries.bouncy.castle.pgp`): the module is `visibility="internal"`, so it was rejected.
  - Use the platform's `download-pgp-verifier` verifier: it is not known whether it is public, so it was rejected.
- **Trade-offs:**
  - The plugin zip grows by about 1.5 MB.
  - If the platform class loader comes before the plugin for `org.bouncycastle`, there is a risk of a version conflict. The spike covers this.
  - Without a valid copy (first start without network), catalog mode does not turn on and `acp.json` stays in use.

### Decision 5: when to turn on, turn off and restore the key

- **Turns on** at `AppLifecycleListener.appFrameCreated` (public) and when the option is turned on in Settings. It turns on only if:
  - the key exists (`Registry.getAll()` contains `air.acp.registry.path`);
  - `air.acp.registry.path` and `air.acp.registry.url` are at their default value, or the current value is a file from the plugin itself (`catalog/` folder);
  - a valid official copy exists;
  - the local server started.
- **Turns off and restores the key to its default:**
  - at `AppLifecycleListener.appWillBeClosed`, on every close, so that uninstalling the plugin, which only finishes on restart, does not leave Air stuck on the plugin's catalog;
  - in the service's `dispose()`, on dynamic unload;
  - when the option is turned off in Settings.

  This switch replaces the `DynamicPluginListener`, which was the source of the critical problems.
- **Why:** FR-009 and FR-010, without an unstable API.
- **Trade-offs:** on each start, Air loads the official catalog first and swaps it a few seconds later, when the frame opens. Open conversations with a plugin agent may briefly appear unavailable.

### Decision 6: one entry per account, without duplicating in the selector

- **What:**
  - `id`: `cc-agents-seats-<profileId saneado>` (only `[a-z0-9-]`; the full id is `acp.registry.cc-agents-seats-<...>`).
  - `name`: `Claude Code · <nome da conta>`, today's name.
  - `description`: says that the agent runs the user's Claude Code CLI with that account and that the plugin has no connection to Anthropic.
  - `version`: the plugin version.
  - `authors`, `license` and `website`: the plugin's.

  With catalog mode active, `AcpJsonSync.sync(emptyList())` removes the plugin's entries from `acp.json`. When the mode is turned off, they come back.
- **Why:** decision 1 from the user and FR-007. Conversations continue because the bridge links the conversation to `--profile`, not to the agent name in Air.
- **Trade-offs:** Air sees new ids, so Air's recent conversations list may not reopen an old conversation by itself. The conversation is still reachable through the bridge's session list (`session/list`).

### Decision 7: own monochrome icon

- **What:** `src/main/resources/agentIcon/cc-agents-seats.svg`, 16x16, using only `currentColor`, drawn from `pluginIcon.svg` without any third-party marks. The local server serves the file, and Air recolors it for the light and dark themes.
- **Why:** decision 2 from the user and the logo rule in AGENTS.md.

### Decision 8: cleanup for the Marketplace

- **Remove the patch:** `icons/ClaudeIconPatch.kt`, `icons/ClaudeIconMap.kt`, `icons/ClaudeIconSetting.kt`, `startup/ClaudeIconAppListener.kt`, `startup/ClaudeIconPluginListener.kt`, the checkbox in Settings, the bundle keys and the entries in `plugin.xml`. The exception is removed from AGENTS.md.
- **Replace `PluginManagerCore.getPlugin`** (`CcAgentsSeatsForAirEnvironment.kt:35`) with `PluginManager.getPluginByClass(CcAgentsSeatsForAirEnvironment::class.java)`, which is public.
- **Deprecated and experimental APIs:** the source of truth is the `verifyPlugin` report. Each item goes to a public, non-deprecated equivalent that exists in 2026.2. When there is none, the item stays and the reason goes to the ADR. Candidates already seen:
  - `Application.restart()`;
  - `executeOnPooledThread`, at 14 points in Configurable and LoginDialog;
  - `com.intellij.util.Consumer` and `TextPresentation` in the widget;
  - `createWidget(project)`.
- **`verifyPlugin` configuration:** `pluginVerification.ides` now explicitly lists IntelliJ IDEA 2026.2.6 and the latest 2026.3. `failureLevel` now includes `COMPATIBILITY_PROBLEMS`, `INTERNAL_API_USAGES` and `INVALID_PLUGIN`.
- **Publication build:** now always uses `platformVersion` (2026.2.5). The 0.1.20 `.class` referenced methods that only exist in 263, which indicates a build made against the local IDE. `buildPlugin` now fails if `platformLocalPath` is set together with `-Prelease`.
- **Why:** decisions 6, 7 and 8 from the user; US-007 and US-008.

### Decision 9: no `authMethods` in this delivery

- **What:** the bridge keeps `authMethods: []`.
- **Why:** Air does not require `authMethods` to open the chat, login stays in Settings, and declaring a terminal login would require handling authentication errors in the bridge, which is out of scope. The spike confirms it.

## Architecture Overview

**Before:**

1. `CcAgentsSeatsForAirStartup` calls `syncAgents()`, which writes one entry per account to `~/.jetbrains/acp.json`.
2. Air shows these entries as custom agents, with a generic icon.
3. `ClaudeIconPatch` swaps that icon through reflection.

**After:**

1. An application service, `AgentCatalogService`, owns catalog mode. When the frame opens, it starts the `LocalCatalogServer` and asks the `OfficialCatalogFetcher` for the latest validated official copy (from disk or from the network).
2. `CatalogComposer` builds the merged JSON and writes `registry-<hash>.json`.
3. `AirRegistryKey` points the key to that file, and Air re-reads the catalog.
4. The account appears in Available. The person clicks Install, Air downloads the zip from the local server, and the account moves to Installed with a Chat row.
5. Opening the chat runs `java -jar <bridge> --profile <id>`, the same bridge as today.
6. If any condition fails, the service does not turn on. `syncAgents()` keeps writing to `acp.json` as today, and the plugin warns once.

### Component Structure

**New Files/Modules** (package `br.com.ksfreitas.ccagentsseatsforair.catalog`, root plugin):

- `AgentCatalogService.kt`: application service (`@Service`, `Disposable`). Turns catalog mode on and off, keeps the state, reacts to account changes and to the 6 h timer, and decides the fallback. It is the only point that calls `AirRegistryKey`.
- `AirRegistryKey.kt`: isolates the use of the key. Functions: `isAvailable()`, `isFreeOrOurs(catalogDir)`, `point(path)` and `reset()`.
- `OfficialCatalogFetcher.kt`: downloads the official ZIP, calls the `SignedRegistryVerifier`, keeps the last valid copy and returns `registry.json` as a `JsonObject`.
- `SignedRegistryVerifier.kt`: OpenPGP check with BouncyCastle. Receives the bytes of `registry.json`, `.asc` and `keys.gpg` and returns true or false. It does not access the network or disk.
- `JetBrainsMasterKey.kt`: constant with JetBrains' public master key, in ASCII armor, with the fingerprint checked in the test.
- `CatalogComposer.kt`: pure function. Receives the official catalog, the accounts, the port, the java and jar paths, the platform and the version, and returns the merged JSON. Removes from the official catalog any id that starts with `cc-agents-seats-`.
- `LocalCatalogServer.kt`: the `HttpServer` on loopback, which serves the zip and the icon.
- `AgentArchive.kt`: generates the minimal zip deterministically (same date and same order), so that `sha256` is stable.
- `CatalogPlatform.kt`: converts `os.name` and `os.arch` into the catalog's platform key.
- `CatalogAppListener.kt`: `AppLifecycleListener` with `appFrameCreated` (turns on) and `appWillBeClosed` (restores the key).

**Also new:**

- `src/main/resources/agentIcon/cc-agents-seats.svg`.
- Tests: `CatalogComposerTest`, `SignedRegistryVerifierTest` (with test key and signature fixtures generated at test time by BouncyCastle), `AgentArchiveTest`, `CatalogPlatformTest`, `AirRegistryKeyTest` (the "free or ours" logic with a fake value provider) and `LocalCatalogServerTest`.
- `docs/adr/014-air-catalog-connector.md`.

**Modified Files:**

- `CcAgentsSeatsForAirEnvironment.kt`:
  - `bridgeJar()` now uses `PluginManager.getPluginByClass`;
  - `syncAgents()` now asks `AgentCatalogService` whether catalog mode is active. If it is, it writes the empty list to `acp.json` and tells the service to recompose.
- `profiles/ProfileOperations.kt`: nothing changes, because the path is still `syncAgents()`.
- `startup/CcAgentsSeatsForAirStartup.kt`: removes the icon application (l.28).
- `settings/CcAgentsSeatsForAirConfigurable.kt`:
  - replaces the icon checkbox with the option "Show the accounts as connectors in Air", showing the current state (active, or the reason for the fallback) and the "Refresh Catalog" button;
  - changes `executeOnPooledThread` according to the verifier report.
- `settings/LoginDialog.kt`, `usage/UsageStatusBarWidget.kt`, `usage/UsageStatusBarWidgetFactory.kt` and `notifications/CcAgentsSeatsForAirNotifier.kt`: deprecated APIs, according to the verifier report.
- `notifications/CcAgentsSeatsForAirNotifier.kt`: new notifications `catalogEnabled` (first time), `catalogFallback(reason)` and `catalogSkippedForeignRegistry`.
- `messages/CcAgentsSeatsForAirBundle(_pt_BR).properties`: new keys, and the `settings.claudeIcon` keys are removed.
- `META-INF/plugin.xml`:
  - `DynamicPluginListener` is removed;
  - `AppLifecycleListener` points to `CatalogAppListener`;
  - the plugin description gains the text about the connector and the local server.
- `build.gradle.kts`: `bcpg-jdk18on` dependency, explicit `pluginVerification`, and a release lock against `platformLocalPath`.
- `AGENTS.md`: removes the icon exception; records the rule for the catalog key and the local server; fixes the link to `specs/archived/claude-chat-multi-account/`.
- `docs/architecture.md`, `docs/manual-test.md` and `README.md`: describe catalog mode and the fallback.

**Removed Files:** the five icon and listener files from Decision 8.

### Component Relationships

- `CatalogAppListener` and `CcAgentsSeatsForAirConfigurable` call `AgentCatalogService`.
- `AgentCatalogService` uses:
  - `OfficialCatalogFetcher`, which uses the `SignedRegistryVerifier` with the `JetBrainsMasterKey`;
  - `LocalCatalogServer`, which serves the `AgentArchive` and the icon;
  - `CatalogComposer`;
  - `AirRegistryKey`;
  - `CcAgentsSeatsForAirNotifier`.
- `CcAgentsSeatsForAirEnvironment.syncAgents()` asks the service to decide between the catalog and `acp.json`. The bridge does not change.

### Data Flow

**Turn on (US-001 to US-003):**

1. On `appFrameCreated`, the service runs on a background thread (`AppExecutorUtil`). If `AirRegistryKey.isAvailable()` fails, the service does not turn on and reports the fallback (`no-key`).
2. If `isFreeOrOurs()` fails, the service does not turn on and reports `foreign-registry` (FR-010).
3. `OfficialCatalogFetcher.latest()` brings the validated official catalog, from the network or from the disk copy. With neither, the service does not turn on and reports `no-official`.
4. `LocalCatalogServer.start(portaSalva)` returns the port. `AgentArchive` generates the zip and computes the `sha256`.
5. `CatalogComposer.compose(...)` returns the JSON, which becomes `registry-<sha do conteúdo>.json`.
6. `AirRegistryKey.point(arquivo)` points the key, the plugin entries are removed from `acp.json`, and the old files are deleted.

**Account changes:** `ProfileOperations` calls `syncAgents()`. With the mode active, the service recomposes and points the key to the new file.

**6 h timer or Refresh Catalog button:** downloads the official catalog. If the hash changed, it recomposes.

**Turn off (closing, unloading or option turned off):** `AirRegistryKey.reset()` and `LocalCatalogServer.stop()`. If the option was turned off, `syncAgents()` goes back to writing to `acp.json`.

## Implementation Approach

### User Story Mapping

- **US-001 (accounts as connectors):**
  - components: `CatalogComposer`, `AgentCatalogService`, `AirRegistryKey`, `LocalCatalogServer`, `AgentArchive` and the icon;
  - depends on the spike;
  - tests: unit tests for the composer and the archive, and the manual test script.
- **US-002 (native chat):** the bridge does not change. The entry takes the same `args` as today. Test: the existing manual test script SC-001 to SC-008.
- **US-003 (complete and up-to-date official catalog):**
  - components: `OfficialCatalogFetcher`, `SignedRegistryVerifier` and the timer;
  - tests: verifier with test key; composer preserves all entries and `environments`;
  - manual test: compare the agent count with and without the plugin.
- **US-004 (restore on turn off or uninstall):** `CatalogAppListener.appWillBeClosed`, `dispose()` and the option in Settings. Tests: `AirRegistryKeyTest` and the manual uninstall test script.
- **US-005 (fallback with warning):** fallback decisions in the service and in the Notifier. Tests: unit test of the service with fake dependencies for each reason.
- **US-006 (do not override someone else's configuration):** `AirRegistryKey.isFreeOrOurs`. Unit test.
- **US-007 (no private API):** removals from Decision 8. Test: a grep in the test CI (`ArchitectureRulesTest`) forbidding `sun.misc.Unsafe`, `setAccessible` and `com.intellij.air` in the code.
- **US-008 (clean verification):** cleanup from Decision 8 and the `verifyPlugin` configuration. Test: `.\gradlew.bat verifyPlugin` with no compatibility or internal API problems.

## Integration Points

- **Air:**
  - the Registry key `air.acp.registry.path`;
  - the catalog format (see [contracts.md](contracts.md));
  - the download of the archive and the icon over HTTP on loopback;
  - the installation done by Air itself.
- **JetBrains:** `https://resources.jetbrains.com/agentclientprotocol/registry.zip` and the public downloads master key.
- **Platform (public):** `Registry`, `RegistryValue`, `AppLifecycleListener`, `PluginManager.getPluginByClass`, `HttpRequests`, `AppExecutorUtil`, `PropertiesComponent` and `Disposer`.
- **Current code:** `AcpJsonSync`, `CcAgentsSeatsForAirEnvironment`, `ProfileStore`/`ProfileOperations`, `CcAgentsSeatsForAirNotifier` and the Configurable.

## Technical Constraints

- **AGENTS.md rules:**
  - JSON only through the tree API;
  - no process or network calls on the EDT;
  - texts in both bundles;
  - comments in English;
  - no credential read;
  - no third-party logos.
- **Nothing from Air in the code:** no class from the package `com.intellij.air`, not even through a reflection string. The only link with Air is the Registry key names.
- **Version range:** the code compiles and passes `verifyPlugin` from 2026.2.6 onward, even where Air does not exist (there, catalog mode simply does not turn on).
- **Local server:** only on 127.0.0.1 and only `GET` on the two fixed paths.
- **Distribution:** the merged catalog only adds entries. The official entries stay byte for byte the same as the validated JSON, except for the re-serialization.

## Risks & Mitigations

| Risk | Impact | Mitigation |
|---|---|---|
| Air refuses the archive from `http://127.0.0.1` | Catalog mode does not work | Phase 1 spike. Plan B: `"bundled": true` or an `https://` URL with a local certificate (out of scope). If it fails, the feature keeps only the Marketplace part |
| The key merges instead of replacing, or changes its name | Duplicated agents or the mode does not turn on | Spike, `isAvailable()` and fallback to `acp.json` |
| The organization's policy takes precedence over `path` | The accounts disappear | `isFreeOrOurs` does not see the policy. Document it; the option in Settings allows going back to `acp.json` |
| BouncyCastle version conflict with the platform's | Verification fails and the mode does not turn on | Spike loads the class and checks its origin (`codeSource`); if there is a conflict, relocate the package with shadow |
| The plugin is uninstalled without closing the IDE normally (crash) | Air keeps the key pointing to a file that is gone | The file stays in `~/.cc-agents-seats-for-air`, and the README teaches how to clear the key in Help > Find Action > Registry |
| People without network on the first start | The mode does not turn on | Fallback `no-official`; retries on the timer |
| Old conversations stay linked to the `acp.json` ids | They disappear from Air's recent list | They continue through the bridge's session list; documented in the README |
| First use requires Install per account | One extra click | A first-time notification explains the step; the spike tests `bundled` |

## Open Questions

No product questions. The technical questions below are answered by the phase 1 spike, each with a path already decided:

1. Archive and icon over `http://127.0.0.1` work. If they do not, the feature stops at the Marketplace part and the ADR records the reason.
2. `"bundled": true` removes the need for Install. If it does, it is used.
3. The key replaces the catalog and is applied without restarting. If not, the fallback applies and the ADR records it.
4. The card shows the Chat row.
5. The embedded BouncyCastle loads without conflict.

## Next Steps

1. Run `/codeadvisor-dev:plan`.
