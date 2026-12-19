# AGENTS.md

## Project

CC Agents Seats for Air is an IntelliJ Platform plugin plus a standalone ACP bridge. It lets the JetBrains Air chat drive the official Claude Code CLI, with one agent per account and a separate config directory for each.

Modules:

- `root`: the IDE plugin.
- `shared`: pure Kotlin, used by both the plugin and the bridge.
- `bridge`: standalone JVM process, built as the fat jar `cc-agents-seats-for-air-bridge.jar`.

Specs: [specs/archived/claude-chat-multi-account/](specs/archived/claude-chat-multi-account/)

## Release status

The plugin is published on the JetBrains Marketplace: https://plugins.jetbrains.com/plugin/37394-cc-agents-seats-for-air/. Docs must not describe it as unpublished, in early development or "planned for the Marketplace", and the README must offer the Marketplace as the first way to install it (installing from disk is only for trying a local build). Historical records, such as archived specs, ADRs and past CHANGELOG entries, say what was true when they were written: do not rewrite them.

## Conventions

- Kotlin.
- Code comments in English.
- Everything under `specs/` (specs, plans, architecture notes, contracts, code review reports) is written in English, whatever the language of the conversation. Portuguese appears there only as the literal pt-BR text of a UI string.
- Every user-visible string lives in a bundle, and every key must exist in both languages:
  - plugin: `src/main/resources/messages/CcAgentsSeatsForAirBundle.properties` and `CcAgentsSeatsForAirBundle_pt_BR.properties`;
  - bridge: `bridge/src/main/resources/i18n/bridge.properties` and `bridge_pt_BR.properties`.
- JSON only through the `kotlinx-serialization-json` tree API (`JsonElement`, `buildJsonObject`, `Json.parseToJsonElement`). Never use `@Serializable`.
- Package root: `br.com.ksfreitas.ccagentsseatsforair`.
- No IntelliJ `@ApiStatus.Internal` APIs.
- Air's agent registration, Agents page cards, agent icons and agent settings live in internal modules (visibility="internal", namespace "jetbrains"). Do not depend on them, use reflection on them or declare the "jetbrains" namespace; agents are registered only through the local catalog (`catalog/`, see below); the plugin only removes its own old entries from ~/.jetbrains/acp.json. The only link with Air is its Registry keys `air.acp.registry.path` and `air.acp.registry.url`, which only `catalog/AirRegistryKey.kt` may touch; the local catalog server listens on 127.0.0.1 only. No `sun.misc.Unsafe` and no `setAccessible` on platform or Air classes; ArchitectureRulesTest enforces it.
- The one exception to the rule above: `air/AirPromptInput.kt` fills Air's chat input with Claude Code's prompt suggestion by reflection on Air classes, behind a Settings option that is off by default. It uses only public members, never `setAccessible`, and fails silently (one warning in the log) when Air changes. The owner decided this on 2026-12-16 and accepted the risk of it breaking (ADR-017). No other file may name `com.intellij.air.` classes; ArchitectureRulesTest enforces it. It also reads, read-only and through public members only, the session id and the agent id of the selected Air chat tab (`chatTabOf`) so the usage widget can follow the displayed chat; this has no Settings option, and fails silently (one warning in the log) when Air changes. The owner decided this on 2026-12-18. The same `chatTabOf` read, and `withCatalogSessionId` on a pooled thread, also serve the chat tab icon: `icons/ChatTabIconPatcher.kt` and `icons/ChatTabIconRefresher.kt` use them so each plugin chat tab shows the mascot color of the account its chat runs on, with no Settings option and no other Air class named there. The owner asked for the tab color on 2026-12-19. When the tab has no session id (a chat born in the new-chat screen), `withCatalogSessionId` also reads that id, read-only and through public members only, from Air's session catalog (`SessionDiscoveryState`) by the tab's local session identity, on a pooled thread, with no Settings option and one warning in the log when it fails. The owner delegated this decision to the assistant on 2026-12-19 (ADR-021). `fill` uses the same catalog lookup, on a pooled thread, when the tab of the suggestion's chat has no session id yet (issue #2, 2026-12-19).
- Process calls never run on the EDT.
- Bridge stdout carries only ACP messages. Logs go to `~/.cc-agents-seats-for-air/logs` and stderr.
- Project-level Claude settings (`<cwd>/.claude/settings.json` and `settings.local.json`) are untrusted: never take `bypassPermissions` or `auto` from them, and never follow symbolic links when reading them (see `ClaudeSettingsDefaults.kt` and ADR-017).
- The plugin writes exactly one entry in `~/.claude/settings.json`, `env.CLAUDE_CODE_ENTRYPOINT` (see ADR-019), through `IdeEntrypointSetting`; it never changes another key and never renames that file.

## Hard rules (terms of use)

- Never read, copy, log or transmit Claude credentials or tokens (`.credentials.json`, Keychain entries, OAuth tokens).
- Only run the user-installed, unmodified `claude` binary.
- Never use the Claude Agent SDK or `claude-agent-acp`.
- Sign in only through `claude auth login`.
- The public name is "CC Agents Seats for Air", chosen by the owner on 2026-12-15, replacing the 2026-12-13 name "Air Claude Accounts".
- Icons must not use Anthropic's or JetBrains' logos. Agent display names generated in the local catalog (for example "Claude Code · Personal") only describe what runs, which the Claude Code terms allow in plain text.

## Build and test

```powershell
$env:JAVA_HOME = "C:\Program Files\JetBrains\IntelliJ IDEA 2026.2\jbr"
.\gradlew.bat build -PplatformLocalPath="C:\Program Files\JetBrains\IntelliJ IDEA 2026.2"
.\gradlew.bat test -PplatformLocalPath="..."
.\gradlew.bat runIde -PplatformLocalPath="..."
```

In the last two commands, `...` stands for the same IDE path used in `build`.

- Without `platformLocalPath` (or the environment variable `CC_AGENTS_SEATS_FOR_AIR_IDE_PATH`), Gradle downloads the IntelliJ IDEA platform set by `platformVersion`.
- JDK 27 is required to build: the Gradle toolchain is 27, while the bytecode targets stay 25 (root module) and 21 (`bridge` and `shared`). The JBR bundled with the IDE works only when it is version 27.
- Every plugin zip handed to the user gets a new version: run `.\gradlew.bat bumpBuild` in its own call first (it raises the patch number of `pluginVersion` in `gradle.properties`), then build.
- A build for the Marketplace uses `-Prelease`, without `platformLocalPath` and without `CC_AGENTS_SEATS_FOR_AIR_IDE_PATH`, so it compiles against `platformVersion`; Gradle refuses a release build that uses a local IDE.

## Tests

- `shared` and `bridge`: JUnit 5.
- Plugin: JUnit 4, with `BasePlatformTestCase` or plain JUnit 4 tests.
