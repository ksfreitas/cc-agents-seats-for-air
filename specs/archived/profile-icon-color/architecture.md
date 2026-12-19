# Architecture: Per-account mascot color

**Feature**: Per-account mascot color **Date**: 2026-12-19 **Branch**: `main` **Specs**: [spec.md](spec.md), [contracts.md](contracts.md)

## Summary

Each account gets an `iconColor` key from a fixed six-color palette, saved in `profiles.json` and edited in a new column of the accounts table. The mascot is recolored in three places: the catalog icon Air shows in the agent picker (one icon per agent, whose catalog `version` changes with the color, because Air caches icons by agent id and version), the chat editor tab (a `FileIconPatcher` that recolors Air's own tab icon to the chat's current account, refreshed at once on an account switch), and the usage widget logo.

## Technical Context

**Language/Stack**: Kotlin, IntelliJ Platform plugin for Air (IDEA 2026.3.2, build 263), modules `src/` (plugin), `shared/`, `bridge/`.
**Key Dependencies**: IntelliJ public APIs only: `FileIconPatcher` (EP `com.intellij.fileIconPatcher`), `RecoloredIcon (own)`, `FileEditorManager`, `FileEditorManagerEx.updateFilePresentation`, `ColumnInfo` / `ComboBoxTableRenderer`; kotlinx-serialization-json tree API.
**Storage**: `~/.cc-agents-seats-for-air/profiles.json` (new per-profile field); catalog `registry-<hash>.json`; Air's own icon cache under `%LOCALAPPDATA%\JetBrains\IntelliJIdea2026.3\air\acp-agent-icons\<agentId>\<version>\`.
**Testing**: JUnit 5 in `shared`, JUnit 4 in the plugin, plus a runIde spike and the manual checklist in `docs/manual-test.md`.
**Platform**: Windows, macOS, Linux; light and dark themes.

## Research findings (2026-12-19)

- **Air icon cache.** `AcpRegistryIconCacheManager` (module `intellij.air.frontend.acp`) keys icons by `IconCacheKey(agentId, version, dark)`, in memory and on disk (`air/acp-agent-icons/<agentId>/<version>/icon.svg`), where version is `registryVersion ?: installedVersion`. Nothing invalidates an entry, and a new URL with the same version is not downloaded again. Today every account's entry has the plugin version and the same URL, so **only a new `version` per agent makes Air fetch a recolored icon**. Air writes `icon_dark.svg` by replacing `currentColor`; our SVG has a fixed fill, so one color serves both themes.
- **Picker.** Built from the catalog snapshot (`getListIcon(entry)`), refreshed when `air.acp.registry.path` changes (a `RegistryValueListener`), which the plugin already does on every content change (ADR-014).
- **Editor tab.** Air resolves the tab icon from the live catalog snapshot by the file's `agentId` (`resolveAgentThreadViewFileIcon`), and adds an activity dot (`withAgentThreadNeutralProcessingBadge`). Which code path paints the tab at runtime was not verified.
- **Account switch.** The chat keeps its Air agent, bridge process and session id; the bridge writes `pending`, then `account`, into `session-accounts.json` (ADR-007, ADR-021). So the catalog icon can never show a switched chat's account; the tab needs a plugin-side override.
- **Existing file polling.** The usage widget already stats `profiles.json`, `session-accounts.json` and `usage/*.json` every 500 ms (`UsageFilesStamp`) and resolves a chat's account with `ChatAccountResolver` (pending first, then account, then agent id).

## Technical Decisions

### Decision 1: A fixed six-color palette, stored by key

**What**: `MascotColor` enum in `shared` with a stable key, a hex value and a bundle key for its name, in this order (also the order for automatic assignment):

| Key | Hex | Name (en / pt-BR) |
|---|---|---|
| `orange` | `#D4704F` | Orange / Laranja |
| `blue` | `#2F80ED` | Blue / Azul |
| `green` | `#2B8C1A` | Green / Verde |
| `purple` | `#B852A8` | Purple / Roxo |
| `rose` | `#D63E6E` | Rose / Rosa |
| `gray` | `#8C8C8C` | Gray / Cinza |

Measured: contrast 3.14 to 4.40 against `#FFFFFF`, `#F7F8FA` (light) and `#1E1F22`, `#2B2D30` (dark); minimum CIEDE2000 distance between any two colors 8.6, under normal vision and under protanopia, deuteranopia and tritanopia (Machado 2009, severity 1.0).

**Why**: D1 asked for a palette; a narrow luminance band (relative luminance 0.18 to 0.28) is needed for 3:1 on both themes, and inside it only six hues stay apart under all three simulations. Storing the key, not the hex, lets the hex be tuned later without migrating files.
**Alternatives Considered**: Eight colors (the spec's "about 8"): the seventh and eighth drop the minimum distance below 8 (gray/rose under deuteranopia, blue/purple under protanopia). Okabe-Ito as-is: its yellow, sky blue and orange fail 3:1 on light backgrounds.
**Trade-offs**: Six instead of about eight colors (deviation from FR-002's "about 8", recorded here). `orange` moves from today's `#D97757` to `#D4704F`, a barely visible darkening, because `#D97757` has 2.94:1 on `#F7F8FA` (status bar, tool window background); existing accounts keep the "orange" key per D2.

### Decision 2: Per-agent catalog version and icon path carry the color

**What**: For an account whose color is `orange`, the catalog entry is unchanged (plugin version, `/cc-agents-seats/<version>/icon.svg`). For any other color, the entry's `version` becomes `<pluginVersion>+<key>` (semver build metadata) and its `icon` is `/cc-agents-seats/<version>/icon-<key>.svg`. The server serves `icon.svg` (orange) and `icon-<key>.svg` for every palette key, for any version segment, generated by replacing the SVG's single fill with the palette hex.
**Why**: Air caches by (agent id, version), so the version is the only lever that makes it fetch the new icon. Build metadata (`+`) does not change semver precedence, so a semver-aware Air should not treat it as a newer or older release. Keeping orange on the bare version means users who never pick a color see no catalog change at all.
**Alternatives Considered**: Color only in the URL (ignored by Air's cache). A new agent id per color (breaks every saved chat row, ADR-014). A query string (same cache problem).
**Trade-offs**: Each color change adds a small folder to Air's icon cache (Air never prunes it). **Verified (static analysis of Air's jars, 2026-12-19)**: Air strips everything from the first `+` before comparing versions, so the suffix never raises an update and is not rejected; its icon cache folder is named from the letters and digits of the version, so `0.1.42+blue` gets its own folder and download.

### Decision 3: The tab icon is recolored by a `FileIconPatcher`

**What**: New `ChatTabIconPatcher : FileIconPatcher` (EP `com.intellij.fileIconPatcher`). For an Air chat file of this plugin (identified only through `AirPromptInput.chatTabOf`, the one file allowed to name Air classes), it looks up the chat's current account color in an in-memory `AccountColorIndex` and returns a RecoloredIcon(baseIcon, target) (own Icon that renders the base icon and recolors its palette pixels with MascotRecolorFilter; IconUtil.filterIcon is scheduled for removal and IconLoader.filterIcon needs an @ApiStatus.Internal supplier). The filter replaces pixels whose RGB is any palette color or `#D97757` (within a small tolerance) by the target RGB, keeping alpha; other pixels, such as Air's activity dot, are untouched. For files that are not plugin chats, or when no account is known, it returns the base icon.
**Why**: The patcher runs on Air's own final icon, so Air's overlays keep working (FR-013) and it does not depend on which provider Air uses. It also covers the account switch, which the catalog icon can't. It is a public platform extension point, with no reflection beyond the existing read-only `chatTabOf`.
**Alternatives Considered**: A `FileIconProvider` ordered first (would drop Air's activity dot and fight Air's own provider). Relying only on the catalog icon (wrong after an account switch, and the update is delayed).
**Trade-offs**: **Verified (static)**: Air's tab icon comes from its own `FileIconProvider` (`AgentThreadViewFileIconProvider`, order first), so patchers apply on top. Not yet seen at runtime: the repaint through `updateFilePresentation` (manual step T030).

### Decision 4: One in-memory index, fed by the existing file stamps

**What**: New app-level service `AccountColorIndex` holding `profileId → MascotColor`, `agentId → profileId` (`ChatAccountResolver.agentProfiles`) and `sessionId → profileId` (from `session-accounts.json`, pending first). A project-level `ChatTabIconRefresher` polls `UsageFilesStamp`-style stamps of `profiles.json` and `session-accounts.json` every 500 ms on a pooled thread; on change it reloads the index and, on the EDT, calls `FileEditorManagerEx.updateFilePresentation(file)` for each open plugin chat file whose resolved color changed. It also runs once on startup and on `FILE_EDITOR_MANAGER` `fileOpened`, filling the session id of new-chat tabs with `AirPromptInput.withCatalogSessionId` off the EDT.
**Why**: The patcher runs on the EDT and must not read files. The bridge has no channel to the plugin, and the widget already proves the 500 ms stamp poll is cheap and timely (switch shown within about half a second, meeting D6).
**Alternatives Considered**: A `WatchService` on the data folder (new mechanism, unreliable on some filesystems; the repo deliberately uses stat polling). Having the patcher call `ChatAccountResolver` directly (file reads on the EDT).
**Trade-offs**: A second 500 ms poll per project; both are stat-only. The widget keeps its own poll; merging the two is out of scope.

### Decision 5: The color column follows the Terminal MCP pattern

**What**: `ColumnInfo<Row, MascotColor>` with a renderer and a combo editor showing the recolored mascot plus the color name; values in `savedColors` / `pendingColors` maps keyed by profile id, outside `Row` (rows are replaced by status checks). `isModified`, `reset` and `apply` treat it like Terminal MCP (ADR-023). A draft-added account shows the color it will get (first palette key not used by the saved and draft accounts), and `apply` always sends an explicit color for each added account after `add` returns its real id. A settings comment notes that Air's agent picker may update only after it is reopened.
**Why**: Same staging semantics, same tested pure-rule style (`AccountTableRules`).
**Alternatives Considered**: A color dialog behind a toolbar action (one more click, color not visible in the table).

### Decision 6: Persisted field, defaults and sync

**What**: `Profile.iconColor: MascotColor = ORANGE`, JSON field `"iconColor": "<key>"`. Missing or unknown values read as `orange` (D2). `ProfileStore.add` assigns the first key not used by any account (orange when all are used). New `ProfileStore.setIconColors(map)` like `setUseTerminalMcp`. `ProfileOperations.setIconColors` saves and then calls `syncAgents()` (unlike Terminal MCP), because the catalog depends on the color. `CatalogAccount` gains the color.
**Why**: Mirrors the existing field-per-feature pattern; no file version bump, since unknown fields are kept and old plugin versions ignore `iconColor`.

### Decision 7: Widget logo uses the same recolor filter

**What**: `ChatUsage.Shown` gains `color: MascotColor`; `UsageBarsComponent` paints `MascotIcons.of(color)` (base resource icon through `MascotRecolorFilter`, cached per color). The duplicated resource constant (`AgentAssets.kt:8`, `UsageBarsComponent.kt:137`) becomes one `MascotIcons.RESOURCE`.
**Why**: The widget already refreshes on `profiles.json` and `session-accounts.json` changes and already resolves pending accounts first, so it meets FR-008 without new triggers.

## Architecture Overview

**Before**: one orange SVG resource; the catalog gives every agent the same icon URL and the plugin version; the tab shows whatever Air resolves from the catalog; the widget paints the resource.

**After**: the palette key lives on each profile. The catalog composer gives each non-orange agent a color-tagged version and icon path, served recolored by the local server; Air downloads it once per (agent, version). Independently, the patcher recolors each plugin chat tab to its current account's color, driven by an index the refresher keeps in sync with `profiles.json` and `session-accounts.json`. The widget paints the account's color.

### Component Structure

**New Files/Modules:**
- `shared/.../shared/MascotColor.kt` – palette enum (key, hex, bundle key), `fromKey`, `firstUnused(used)`.
- `src/main/kotlin/.../icons/MascotIcons.kt` – resource path, `svgFor(color)` (bytes), `of(color)` (cached recolored `Icon`).
- `src/main/kotlin/.../icons/MascotRecolorFilter.kt` – `RGBImageFilter` mapping palette pixels to a target color.
- `src/main/kotlin/.../icons/AccountColorIndex.kt` – app service, pure lookup `colorOf(agentId, sessionId)`.
- `src/main/kotlin/.../icons/ChatTabIconPatcher.kt` – `FileIconPatcher`.
- `src/main/kotlin/.../icons/ChatTabIconRefresher.kt` – project service: stamp poll, index reload, `updateFilePresentation`.
- Tests: `shared/src/test/.../MascotColorTest.kt` (contrast and CVD distance), `src/test/.../icons/MascotRecolorFilterTest.kt`, `src/test/.../icons/AccountColorIndexTest.kt`, `src/test/.../icons/MascotIconsTest.kt`.

**Modified Files:**
- `shared/.../Profile.kt` – `iconColor` field, `toJson`/`fromJson`.
- `shared/.../ProfileStore.kt` – `add` assigns the color, `setIconColors`.
- `src/main/kotlin/.../profiles/ProfileOperations.kt`, `ProfileService.kt` – `setIconColors` (+ sync).
- `src/main/kotlin/.../catalog/CatalogDeps.kt` (`CatalogAccount` + color), `CatalogComposer.kt` (per-agent version and icon URL), `LocalCatalogServer.kt` (`icon-<key>.svg` route; publish one SVG per color), `AgentAssets.kt` (delegates to `MascotIcons`), `AgentCatalogEngine.kt` (publishes the color set).
- `src/main/kotlin/.../usage/ChatUsageResolver.kt`, `UsageBarsComponent.kt`, `UsageStatusBarWidget.kt` – color through to the logo.
- `src/main/kotlin/.../air/AirPromptInput.kt` – a cheap `isPluginChatTab(file)` / reuse of `chatTabOf` for the patcher (no new Air class names).
- `src/main/kotlin/.../settings/CcAgentsSeatsForAirConfigurable.kt`, `AccountTableRules.kt` – color column and pending logic.
- `src/main/resources/META-INF/plugin.xml` – `fileIconPatcher` and the project service registration.
- `src/main/resources/messages/CcAgentsSeatsForAirBundle.properties` and `_pt_BR` – column header, tooltip, six color names, picker-delay comment.
- `AGENTS.md` line 31 – extend the `chatTabOf` read-only exception to the tab icon patcher and refresher.
- `docs/manual-test.md`, `README.md`, `CHANGELOG.md`.

### Component Relationships

```
Settings column ──apply──> ProfileService.setIconColors ──> ProfileStore (profiles.json)
                                     └─ syncAgents ─> AgentCatalogEngine ─> CatalogComposer (version+key, icon-<key>.svg)
                                                                   └─> LocalCatalogServer (MascotIcons.svgFor)
Air ── reads registry ─> downloads icon per (agent, version) ─> picker + default tab icon

Bridge ──writes──> session-accounts.json ┐
ProfileStore ──writes──> profiles.json ──┼─> ChatTabIconRefresher (500 ms stamp) ─> AccountColorIndex
                                         │                                     └─> updateFilePresentation(chat tabs)
                                         │   ChatTabIconPatcher ─(EDT, memory only)─> AccountColorIndex + MascotRecolorFilter
                                         └─> UsageStatusBarWidget (existing 500 ms stamp) ─> ChatUsageResolver ─> MascotIcons.of(color)
```

### Data Flow

- **Color change (US-001/002)**: user picks a color → `pendingColors` → OK/Apply → `setIconColors` writes `profiles.json` → `syncAgents` recomposes the catalog (new version for that agent, new file name, registry key moved) → Air refreshes, sees a new version, downloads `icon-<key>.svg` → picker. In parallel, the refresher sees the `profiles.json` stamp change → index reload → open tabs of that account repainted; the widget refreshes on the same stamp.
- **Account switch (US-006, D6)**: Air's Account select → bridge writes `pending` to `session-accounts.json` → within 500 ms the refresher reloads the index (pending first) → `updateFilePresentation` → the patcher returns the new account's color. The widget already follows the same file.
- **New chat**: the tab has an agent id but maybe no session id yet → the index answers by agent id (the agent's own account) until the session id is known.

## Implementation Approach

### User Story Mapping

**US-001: Pick a color per account** — Files: `MascotColor.kt`, `Profile.kt`, `ProfileStore.kt`, `ProfileOperations.kt`, `ProfileService.kt`, Configurable, `AccountTableRules.kt`, bundles. Dependencies: none. Testing: `ProfileStoreTest` (default, unknown key, add assignment, setIconColors keeps other fields), `AccountTableRulesTest` (pending/saved/draft colors), manual checklist.

**US-002: Recognize the account in the picker** — Files: `CatalogDeps.kt`, `CatalogComposer.kt`, `LocalCatalogServer.kt`, `AgentAssets.kt`, `AgentCatalogEngine.kt`, `MascotIcons.kt`. Dependencies: US-001, spike result. Testing: `CatalogComposerTest` (orange keeps bare version and `icon.svg`; blue gets `+blue` and `icon-blue.svg`), `LocalCatalogServerTest` (each key served, any version, unknown key 404, every variant well-formed), runIde.

**US-003: Widget shows the account color** — Files: `ChatUsageResolver.kt`, `UsageBarsComponent.kt`, `UsageStatusBarWidget.kt`, `MascotIcons.kt`. Dependencies: US-001. Testing: `ChatUsageResolver` test for the color, manual.

**US-004: Visible on both themes and for color-blind users** — Files: `MascotColor.kt`. Testing: `MascotColorTest` computes WCAG contrast against the four reference backgrounds (≥ 3.0) and CIEDE2000 under Machado 2009 protan/deutan/tritan simulation (≥ 8.0 for every pair).

**US-005: Upgrade keeps everything** — Files: `Profile.kt`, `ProfileStore.kt`, `CatalogComposer.kt`. Testing: a 0.1.42 `profiles.json` loads with every account orange, and the catalog for all-orange accounts is byte-identical to today's (same file name, so Air sees no change).

**US-006: Tab shows the chat's account, immediately on switch** — Files: `MascotRecolorFilter.kt`, `AccountColorIndex.kt`, `ChatTabIconPatcher.kt`, `ChatTabIconRefresher.kt`, `AirPromptInput.kt`, `plugin.xml`. Dependencies: US-001, spike result. Testing: `MascotRecolorFilterTest` (palette pixels mapped with alpha kept, a non-palette pixel untouched), `AccountColorIndexTest` (pending beats account beats agent id; unknown profile → none), runIde for the switch.

## Integration Points

- **Air catalog** via `air.acp.registry.path` (unchanged mechanism, ADR-014); new per-agent `version` suffix and icon path.
- **Air chat files** via `AirPromptInput.chatTabOf` only (read-only public members, existing exception, AGENTS.md line 31 extended).
- **Platform**: `com.intellij.fileIconPatcher` EP, `FileEditorManagerEx.updateFilePresentation`, `IconUtil.filterIcon`.
- **Bridge**: none; it keeps writing `session-accounts.json`. `Profile.fromJson` ignores nothing new it needs; the bridge simply carries the field through `ProfileStore`.

## Technical Constraints

- No Air internals beyond `AirPromptInput.kt`; no reflection, `setAccessible` or `@ApiStatus.Internal` APIs (AGENTS.md, `ArchitectureRulesTest`, plugin verifier).
- No file IO or process calls on the EDT; the patcher reads memory only.
- Settings edits staged until OK/Apply (ADR-023).
- JSON only through the kotlinx tree API; strings in both bundles (`BundleParityTest`, `BundleKeysInCodeTest`).
- Catalog content for all-orange accounts must stay byte-identical, or every user gets a catalog change on upgrade.

## Risks & Mitigations

| Risk | Impact | Mitigation |
|---|---|---|
| Air treats `0.1.42+blue` as an update (dot on the picker icon, Update/Install asked) or rejects the version | Picker color needs a click per account, or the agent breaks | Checked statically on 2026-12-19 (see plan.md Phase 1 Notes); Phase 1 runIde spike before any other work. If Air shows an update dot but works, the owner decides whether that is acceptable; if it breaks, fall back to the picker keeping the agent's catalog color only at the next plugin version, and tell the owner. |
| Air's tab does not go through `FileIconPatcher` | D6 and FR-013 not met with public APIs | Checked statically on 2026-12-19 (see plan.md Phase 1 Notes); Spike checks it first. If not, stop and bring the owner the options (catalog-only tab color without switch support, or a new exception to the Air-internals rule). |
| `updateFilePresentation` is internal or does not repaint Air tabs | Switch shown only on the next tab repaint | Spike checks it; the plugin verifier run in Phase 1 flags internal API use. Alternative: `FileEditorManagerListener`-free repaint via `FileStatusManager.fileStatusChanged(file)`. |
| Recolor filter also hits Air's badge or anti-aliased edges look off | Wrong pixels on the tab | Filter matches only palette RGB within a small tolerance and keeps alpha; checked at 100 % and 200 % scale in the spike. |
| Air's icon cache grows by one folder per color change | Disk use (a few hundred bytes each) | Accepted; Air never prunes it for any agent. |

## Open Questions

None blocking. The two unverified Air behaviors (version suffix handling and the tab icon path) are settled by the Phase 1 spike; if either fails, the work stops and the owner chooses among the options listed under Risks.

## Next Steps

1. Review this architecture.
2. Run `/codeadvisor-dev:plan` (Phase 1 is the runIde spike).
