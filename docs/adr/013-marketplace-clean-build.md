# ADR-013: Build free of private and internal API, verified against the Marketplace IDEs

**Status:** Accepted
**Date:** 2026-12-15
**Feature:** air-plugin-only-connector (phases 1 and 2; the catalog connector of the same spec is not decided yet)
**Spec:** [Spec in progress](../../specs/air-plugin-only-connector/spec.md) (it moves to `specs/archived/` when the whole feature is finalized)

## Context

The JetBrains Marketplace verification of version 0.1.20 on 2026-12-15 gave:

- **IntelliJ IDEA 2026.2.6:** Critical. Two unresolved calls, `DynamicPluginListener.beforePluginsUnloaded()` and `pluginsUnloaded()`, without parameters.
- **IntelliJ IDEA 2026.3.2 EAP:** warnings (4 deprecated, 8 experimental and 1 internal API usages).

Local findings, with the verifier run against the same code compiled against `platformVersion` (2026.2.5):

- No compatibility problem appears. The critical calls came from a build compiled against a newer local IDE (the build is normally done with `-PlatformLocalPath`, see AGENTS.md).
- The remaining findings were `DynamicPluginListener.checkUnloadPlugin`, `pluginsLoaded` and `beforePluginsLoaded` (all in `ClaudeIconPluginListener`), `PluginManagerCore.getPlugin` (internal), and `StatusBarWidget.getPresentation(PlatformType)` (deprecated).
- `ClaudeIconPluginListener` never overrode the no-arg methods. The Kotlin compiler generated bridges to the default methods of the Java interface.

## Decision

- **Remove the icon patch.** `ClaudeIconPatch`, `ClaudeIconMap`, `ClaudeIconSetting`, both listeners, the Settings checkbox and its bundle keys are deleted. The obsolete preference `cc-agents-seats-for-air.claudeIcon` is unset on the first startup of each session. Agents keep Air's generic icon. This supersedes the icon decision of [ADR-005](005-air-agent-connector.md) and [ADR-002](002-wrong-icons-after-adding-profile.md).
- **Public API to find the bridge.** `PluginManagerCore.getPlugin` and its sibling `PluginManager.getPluginByClass` are both `@ApiStatus.Internal`. `bridgeJar()` derives the plugin folder from the jar of its own class (`PathManager.getJarPathForClass`, parent of `lib`), in the pure functions `pluginDirOf` and `bridgeJarIn`, with tests.
- **No Kotlin bridges to deprecated defaults.** `jvmDefault = NO_COMPATIBILITY` in `build.gradle.kts`.
- **`verifyPlugin` mirrors the Marketplace.** It runs against IntelliJ IDEA 2026.2.6 and the latest 2026.3 EAP, and fails on `COMPATIBILITY_PROBLEMS`, `INTERNAL_API_USAGES`, `INVALID_PLUGIN` and `MISSING_DEPENDENCIES`.
- **Release guard.** When the task graph contains `buildPlugin` or `publishPlugin`, `-Prelease` together with `platformLocalPath` or `CC_AGENTS_SEATS_FOR_AIR_IDE_PATH` fails the build. The check runs at graph time, so an up-to-date task cannot skip it.
- **Enforced rule.** `ArchitectureRulesTest` fails when `src/main`, `shared` or `bridge` use `sun.misc.Unsafe`, `setAccessible`, `trySetAccessible`, `isAccessible = true`, the `com.intellij.air.` package, `PluginManagerCore.getPlugin` or `PluginManager.getPluginByClass`.

## Alternatives Considered

- **Keep the patch only in a non-Marketplace build.** It would need two builds and keeps the reflection risk on every Air update. Rejected for now.
- **Raise `sinceBuild` to 263.** It would hide the 2026.2.6 problem instead of fixing the cause, and the cause was the local build. Rejected.
- **`@Suppress` or `ignoredProblems` in the verifier.** Hides the findings. Rejected.

## Consequences

- Air agents show the generic icon until Air offers a public way to set one. The agents are still registered only through `~/.jetbrains/acp.json`.
- The plugin has no reflective or internal API left, which is what the Marketplace asks for. Publishing still needs the trademark checks recorded in AGENTS.md.
- Plugin zips for the Marketplace must be built without a local IDE. Zips built with `-PlatformLocalPath` stay valid for the owner's own use.
- The verifier needs about 4 minutes and downloads both IDEs (about 2 GB). It is not part of `build`.
- The pinned EAP build (`263.9005.22`) needs a refresh when the Marketplace verifies a newer one.

## Non-Obvious Constraints

- Kotlin generates a bridge in a class for each default method of a Java interface when the default `jvmDefault` mode keeps compatibility. The verifier counts those bridges as the plugin's own overrides, which is how unused default methods appeared in the report.
- `-PlatformLocalPath` is the documented local workflow in AGENTS.md and README. The release guard only applies together with `-Prelease`.
