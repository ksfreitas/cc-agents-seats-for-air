# AGENTS.md

## Project

CC Agents Seats for Air is an IntelliJ Platform plugin plus a standalone ACP bridge. It lets the JetBrains Air chat drive the official Claude Code CLI, with one agent per account and a separate config directory for each.

Modules:

- `root`: the IDE plugin.
- `shared`: pure Kotlin, used by both the plugin and the bridge.
- `bridge`: standalone JVM process, built as the fat jar `cc-agents-seats-for-air-bridge.jar`.

Specs: [specs/claude-chat-multi-account/](specs/claude-chat-multi-account/)

## Conventions

- Kotlin.
- Code comments in English.
- Every user-visible string lives in a bundle, and every key must exist in both languages:
  - plugin: `src/main/resources/messages/CcAgentsSeatsForAirBundle.properties` and `CcAgentsSeatsForAirBundle_pt_BR.properties`;
  - bridge: `bridge/src/main/resources/i18n/bridge.properties` and `bridge_pt_BR.properties`.
- JSON only through the `kotlinx-serialization-json` tree API (`JsonElement`, `buildJsonObject`, `Json.parseToJsonElement`). Never use `@Serializable`.
- Package root: `br.com.ksfreitas.ccagentsseatsforair`.
- No IntelliJ `@ApiStatus.Internal` APIs.
- Air's agent registration, Agents page cards, agent icons and agent settings live in internal modules (visibility="internal", namespace "jetbrains"). Do not depend on them, use reflection on them or declare the "jetbrains" namespace; agents are registered only through ~/.jetbrains/acp.json. Single exception, chosen by the owner on 2026-12-13: the experimental Claude icon (`icons/ClaudeIconPatch.kt`), which replaces Air's private icon map through reflection at startup. It is on by default since 0.1.6 (owner decision, 2026-12-13), with a setting to turn it off. It must fail silently to the generic icon, and be removed before any JetBrains Marketplace release.
- Process calls never run on the EDT.
- Bridge stdout carries only ACP messages. Logs go to `~/.cc-agents-seats-for-air/logs` and stderr.

## Hard rules (terms of use)

- Never read, copy, log or transmit Claude credentials or tokens (`.credentials.json`, Keychain entries, OAuth tokens).
- Only run the user-installed, unmodified `claude` binary.
- Never use the Claude Agent SDK or `claude-agent-acp`.
- Sign in only through `claude auth login`.
- The public name is "CC Agents Seats for Air", chosen by the owner on 2026-12-15, replacing the 2026-12-13 name "Air Claude Accounts". Before any public release, confirm the use of "CC" and "Claude Code" with Anthropic (trademark) and the use of "for Air" with the JetBrains Marketplace rules.
- Icons must not use Anthropic's or JetBrains' logos. Agent display names generated in the user's acp.json (for example "Claude Code · Personal") only describe what runs, which the Claude Code terms allow in plain text.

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

## Tests

- `shared` and `bridge`: JUnit 5.
- Plugin: JUnit 4, with `BasePlatformTestCase` or plain JUnit 4 tests.
