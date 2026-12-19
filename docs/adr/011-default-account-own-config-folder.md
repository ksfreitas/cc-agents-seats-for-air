# ADR-011: The default account gets its own config folder

**Status:** Accepted
**Date:** 2026-12-15
**Feature:** native-twin-chat-row-on-default-account
**Spec:** [Archived spec](../../specs/archived/native-twin-chat-row-on-default-account/plan.md)

## Context

The default account ran `claude` without `CLAUDE_CONFIG_DIR`. Its transcripts went to `~/.claude/projects/<cwd>/`. Air's built-in Claude Code integration watches only that folder, and it registered each transcript there as a session of its own. So every chat of the default account showed twice in Air's chat list. The second row opened Claude Code in a terminal on the same transcript.

Deleting the second row deleted the transcript that both rows used. The next prompt brought the row back. This was seen on 2026-12-15 with two chats. The bridge listed one session per chat. Air registered the second row a few seconds after the first prompt, with no account switch.

[ADR-003](003-background-agent-killed-and-duplicate-chat.md) rejected a separate folder for the default account, because it would lose the sign-in, the history and the terminal sessions in `~/.claude`. It kept only a README warning.

## Decision

- **Own folder.** The default account runs `claude` with `CLAUDE_CONFIG_DIR` set to `<data folder>/profiles/default/claude`, as every other account does. New chats write nothing under `~/.claude`, so Air registers no second row for them.
- **Shared items.** The plugin prepares that folder at IDE start, with the same links as the other accounts: `skills`, `agents`, `commands` and `plugins`, and a `CLAUDE.md` that imports `@~/.claude/CLAUDE.md`. The `--settings ~/.claude/settings.json` flag applies to it too.
- **Configuration.** New installs get that folder as the default account's `configDir`. An older file with `null` is migrated once, on load. A `configDir` edited by hand is kept.
- **Sign-in.** The folder starts signed out. The user clicks **Sign In…** once. A notification on the first start after the upgrade says so. Credentials are never read, copied or linked.
- **Old chats.** The bridge treats `~/.claude` as the legacy folder of the default account. Its chats stay listed under the default agent. When one is opened, its transcript is copied to the new folder and resumed there. The copy in `~/.claude` is never deleted at that step, because a terminal or Claude Desktop may still use it. If the same chat exists in both folders, the list shows the new folder's copy. If the copy fails, the chat does not start, so no new session forks silently.
- **Delete.** Deleting a chat in the plugin also deletes its copy in `~/.claude`, as before.

## Alternatives Considered

- **Hide the row through Air's internals.** Not allowed. AGENTS.md forbids depending on Air's internal modules, and it would break with Air updates.
- **`--no-session-persistence`.** It loses resume, so the chat cannot be continued.
- **Move the transcript after each turn.** Air registers a transcript within about 1 s, so the row would still appear.
- **Keep only a README warning (ADR-003).** Deleting the row still deletes the shared transcript, so the chat is lost.

## Consequences

- The default account needs one **Sign In…** after the upgrade.
- `~/.claude.json` no longer applies to the default account, as it already does not for the other accounts. That includes user-scope MCP servers and per-project trust. (Since [ADR-022](022-terminal-mcp-servers-per-account.md), the user-scope MCP servers reach each account again, through `--mcp-config`; per-project trust still doesn't.)
- A chat opened from `~/.claude` continues only in the new folder. Its copy in `~/.claude` is kept and not updated, so the two copies diverge.
- Sign Out of the default account no longer signs out the terminal `claude`. The terminal and Claude Desktop keep using `~/.claude`.
- The native row of a chat created before the upgrade stays until it is deleted. After the chat is opened in the plugin, deleting that row removes only the old copy in `~/.claude`.
- The ADR-009 cleanup of the origin no longer applies to the default account. It still applies to an account whose `configDir` is set by hand to `~/.claude`.
- A chat created before the upgrade and later moved to another account keeps its copy in `~/.claude` and its native row in Air, because the cleanup of ADR-009 no longer applies to the default account. Deleting the chat in the plugin removes that copy.
- A `null` `configDir` is migrated only for the default profile. A hand-edited profile with `null` still runs claude on `~/.claude`.

## Non-Obvious Constraints

- This decision relies on Air watching only `~/.claude/projects/<cwd>/`, as the watcher start line in `idea.log` on 2026-12-15 shows.
- The native row follows the file. On 2026-12-15, Air dropped a native row 0.6 s after its transcript left `~/.claude` (the ADR-009 check, A13 in `docs/manual-test.md`).
- Most code tests `configDir == null`, not the default id. Now `null` appears only in old files, which are migrated on load. A `Profile.isDefault` that still means "uses `~/.claude`" is a bug.
- Login is per folder. On macOS the Keychain entry is keyed by the folder ([ADR-004](004-claude-chat-multi-account.md)), so the new folder needs its own sign-in.
- If the plugin loads without an IDE restart, the folder and links are created at the next start or with **Repair Sharing**. Until then, `claude` creates an empty folder with no skills.
