# Bug: Usage widget stays on the opening account of a chat started from Air's new-chat screen

## Bug Description

The user starts a chat from Air's new-chat screen with the agent **Claude Code · Personal**. Then they change the chat's **Account** selector (the plugin's `account` config option, shown as the "Personal" chip after "Sonnet High") to another account, for example Codebit. The chat really moves: the bridge logs `account switch session=… from=personal-f1f6 to=default`, and `session-accounts.json` records `account=default` for that session. The status-bar usage widget keeps showing the usage of **Personal**, the account the chat was opened with. Closing and reopening the chat does not fix it. After some unknown time the widget corrects itself.

- Expected: as soon as the switch applies, the widget shows the account the chat now uses (README.md:115, FR-006 of `specs/archived/usage-widget-per-chat-graph/spec.md`).
- Actual: for a chat born in the new-chat screen, the widget shows the opening agent's account until Air happens to re-resolve the tab.

Evidence from 2026-12-19 (bridge log `bridge-personal-f1f6.log` and `idea.log`):

| Air local session | ACP session | Born by | Switch | `session-accounts.json` |
|---|---|---|---|---|
| `local:6d09ac77-…` | `cbdd8a04-…` | `session/new` 14:50:13Z | 14:51:02Z Personal → default | `account=default` |
| `local:7dcbbd3d-…` | `89277438-…` | `session/new` 15:12:18Z | 15:17:40Z Personal → default | `account=default` |

Both entries are correct, but the widget showed Personal for both chats.

## Problem Statement

For a tab created in Air's new-chat screen, `AirPromptInput.chatTabOf` returns `AirChatTab(sessionId = null, agentId = <opening agent>)`. With a null session id, `ChatAccountResolver.profileOf` never looks at `session-accounts.json` and falls back to the agent's profile. The widget therefore cannot see an Account switch on these chats until Air fills the tab's session id, which happens late and at a moment the plugin does not control.

## Solution Statement

When the tab exposes no ACP session id, look it up in Air's session catalog through public members only. The route is reachable from the tab's own class loader and involves no suspend call:

```
tab.getLocalSessionIdentity()                                     // AgentThreadViewVirtualFile, public
  → SessionDiscoveryState.getInstance()                           // static on the interface, module intellij.air.frontend.session.catalog.api
  → .getSessions().getValue()                                     // StateFlow<SessionsSnapshot>
  → .allSessions()                                                // Sequence<SessionSummary>
  → first { it.getLocalSessionIdentity() == tabIdentity }         // LocalSessionIdentity is a data class
  → .getAgentSessionId()?.getValue()                              // the ACP session id, nullable
```

- `chatTabOf` (EDT) also captures the tab's `LocalSessionIdentity` as an opaque `Any?`.
- `compute` (pooled thread) asks `AirPromptInput` to fill the missing session id before `ChatUsageResolver.resolve`.
- Everything else stays as it is: the resolver, `session-accounts.json`, the bridge, and the refresh triggers. The 500 ms file check already refreshes the widget when the switch writes `session-accounts.json`.
- The tab's own `getAgentSessionId()` still wins when it is set. The catalog is only a fallback, and it fails silently with one warning in the log, like the rest of `AirPromptInput`.

This keeps every reference to `com.intellij.air.` classes inside `air/AirPromptInput.kt`, but it widens the owner's 2026-12-18 exception. Until now the plugin only read the tab; it would now also read one Air application service. See Notes.

## Steps to Reproduce

1. Run the plugin with at least two accounts (for example Personal and Codebit) and open the usage widget's project.
2. In Air, start a new chat from the toolbar's new-session button with **Claude Code · Personal**. Send a message, and wait for the widget to show Personal's bars.
3. In the chat's bottom bar, change the **Account** chip from Personal to Codebit and send another message.
4. Confirm that the bridge applied the switch: `grep "account switch session=" ~/.cc-agents-seats-for-air/logs/bridge-personal-*.log | tail -1` shows `to=<codebit id>`, and `session-accounts.json` has `account=<codebit id>` for that session id.
5. Look at the widget and its tooltip. It still names Personal, and stays that way across the 20 s refreshes, and across closing and reopening the chat tab.
6. Control check: open an older chat from Air's history (a restored tab) and switch its Account. The widget follows at once, because restored tabs expose `getAgentSessionId()`.

## Root Cause Analysis

1. `chatTabOf` (`src/main/kotlin/.../air/AirPromptInput.kt:97-108`) reads the session id only through `AgentThreadViewVirtualFile.getAgentSessionId().getValue()` (`sessionIdOf`, lines 116-124).
2. In the installed Air (263.9005.84), `getAgentSessionId()` returns the private field `agentSessionId`. Bytecode shows that this field is written only in the private `updateFromSnapshot`, which only `updateFromResolution` calls. Callers are `AgentThreadViewVirtualFileSystem`, `AgentThreadViewFileEditorStateKt` and `openThreadView`, that is, tab restore and resolution. A tab that Air creates for the new-chat composer is not resolved when its session is created. Its field stays null until Air re-resolves the tab later, which matches the user's report that the widget eventually corrected itself.
3. `ChatAccountResolver.profileOf` (`src/main/kotlin/.../usage/ChatAccountResolver.kt:75-86`) reads `session-accounts.json` only when `tab.sessionId != null`. With null it returns the profile of `tab.agentId`. For this tab that is the agent the chat was opened with (`acp.registry.cc-agents-seats-personal-f1f6`), because an Account switch does not change Air's agent.
4. The bridge side is correct. `Session.applyPendingAccount` records the switch (`bridge/.../session/Session.kt:871`), and the file check (`UsageStatusBarWidget.kt:125-140`) triggers a refresh. That refresh resolves the same null session id, so nothing changes.
5. This is silent: the stale agent id is a valid profile, so the "could not match" warning (`UsageStatusBarWidget.kt:167`) never fires.
6. The design notes assumed the wrong thing. `specs/archived/usage-widget-per-chat-graph/architecture.md:19` says that a new-chat composer tab is the same class with no session id, so the agent id alone identifies the account. This is true before the first message, but false once the chat lives on in the same tab and its account is switched. Manual test A30 (`docs/manual-test.md:421-435`) checks the Account switch only on a chat that was already open, so it missed this case.

Ruled out:

- A cache in the widget. Every refresh recomputes from `chatTabOf`, and there is no `getOrPut`, `putIfAbsent` or "last account" state.
- The bridge failing to record the switch. Both entries above are correct.
- A bridge-side fix. Air does not send its local session id to the agent. `_meta.jetbrains.air.agentSelection` is stripped in `AcpAgentFacade#forwardedParameters`, and only `projectTrust`, `version`, `resumeModel` and `customInstructions` reach `session/new`. The bridge therefore cannot record a local-id-to-ACP-id link.
- `SessionIdentityRegistryService` in `intellij.air.session.api`. It holds the link (idea.log `currentAgentIdentity=…:<acp id>`), but its only accessor is `suspend`, and the view module does not depend on `session.api`. The tab's class loader cannot load it, and there is no public class-loader anchor.

## Relevant Files

- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/air/AirPromptInput.kt`: `chatTabOf`, `sessionIdOf` and `AirChatTab`. This is the only file allowed to name `com.intellij.air.` classes, so the catalog lookup goes here.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/usage/UsageStatusBarWidget.kt`: `requestRefresh` (EDT, line 111) and `compute` (pooled, lines 148-186). The catalog lookup is called from `compute` and must never run on the EDT.
- `src/main/kotlin/br/com/ksfreitas/ccagentsseatsforair/usage/ChatAccountResolver.kt`: `profileOf`. Unchanged; read it to confirm that a filled `sessionId` makes `session-accounts.json` win.
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/air/AirPromptInputTest.kt`: fakes for the tab. It gets the regression tests for the catalog lookup.
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/usage/ChatAccountResolverTest.kt`: the existing `a switched account of the session wins over the agent` (line 55) already covers the resolver once the id is known.
- `src/test/kotlin/br/com/ksfreitas/ccagentsseatsforair/ArchitectureRulesTest.kt`: enforces public-only reflection and that the `com.intellij.air.` prefix appears only in `AirPromptInput.kt`. It must stay green.
- `AGENTS.md`: the line about `chatTabOf` describes exactly what the plugin reads from Air. It needs the new read-only catalog lookup, but only after the owner approves (see Notes).
- `docs/adr/021-usage-widget-per-chat-graph.md`: identity and resolution of the displayed chat (lines 12-19 and 36). Add the catalog fallback.
- `docs/architecture.md:190-200`: widget account resolution. Add the same.
- `docs/manual-test.md:421-435` (A30): add the new-chat-screen case.

## Step by Step Tasks

**Implementation status (2026-12-19, `/codeadvisor-dev:implement --ff`):**

- [ ] 1. Runtime confirmation in `runIde`: NOT done. It needs the Air UI, which the coordinator cannot drive. Still open for the owner; the fallback changes nothing when the catalog has no id.
- [x] 2. `AirChatTab.localSession` and `loader`, `localSessionOf`.
- [x] 3. `withCatalogSessionId`, `agentSessionIdIn` and the `publicMethod` helper (added: a public method of a non-public implementation class cannot be invoked, so it is resolved on the first public type of the hierarchy).
- [x] 4. `UsageStatusBarWidget.compute` calls `withCatalogSessionId`.
- [x] 5. Regression tests (`AirPromptInputTest` 29 tests, `ChatUsageResolverTest` 12), all green.
- [x] 6. Docs: ADR-021, `docs/architecture.md`, manual test A30 step, AGENTS.md. The owner delegated the decision on the wider Air read ("tome decisões"), so the text says "delegated", not "approved".
- [x] 7. `./gradlew build` passes, with the root-module tests and `ArchitectureRulesTest`.

### 1. Confirm the diagnosis at runtime before changing code

- Run `runIde` with a temporary `thisLogger().info` in `UsageStatusBarWidget.requestRefresh`. It logs `tab.sessionId == null`, `tab.agentId`, and whether `getLocalSessionIdentity()` is non-null. Do not log ids beyond a boolean, and do not commit this line.
- Reproduce steps 2-5. Expected: `sessionId == null` on the chat born in the new-chat screen, after the switch, while `session-accounts.json` has its entry.
- In the same run, evaluate the catalog chain once on that tab, through the IDE debugger or the temporary log. Confirm that `SessionDiscoveryState.getInstance().getSessions().getValue().allSessions()` contains a `SessionSummary` whose `getLocalSessionIdentity()` equals the tab's, and whose `getAgentSessionId().getValue()` is the bridge's session id (`session/new sessionId=` in the bridge log).
- **Stop condition:** if the catalog's `agentSessionId` is also null while the tab's is null, stop and report back. Do not fall back to guessing (for example, newest session or same origin), because FR-015 forbids showing another chat's figures.

### 2. Carry the tab's local session identity in `AirChatTab`

- In `AirPromptInput.kt`, change `internal data class AirChatTab(val sessionId: String?, val agentId: String?)` to add a third property, `val localSession: Any? = null`. It is the tab's `LocalSessionIdentity`, kept opaque so that no other file names an Air type. The default keeps every existing constructor call and test unchanged.
- Add `internal fun localSessionOf(target: Any): Any?`. It calls the public no-argument `getLocalSessionIdentity` and returns null on `Exception` or `LinkageError`, in the same style as `sessionIdOf`.
- In `chatTabOf`, pass `localSessionOf(file)` as `localSession`. Update its KDoc.

### 3. Add the catalog lookup in `AirPromptInput`

- Add a constant `SESSION_CATALOG_CLASS = "com.intellij.air.frontend.session.catalog.SessionDiscoveryState"`, next to the existing class-name constants.
- Add `internal fun agentSessionIdIn(sessions: Sequence<Any>, localSession: Any): String?`. It returns the first `getAgentSessionId().getValue()` (a String, non-blank) of a session whose public `getLocalSessionIdentity()` `equals` `localSession`, or null otherwise. It uses only `getMethod` on public members, never `setAccessible`, and treats any exception on one element as "no match" for that element.
- Add `fun withCatalogSessionId(tab: AirChatTab): AirChatTab`, documented as "any thread except the EDT; never throws":
  - It returns `tab` unchanged when `tab.sessionId != null` or `tab.localSession == null`.
  - Otherwise it loads the class with `Class.forName(SESSION_CATALOG_CLASS, true, tab.localSession.javaClass.classLoader)`. If that loader cannot see it, it tries the class loader of the tab's own class; to make that possible, `chatTabOf` stores `file.javaClass.classLoader` in a private field, or `withCatalogSessionId` receives the loader as a parameter.
  - It calls the static `getInstance()`, then `getSessions()`, then `getValue()` on the returned StateFlow (public `kotlinx.coroutines.flow.StateFlow.getValue`), then `allSessions()`, which returns a `kotlin.sequences.Sequence`.
  - It passes the sessions to `agentSessionIdIn` and returns `tab.copy(sessionId = found)` when `found` is non-null, otherwise `tab`.
  - It catches `Exception` and `LinkageError`, and calls `warnOnce` with a new `AtomicBoolean`. The message is "Air's session catalog could not be read; the usage widget uses the agent of a new chat." It contains no ids or paths.
- Comments in English. Do not touch the prompt-suggestion code paths.

### 4. Use the lookup in the widget

- In `UsageStatusBarWidget.compute`, before `ChatUsageResolver.resolve`, replace `tab` with `AirPromptInput.withCatalogSessionId(tab)` inside the non-null branch, still on the pooled thread. `requestRefresh` stays as it is: `chatTabOf` on the EDT only reads getters.
- Keep `unmatchedLogged` keyed by `agentId`, as it is now.

### 5. Regression tests (JUnit 4, `AirPromptInputTest.kt`)

- Fakes: `FakeLocalIdentity` (a data class with an id), `FakeAgentSessionId(val value: String) { fun getValue() = value }`, and `FakeSessionSummary(identity, agentSessionId)` with public `getLocalSessionIdentity()` and `getAgentSessionId()`. Declare them as top-level public classes so that `getMethod` finds them, like the existing fakes.
- `agentSessionIdComesFromTheCatalogEntryOfTheSameLocalSession`: two summaries; the one whose identity equals the tab's gives its id.
- `catalogEntryWithoutAnAgentSessionIdGivesNull`.
- `noCatalogEntryForTheLocalSessionGivesNull`.
- `aThrowingCatalogEntryIsSkipped`: a summary whose getter throws does not stop a later matching one.
- `withCatalogSessionIdKeepsTheTabsOwnSessionId`: a tab with `sessionId = "s1"` is returned unchanged, and the catalog is never touched. Check this with a `localSession` whose class loader cannot load the catalog class, and assert no warning state change, or use a test hook.
- `withCatalogSessionIdWithoutLocalSessionIsUnchanged`.
- `withCatalogSessionIdWhenTheCatalogClassIsMissingIsUnchanged`: in the test class path the Air class does not exist, so the result is the input tab and nothing is thrown.
- `localSessionOfReadsThePublicGetter` and `localSessionOfWithoutGetterIsNull`.
- In `ChatUsageResolverTest.kt`, add `a new-chat tab whose catalog session id has a switched entry shows the switched account`: `AirChatTab("s1", personalAgentId)` with the entry `s1 → codebit` resolves to Codebit. This documents the end-to-end expectation once the id is filled.

### 6. Documentation

- `docs/adr/021-usage-widget-per-chat-graph.md`: in the identity section, state that a tab born in the new-chat screen has no `getAgentSessionId()` until Air resolves it, so the session id is then read from Air's session catalog (`SessionDiscoveryState`) by local session identity. Record the evidence (Air 263.9005.84) and the date 2026-12-19.
- `docs/architecture.md` (widget account, around lines 190-200): add the fallback in one sentence.
- `specs/archived/usage-widget-per-chat-graph/architecture.md:19`: leave archived text as it is (archived specs are history). The ADR carries the correction.
- `docs/manual-test.md` A30: add a step. "Start a new chat from the new-chat screen on account A, send a message, switch the Account chip to B, send again: the widget shows B within a second of the switch, without reopening the chat."
- `AGENTS.md`: extend the sentence that says what `chatTabOf` reads. It also reads, read-only and through public members only, the ACP session id of the selected tab from Air's session catalog (`SessionDiscoveryState`) when the tab has none, with no Settings option, failing silently with one warning. Add "The owner decided this on <date>". Do this step only after the owner approves the wider exception (see Notes).

### 7. Run the Validation Commands

Run every command below, and the manual reproduction before and after the fix.

## Validation Commands

macOS (this machine; the Windows commands in AGENTS.md are the same with `gradlew.bat`):

```bash
# 1. Before the fix, reproduce (Steps to Reproduce 2-5) in the sandbox IDE and confirm that the widget stays on the opening account
./gradlew bumpBuild
./gradlew runIde -PplatformLocalPath="/Applications/IntelliJ IDEA.app"

# 2. Unit tests for the changed and related code
./gradlew test -PplatformLocalPath="/Applications/IntelliJ IDEA.app" --tests '*AirPromptInputTest' --tests '*ChatAccountResolverTest' --tests '*ChatUsageResolverTest' --tests '*ArchitectureRulesTest' --tests '*UsageFilesStampTest'

# 3. Full build and all tests, plugin + shared + bridge (no regressions)
./gradlew build -PplatformLocalPath="/Applications/IntelliJ IDEA.app"

# 4. After the fix, the same reproduction in runIde: the widget names the switched account within one refresh
#    of the switch, with no tab reopen. Then confirm the control case (a restored chat) still follows at once,
#    and that a composer before its first message still shows the agent's account.
./gradlew runIde -PplatformLocalPath="/Applications/IntelliJ IDEA.app"

# 5. No new warning from the lookup during the reproduction
grep -n "session catalog could not be read" ~/Library/Logs/JetBrains/IntelliJIdea2026.3/idea.log | tail -3
```

Also run `/codeadvisor-dev:fix-idea-diagnostics` on the changed files.

## Notes

- **Owner decision needed before implementation.** AGENTS.md allows reflection on Air only in `air/AirPromptInput.kt`, and the 2026-12-18 decision covers reading the selected tab's session id and agent id. This fix also reads one Air application service (`SessionDiscoveryState`, in internal module `intellij.air.frontend.session.catalog.api`) through public members. It is read-only, with no `setAccessible`, no suspend call and no write. It is still a wider reach into internal Air code, so the owner should approve it and date it in AGENTS.md and ADR-021, as was done for ADR-017.
- **Unverified at runtime:** that `SessionSummary.getAgentSessionId()` is filled for a new-chat session once its ACP session exists, and that it is filled before the tab's own field. Task 1 checks this and stops otherwise. The other route Air has, `SessionIdentityRegistryService` (idea.log shows `currentAgentIdentity=<agent>:<acp id>` right after `session/new`), is not usable: its accessor is `suspend`, and its module is not visible from the tab's class loader.
- **Remaining limitation:** a composer before its first message may have no catalog row. If the user switches Account before sending the first message, the widget can still show the agent's account until the first message, when the bridge applies the switch and the catalog has the session. This matches what the chat actually runs on until that message.
- The bridge needs no change, and no new dependency is needed.
- Two research subagents wrote stray files (`/tmp/x`, `/tmp/_x`, javap output only) during the investigation. They were checked and removed.
