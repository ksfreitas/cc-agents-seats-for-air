# Chore: Rename the project to "CC Agents Seats for Air"

## Chore Description

Rename the whole project from "Air Claude Accounts" to **"CC Agents Seats for Air"**, as chosen by the owner on 2026-12-15. "Everything" means the display name, the plugin id, the Kotlin package, class and file names, bundle names, the Gradle project and artifact names, the data folder on disk, internal ids (notification group, widget, action, MCP server, settings key) and the live documentation.

Naming scheme (the single source of truth for every replacement):

| Role | Old | New |
|---|---|---|
| Display name (`pluginName`, plugin.xml `<name>`, UI text, docs) | `Air Claude Accounts` | `CC Agents Seats for Air` |
| Kebab name (`rootProject.name`, zip, bridge jar, MCP server, data folder) | `air-claude-accounts` | `cc-agents-seats-for-air` |
| Plugin id and package root (`pluginGroup`) | `br.com.ksfreitas.airclaudeaccounts` | `br.com.ksfreitas.ccagentsseatsforair` |
| Class and file prefix | `AirClaudeAccounts` | `CcAgentsSeatsForAir` |
| Env var prefix | `AIR_CLAUDE_ACCOUNTS` | `CC_AGENTS_SEATS_FOR_AIR` |
| Data folder | `~/.air-claude-accounts` | `~/.cc-agents-seats-for-air` |

Decisions already made for the open points:

- **Data folder migration.** The first start with the new plugin moves the data folder. The existing code (`AirClaudeAccountsPaths.resolveHome`) already moves `~/.agentseats` to the current folder when the current one does not exist. It becomes a chain: `~/.cc-agents-seats-for-air` is created from `~/.air-claude-accounts` if that exists, else from `~/.agentseats`. If a file in the old folder is open (Windows), the old folder keeps being used and the move is retried at the next start, exactly as today.
- **Strings that stay.** Agent names in `acp.json` ("Claude Code · Personal"), the action text "Manage Claude Accounts" / "Gerenciar contas do Claude", the status bar text "Claude 5h X% · week Y%" and every `Claude*` icon class or file (`ClaudeIconPatch`, `ClaudeIconMap`, `ClaudeIconAppListener`, `ClaudeCli`, `ClaudeLocator`). They describe what runs (the official `claude` binary), not the product name, which AGENTS.md allows in plain text. Only the settings path and the product name change.
- **History is not rewritten.** Old CHANGELOG entries, `specs/**` and the "Upgrading from Agent Seats" section keep the old names. New text is added next to them.
- **Environment variable.** `AIR_CLAUDE_ACCOUNTS_IDE_PATH` becomes `CC_AGENTS_SEATS_FOR_AIR_IDE_PATH` with no fallback (build-time only). The owner must update the Windows user variable if it is set.
- **Settings key.** The `PropertiesComponent` key `air-claude-accounts.claudeIcon` becomes `cc-agents-seats-for-air.claudeIcon`. The saved icon toggle resets to its default once. Accepted, because the plugin is not published.

## Relevant Files

Counts come from the read-only inventory of 2026-12-15 (matching lines per file, build/, .gradle/, .git/, .idea/ excluded).

- `gradle.properties`: `pluginGroup` (:1), `pluginName` (:2). Source of the plugin id, the sandbox folder and the `updatePlugins.xml` id.
- `settings.gradle.kts`: `rootProject.name` (:8). Drives the zip and plugin jar names.
- `build.gradle.kts`: `AIR_CLAUDE_ACCOUNTS_IDE_PATH` (:39, :41).
- `bridge/build.gradle.kts`: `archiveFileName` (:39) and `Main-Class` (:41).
- `src/main/resources/META-INF/plugin.xml`: `<id>`, `<name>`, description, change-notes, class names, action id, configurable id, notification group id (:25), widget id (:27).
- `src/main/resources/messages/AirClaudeAccountsBundle.properties` and `_pt_BR.properties`: file names, display name (10 lines each), action keys `action.br.com.ksfreitas.airclaudeaccounts.ManageAccounts.*` (:25-26), `notification.group.name`.
- `bridge/src/main/resources/i18n/bridge.properties` and `bridge_pt_BR.properties`: the settings path text "Settings > AI > Air > Air Claude Accounts".
- 87 Kotlin files: all `package` and `import` lines start with `br.com.ksfreitas.airclaudeaccounts`; 6 source directories carry that package path (`src|bridge|shared` x `main|test`).
- Files with the class prefix in their name (9): `AirClaudeAccountsPaths.kt`, `AirClaudeAccountsPathsTest.kt`, `AirClaudeAccountsBundle.kt`, `AirClaudeAccountsEnvironment.kt`, `AirClaudeAccountsNotifier.kt`, `AirClaudeAccountsConfigurable.kt`, `AirClaudeAccountsStartup.kt`, and the two bundle `.properties` files.
- Literals that need a targeted look, not only the global replace:
  - `shared/.../AirClaudeAccountsPaths.kt`: `HOME_DIR_NAME` (:54), `LEGACY_HOME_DIR_NAME` (:57), `resolveHome` (:65-77). Needs the two-level legacy chain.
  - `shared/.../AirClaudeAccountsPathsTest.kt` (:19, :26, :33, :40, :55, :61, :66) and `AuthStatusTest.kt` (:91, :94).
  - `bridge/.../BridgeVersion.kt` (:5 `NAME`, :6 `TITLE`), `McpPermissionServer.kt` (:247 `SERVER_NAME`, :283 skip rule), `ClaudeCommand.kt` (:23 `mcp__air-claude-accounts__approve`), `Main.kt` and `SessionManager.kt` thread names.
  - `bridge/.../acp/AcpAgent.kt` (:37) and `Main.kt` (:17): call `resolveHome` through the no-argument constructor.
  - `src/main/.../AirClaudeAccountsEnvironment.kt`: `PLUGIN_ID` (:24), bridge jar lookup (:38).
  - `src/main/.../notifications/AirClaudeAccountsNotifier.kt` (:13 `GROUP_ID = "Air Claude Accounts"`, must match plugin.xml:25).
  - `src/main/.../usage/UsageStatusBarWidget.kt` (:99 `WIDGET_ID = "AirClaudeAccountsUsage"`, must match plugin.xml:27).
  - `src/main/.../icons/ClaudeIconSetting.kt` (:7 settings key).
  - `src/main/.../settings/AirClaudeAccountsConfigurable.kt` (70 lines) and `LoginDialog.kt` (20).
  - `src/main/.../acp/AcpJsonSync.kt`: writes the jar path into `~/.jetbrains/acp.json` args; must regenerate with the new jar name.
  - Tests that assert names: `AcpAgentInitTest:59`, `McpPermissionServerTest:136,313,336`, `SessionManagerTest:843`, `AcpJsonSyncTest:31`, `BundleKeysInCodeTest` (reads `plugin.xml`), `BundleParityTest`.
- Live documentation to update: `README.md` (29 lines with the display name, 11 with the kebab name), `AGENTS.md` (:5, :20, :23, :35, :49), `docs/manual-test.md` (11 + 12 lines, plus the checklist at :240-241), `CHANGELOG.md` (new entry only).
- Left untouched on purpose: `specs/**` (except this file), old CHANGELOG entries, `.intellijPlatform/`, `build/`, and the repository folder name and git remote.

### New Files

- `CHANGELOG.md` entry for the new version (no new file).
- `README.md` section "Upgrading from Air Claude Accounts" (no new file).
- A new test case in `AirClaudeAccountsPathsTest.kt` (becomes `CcAgentsSeatsForAirPathsTest.kt`) for the `.air-claude-accounts` migration and for the two-level chain.

## Step by Step Tasks

The orchestrator designs and verifies; Haiku agents do the edits (global rule). Announce the agents before each launch.

### 1. Prepare

- Close the IDE sandbox and stop Gradle: `.\gradlew.bat --stop`.
- Check `git status`: the project files are untracked, so moves use `Move-Item`, not `git mv`.
- Record the baseline: `.\gradlew.bat build` and `test` green before touching anything (see Validation Commands for the commands).
- Commit or back up the working tree first, because the rename touches about 100 files.

### 2. Move directories and files (1 agent, sequential, before any edit)

One Haiku agent, because moves and edits in the same tree conflict:

- Rename the six package directories `...\br\com\ksfreitas\airclaudeaccounts` to `...\br\com\ksfreitas\ccagentsseatsforair` under `src\main\kotlin`, `src\test\kotlin`, `bridge\src\main\kotlin`, `bridge\src\test\kotlin`, `shared\src\main\kotlin`, `shared\src\test\kotlin`.
- Rename the nine files from the `AirClaudeAccounts*` prefix to `CcAgentsSeatsForAir*` (listed in Relevant Files), including the two `AirClaudeAccountsBundle*.properties` files.
- Do not touch `.intellijPlatform`, `build`, `.gradle`.

### 3. Global text replacement (4 agents in parallel, one per area, same ordered rules)

Apply these replacements, case-sensitive, in this order, to the files of the area only:

1. `br.com.ksfreitas.airclaudeaccounts` → `br.com.ksfreitas.ccagentsseatsforair`
2. `AirClaudeAccounts` → `CcAgentsSeatsForAir` (this also turns `AirClaudeAccountsUsage` into `CcAgentsSeatsForAirUsage`)
3. `AIR_CLAUDE_ACCOUNTS` → `CC_AGENTS_SEATS_FOR_AIR`
4. `Air Claude Accounts` → `CC Agents Seats for Air`
5. `air-claude-accounts` → `cc-agents-seats-for-air`

Areas (no file in two areas):

- Agent A, `shared/`: sources and tests. Plus the targeted work in step 4.
- Agent B, `bridge/`: sources, tests, `bridge/build.gradle.kts`, `bridge/src/main/resources/i18n/*`.
- Agent C, `src/`: plugin sources, tests, `plugin.xml`, `messages/*.properties`.
- Agent D, root and docs: `gradle.properties`, `settings.gradle.kts`, `build.gradle.kts`, `README.md`, `AGENTS.md`, `docs/manual-test.md`.

Rules for every agent:

- Code comments stay in English. Strings in Portuguese keep their language.
- Do not rename `Claude*` classes, the action text "Manage Claude Accounts" / "Gerenciar contas do Claude", the status bar text, or "Claude Code · <profile>" agent names.
- In `README.md`, `AGENTS.md` and `docs/manual-test.md`, replace the current-state references only. The "Upgrading from Agent Seats" section and any sentence about the old `~/.agentseats` folder keep the old names.
- Do not edit `CHANGELOG.md` and `specs/**` in this step.
- Report each file changed and every match of the old names that was left on purpose.

### 4. Targeted changes (same agents as step 3)

- Agent A, `shared/.../CcAgentsSeatsForAirPaths.kt`: set `HOME_DIR_NAME = ".cc-agents-seats-for-air"`. Replace `LEGACY_HOME_DIR_NAME` by an ordered list `LEGACY_HOME_DIR_NAMES = listOf(".air-claude-accounts", ".agentseats")`. In `resolveHome`: if the current folder does not exist, pick the first legacy folder that exists, `Files.move` it to the current one, and on `IOException` return that legacy folder (retry at the next start). The older `.agentseats` path is used only when `.air-claude-accounts` does not exist. Update the comments. Add tests: move from `.air-claude-accounts`, move from `.agentseats`, both exist (prefers `.air-claude-accounts`, leaves `.agentseats` alone), current exists (no move), and the open-file fallback case, in the style of the existing tests.
- Agent B: the MCP server name and the tool name become `cc-agents-seats-for-air` and `mcp__cc-agents-seats-for-air__approve`. The skip rule in `McpPermissionServer.kt:283` must use the new name; keep skipping the old name `air-claude-accounts` too, so a user MCP config copied from an older setup is not duplicated. The bridge jar is `cc-agents-seats-for-air-bridge.jar`. Update the matching test fixtures.
- Agent C: `plugin.xml` `<name>`, `<id>` and the three descriptions; `<change-notes>` gets the new version entry (renamed project, new id, new data folder); notification group id and `GROUP_ID` must match; widget id and `WIDGET_ID` must match; the bundle key `action.br.com.ksfreitas.ccagentsseatsforair.ManageAccounts.*` must match the `<action id>` in `plugin.xml`. Check `AcpJsonSync` still rewrites the jar path in `acp.json` from the new location.
- Agent D: add the README section "Upgrading from Air Claude Accounts" (EN and PT-BR), listing: different plugin id, uninstall the old plugin first, the data folder move from `~/.air-claude-accounts` (never read, only moved, same open-file rule as the Agent Seats upgrade), the saved icon toggle resets once, settings now under **Settings > AI > Air > CC Agents Seats for Air**. Update `AGENTS.md`: package root, the "public name" rule (chosen by the owner on 2026-12-15, replacing the 2026-12-13 name; still to confirm before any public release: "CC" and "Claude Code" with Anthropic, "for Air" with the JetBrains Marketplace rules), and the env var name. Update the `docs/manual-test.md` checklist at :240-241 and add one upgrade case (old plugin to new, data folder moved).

### 5. Changelog (1 agent, after steps 3 and 4)

`CHANGELOG.md`: add a new version entry at the top describing the rename, the new id, the data folder migration and the one-time reset of the icon toggle. Old entries stay unchanged.

### 6. Version (orchestrator, in its own Gradle call)

Per AGENTS.md, run `.\gradlew.bat bumpBuild` once, in its own call, before the build that produces the zip. `plugin.xml` change-notes must show the same version as `pluginVersion`.

### 7. Verification (orchestrator only)

Run the commands in Validation Commands, review the full diff, and check each agent's report against the diff (a report can omit a file).

### Implementation status (2026-12-15)

- [x] 1 Prepare: backup in `%TEMP%\acc-backup-2026-12-15`, baseline build green.
- [x] 2 Moves: 6 package directories and 9 files renamed. The first worker (`implement-coder`) has no shell and could not move anything; a `general-purpose` Haiku worker did it.
- [x] 3 Global replacement (agents A to D) and 4 targeted changes (resolveHome chain with 3 new tests, MCP skip rule for both names, plugin.xml 0.1.13 change-notes, README/AGENTS/manual-test).
- [x] 5 Changelog: entry `[0.1.13] - 2026-12-15`, placed under `[Unreleased]`.
- [x] 6 `bumpBuild`: 0.1.12 to 0.1.13.
- [x] 7 Verification: old-name scan returns only the allowed hits; no old directory or file names; `build` green; 413 tests, 0 failures, 2 skipped; `buildPlugin` produces `cc-agents-seats-for-air-0.1.13.zip` and `updatePlugins.xml` with the new id; bridge jar `cc-agents-seats-for-air-bridge.jar`. A normalized comparison against the backup shows only the intended files differ.
- `verifyPlugin` fails with `INTERNAL_API_USAGES`: `PluginManagerCore.getPlugin` in `CcAgentsSeatsForAirEnvironment.bridgeJar()`. It is also in the pre-rename code, so it is not caused by the rename. It conflicts with the AGENTS.md rule "No `@ApiStatus.Internal` APIs" and needs its own fix before any Marketplace release.
- Open for the owner: `docs/manual-test.md` case A9 still says "Install Air Claude Accounts" (kept as the Agent Seats-era case; A12 covers the second hop). The manual check in the IDE (acp.json jar path, data folder move, settings page) is not done.

## Validation Commands

Run from the repository root in PowerShell. `JAVA_HOME` and the IDE path are the ones in AGENTS.md.

```powershell
$env:JAVA_HOME = "C:\Program Files\JetBrains\IntelliJ IDEA 2026.2\jbr"
$ide = "C:\Program Files\JetBrains\IntelliJ IDEA 2026.2"

# 1. Nothing left of the old identity in live code and docs (expect only the allowed hits listed in Notes)
Get-ChildItem -Recurse -File -Include *.kt,*.kts,*.xml,*.properties,*.md,*.gradle -Path src,bridge,shared,docs,README.md,AGENTS.md,gradle.properties,settings.gradle.kts,build.gradle.kts |
  Where-Object { $_.FullName -notmatch '\\(build|\.gradle|\.intellijPlatform)\\' } |
  Select-String -Pattern 'airclaudeaccounts|AirClaudeAccounts|air-claude-accounts|Air Claude Accounts|AIR_CLAUDE_ACCOUNTS'

# 2. No leftover directory or file name with the old identity
Get-ChildItem -Recurse -Force -Path src,bridge,shared |
  Where-Object { $_.FullName -notmatch '\\build\\' -and $_.Name -match '(?i)airclaudeaccounts|air-claude-accounts' }

# 3. Full build and tests (shared, bridge and plugin modules)
.\gradlew.bat --stop
.\gradlew.bat build -PplatformLocalPath=$ide
.\gradlew.bat test -PplatformLocalPath=$ide

# 4. Artifact names
Get-ChildItem build\distributions
Get-ChildItem bridge\build\libs

# 5. Plugin Verifier on the renamed plugin
.\gradlew.bat verifyPlugin -PplatformLocalPath=$ide
```

Expected results:

- Command 1 returns only the allowed hits: the legacy folder name `.air-claude-accounts` and the old MCP server name in the migration code and its tests, the old-plugin lines in the README "Upgrading" sections, the `AGENTS.md` history sentence, and the manual test case for the upgrade. Anything else is a miss.
- Command 2 returns nothing.
- Build and tests pass, including `BundleKeysInCodeTest` and `BundleParityTest` (they catch a wrong bundle name, an action key that no longer matches `plugin.xml`, and EN/PT drift).
- `build\distributions` has `cc-agents-seats-for-air-<version>.zip` and `updatePlugins.xml` with `id="br.com.ksfreitas.ccagentsseatsforair"`; the bridge jar is `cc-agents-seats-for-air-bridge.jar`.
- `verifyPlugin` reports no new problems compared with the baseline taken in step 1.

Manual check after the build (owner, in the IDE, listed in `docs/manual-test.md`): install the zip over a machine that has the old plugin, confirm the data folder moved, the agents are listed in the Air chat with the new bridge jar path in `~/.jetbrains/acp.json`, the settings page is at **Settings > AI > Air > CC Agents Seats for Air**, and **Tools > Manage Claude Accounts** still opens it.

## Notes

- **Active sessions use the data folder.** This machine runs Claude Code with its config directory inside `~/.air-claude-accounts/profiles/<profile>/claude`. The move at the first start of the new plugin cannot complete while any file there is open on Windows. The existing fallback keeps using the old folder and retries at the next start, so the plugin does not break, but the rename can look "not applied" until all Claude sessions of those profiles are closed. Test the migration with the IDE and the Claude sessions closed.
- **Different plugin id.** The new plugin does not replace the old one. Both would load side by side and both would register agents and a status bar widget. The old one must be uninstalled first, as in the Agent Seats upgrade. The README section covers it.
- **`acp.json`.** The agent entries keep their names. Their `args` hold the bridge jar path, so they must be rewritten with the new jar path on the first start. This is the one behavior to prove in the manual test, not only in unit tests.
- **Trademark and marketplace, still open.** The owner chose a name with "CC" (read as Claude Code) and "for Air" against the earlier recommendation of a neutral name and id (for example `br.com.ksfreitas.agentseats`). The plan follows the owner's choice. Before any public release, confirm "CC" and "Claude Code" in text with Anthropic, and "for Air" with the JetBrains rules. The id is permanent after the first Marketplace upload and now contains "cc" and "air"; if either confirmation fails, the id should be changed **before** the first upload, with the same table and steps as this plan.
- **Wording.** The display name is written exactly as the owner typed it, "CC Agents Seats for Air" (plural "Agents"). A later edit to "Agent Seats" would reuse the same table with `ccagentseatsforair` and `cc-agent-seats-for-air`.
- **Internal Air APIs.** This chore does not change the rule in AGENTS.md about the experimental icon patch and `com.intellij.air.settings`; both still block a Marketplace release.
- **Repository folder and remote.** The repository is still in a folder named `air-claude-accounts`. Renaming the folder and the remote is outside the plan; `docs/manual-test.md` and `README.md` paths that point to that folder are updated only when they describe the plugin and not the repository location.
- **Generated folders.** `.intellijPlatform\sandbox\air-claude-accounts` and its jars are generated and ignored by git. `prepareSandbox` creates the new `cc-agents-seats-for-air` sandbox. Delete the old sandbox folder only if a stale copy of the old plugin shows up in the sandbox IDE.
- **Stale specs.** `specs/claude-chat-multi-account/` still describes `~/.agentseats` and `agentseats-bridge.jar`. It is history; the plan leaves it as is.
