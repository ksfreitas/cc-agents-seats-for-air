# Bug: Wrong icons in conversations and tabs after adding a profile

## Bug Description

When adding a profile (Settings > AI > Air > CC Agents Seats for Air > Add Account), Air re-reads `~/.jetbrains/acp.json` right away and the new agent "Claude Code · <name>" appears without a restart. But the conversations (rows of the session list) and the editor's thread tabs show Air's generic icon (`AllIcons.Toolwindows.ToolWindowMessages`) instead of the Claude icon. The same applies to agents that already existed. After restarting IntelliJ, all of them appear with the Claude icon.

- **Expected:** with the option "Show the Claude icon for these agents (experimental)" on (default), every agent of the plugin, including the newly added one, shows the Claude icon in conversations, tabs and the selector, without a restart.
- **Actual:** the generic icon appears until the next restart.

Evidence (`~/Library/Logs/JetBrains/IntelliJIdea2026.3/idea.1.log` and `idea.log`, 2026-12-15):

| Time | Event |
|---|---|
| 09:52:28–09:52:30 | `DynamicPlugins` loads plugin 0.1.14 **without restarting** (`load plugin 'CC Agents Seats for Air'`, `beforePluginLoaded`). |
| 09:53:42 | `ACP catalog generation changed: entries=45` (first profile added, re-read live). |
| 09:55:34 | `ACP catalog generation changed: entries=46` (second profile). |
| 09:52–09:56 | **No** `Claude icon: applied=...` line in the session. The patch did not run. |
| 09:56:19 | IDE restarted: `ClaudeIconPatch - Claude icon: applied=true`. The icons are correct. |

## Problem Statement

The icon patch (`ClaudeIconPatch.apply()`) runs only in `AppLifecycleListener.appFrameCreated` (`startup/ClaudeIconAppListener.kt:9-11`) and on Apply in the Settings screen with the option on (`settings/CcAgentsSeatsForAirConfigurable.kt:162-175`). The platform does not call `appFrameCreated` for a dynamically loaded plugin (installed, updated or enabled without a restart), because the frame already exists. In that session, Air's private icon map stays the original. Each descriptor that Air builds later, for example when `acp.json` changes on adding a profile, gets the generic icon, until the restart.

There is also no reverse path. When unloading or updating the plugin, Air's static field keeps pointing to the `ClaudeIconMap` of the old version, tied to the unloaded classloader.

## Solution Statement

Tie the patch to the plugin's dynamic lifecycle, without changing the map logic:

1. **Dynamic load:** also call `ClaudeIconPatch.apply()` (idempotent, guarded by `applied`) in the plugin's `ProjectActivity` (`CcAgentsSeatsForAirStartup`), before the `ran` guard. The platform runs the `postStartupActivity` of a dynamically loaded plugin in the projects already open, so the patch now runs right after installing or updating without a restart. `appFrameCreated` keeps covering the normal start, before Air builds the list.
2. **Dynamic unload:** a `DynamicPluginListener` (public API `com.intellij.ide.plugins.DynamicPluginListener`) calls a new `ClaudeIconPatch.restore()` in the plugin's own `beforePluginUnload`. `restore()` puts the original map (`ClaudeIconMap.original`) back in the static field, clears the descriptor cache and resets `applied`, so that the new version applies the patch from scratch over Air's original map.
3. **Cache under Air's lock:** since `apply()` now runs with Air already active, and not only at startup, `clearDescriptorCache` must clear `catalogDescriptors` inside `synchronized(cacheLock)` of the contributor, the same lock Air uses in `buildAgentDescriptors` and `catalogDescriptorFor` (checked by `Thread.holdsLock(cacheLock)` in the bytecode). If the `cacheLock` field does not exist, it clears as it does today.

## Steps to Reproduce

1. Run `./gradlew buildPlugin` (generates `build/distributions/cc-agents-seats-for-air-0.1.14.zip` and `updatePlugins.xml`).
2. In IntelliJ 2026.3 with Air open and a project open, install or update the plugin **without restarting** (Settings > Plugins > Install Plugin from Disk, or update through the `updatePlugins.xml` repository).
3. Check that the patch did not run: `grep "Claude icon" ~/Library/Logs/JetBrains/IntelliJIdea2026.3/idea.log | tail -3` shows no line after the installation.
4. In Settings > AI > Air > CC Agents Seats for Air, add a profile (e.g.: "Test") and close without clicking Apply. Clicking Apply runs `applyClaudeIcon()` and masks the bug.
5. The log shows `ACP catalog generation changed: entries=N+1`. In Air's thread window, the agent "Claude Code · Test", the conversations and the thread tabs show the generic icon.
6. Restart IntelliJ: `Claude icon: applied=true` appears in the log and the icons become the Claude icon.

## Root Cause Analysis

Air's flow, checked in the bytecode of `intellij.air.backend.session.acp.jar` (Air 263.8311.230):

- `BaseAcpCatalogAgentDescriptor.<init>` reads `AcpCatalogAgentDescriptorKt.ACP_CATALOG_ICONS` **at the moment of construction**: `map.get(AgentId.box(agentId)) ?: AllIcons.Toolwindows.ToolWindowMessages` and `containsKey` → `AgentIconKind.OWN` or `STAND_IN`. The icon is stored in `presentation`, which feeds the conversation rows and the thread tabs.
- `AcpAgentCatalogContributor.catalogDescriptorFor(key)` stores the descriptors in `catalogDescriptors: HashMap<AcpCatalogDescriptorKey, AgentDescriptor>` under `cacheLock`. When `acp.json` changes (`ACP catalog generation changed`), the new keys (a new profile, or a changed entry) create new descriptors, which read the map at that moment.
- `ClaudeIconMap` (`icons/ClaudeIconMap.kt`) decides by the id (`acp.dynamic.` + hex of `acp.claude-code-…`), so a new profile would already be covered **if the map were in place**. There is no logic failure in the map.

Why the map was not in place: the only startup trigger is `ClaudeIconAppListener.appFrameCreated` (`startup/ClaudeIconAppListener.kt:9-11`, registered in `plugin.xml:35-37`). On dynamic loading this event does not happen, and no other point calls `apply()`. `ProfileOperations.add` → `syncAgents()` only writes `acp.json` (`profiles/ProfileOperations.kt:47-52`, `acp/AcpJsonSync.kt:52-89`). Result: in the session in which the plugin was installed or updated without a restart, every descriptor built after the profile is added comes out with the generic icon. The restart "fixes" it because then `appFrameCreated` runs before Air builds the catalog. The 2026-12-15 log reproduces exactly this sequence.

Unload side: `writeStatic` (`icons/ClaudeIconPatch.kt:86-93`) replaces a `static final` field of Air and nothing restores it. After a dynamic update, the field holds the `ClaudeIconMap` of the old version (another classloader). The new `apply()` would treat it as "original" (`original !is ClaudeIconMap` compares the class from the new loader) and wrap it again, leaving the old classloader stuck.

## Relevant Files

- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/startup/CcAgentsSeatsForAirStartup.kt`: the `ProjectActivity`, which also runs on dynamic loading. Gets the call to the patch before the `ran` guard (line 20).
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/icons/ClaudeIconPatch.kt`: gets `restore()`, and `clearDescriptorCache` (lines 96-103) now uses Air's `cacheLock`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/icons/ClaudeIconMap.kt`: exposes `original` (today a `private val`, line 11) to `restore()`.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/startup/ClaudeIconAppListener.kt`: only a reference. It remains the trigger of the normal start and does not change.
- `src/main/resources/META-INF/plugin.xml`: registers the new listener in `<applicationListeners>` (lines 35-37).
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/icons/ClaudeIconMapTest.kt`: regression test of `original`.
- `README.md` (lines 120 and 294): says that the patch runs "ao iniciar a IDE". It should also mention installation or update without a restart.
- `CHANGELOG.md`: entry in `[Unreleased]` > `### Fixed`.

### New Files

- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/startup/ClaudeIconPluginListener.kt`: `DynamicPluginListener` that restores Air's map before the plugin itself is unloaded.

## Step by Step Tasks

Under the user's global rule, edits are made by Haiku agents with a mechanical brief, and the orchestrator verifies. `AGENTS.md` conventions: Kotlin, comments in English, no `@ApiStatus.Internal` API, no new visible string (if one appears, in both bundles). Do not touch `ClaudeIconMap.isOwnAgentId`/`decodeHex`, `AcpJsonSync` or `ProfileOperations`.

### [x] 1. Expose the original map in `ClaudeIconMap`

- `icons/ClaudeIconMap.kt:11`: from `private val original: Map<*, *>,` to `val original: Map<*, *>,`.
- Class KDoc: add that [original] is Air's map, kept so that `ClaudeIconPatch.restore` puts it back.

### [x] 2. `ClaudeIconPatch`: `restore()` and cleanup under `cacheLock`

- New constant: `private const val DESCRIPTOR_CACHE_LOCK_FIELD = "cacheLock"`.
- `clearDescriptorCache(contributor)`: read the `cacheLock` field of the contributor (reflection, `isAccessible = true`). If it exists, do `synchronized(lock) { cache.clear() }`. If the field is missing (`NoSuchFieldException`), clear without a lock, as today. Keep the `catch (ReflectiveOperationException)` with the current `LOG.info`.
- New method, right after `apply()`:

  ```kotlin
  /** Puts Air's original icon map back and drops the cached descriptors, so an unloaded plugin leaves Air as it was. Never throws. */
  @Synchronized
  fun restore() {
      if (!applied) return
      try {
          val contributor = acpContributor() ?: return
          val field = Class.forName(ICON_MAP_OWNER, true, contributor.javaClass.classLoader).getDeclaredField(ICON_MAP_FIELD)
          field.isAccessible = true
          val current = field.get(null) as? ClaudeIconMap ?: return
          writeStatic(field, current.original)
          clearDescriptorCache(contributor)
          applied = false
          LOG.info("Claude icon: restored")
      } catch (e: ReflectiveOperationException) { LOG.warn("Claude icon: could not restore Air's icon map", e) }
      catch (e: RuntimeException) { LOG.warn("Claude icon: could not restore Air's icon map", e) }
      catch (e: LinkageError) { LOG.warn("Claude icon: could not restore Air's icon map", e) }
  }
  ```
- Update the object's KDoc: the patch runs at startup, on dynamic load and on Apply in the screen, and is undone when the plugin is unloaded.

### [x] 3. Apply the patch on dynamic load (`CcAgentsSeatsForAirStartup`)

- In `execute(project)`, **before** `if (!ran.compareAndSet(false, true)) return` (line 20), insert:

  ```kotlin
  // appFrameCreated never fires for a plugin loaded without a restart, so the icon patch also runs here (it is idempotent).
  if (ClaudeIconSetting.enabled) ClaudeIconPatch.apply()
  ```
- Imports: `br.com.ksfreitas.ccagentsseatsforair.icons.ClaudeIconPatch` and `br.com.ksfreitas.ccagentsseatsforair.icons.ClaudeIconSetting`.
- Adjust the class KDoc to mention the patch.

### [x] 4. Restore on unload (`ClaudeIconPluginListener`)

- New file `startup/ClaudeIconPluginListener.kt`:

  ```kotlin
  package br.com.ksfreitas.ccagentsseatsforair.startup

  import br.com.ksfreitas.ccagentsseatsforair.icons.ClaudeIconPatch
  import com.intellij.ide.plugins.DynamicPluginListener
  import com.intellij.ide.plugins.IdeaPluginDescriptor

  /** Puts Air's icon map back before this plugin is unloaded or updated without a restart. */
  class ClaudeIconPluginListener : DynamicPluginListener {
      override fun beforePluginUnload(pluginDescriptor: IdeaPluginDescriptor, isUpdate: Boolean) {
          if (pluginDescriptor.pluginId.idString == PLUGIN_ID) ClaudeIconPatch.restore()
      }

      private companion object {
          const val PLUGIN_ID = "br.com.ksfreitas.ccagentsseatsforair"
      }
  }
  ```
  Before creating the constant, look for an existing one with the plugin id (`grep -rn '"br.com.ksfreitas.ccagentsseatsforair"' src/main`) and reuse it if there is one.
- `plugin.xml`, inside `<applicationListeners>`, after the current listener:
  `<listener class="br.com.ksfreitas.ccagentsseatsforair.startup.ClaudeIconPluginListener" topic="com.intellij.ide.plugins.DynamicPluginListener"/>`

### [x] 5. Regression test

- `ClaudeIconMapTest.kt`: new test `originalMapIsKeptForRestore`. It builds `ClaudeIconMap(original, claudeIcon) { it as? String }` and checks `assertSame(original, map.original)`. It guarantees that `restore()` gives Air back exactly the map it received. The rest of `ClaudeIconPatch` depends on Air's internal classes and cannot be unit tested. The regression of the full flow is the manual check in the Validation Commands section.

### [x] 6. Documentation

- `README.md:120` (EN): replace "replaces a private icon map in JetBrains Air at IDE start" with "replaces a private icon map in JetBrains Air at IDE start, and also right after the plugin is installed or updated without a restart".
- `README.md:294` (pt-BR): replace "substitui, ao iniciar a IDE, um mapa privado" with "substitui, ao iniciar a IDE e logo após o plugin ser instalado ou atualizado sem reiniciar, um mapa privado".
- `CHANGELOG.md`, under `## [Unreleased]`: create `### Fixed` (if it does not exist) with: "- The Claude icon now also applies when the plugin is installed, updated or enabled without restarting the IDE, so new and existing agents no longer show the generic icon in conversations and thread tabs until a restart."

### 7. Run the Validation Commands

Run all the commands below, include the reproduction before and after, and review the diff.

## Validation Commands

```bash
# Unit tests (includes the new ClaudeIconMapTest case and BundleKeysInCodeTest/BundleParityTest)
./gradlew test --tests '*ClaudeIconMapTest*'
./gradlew test

# Build the zip that is installed dynamically
./gradlew buildPlugin

# Confirm the new listener is registered and no internal API slipped in
grep -n "ClaudeIconPluginListener" src/main/resources/META-INF/plugin.xml
```

Manual reproduction, before (on the current branch, to confirm the bug) and after (with the fix):

1. With IntelliJ open, with Air and a project open, install the `.zip` from `build/distributions/` **without restarting**.
2. `grep "Claude icon" ~/Library/Logs/JetBrains/IntelliJIdea2026.3/idea.log | tail -3`
   - before: no new line;
   - after: `Claude icon: applied=true` seconds after the installation.
3. Add a profile in Settings > AI > Air > CC Agents Seats for Air and close **without** Apply. Wait for `ACP catalog generation changed: entries=N+1` in the log.
   - before: the new agent, the conversations and the tabs show the generic icon;
   - after: they show the Claude icon.
4. Update the plugin again without restarting (build another zip with `pluginVersion` incremented, or reinstall). The log should show `Claude icon: restored` and then `Claude icon: applied=true`, with no `could not` between the two lines.
5. Remove the test profile.

Finally, run `/codeadvisor-dev:fix-idea-diagnostics` on the changed files.

## Notes

- **Air limit, out of scope:** `AcpAgentCatalogContributor.buildFallbackAgentDescriptors` creates fallback descriptors (`acpCatalogFallbackDescriptor`) with a fixed `ToolWindowMessages`, without consulting `ACP_CATALOG_ICONS`. Conversations of an agent that left the catalog, such as a renamed or removed profile, keep the generic icon. It cannot be fixed through the map.
- **Cached snapshots:** `apply()` clears only `catalogDescriptors`. The contributor also keeps `lastSnapshot`, `lastDeclaredSnapshot` and `lastBridgedSnapshot`. Right after a dynamic load, rows already drawn may keep the generic icon until the next catalog change, for example the profile addition itself. Changing these fields would widen the dependency on Air internals, so it is left out.
- **Outdated documentation, out of scope:** README (line 61), `specs/claude-chat-multi-account/*` and the notification `notification.agentsUpdated.content` say that Air only lists new agents after a restart. The 2026-12-15 log shows Air re-reading `acp.json` live (`entries=45`, `entries=46`). A separate chore is worthwhile.
- **Why `ProjectActivity` and not `DynamicPluginListener.pluginLoaded`:** the platform guarantees the execution of the `postStartupActivity` of a dynamically loaded plugin in the open projects. The delivery of `pluginLoaded` to the listener of the newly registered plugin itself, however, is not guaranteed. Without an open project (welcome screen), the patch runs when the first project opens, or on Apply in the Settings screen.
- **AGENTS.md:** the patch stays as the recorded exception (reflection on Air internals, silent on failure, to be removed before publishing on the Marketplace). `DynamicPluginListener` and `IdeaPluginDescriptor` are the platform's public API.
- **No new dependency.**

## Implementation Status (2026-12-15)

- Tasks 1 to 6 applied as planned, with no deviations. The only adaptation was reusing the existing constant `CcAgentsSeatsForAirEnvironment.PLUGIN_ID` in the listener, instead of creating a new one.
- Verified: `./gradlew :test` (64 tests, 0 failures, 2 ignored, including `originalMapIsKeptForRestore`) and `./gradlew buildPlugin`, both with no Kotlin warnings. The build needs JDK 25; on this machine the IntelliJ JBR was used (`JAVA_HOME` and `-Porg.gradle.java.installations.paths` pointing to `/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home`).
- Pending in task 7: the manual reproduction in IntelliJ (install without restarting and see `Claude icon: applied=true` and `Claude icon: restored` in the log) and `/codeadvisor-dev:fix-idea-diagnostics`. The latter was not run because the working tree also has changes from another session in `bridge/`, which the command would also have fixed.
