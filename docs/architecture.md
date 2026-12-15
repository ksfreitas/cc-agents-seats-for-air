# Architecture

## Overview

CC Agents Seats for Air is an IntelliJ Platform plugin plus a standalone ACP bridge. It lets the JetBrains Air chat drive the official Claude Code CLI, with one agent per Claude account and a separate claude config folder for each account (see `AGENTS.md` and `README.md`).

## Stack

- Kotlin, JUnit 5 (`shared`, `bridge`) and JUnit 4 (plugin).
- IntelliJ Platform plugin built with Gradle; JDK 25 (the IDE's bundled JBR works).
- JSON through the `kotlinx-serialization-json` tree API only.
- The user-installed `claude` binary, run unmodified, speaking stream-json.

## Modules / Domains

- `root`: the IDE plugin (accounts, settings, `~/.jetbrains/acp.json` sync, shared-folder links).
- `shared`: pure Kotlin used by both sides (paths, profiles, claude location, JSON files, usage).
- `bridge`: standalone JVM process (`cc-agents-seats-for-air-bridge.jar`) that speaks the Agent Client Protocol with Air and runs claude per chat.

## Architectural Decisions

Decision records live in [`docs/adr/`](adr/).

## Main Flows

Only the flows documented by finalized specs are described here; see the per-feature sections below.

## plugin-skills-missing-on-non-default-profiles — 2026-12-15

- **Two claude processes per chat.** The bridge starts claude in two ways:
  - the chat session itself (`ClaudeCommand.build`);
  - a short-lived command probe (`CommandProbe`). It sends the stream-json `initialize` request, without a model call, and its `commands` answer becomes the chat's `/` menu (`available_commands_update`, built in `SessionManager.sendAvailableCommands` with `SkillCatalog` marking skills).
- **One rule for shared settings.** Both processes now apply `ClaudeCommand.userSettingsArgs(configDir, userHome)`. An account with its own config folder gets `--settings ~/.claude/settings.json`, so plugins enabled there load in both the chat and the probe. The default account (`configDir == null`) reads `~/.claude` natively and gets no flag.
- **The menu is built once.** The probe runs once, when a session is created or loaded. An account switch in an open chat does not run it again.
- Decision: [ADR-001](adr/001-plugin-skills-missing-on-non-default-profiles.md).

## wrong-icons-after-adding-profile — 2026-12-15

- **How Air picks an agent's icon.** Air reads its private map `ACP_CATALOG_ICONS` once, when it builds each agent descriptor, and caches the descriptors (`catalogDescriptors`, under `cacheLock`). Air rereads `~/.jetbrains/acp.json` while the IDE runs, so adding an account builds a new descriptor right away.
- **Three triggers for the patch.** `ClaudeIconPatch.apply()` now runs:
  - at a normal start (`ClaudeIconAppListener.appFrameCreated`);
  - on every project activity (`CcAgentsSeatsForAirStartup`), which also covers a plugin loaded without a restart;
  - on Settings Apply.

  It is idempotent and clears Air's descriptor cache under Air's own lock.
- **Undone on unload.** `ClaudeIconPluginListener` (`DynamicPluginListener`) calls `ClaudeIconPatch.restore()` before this plugin is unloaded or updated. It puts Air's original map back (`ClaudeIconMap.original`), so the next version patches a clean map.
- **Known gap.** Air's fallback descriptors, used for conversations of an agent that left the catalog, always use the generic icon.
- Decision: [ADR-002](adr/002-wrong-icons-after-adding-profile.md).

## background-agent-killed-and-duplicate-chat — 2026-12-15

- **A setting change is a process restart.** Options reach claude as flags, so `Session.setOption` and `Session.setAccount` request a restart (`restartRequested`) that is carried out at the end of a turn or before the next start (`ensureProcess`), always with `--resume <same id>`.
- **Work outside a turn blocks the restart.** `Session.backgroundBusyLocked()` is true while an autonomous turn runs or a background task is active. In that state the live process is kept, the restart stays pending, and it happens at the first prompt after the work ends. `releaseIfIdle` follows the same rule.
- **Equal values and notices.** Setting the value already in use changes nothing. The "applies after this reply" notice is sent once per turn (`Session.takeDeferredNotice()`).
- **Known gap.** With the default account (`~/.claude`), Air's own Claude Code integration registers every transcript as a second, terminal-type session of the same chat. The bridge cannot prevent it; the README warns against opening that copy.
- Decision: [ADR-003](adr/003-background-agent-killed-and-duplicate-chat.md).
