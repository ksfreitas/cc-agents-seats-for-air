# Feature Specification: Own connector in Air only through the plugin, via local ACP catalog

**Feature Branch**: `air-plugin-only-connector`
**Input**: User request in the Claude Code chat on 2026-12-15, with a screenshot of Air's Agents screen: make the plugin appear as a connector like the ones in the catalog (Amp, Auggie, Cline...), without using a private API and without depending on a PR in third-party repositories, such as the ACP registry on GitHub. On the same date the user asked to include the fix for the problems that the JetBrains Marketplace compatibility verification reported for version 0.1.20 (screenshot of the "Compatibility verification" screen).

## Context and Understanding

Today each account becomes an entry in `~/.jetbrains/acp.json` ("Claude Code · <name>"). The limits of this model are described in [ADR-005](../../docs/adr/005-air-agent-connector.md):

- **No card.** Agents from `acp.json` do not get a card on the Agents screen.
- **No native chat.** Air only gives the native chat to IDs from the ACP registry (`acp.registry.*`).
- **Generic icon.** The icon comes from a private map. The `ClaudeIconPatch` replaces that map through reflection and `sun.misc.Unsafe`, and this is the only private API in the project. It breaks with every Air update and prevents publishing to the Marketplace.

The connectors on the Agents screen come from the official ACP registry. Getting into it through the normal path requires a PR to the registry's public repository. The user does not want to depend on that.

**What was found in Air 263.8311.190** (inspection of the jars on 2026-12-15, read only):

- **Keys that switch the catalog source.** Air declares two keys in the IDE Registry, read by `AcpRegistryConfigurationState` with a listener and therefore applied without restarting:
  - `air.acp.registry.path`: a local JSON file, with the highest precedence;
  - `air.acp.registry.url`: the URL of a JSON or of a signed ZIP.
- **Writing through the public API.** The keys belong to an internal module, but a plugin can write them through the public `Registry` API, which belongs to the platform, without reflection.
- **Replaces the catalog.** Based on the descriptions and error messages, the key switches the catalog source instead of merging with it. This is not yet confirmed in the bytecode.
- **Distribution type `local`.** The catalog accepts a `local` distribution, with an absolute `cmd`, in addition to `binary` and `npx`. With it, the bridge that the plugin already installs can become the catalog entry, without publishing a binary anywhere.
- **Icon as a string.** Each entry has an `icon` text field, today a URL of an SVG that Air keeps in cache.
- **Prefix `acp.registry.`.** The catalog IDs get this prefix, and the native chat depends on it, according to ADR-005.
- **Default source.** The default is a ZIP signed with OpenPGP at `resources.jetbrains.com`; there is also a JSON on the ACP CDN. Air keeps the catalog in `%LOCALAPPDATA%\JetBrains\acp-agents\registry.json`.
- **No public extension point.** No public extension point can add an agent or a catalog source; all the agent and catalog ones are internal.

**The direction:** the plugin builds a local catalog, with the complete official catalog plus the plugin's entries, and points `air.acp.registry.path` to that file. The agents become registry agents, with a card, native chat and their own icon, without reflection and without a PR to third parties.

**Honest caveat:** `air.acp.registry.path` is not a private API in code, but it is not documented either. JetBrains may rename or remove the key in an update, so the plan requires a fallback.

**Marketplace verification of version 0.1.20 (2026-12-15):**

| IDE | Result | Findings |
|---|---|---|
| IntelliJ IDEA 2026.2.6 (262.13037.15) | Critical | 2 compatibility problems, 4 uses of deprecated API, 4 of experimental API, 1 of internal API, 1 internal use ignored |
| IntelliJ IDEA 2026.3.2 EAP (263.9005.22) | Warnings | 4 uses of deprecated API, 8 of experimental API, 1 of internal API, 1 internal use ignored |
| IntelliJ IDEA 2026.3.2 EAP (run in the IDE) | Success | no problems |

- **The two critical problems** are calls to methods that do not exist in 2026.2.6: `DynamicPluginListener.beforePluginsUnloaded()` and `DynamicPluginListener.pluginsUnloaded()`, in the versions without parameters.
- **The experimental APIs** are `DynamicPluginListener.beforePluginsLoaded()` and `pluginsLoaded()`.
- **The likely source of the three items** is `startup/ClaudeIconPluginListener.kt`, the only class that implements `DynamicPluginListener`. The source code only overrides `beforePluginUnload`. Even so, the compiled `.class` refers to the methods without parameters: the Kotlin compiler seems to generate members for the interface's default methods. The hypothesis has not yet been confirmed with `javap`.
- **Link to this feature.** This class exists only to undo the `ClaudeIconPatch`. If Clarification 6 is accepted, it goes away together with the patch.
- **Internal API (strongest candidate):** `PluginManagerCore.getPlugin(...)` in `CcAgentsSeatsForAirEnvironment.kt:35`. The archived spec `rename-to-cc-agents-seats-for-air` records `verifyPlugin` failing on this same call.
- **Deprecated APIs (candidates, not confirmed):**
  - `Application.restart()` in `CcAgentsSeatsForAirNotifier.kt`;
  - `executeOnPooledThread` in `CcAgentsSeatsForAirConfigurable.kt` and `LoginDialog.kt`;
  - `com.intellij.util.Consumer` and `TextPresentation` in `UsageStatusBarWidget.kt`;
  - `createWidget(project)` in `UsageStatusBarWidgetFactory.kt`.
- **Build configuration:** the plugin compiles against 2026.2.5 (`sinceBuild = 262`, no `untilBuild`). The local verifier is `.\gradlew.bat verifyPlugin` (`pluginVerification { ides { recommended() } }`), and it is not part of `build`.

**AGENTS.md rules that still apply:**

- only the official `claude` binary, without the SDK or `claude-agent-acp`;
- sign in only with `claude auth login`;
- no credentials read or logged;
- no process on the EDT;
- texts in English and Brazilian Portuguese.

## Feature Description

With the plugin installed, the user's accounts appear on Air's Agents screen as real connectors:

- with a card;
- with its own icon;
- with the "Chat" row of the native chat;
- with the same behavior as today: several accounts, permissions, skills, conversation resume.

The other agents in the official catalog stay there, updated as before. The plugin does not need anything published outside it: no PR to the registry, no npm package, no binary in a release.

If the Air version stops accepting the local catalog, the plugin goes back to `acp.json` on its own and warns the person. Uninstalling or turning off the plugin returns Air to the official catalog.

## Requirements *(mandatory)*

### Proposed solution

- **US-001**: As a user, I want to see my accounts as connectors on Air's Agents screen, with a card and an icon, like the agents in the catalog.
- **US-002**: As a user, I want to open conversations through Air's native chat in these connectors, with everything that already works today.
- **US-003**: As a user, I want to keep seeing and installing the other agents in the official catalog, always up to date.
- **US-004**: As a user, I want turning off, uninstalling or updating the plugin to return Air to the official catalog, with no leftovers.
- **US-005**: As a user, I want the plugin to fall back to the `acp.json` mode and warn me if an Air update breaks the local catalog.
- **US-006**: As a user, I want the plugin not to override a catalog configuration that I or my organization have already made.
- **US-007**: As a maintainer, I want to remove the only private API in the project (`ClaudeIconPatch`), so the plugin can go to the Marketplace (see Clarification 6).
- **US-008**: As a maintainer, I want the Marketplace compatibility verification to pass without critical problems and without internal API in all supported versions, so the plugin is accepted and installable in all of them.

### Functional Requirements

- **FR-001**: The system MUST generate a local ACP catalog with all the entries of the official catalog plus the plugin's entries, in the format that Air reads (see Clarifications 1 and 3).
- **FR-002**: The plugin's entries MUST run the bridge already installed with the plugin, without external publishing. The design replaced the `local` distribution with `binary` with an absolute `cmd` and an archive served on loopback, because Air does not read `local` from the catalog (see [architecture.md](architecture.md), Decision 2).
- **FR-003**: The system MUST point the `air.acp.registry.path` key to the local catalog through the platform's public `Registry` API, without reflection.
- **FR-004**: The system MUST update the local catalog when the official catalog changes, when the accounts change and when the plugin is updated. The user cannot be left with outdated third-party agents because of the plugin.
- **FR-005**: The plugin's entries MUST have their own icon (see Clarification 2) and names that do not pass as an official Anthropic product.
- **FR-006**: Opening a conversation through a plugin connector MUST keep the current behavior:
  - one account per conversation and several accounts in parallel;
  - permission requests;
  - skills in `/` and `$`;
  - conversation resume;
  - announcement of the account used.
- **FR-007**: While the local catalog is active, the system MUST remove its entries from `acp.json`, so agents are not duplicated in the selector.
- **FR-008**: If the key does not exist, if Air rejects the catalog or if the plugin's agents do not appear, the system MUST undo the switch, go back to `acp.json` and show a single notification.
- **FR-009**: When turning off or unloading the plugin, the system MUST restore the key to its previous value, with Air on the official catalog.
- **FR-010**: If `air.acp.registry.path` or `air.acp.registry.url` already have a value set by another source, or if there is an organization policy, the system MUST not touch the configuration and MUST use `acp.json` (see Clarification 4).
- **FR-011**: The system MUST keep following the security rules in AGENTS.md.
- **FR-012**: All new texts MUST exist in English and in Brazilian Portuguese.
- **FR-013**: The plugin MUST have no compatibility problems in Plugin Verifier in all versions of the declared range (`sinceBuild` up to the latest), including the calls without parameters to `DynamicPluginListener` (see Clarification 8).
- **FR-014**: The plugin MUST not use the platform's internal API. This starts with `PluginManagerCore.getPlugin`, which must be replaced by a public equivalent.
- **FR-015**: The plugin SHOULD replace the deprecated and experimental APIs pointed out by the verifier with stable equivalents, whenever there is one. When there is none, the reason MUST be recorded.
- **FR-016**: The local verification (`verifyPlugin`) MUST cover the same versions that the Marketplace verifies, at least the lowest supported version and the latest EAP, so the problems show up before publishing.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: After installing the zip, without any manual edit, each account appears on the Agents screen with a card and its own icon. After at most one click on Install per account, the card shows the "Chat" row (design adjustment: Air requires installing catalog agents).
- **SC-002**: The list of third-party agents on the Agents screen has the same entries and versions that Air shows without the plugin.
- **SC-003**: The script in `docs/manual-test.md` and all the automatic tests pass as before: chat, several accounts, permissions, skills and resume.
- **SC-004**: After uninstalling the plugin, `air.acp.registry.path` goes back to its previous value and Air shows the official catalog without restarting, or at most with one restart.
- **SC-005**: In an Air without the key (simulated in a test), the agents remain available through `acp.json`, with a single notification.
- **SC-006**: The plugin code has no use of reflection on Air classes and no `sun.misc.Unsafe` (if Clarification 6 is accepted).
- **SC-007**: In the next version sent to the Marketplace, the verification has no Critical result. There is also no use of internal API in any of the verified IDEs, and the local `verifyPlugin` gives the same result.
- **SC-008**: The number of uses of deprecated and experimental API drops to zero, or each remaining use has its reason recorded.

## User decisions (2026-12-15)

The user asked for the plan without changing any answer, and all the recommendations were accepted:

1. **Format:** one card per account, as today.
2. **Icon:** the plugin's own icon, monochrome.
3. **Catalog base:** the same signed ZIP that Air uses, with the OpenPGP signature checked.
4. **Source already configured:** the plugin does not touch it, stays on `acp.json` and warns.
5. **Default:** on, with a warning the first time and an option to turn it off in Settings.
6. **`ClaudeIconPatch`:** removed, together with the exception in AGENTS.md.
7. **Marketplace:** full preparation (clean verification, no private API, no third-party brand in the name and icon). Sending it stays with the user.
8. **Version range:** 2026.2 stays supported, with the code fixed for both versions.

## Clarification Needed

All answered on 2026-12-15; see "User decisions".

1. **Connector format.** Today there is one agent per account. Recommended (A): one card per account, as today, without changing how the person chooses the account. Alternative (B): a single card, with the account chosen inside the chat, which requires changing the bridge.
2. **Icon.** The catalog requires its own icon. Recommended (A): the plugin's own icon, monochrome. Alternatives: (B) point the `icon` field to the Claude icon that Air already keeps in cache, with the same brand problem as ADR-005; (C) keep the `ClaudeIconPatch` only for the icon.
3. **Source of the official catalog.** The base of the local catalog needs to come from somewhere.
   - (A, recommended) Download the same signed ZIP that Air uses and check the OpenPGP signature before using it. It stays as secure as today.
   - (B) Download the JSON from the ACP CDN over HTTPS, without a signature. It is simpler, but loses the verification that Air does on the ZIP.
   - (C) Copy the cache that Air already downloaded (`acp-agents\registry.json`). It is the simplest, but depends on an internal Air file and may go out of date.
4. **Existing configuration.** Recommended (A): if the person or the organization has already set another catalog source, the plugin does not touch it and stays on `acp.json`, with a warning. Alternative (B): merge with the source already set.
5. **On by default?** Switching the IDE's catalog source is intrusive. Recommended (A): on by default, with a notification the first time and an option to turn it off in Settings, because the current mode is already the default and the person did not find the icon option before. Alternative (B): off until the person turns it on.
6. **`ClaudeIconPatch`.** Recommended (A): remove it, together with the exception recorded in AGENTS.md, because the local catalog already provides the icon. Alternative (B): keep it only in the fallback mode through `acp.json`.
7. **Marketplace.** The plugin is already on the Marketplace with id 37394 (https://plugins.jetbrains.com/plugin/37394-cc-agents-seats-for-air; versions at `/edit/versions`), and version 0.1.20 has already passed verification. Recommended (A): the feature includes full preparation: clean verification (US-008), no private API (US-007) and no third-party brand in the name and icon. The sending itself stays with the user. Alternative (B): only the clean verification, without handling the name and icon.
8. **Version range.** The plugin declares support from 2026.2 (`sinceBuild = 262`), and the critical problems are in 2026.2.6. It has not yet been confirmed whether Air exists and works on 2026.2. The versions seen so far are all 263.
   - (A, recommended) Keep 2026.2 and fix the code to run on both. With Clarification 6 accepted, the class that causes the problems goes away.
   - (B) Raise `sinceBuild` to the first 263 version with Air, which reduces what needs to be tested.

## Notes

- **First step of `/codeadvisor-dev:design`: confirm in Air, with a test catalog at hand, the points below.** If any of them fails, the direction changes.
  1. `air.acp.registry.path` replaces the catalog and is applied without restarting.
  2. The `local` distribution with an absolute `cmd` and `args` works.
  3. The `icon` field accepts a local file or a `file:` URL.
  4. The agent gets a card and a "Chat" row outside the Featured list.
  5. Air requires `authMethods` in `initialize` for catalog agents. The bridge today declares none; the `terminal` type with `claude auth login` would fit.
- **Connector IDs.** The IDs get the `acp.registry.` prefix. Old conversations stayed linked to the `acp.json` IDs, so the design needs to decide how they remain accessible.
- **Organization.** Air has an organization policy (JCP) that also sets the catalog. The precedence between it and `air.acp.registry.path` has not been confirmed.
- **Installation through Air.** Air records installed agents in `%APPDATA%\JetBrains\acp-agents\installed.json`. It is not known whether a `local` entry needs to appear there or whether Air treats it as already installed.
- **Marketplace verification.** The design must:
  - confirm with `javap` where the calls to `beforePluginsUnloaded()` and `pluginsUnloaded()` come from;
  - run `verifyPlugin` to get the exact list of the 4 deprecated APIs and the internal API, because the screenshot does not show them;
  - check whether `DynamicBundle` counts as internal API.

  Version 0.1.21 only has the number changed in `gradle.properties`, still without a commit.
- **Maintenance risk.** The key is not documented. The code that touches it must stay isolated and easy to turn off.
- Related specs: [air-agent-connector (archived)](../archived/air-agent-connector/spec.md), [claude-chat-multi-account (archived)](../archived/claude-chat-multi-account/).
