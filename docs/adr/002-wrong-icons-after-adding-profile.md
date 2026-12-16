# ADR-002: The Claude icon patch follows the plugin's dynamic load and unload

**Status:** Superseded: the ClaudeIconPatch was removed on 2026-12-15 (see ADR-005 and specs/archived/air-plugin-only-connector)
**Date:** 2026-12-15
**Feature:** wrong-icons-after-adding-profile
**Spec:** [Archived spec](../../specs/archived/wrong-icons-after-adding-profile/plan.md)

## Context

The experimental Claude icon (`icons/ClaudeIconPatch.kt`) replaces Air's private, static icon map `AcpCatalogAgentDescriptorKt.ACP_CATALOG_ICONS` with a `ClaudeIconMap` through reflection. Air reads that map only when it builds an agent descriptor (`BaseAcpCatalogAgentDescriptor.<init>`), and stores the resulting icon in the descriptor's presentation. That presentation feeds the conversation rows, the thread tabs and the picker. Air caches the descriptors in `AcpAgentCatalogContributor.catalogDescriptors`, under its own `cacheLock`.

Air rereads `~/.jetbrains/acp.json` while the IDE runs. Adding an account therefore makes Air build a descriptor for the new agent at once, without a restart. The map itself needs no change for a new account, because `ClaudeIconMap` decides by agent id prefix.

The patch was applied only in `AppLifecycleListener.appFrameCreated` and on Settings Apply. The platform does not call `appFrameCreated` for a plugin that is loaded dynamically (installed, updated or enabled without a restart), because the frame already exists. In that session Air's map stayed the original, and every descriptor built afterwards, such as the one for a newly added account, got the generic `ToolWindowMessages` icon until the IDE restarted. The IDE log of 2026-12-15 showed this exact sequence: a dynamic load of 0.1.14, two catalog generations with 45 and 46 entries, no `Claude icon: applied` line, and then `applied=true` only after the restart.

## Decision

The patch's lifecycle follows the plugin's own lifecycle:

- **Load:** `CcAgentsSeatsForAirStartup` (the plugin's `ProjectActivity`) calls `ClaudeIconPatch.apply()` when the option is on, before its once-per-session guard. The platform runs the `postStartupActivity` of a dynamically loaded plugin for the projects already open. `apply()` is idempotent. `appFrameCreated` still covers a normal start, before Air builds its catalog.
- **Unload:** `ClaudeIconPluginListener` (`DynamicPluginListener`, registered in `plugin.xml`) calls the new `ClaudeIconPatch.restore()` in `beforePluginUnload` of this plugin. `restore()` writes `ClaudeIconMap.original` back into Air's field, clears the descriptor cache and resets `applied`. A new version then patches Air's original map, not the map left by the unloaded version.
- **Cache clearing under Air's lock:** `clearDescriptorCache` clears `catalogDescriptors` inside `synchronized(cacheLock)` when that field exists, because the patch can now run while Air is in use, not only at start.

## Alternatives Considered

- **`DynamicPluginListener.pluginLoaded` for the load side:** passed over. The platform guarantees that the `postStartupActivity` of a dynamically loaded plugin runs for open projects, but not that `pluginLoaded` reaches a listener that the plugin itself has just registered.
- **Re-applying the patch after each account add:** passed over. It would not address the cause: the map was never in place in that session, and it already covers any new account by id.
- **Also dropping Air's cached snapshots (`lastSnapshot`, `lastDeclaredSnapshot`, `lastBridgedSnapshot`):** passed over, because it would widen the dependence on Air internals.

## Consequences

- After an install or update without a restart, the patch is in place within seconds (`Claude icon: applied=true` in `idea.log`). Agents built afterwards, including a newly added account, show the Claude icon.
- Rows already drawn right after a dynamic load may keep the generic icon until the next catalog change, because Air's snapshots are not dropped. A restart always fixes it.
- An unload or update now logs `Claude icon: restored` and leaves Air's map as Air built it.
- One more reflective touch on Air internals (the `cacheLock` field), still covered by the existing exception in `AGENTS.md`. The patch still fails silently to the generic icon, and must still be removed before any JetBrains Marketplace release.
- New files: `startup/ClaudeIconPluginListener.kt`, plus its `<listener>` entry in `plugin.xml`. No new dependencies.

## Non-Obvious Constraints

- Air reads `ACP_CATALOG_ICONS` once per descriptor, when the descriptor is built. A later swap reaches existing agents only after their cached descriptors are rebuilt.
- Air's fallback descriptors (`acpCatalogFallbackDescriptor`) are used for conversations of an agent that left the catalog, such as a renamed or removed account. They always use `ToolWindowMessages` and never read the map, so their conversations keep the generic icon.
- Air lists new `acp.json` agents without a restart. README line 61, `specs/claude-chat-multi-account/*` and the `notification.agentsUpdated.content` message still say otherwise; they are out of date.
- The unit tests cannot cover the patch itself, since it depends on Air's internal classes. The regression check is manual: install the plugin without restarting and look for `Claude icon: applied=true` in `idea.log`.
