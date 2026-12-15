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
