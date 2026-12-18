# Tasks: Claude Code in the Air chat with multiple accounts (Agent Seats)

**Branch**: `claude-chat-multi-account` **Specs**: [spec.md](spec.md) **Architecture**: [architecture.md](architecture.md) **Contracts**: [contracts.md](contracts.md) **Status**: ⏰ Code complete; the manual checks T021, T037 and T045 are still pending

Conventions for every task: Kotlin, comments in English, no interface text outside the bundles (`messages/AgentSeatsBundle*.properties` in the plugin, `i18n/bridge*.properties` in the bridge), JSON only with the tree API of `kotlinx-serialization-json` (contracts.md). Base package `br.com.ksfreitas.agentseats`. Tests of `shared` and `bridge` in JUnit 5; plugin tests in JUnit 4 with `BasePlatformTestCase`. The tests come before the implementation they verify and must fail first; they cover criteria SC-003 to SC-006 and the pure logic described in architecture.md.

## Phase 1: Setup ✅ (~2h)

- [x] T001 Create the Gradle 9.x wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.properties`, `gradle/wrapper/gradle-wrapper.jar`), `.gitignore` (build/, .gradle/, .idea/, *.iml, out/, .intellijPlatform/) and `.gitattributes` (`gradlew` with LF, `*.bat` with CRLF).
- [x] T002 Create `settings.gradle.kts` (root project `agent-seats`, `include("shared", "bridge")`, plugin repository with `gradlePluginPortal()` and `mavenCentral()`) and `gradle.properties` (`pluginGroup`, `pluginName = Agent Seats`, `pluginVersion = 0.1.0`, `platformVersion = 2026.2.5`, `sinceBuild = 262`, `kotlin.stdlib.default.dependency = false`, `org.gradle.configuration-cache = true`).
- [x] T003 Create `shared/build.gradle.kts` and `bridge/build.gradle.kts`: Kotlin JVM, `jvmToolchain(25)`, `jvmTarget` 21; `shared` with `kotlinx-serialization-json` as `compileOnly` and `testImplementation`; `bridge` with `implementation(project(":shared"))`, `implementation` of `kotlinx-serialization-json` and of the stdlib, JUnit 5; task `bridgeJar` (single jar with dependencies, `Main-Class: br.com.ksfreitas.agentseats.bridge.MainKt`, name `agentseats-bridge.jar`).
- [x] T004 Create the root `build.gradle.kts` (plugin): plugins Kotlin JVM and `org.jetbrains.intellij.platform` 2.20.x; `intellijPlatform { defaultRepositories() }`; dependency `local(platformLocalPath)` when the `platformLocalPath` property or the `AGENTSEATS_IDE_PATH` variable exists, otherwise `intellijIdea(platformVersion)`; `testFramework(TestFrameworkType.Platform)`; `implementation(project(":shared"))`; `compileOnly` of `kotlinx-serialization-json`; `junit:junit:4.13.2` in tests; `pluginConfiguration { ideaVersion { sinceBuild = "262" } }`; `prepareSandbox` copying the output of `:bridge:bridgeJar` to `<pluginName>/bridge/`.
- [x] T005 [P] Create a minimal `src/main/resources/META-INF/plugin.xml` (id `br.com.ksfreitas.agentseats`, name `Agent Seats`, vendor `KSFREITAS`, `<depends>com.intellij.modules.platform</depends>`, `resource-bundle` `messages.AgentSeatsBundle`, English description with the notice that it is not official and not endorsed by Anthropic or JetBrains) and `src/main/resources/META-INF/pluginIcon.svg` (neutral icon, no third-party marks).
- [x] T006 [P] Create `src/main/resources/messages/AgentSeatsBundle.properties` and `AgentSeatsBundle_pt_BR.properties`, empty except for a header, and `src/main/kotlin/br/com/ksfreitas/agentseats/AgentSeatsBundle.kt` (object with `DynamicBundle` by composition, `message(@PropertyKey key, vararg params)`).
- [x] T007 [P] Create `AGENTS.md` with the project conventions (comment language, bundles, tree JSON, ban on reading credentials, no `@Internal` APIs, build and test commands) and an initial `README.md` (purpose, requirements, local build with `JAVA_HOME` in the JBR and `-PplatformLocalPath`).
- [x] T008 Run `gradlew build` with `JAVA_HOME` set to the IDE's JBR and `-PplatformLocalPath` pointing to the installed IDE; fix until it passes (no tests yet).

**Notes**:

## Phase 2: Foundational ⏰ (~6h)

⚠️ CRITICAL: blocks everything below

### Shared (files and utilities)
- [x] T009 [P] Tests `shared/src/test/kotlin/.../shared/JsonFilesTest.kt`: reading a missing file returns the default; invalid JSON is renamed to `.corrupt-*`; atomic write preserves unknown fields; `update` under a lock.
- [x] T010 Implement `shared/src/main/kotlin/br/com/ksfreitas/agentseats/shared/AgentSeatsPaths.kt` (home, profiles, logs, run, `profiles.json`, `projects.json`, `state.json`, `~/.jetbrains/acp.json`, `~/.claude`; all accept an alternative home for tests) and `JsonFiles.kt` (contracts.md › Writing and concurrency, helpers `JsonObject.string()/bool()/obj()/arr()`) until T009 passes.
- [x] T011 [P] Tests `ProfileStoreTest.kt` and `ProjectProfileStoreTest.kt`: creation of `default`; name validation (empty, >40, `·`, duplicate ignoring case); id generation; rename; remove (forbidden for `default`); path normalization (Windows in lowercase, `/`, no trailing slash); resolution pinned → last → default; removed profile ignored.
- [x] T012 Implement `Profile.kt`, `ProfileStore.kt` and `ProjectProfileStore.kt` as in contracts.md until T011 passes.
- [x] T013 [P] Tests `ClaudeLocatorTest.kt` and `AuthStatusTest.kt`: parser for `"2.1.346 (Claude Code)"`, comparison with the minimum 2.1.318; parser of the `auth status` JSON for `CONNECTED`, `DISCONNECTED`, `EXPIRED` (ISO and epoch ms) and `UNKNOWN`.
- [x] T014 Implement `ClaudeLocator.kt` (order in contracts.md, `version()` running `--version` with a maximum time of 10 s) and `AuthStatus.kt` (`check(claudePath, configDir)` runs `auth status` with the profile's env, maximum time of 15 s, never reads credential files) until T013 passes.

### Bridge (ACP skeleton)
- [x] T015 [P] Tests `bridge/src/test/kotlin/.../bridge/acp/AcpConnectionTest.kt` with in-memory streams: one message per line; dispatch of request and notification; `-32700` for invalid JSON; `-32601` for unknown method; outgoing request receives the response by `id`; concurrent writes do not mix lines.
- [x] T016 Implement `bridge/.../acp/AcpConnection.kt` (read thread, `ExecutorService` for handlers, `sendRequest(): CompletableFuture<JsonElement>`, `sendNotification()`, synchronized write to stdout) until T015 passes.
- [x] T017 Implement `bridge/.../Main.kt` (arguments `--profile`, `--locale`, `--home`; log to a file with 5 MB rotation; stdout reserved for ACP) and `bridge/.../acp/AcpAgent.kt` with only `initialize` (contracts.md, logging the received `params`) and a temporary `session/new` that answers `-32603` ("not implemented").
- [x] T018 [P] Tests `src/test/kotlin/.../acp/AcpJsonSyncTest.kt` (plugin, can be plain JUnit 4): missing file; keeps third-party keys and fields; removes only keys listed in `state.acpKeys`; creates a backup; `changed=false` when nothing changes; names with `·`.
- [x] T019 Implement `src/main/kotlin/br/com/ksfreitas/agentseats/acp/AcpJsonSync.kt` (entry per profile and Automatic, `command` = java from `java.home`, jar at `<pluginPath>/bridge/agentseats-bridge.jar` via `PluginManagerCore.getPlugin(PluginId)`, `--locale` from `DynamicBundle.getLocale().toLanguageTag()`) until T018 passes.
- [x] T020 Implement `src/main/kotlin/br/com/ksfreitas/agentseats/startup/AgentSeatsStartup.kt` (`ProjectActivity` registered as `postStartupActivity`; syncs once per IDE session) and `notifications/AgentSeatsNotifier.kt` (`notificationGroup` `Agent Seats` in plugin.xml; notice "agents updated, restart the IDE" with a restart action when `changed=true`).
- [ ] T021 Manual check (orchestrator + user): `gradlew runIde` or install the zip in the IDE, check the `acp.json`, open the Air chat with "Claude Code · <default>", and read in the bridge log the ACP version and the capabilities sent by Air. If Air requires v2, stop and review the design before Phase 3.

**Checkpoint**: ✋ Foundation ready — Air starts the bridge and `initialize` is registered.

**Notes**:

## Phase 3: Chat with the subscription (US-001, US-004 partial) (P1) ⏰ 🎯 MVP (~10h)

**Goal**: talk to Claude Code in the Air chat through the default account, with text, reasoning, tools, diffs, permissions, modes and cancellation.
**Independent Test**: with the default account connected, send a request that reads and edits a file; see streaming text, the edit tool_call with diff, the permission request and the final answer; cancel a long turn and continue the conversation in the next one.

### Tasks
- [x] T022 [P] [US1] Tests `bridge/.../claude/ToolCallMapperTest.kt` covering each row of the table "Claude tools → tool_call" in contracts.md (including `Write` with existing and non-existing file, `MultiEdit` with two diffs, `TodoWrite` generating `plan`, `mcp__srv__tool`, path relative to `cwd` in the title).
- [x] T023 [US1] Implement `bridge/.../claude/ToolCallMapper.kt` until T022 passes.
- [x] T024 [P] [US1] Tests `bridge/.../claude/StreamJsonMapperTest.kt` with fixed stream-json lines in `bridge/src/test/resources/streamjson/*.jsonl`: text and reasoning deltas; an `assistant` message not streamed emits the full text; `tool_use` emitted once; `tool_result` with error becomes `failed`; truncation at 4000; `stopReason` mapping; invalid line ignored.
- [x] T025 [US1] Implement `bridge/.../claude/StreamJsonMapper.kt` (class with state per turn; `map(line): List<JsonObject>` of updates and `stopReason` when there is a `result`) until T024 passes.
- [x] T026 [P] [US1] Tests `bridge/.../claude/ClaudeCommandTest.kt`: argv with `--session-id` and with `--resume`; `--settings` only with `configDir` and an existing file; env with `CLAUDE_CONFIG_DIR` or without it (removing the inherited one); no `ANTHROPIC_API_KEY` added; conversion of ACP prompt to the line `{"type":"user",...}` (text, `resource_link` file and http, `resource`).
- [x] T027 [US1] Implement `bridge/.../claude/ClaudeCommand.kt` (includes `promptToUserLine`) until T026 passes.
- [x] T028 [US1] Implement `bridge/.../claude/ClaudeProcess.kt`: interface `ClaudeRunner { start(); writeLine(); lines: callback; stop(); isAlive }` and implementation with `ProcessBuilder` (stdout line by line in its own thread, stderr keeping the last 20 lines, `stop()` with `destroy()` and `destroyForcibly()` after 3 s).
- [x] T029 [P] [US1] Tests `bridge/.../permission/McpPermissionServerTest.kt` with `java.net.http.HttpClient`: 401 without token; 405 on GET; `initialize` with version negotiation; 202 for notification; `tools/list`; `tools/call` waiting for the decider and returning the text `{"behavior":...}`; defensive reading of `arguments` (`tool_name`/`toolName`, `input`/`tool_input`).
- [x] T030 [US1] Implement `bridge/.../permission/McpPermissionServer.kt` (`HttpServer` on `127.0.0.1:0`, random token, injected decider `(ApprovalRequest) -> ApprovalDecision`, writing the `--mcp-config` file in `run/` with owner-only permission when the system supports it, including Air's converted `mcpServers`) until T029 passes.
- [x] T031 [P] [US1] Tests `bridge/.../permission/PermissionBrokerTest.kt` with a fake `AcpConnection`: association by `tool_use_id`, by name without id, and without any tool_call; options sent; `allow_always` remembered in the session; `cancelled`, `reject_once` and unknown response deny; session cancellation denies pending ones.
- [x] T032 [US1] Implement `bridge/.../permission/PermissionBroker.kt` until T031 passes.
- [x] T033 [P] [US1] Create `bridge/src/main/resources/i18n/bridge.properties` and `bridge_pt_BR.properties` (modes and descriptions, permission options, `perm.denied`, `turn.error`, `process.exited`, `profile.notConnected`, `profile.unknown`, `claude.notFound`, `claude.tooOld`, `tool.exitPlan`, `auto.usingProfile`) and `bridge/.../i18n/BridgeMessages.kt` (`ResourceBundle` with `Locale.forLanguageTag`, UTF-8, English as fallback).
- [x] T034 [US1] Implement `bridge/.../session/Session.kt` and `SessionManager.kt` as in "State Transitions" of contracts.md (turn state, mode, process, `pendingModeChange`, cleanup of `run/` at the end).
- [x] T035 [US1] Complete `AcpAgent.kt`: `session/new` (validation of `cwd`, profile resolution, `last` in `projects.json`, modes), `session/prompt` (check of `claude` and version, `auth status` with a 60 s cache, start or restart of the process, writing the line, forwarding of updates, `stopReason`), `session/cancel`, `session/set_mode`; shut down everything when the ACP stdin closes.
- [x] T036 [P] [US1] Integration test `bridge/.../acp/AcpAgentFlowTest.kt` with a fake `ClaudeRunner` that replays a recorded `.jsonl`: `initialize` → `session/new` → `session/prompt` produces the expected updates and `end_turn`; cancellation produces `cancelled` and the next prompt uses `--resume`; a disconnected profile produces the i18n message.
- [ ] T037 [US1] Manual check in Air (orchestrator + user) of the Independent Test above; capture in the log the real form of the input of the tool `approve` and save an anonymized sample in `bridge/src/test/resources/streamjson/` and `.../permission/`.

**Checkpoint**: ✋ Complete and independently testable — usable MVP with the default account.

**Notes**:

## Phase 4: Accounts, login and tabs per account (US-002, US-003, US-004, US-005) (P1) ⏰ (~8h)

**Goal**: register accounts, sign in and out through the official flow, and have one agent per account in Air, with simultaneous sessions.
**Independent Test**: create the profile "KSFREITAS", sign in to it, restart if asked, open a tab in "Claude Code · Personal" and another in "Claude Code · KSFREITAS", and check with `/status` that each one uses its own account (SC-001, SC-006).

### Tasks
- [x] T038 [P] [US2] Tests `src/test/kotlin/.../profiles/ConfigDirLinkerTest.kt` (plain JUnit 4, temporary folders): creates the profile's `claude/`; `CLAUDE.md` with `@~/.claude/CLAUDE.md` without overwriting an existing one; links to `skills`, `agents`, `commands`, `plugins` only when the source exists; a link failure becomes a warning (list of items not shared) without an exception; idempotent.
- [x] T039 [US2] Implement `src/main/kotlin/br/com/ksfreitas/agentseats/profiles/ConfigDirLinker.kt` (junction with `cmd /c mklink /J` on Windows, `Files.createSymbolicLink` on macOS and Linux) until T038 passes.
- [x] T040 [US2] Implement `profiles/ProfileService.kt` (application service; creates `default` with the bundle's name on the first run; `add`, `rename`, `remove(deleteData)` which runs `claude auth logout` before deleting the folder; after each change calls `AcpJsonSync` and notifies) and register it in plugin.xml.
- [x] T041 [P] [US5] Implement `src/main/kotlin/br/com/ksfreitas/agentseats/claude/ClaudeCli.kt` on top of `shared` (`locate`, `version`, `status(profile)`, `startLogin(profile): OSProcessHandler`, `logout(profile)`), all off the EDT and with `GeneralCommandLine` and the profile's env.
- [x] T042 [US5] Implement `settings/LoginDialog.kt` (`DialogWrapper`: process output, clickable URLs with `BrowserUtil.browse`, field that sends text to stdin, button to copy the command, ends the process on cancel, maximum time of 10 min, queries `status` when it finishes).
- [x] T043 [US2] Implement `settings/AgentSeatsConfigurable.kt` (`applicationConfigurable` in `tools`, Kotlin UI DSL v2): table of profiles with name, state and method; buttons to add, rename, remove (with a checkbox "also delete this account's data"), sign in, sign out, refresh state; default profile of Automatic; field for the `claude` path with detection and version warning; option "Give the agent the IDE's MCP tools". All process calls off the EDT.
- [x] T044 [US2] Add to `AgentSeatsBundle*.properties` (English and Portuguese) all the keys used in T040–T043 and in T020, and register the `applicationConfigurable` in plugin.xml.
- [ ] T045 [US3] Manual check (orchestrator + user) of the Independent Test: two simultaneous tabs with different accounts, logout of one without affecting the other.

**Checkpoint**: ✋ Complete and independently testable.

**Notes**:

## Phase 5: Account per project (US-006) (P2) ✅ (~3h)

**Goal**: the "Claude Code · Automatic" agent uses the account pinned for the project or the last one used in it.
**Independent Test**: pin "KSFREITAS" to project A; open the Automatic agent in project A (uses KSFREITAS) and in project B (uses the last one used in B or the default); the first answer from the Automatic agent states the chosen account.

### Tasks
- [x] T046 [P] [US6] Tests in `AcpAgentFlowTest.kt` (or new file `AutoProfileTest.kt`) for the resolution of the Automatic and the i18n message `auto.usingProfile` in the first turn.
- [x] T047 [US6] Complete the Automatic in `AcpAgent.kt`/`SessionManager.kt` (resolution in `session/new`, notice in the first turn) until T046 passes.
- [x] T048 [US6] Implement `settings/ProjectSeatConfigurable.kt` (`projectConfigurable` in `tools`: "Account for this project" with "Last used" and the list of profiles, saving `pinned` in `projects.json` with the project path), register it in plugin.xml and add the keys to both bundles.

**Checkpoint**: ✋ Complete and independently testable.

**Notes**:

## Phase 6: Languages (US-007) (P2) ✅ (~1h)

**Goal**: the whole interface in English and Portuguese, following the IDE language.
**Independent Test**: the parity tests pass; with the IDE in Portuguese (language pack) and in English the texts change, including the chat texts coming from the bridge.

### Tasks
- [x] T049 [P] [US7] Test `src/test/kotlin/.../BundleParityTest.kt`: same keys and same `{n}` placeholders in `AgentSeatsBundle.properties` and `_pt_BR`; no empty value.
- [x] T050 [P] [US7] Test `bridge/.../i18n/BridgeMessagesTest.kt`: parity of keys and placeholders in the bridge bundles; `pt-BR` and `pt` resolve to Portuguese; other languages resolve to English.
- [x] T051 [US7] Fix what T049 and T050 point out and review the quality of the Portuguese (accents, IDE terms).

**Checkpoint**: ✋ Complete and independently testable.

**Notes**:

## Final Phase: Polish ✅ (~3h)

- [x] T052 [P] Complete `README.md` (what it is; installation; how it works; accounts and sharing; privacy: the plugin does not read credentials; notice that it is not official nor endorsed by Anthropic or JetBrains and that each person uses their own account under Anthropic's terms; build and tests), in English with a section in Portuguese.
- [x] T053 [P] Create `LICENSE` (Apache-2.0) and `CHANGELOG.md` (0.1.0).
- [x] T054 [P] Complete the plugin description in plugin.xml (English, with the notice) and the change notes via `changeNotes`.
- [x] T055 Configure `pluginVerification { ides { recommended() } }` in `build.gradle.kts` (running it is left for the CI or before publication, since it downloads IDEs).
- [x] T056 Create `docs/manual-test.md` with the end-to-end script for SC-001 to SC-008 (Windows, macOS, Linux) and the publication checklist (name, notice, Anthropic confirmation).
- [x] T057 Run `gradlew build test`, `/codeadvisor-dev:fix-idea-diagnostics` on the changed files and a search for any reading of `.credentials.json`, `oauth` or tokens in the code (SC-003); fix whatever shows up.

**Notes**:

## Dependencies & Execution Order

```
Phase 1 (Setup)
   └─▶ Phase 2 (Foundational) ── checkpoint T021 (ACP version of Air)
          └─▶ Phase 3 (US-001, MVP)
                 ├─▶ Phase 4 (US-002/003/004/005)
                 │      └─▶ Phase 5 (US-006)
                 └─▶ Phase 6 (US-007)  [can run together with 4 and 5]
                        └─▶ Final Phase
```

- Within each phase, the `[P]` test tasks can be written in parallel; each implementation depends on its test.
- In Phase 2, the Shared block (T009–T014) and the Bridge block (T015–T017) are independent and can run in parallel; T018–T020 depend on T010–T012.
- In Phase 3, `ToolCallMapper`, `ClaudeCommand`, `McpPermissionServer` and the bridge bundles are independent; `StreamJsonMapper` depends on `ToolCallMapper`; `PermissionBroker` depends on `McpPermissionServer`; `AcpAgent` (T035) depends on all of them.
- In Phase 4, `ConfigDirLinker` and `ClaudeCli` are independent; the settings page depends on both and on `ProfileService`.

## Implementation Strategy

- MVP first: Phases 1–3 deliver the chat in Air with the default account and already solve the main annoyance (using the subscription outside the terminal).
- Checkpoint T021 is the decision point for the biggest risk (ACP version that Air accepts); nothing in Phase 3 starts before it.
- Following phases are incremental and each one is testable on its own.
- Coding by Haiku agents with a mechanical brief (exact files, contract, expected tests); the orchestrator runs build and tests, reviews the diff and does the manual checks with the user.

## Progress Tracking

⏳ Not Started · ⏰ In Progress · ✅ Completed — update as you go, including the Notes sections per phase.

**Total estimate**: ~33h (Setup 2h, Foundational 6h, MVP 10h, Accounts 8h, Project 3h, Languages 1h, Polish 3h). MVP (Phases 1–3): ~18h.

## Implementation notes (2026-12-13)

- **Phase 1**: the root project compiles with `jvmToolchain(25)` and JVM target 25 (the plan foresaw 21), because `compileJava` required the same target as Kotlin; this applies to platform 262+. `shared` and `bridge` keep target 21.
- **Phase 2**: checkpoint T021 was replaced, to unblock Phase 3, by a reading of Air's bytecode (2026.2 and 2026.3): Air's ACP client (library 0.30/0.34) sends `protocolVersion` 1 by default, offers v2 only with the `air.acp.v2.enabled` registry key on, and accepts an agent that answers 1. The manual check in Air is still pending.
- **Phase 3**: `PermissionBroker` gained a cancellation counter so that it does not lose a `session/cancel` that arrives between sending the permission request and registering it. The `ToolCallMapper` never reads `.credentials.json`, not even to build the diff (own test). The `AcpAgentFlowTest` covers `initialize` → `session/new` → `session/prompt`, `set_mode`, `-32602` errors and cancellation; resumption with `--resume` and the Automatic profile are in `SessionManagerTest`.
- **Phase 4**: `ConfigDirLinker` deletes the profile folder without following links or junctions (a test with real junctions on Windows confirms that `~/.claude` stays intact). The screens use `BoundConfigurable` and Kotlin UI DSL v2 without deprecated APIs; `ProfileService` is a lightweight service (`@Service`), not registered in plugin.xml.
- **Phase 5**: the resolution of the Automatic (pinned → last → default) was already in `SessionManager`/`ProjectProfileStore`; T046/T047 were covered by the existing tests.
- **Phase 6**: the interface keys are in `ui-keys.md`; the `BundleParityTest` checks keys, placeholders, empty values and ASCII apostrophe.
- **Polish**: LICENSE copied from a local copy of the Apache 2.0 text (the `license` folder of the IDE). Diagnostics: headless SonarLint has no Kotlin analyzer and the IDE MCP server was not connected, so the only static check of Kotlin was the compiler (0 warnings). Search for credential reads: clean.
- **Package**: `buildPlugin` generates `agent-seats-0.1.0.zip` with `agent-seats/bridge/agentseats-bridge.jar`; the `kotlinx-serialization-json` used by the plugin comes from the IDE's boot classpath.
- **Tests**: plugin 21 (1 skipped, POSIX only), `shared` 59 (1 skipped, POSIX only), `bridge` 141; no failures.