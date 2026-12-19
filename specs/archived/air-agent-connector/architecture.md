# Architecture: Air Claude Accounts connector

**Feature**: Connector with the Claude icon, settings in the connector and rename to "Air Claude Accounts"
**Date**: 2026-12-13
**Branch**: `air-agent-connector`
**Specs**: [spec.md](spec.md)

## Summary

The research into the Air 263.8311.190 code showed that the own card and the Claude icon are out of reach of a third-party plugin. This delivery does what the platform allows:

- renames the plugin to "Air Claude Accounts" everywhere, with automatic migration of the data folder;
- puts the settings inside the Air settings group;
- creates a "Manage accounts" action that opens these settings from anywhere in the IDE;
- records the block on the card and the icon with the evidence, for when JetBrains opens an API.

## Technical Context

- **Language/Stack**: Kotlin 2.4, IntelliJ Platform Gradle Plugin 2.20.1, JDK 25 for the build (bytecode 21 in `shared` and `bridge`).
- **Key Dependencies**: `kotlinx-serialization-json` (tree API), IntelliJ platform 2026.2.
- **Storage**: JSON files in the plugin's data folder (`profiles.json`, `projects.json`, `state.json`) and `~/.jetbrains/acp.json`.
- **Testing**: JUnit 5 in `:test`, `:shared:test` and `:bridge:test`.
- **Platform**: IntelliJ IDEA 2026.2 with Air (plugin `com.intellij.air`), on Windows, macOS and Linux.

## Technical Decisions

### Decision 1: Own card and Claude icon are out of this delivery

**What**: Do not register the agent through Air's extension points. The agents stay in `acp.json`, with Air's generic icon.

**Why**: Evidence read from `air-plugin.jar!/META-INF/plugin.xml` and from the decompiled code of Air 263.8311.190:

- **Module visibility.** All modules with the required types are declared as `<idea-plugin visibility="internal">` inside `<content namespace="jetbrains">`. The platform (`ModuleVisibilityKt.checkVisibilityAndReturnErrorMessage`) only lets modules from the same namespace depend on them. The modules are:
  - `intellij.air.backend.session.api`: extension point `com.intellij.air.agent`, `AgentDeclaration`, `createAgentPresentation`;
  - `intellij.air.backend.session.launch.api`: `com.intellij.air.agentCatalogContributor`;
  - `intellij.air.backend.session.acp`: ACP descriptors;
  - `intellij.air.shared.session`: `AgentPresentation`;
  - `intellij.air.shared.core`: `AirSharedCoreIcons.Claude`;
  - `intellij.air.frontend.settings.api`: `com.intellij.air.settingsContributor`.
- **ACP agent icon.** It comes from the private map `ACP_CATALOG_ICONS`, which only has Megachat. The others get `AllIcons.Toolwindows.ToolWindowMessages`, marked as `STAND_IN`. `acp.json` has no icon field.
- **Agent card coming from a plugin.** It would be a terminal card in the Installed section (`AgentsPageFileEditor.cliCards`), with no "Chat" row. The native chat only exists for ids from the official ACP registry (`FOLDED_ACP_AGENTS`, `productionOfferedPrebundledAcpAgentIds`). Featured only accepts ids `acp.registry.*`.

**Alternatives Considered**:

- **Declare an own module in the `jetbrains` namespace.** It bypasses the platform's visibility control and passes itself off as JetBrains. Rejected.
- **Reflection on the `ACP_CATALOG_ICONS` map.** The map is immutable, breaks on every update and is forbidden on the Marketplace. Rejected.
- **Own ACP registry (`air.acp.registry.path`).** It replaces the person's official catalog, requires distributing the agent as a registry package and putting Anthropic's logo in a catalog. Rejected.
- **Ask JetBrains for an `icon` field in `agent_servers` or for a public API for plugin agents.** It is the only clean way out. It stays as the next step, and the user decides whether to open the request.

**Trade-offs**: The user's main request (card and icon) is not delivered. In exchange, the plugin keeps working in the next Air versions without depending on an internal API.

### Decision 2: Full rename to "Air Claude Accounts"

**What**: Change everything that says Agent Seats.

| Item | Before | After |
|---|---|---|
| Plugin name | Agent Seats | Air Claude Accounts |
| Plugin id and package root | `br.com.ksfreitas.agentseats` | `br.com.ksfreitas.airclaudeaccounts` |
| Classes | `AgentSeats*` | `AirClaudeAccounts*` |
| Project settings | `ProjectSeatConfigurable` | `ProjectAccountConfigurable` |
| Bundle | `AgentSeatsBundle` | `AirClaudeAccountsBundle` |
| Bridge jar | `agentseats-bridge.jar` | `air-claude-accounts-bridge.jar` |
| Gradle project | `agent-seats` | `air-claude-accounts` (zip `air-claude-accounts-<version>.zip`) |
| Environment variable | `AGENTSEATS_IDE_PATH` | `AIR_CLAUDE_ACCOUNTS_IDE_PATH` |
| Data folder | `~/.agentseats` | `~/.air-claude-accounts` |

**Why**: User request (US-008). The plugin has not been published yet, so changing the id does not leave anyone with two plugins other than the user, who removes the old one once.

**Alternatives Considered**: Keep the old id to update over it. Rejected, because the user asked for the project name everywhere.

**Trade-offs**: On the first install the user needs to uninstall the old "Agent Seats". The README and the CHANGELOG warn about it.

### Decision 3: Data folder migration when resolving the default path

**What**: `AirClaudeAccountsPaths` gets `resolveHome(userHome)`, used as the default value of `home`:

1. If `~/.air-claude-accounts` exists, use that folder.
2. Otherwise, if `~/.agentseats` is a folder, try `Files.move(antiga, nova)`. In the same parent folder, this is a rename and carries along `profiles/`, `state.json` and the links. If it works, use the new one; if it fails, for example because a bridge has a file open, use the old one in this run and try again on the next.
3. Otherwise, use the new one.

**Why**: The plugin and the bridge use the same default constructor, so the migration happens in whichever runs first. The rename does not open or read credential files. Since `state.json` goes along, `AcpJsonSync` recognizes the old keys (`acpKeys`) and only rewrites `args` with the new jar (FR-013). The "Claude Code · <account>" keys do not change.

**Alternatives Considered**: Copy and delete, which reads credential files and fails halfway. Use a symbolic link, which leaves the old folder forever. Both rejected.

**Trade-offs**: On macOS, Claude Code stores the login in the Keychain with a key derived from the config folder. Changing the folder may require a new login per account. On Windows and Linux, `.credentials.json` goes along with the folder. The CHANGELOG warns about it.

### Decision 4: Settings inside the Air group and "Manage accounts" action

**What**:

- `applicationConfigurable` and `projectConfigurable` now use `parentId="com.intellij.air.settings"`, the id of Air's settings page. The reference is only a string and does not create an internal module dependency.
- New action `ManageAccountsAction`, in the Tools menu and in Find Action, opens the account settings.

**Why**: It is the closest place to the connector that the platform allows (Decision 4 of the spec: "all accessible, with Settings as a shortcut and fallback"). If Air is not present, the platform puts the orphan page at the root level.

**Trade-offs**: It does not appear inside the card, which does not exist for the plugin. The action makes up for it with quick access.

### Decision 5: Claude icon in the session selector through reflection, experimental and on by default

**What**: Even with Decision 1, the user chose on 2026-12-13 to try through reflection. `icons/ClaudeIconPatch.kt` runs on `AppLifecycleListener.appFrameCreated` when the option is on. The steps:

1. Finds Air's `AcpAgentCatalogContributor` through the extension point `com.intellij.air.agentCatalogContributor`, which is a public API of `ExtensionsArea`.
2. With its class loader, replaces `AcpCatalogAgentDescriptorKt.ACP_CATALOG_ICONS` with a `ClaudeIconMap`, via `sun.misc.Unsafe`. The map answers `AirSharedCoreIcons.Claude` for the ids `acp.dynamic.<hex of "acp.Claude Code · ..." or "acp.claude-code-...">` and passes everything else to the original.
3. Empties the descriptor cache, so that the agents are built again with the icon.

**Why**: Explicit user request, who accepted the costs.

**Trade-offs**: It breaks on every Air update. It prevents publishing on the Marketplace. It depends on an API being removed (`Unsafe`). Any failure leaves the generic icon. There is no compile-time dependency on the internal modules, so the plugin loads even if Air changes.

It was changed to on by default in 0.1.6 because the user never found the checkbox to turn the option on.

## Architecture Overview

The flow does not change: the plugin writes the agents to `acp.json`; Air starts the bridge (`java -jar air-claude-accounts-bridge.jar --profile <id>`); the bridge runs the official `claude` with the account's config folder. Only names, paths and the entry point of the settings change.

### Component Structure

**New Files/Modules**:

- `src/main/kotlin/.../airclaudeaccounts/actions/ManageAccountsAction.kt`: action that opens the settings.
- `shared/src/test/.../AirClaudeAccountsPathsTest.kt`: new migration cases.

**Modified Files**: all files with the old name (Decision 2). In addition:

- `AirClaudeAccountsPaths.kt`: `resolveHome`.
- `plugin.xml`: `parentId`, the action, name, id and description.
- en and pt_BR bundles: action keys.
- AGENTS.md: naming rule updated with the user's decision.
- README, CHANGELOG and `docs/manual-test.md`.

### Data Flow

First run after the update: the plugin's `AirClaudeAccountsPaths()`, at startup, or the bridge's, whichever comes first, moves `~/.agentseats` to `~/.air-claude-accounts`. Then the `acp.json` sync replaces the `args` of the already known keys with the new jar.

## Implementation Approach

### User Story Mapping

- **US-001, US-002 and US-005** (card, icon, card key): not implementable in this version of Air (Decision 1). They are documented as blocked.
- **US-003 and US-004** (settings): Decision 4, via `plugin.xml` and `ManageAccountsAction`. Manual test.
- **US-006** (fallback): the `acp.json` mode is already the only mode, so nothing to do.
- **US-007** (languages): new keys in both bundles; the `BundleParityTest` covers it.
- **US-008** (rename): Decisions 2 and 3, with migration tests in `AirClaudeAccountsPathsTest`, the full suite and the grep check that "agentseats" is gone.

## Integration Points

- **Air:** `~/.jetbrains/acp.json` (unchanged) and the configurable id `com.intellij.air.settings`, used only as a string.
- **Claude Code:** unchanged.

## Technical Constraints

- The security rules of AGENTS.md still apply.
- The migration never reads the contents of the Claude config folders.

## Risks & Mitigations

| Risk | Impact | Mitigation |
|---|---|---|
| Folder rename fails while the bridge is running | Uses the old folder until the next run | Retries on every startup; no data is lost. |
| Air's `parentId` changes | Settings go to the root level | The "Manage accounts" action keeps opening the page. |
| Login lost on macOS | New login per account | Warning in the CHANGELOG. |
| Old plugin installed alongside | Two plugins writing to `acp.json` | README asks to uninstall the old one; the keys are the same, so nothing is duplicated. |

## Open Questions

None. The card and the icon depend on JetBrains (Decision 1).

## Next Steps

1. `plan.md`.
2. Implementation by Haiku agents.
