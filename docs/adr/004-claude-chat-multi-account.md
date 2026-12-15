# ADR-004: Drive the official claude binary through an ACP bridge of our own, with one config folder per account

**Status:** Accepted
**Superseded in part by:** [ADR-011](011-default-account-own-config-folder.md) (the default account no longer uses `~/.claude`).
**Date:** 2026-12-15
**Feature:** claude-chat-multi-account
**Spec:** [Archived spec](../../specs/archived/claude-chat-multi-account/spec.md)

## Context

Air's native Claude chat accepts only JetBrains AI or an Anthropic API key. A Claude subscription works only in the terminal tab, because the native chat goes through an SDK integration that Anthropic's terms do not allow with subscriptions. The owner has two accounts (personal and work) and wanted the IDE chat, several chats open at once on different accounts, and a UI in English and Brazilian Portuguese.

Anthropic's terms allow one thing: the user signs in to the unmodified official `claude` binary with their own account. Every decision below stays inside that.

## Decision

- **Own ACP bridge.** `bridge` is a standalone JVM process that implements the agent side of ACP v1 by hand (JSON-RPC over stdio, JSON tree API only, no `@Serializable`). Air starts it from `~/.jetbrains/acp.json`, one entry "Claude Code · <account>" per account, with the account id and the IDE locale in `args`.
- **One long claude process per chat.** `claude -p` with stream-json in and out, `--session-id` on the first start and `--resume` after a cancel or a restart. Cancel stops the process, because Java cannot send SIGINT on Windows.
- **Permissions through MCP.** The bridge hosts a small MCP HTTP server on 127.0.0.1 (random port, random bearer token). Its `approve` tool is passed as `--permission-prompt-tool`, and each call becomes a `session/request_permission` in Air.
- **One config folder per account.** The default account uses `~/.claude` (no `CLAUDE_CONFIG_DIR`). Every other account gets `<data folder>/profiles/<id>/claude`. Login, `.claude.json` and history stay per account. The global `CLAUDE.md`, skills, agents, commands and plugins are shared by an `@~/.claude/CLAUDE.md` import, directory links, and `--settings ~/.claude/settings.json`.
- **Official login only.** Sign in, sign out and status are `claude auth login|logout|status`, run with the account's environment. The plugin never reads, copies, stores or logs credentials.
- **No internal Air API.** Registration is only the documented `acp.json`. The plugin changes only the keys it created (listed in `state.json`).
- **Language.** The plugin uses `DynamicBundle` and the bridge a `ResourceBundle`, both in English and pt-BR, following the IDE locale.

## Alternatives Considered

- **Kotlin or Java ACP SDKs, or ACP v2.** Less code, but 0.x APIs that change quickly (v2 was still a preview). Passed over for a small hand-written subset that tests with fixed JSON.
- **One claude process per prompt.** Simpler, but slow on every message and it loses warmed MCP servers.
- **Permissions by a `PermissionRequest` hook, a separate stdio MCP server, or `bypassPermissions`.** More processes and channels, or unsafe.
- **Copying files, hardlinks or `CLAUDE_CODE_OAUTH_TOKEN` to share between accounts.** Copies go stale, hardlinks break on atomic rename, and tokens would mean the plugin storing credentials.
- **The `com.intellij.air.*` extension points or a terminal tab.** Internal API that fails Marketplace verification; the terminal was the interface the owner wanted to leave.

## Consequences

- The project owns the protocol code and must migrate when ACP v2 is stable (the bridge answers version 1 to a client that asks for 2).
- A chat option or account change is a claude restart with `--resume`; see [ADR-003](003-background-agent-killed-and-duplicate-chat.md).
- If a directory link cannot be created, the account works without that shared item and the plugin warns.
- A new account may need an IDE restart before Air lists it.
- Parts of the original design were changed later: the "Automatic" agent and the per-project account pin were removed, and the bridge now advertises `loadSession`, `session/list` and `session/delete`. The project was renamed twice ([ADR-005](005-air-agent-connector.md), [ADR-006](006-rename-to-cc-agents-seats-for-air.md)).
- The archived plan still has three manual end-to-end checks unmarked (T021, T037, T045).

## Non-Obvious Constraints

- Run only the unmodified `claude` the user installed. No Agent SDK, no `claude-agent-acp`, and never remove a login method.
- On macOS the login may live in the Keychain, keyed by the config folder, so moving a folder can ask for a new login.
- The shape of the `--permission-prompt-tool` input is not documented. The bridge reads `tool_name`, `input` and `tool_use_id` defensively.
- Air may not pass `env` to the agent, so the account and the locale travel in `args`.
- The bridge's stdout carries only ACP. Logs go to the data folder and stderr, with the MCP token masked.
- Publishing depends on written confirmation from Anthropic, and the plugin must say it is not official or endorsed by Anthropic or JetBrains.
