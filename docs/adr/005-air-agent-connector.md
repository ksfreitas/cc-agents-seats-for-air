# ADR-005: Keep the agents in acp.json; Air has no public API for a plugin card or icon

**Status:** Accepted (the icon decision is superseded: the ClaudeIconPatch was removed on 2026-12-15, see specs/archived/air-plugin-only-connector)
**Date:** 2026-12-15
**Feature:** air-agent-connector
**Spec:** [Archived spec](../../specs/archived/air-agent-connector/spec.md)

## Context

On 2026-12-13 the owner asked, for the fourth time, for the plugin to appear on Air's Agents screen as its own card, with the Claude icon in the card and in the session picker, and with the plugin settings inside the card.

Research in Air 263.8311.190 showed that this is out of reach for a third-party plugin:

- **Module visibility.** Every module that holds the needed types is declared `<idea-plugin visibility="internal">` in `<content namespace="jetbrains">`, and the platform only lets modules of the same namespace depend on them. They include the `com.intellij.air.agent` extension point, `com.intellij.air.agentCatalogContributor`, `com.intellij.air.settingsContributor` and `AirSharedCoreIcons.Claude`.
- **Icon of an ACP agent.** It comes from the private map `ACP_CATALOG_ICONS`, which holds only one entry. Other agents get a generic stand-in icon, and `acp.json` has no icon field.
- **Card of a plugin agent.** It would be a terminal card in the Installed section, with no Chat row. The native chat exists only for ids of the official ACP registry, and Featured accepts only `acp.registry.*` ids.

## Decision

- **No native registration.** The agents stay in `~/.jetbrains/acp.json`, as before.
- **Settings next to the Air group.** The application and project settings pages use `parentId="com.intellij.air.settings"` (a string, so no module dependency), and a new `ManageAccountsAction` in the Tools menu and Find Action opens the accounts settings from anywhere.
- **Claude icon by reflection, experimental.** `ClaudeIconPatch` runs when the IDE frame is created, replaces `ACP_CATALOG_ICONS` with a `ClaudeIconMap` through `sun.misc.Unsafe`, and clears Air's descriptor cache. It is on by default since 0.1.6, because the owner never found the checkbox. [ADR-002](002-wrong-icons-after-adding-profile.md) covers how it is applied later.
- **Rename to "Air Claude Accounts".** Plugin id, packages, classes, bundles, bridge jar, Gradle project, environment variable and data folder (`~/.agentseats` became `~/.air-claude-accounts`). `AirClaudeAccountsPaths.resolveHome` moves the old folder with a plain rename, so no credential file is opened. If the rename fails (for example a bridge holds a file open), the old folder is used and the move is retried at the next start. [ADR-006](006-rename-to-cc-agents-seats-for-air.md) renamed the project again and extended this chain.

## Alternatives Considered

- **A module of our own in the `jetbrains` namespace.** It would bypass the platform's visibility check and pass as JetBrains code. Rejected.
- **Reflection on `ACP_CATALOG_ICONS` for the card.** The map is immutable and breaks with Air updates. Not used for the card; used only for the icon, as an experiment the owner accepted.
- **Own ACP registry (`air.acp.registry.path`).** It replaces the official catalog, forces the agent to ship as a registry package and puts Anthropic's logo in a catalog. Rejected.
- **Asking JetBrains for an `icon` field in `agent_servers` or a public API for plugin agents.** The only clean way out. Left as a next step; the owner decides whether to file it.
- **Copy-and-delete or symbolic link for the data folder.** Copying reads credential files and can fail halfway; a link leaves the old folder forever. Rejected.

## Consequences

- The card, the Claude icon through a public API and the on/off switch (US-001, US-002, US-005) are not delivered. The fallback to `acp.json` (US-006) is moot, because `acp.json` is the only mode.
- The icon patch can break with any Air update and it blocks publishing on the Marketplace. It also depends on `sun.misc.Unsafe`, which is being removed. On failure the generic icon stays.
- The Marketplace tends to refuse plugins that use internal API anyway, so distribution is by zip until a public API exists.
- On macOS the login can sit in the Keychain keyed by the config folder, so moving the data folder may ask for a new login per account.
- 2026-12-15: the icon patch was removed so the plugin can be published on the Marketplace; agents keep Air's generic icon. The `Claude icon by reflection` decision above no longer applies.

## Non-Obvious Constraints

- The AGENTS.md rule against "Claude" in public icons collided with the request. The owner decided to use the Claude icon that Air itself ships, read at run time (no logo file inside the plugin), with an own icon as the fallback.
- Air's settings page sits inside the "AI" group, so the path is Settings > AI > Air.
- The plugin id changes with each rename, so the previous plugin must be uninstalled first.

- Superseded in part by [ADR-018](018-catalog-only-connector.md): the accounts are no longer written to `acp.json`; the plugin only removes its old entries there.
