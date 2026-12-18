# Feature Specification: Agent Seats connector in Air, with the Claude icon

**Feature Branch**: `air-agent-connector`
**Input**: User request in the Claude Code chat on 2026-12-13, with screenshots of Air's Agents screen: turn Agent Seats into its own connector, with the Claude icon and with the settings inside it.

## Context and Understanding

Today Agent Seats (feature `claude-chat-multi-account`) registers the agents by writing entries to `~/.jetbrains/acp.json`, one per account plus the "Automatic". From the 2026-12-13 screenshots, the result in Air is:

- **Session selector:** the agents appear as "Claude Code · Automatic" and "Claude Code · Personal", with the generic icon that Air gives to custom ACP agents, not with the Claude icon.
- **Agents screen (Manage Agents):** there is no Agent Seats card. The cards are in three sections:
  - Featured: Junie, Claude, Codex and GitHub Copilot, each with an on/off switch and "Chat" and "Terminal" rows.
  - Installed: agents from the ACP registry that are already installed.
  - Available: catalog of the ACP registry.
- **Settings:** they are far from the agent. The account list, the login and the path of `claude` are in Settings > Tools, and the project account is in the project settings.

The user wants Agent Seats to appear as a connector, like the cards on the Agents screen:

1. its own card with the Claude icon;
2. the Claude icon also in the session selector;
3. the plugin settings accessible from inside that card.

The user had already asked for this three times before this spec.

**What is already known about Air** (local research in the IntelliJ IDEA 2026.2 jars, Air 263.8311.190, on 2026-12-13):

- The native agents (claude, codex, junie, github-copilot, opencode, pi) register through the extension point `com.intellij.air.agent`, declared in `air-plugin.jar!/META-INF/plugin.xml`. The declaration of each agent has a name and an icon (Swing `Icon`) of its own type (`OWN`) or stand-in (`STAND_IN`).
- This extension point and its classes are an internal API (`@ApiStatus.Internal`) of an EAP version. They may change on every Air update.
- The Featured list is fixed in Air's code. No plugin gets into it.
- The Agents screen accepts a single management provider, the ACP one. A second provider leaves the screen with none, so this path is closed.
- The extension point `com.intellij.air.settingsContributor` exists, with a description and settings per agent. It may be the way to reach the settings inside the card, but it was not tested.
- `acp.json` has no icon key. Agents coming from it always get the stand-in icon.
- Not yet verified:
  - whether an agent registered through this extension point gets a card on the Agents screen, and in which section;
  - whether it can reuse Air's native ACP chat.

**Project rules that still apply** (AGENTS.md):

- only the official `claude` binary, unmodified;
- no Claude Agent SDK and no `claude-agent-acp`;
- login only through `claude auth login`;
- no credential read, copied or logged;
- no process call on the EDT.

The AGENTS.md rule that forbids "Claude" in public icons conflicts with this request. The user decided to use the Claude icon; see Clarification 6.

## Feature Description

Agent Seats becomes a first-class agent in Air:

- **Card:** appears on the Agents screen with the Claude icon, the connector name, an on/off switch and one row per account, plus the "Automatic" row.
- **Session selector:** each account appears with the Claude icon.
- **Settings in the card:**
  - add, rename and remove accounts;
  - sign in and out of each account through the official flow (`claude auth login`);
  - see the login status of each account;
  - set the `claude` binary in use;
  - choose the account of the current project.
- **Chat:** everything that already works stays the same (native chat, several accounts in parallel, Automatic mode, permissions, skills in `/` and `$`).

If the installed version of Air no longer has the internal API in use, the plugin automatically falls back to the current mode through `acp.json` and warns the person. The person is not left without the agents.

## Requirements *(mandatory)*

### Proposed solution

- **US-001**: As a user, I want to see an Agent Seats card on Air's Agents screen, with the Claude icon, to recognize and manage the connector like the other agents.
- **US-002**: As a user, I want each account agent and the Automatic one to appear with the Claude icon in the session selector.
- **US-003**: As a user, I want to manage the accounts (add, rename, remove, sign in, sign out, see the login status) from inside the card, without opening Settings.
- **US-004**: As a user, I want to choose in the card the current project's account, used by the Automatic mode.
- **US-005**: As a user, I want to turn the connector on and off with the card's switch. When off, its agents disappear from the selector.
- **US-006**: As a user, I want to keep using the plugin if an Air update breaks the internal API: the plugin goes back to the `acp.json` mode and tells me.
- **US-007**: As a user, I want all the new interface in English and in Brazilian Portuguese, according to the IDE language.

### Functional Requirements

- **FR-001**: The system MUST register the connector in Air so that it has its own card on the Agents screen, in a section other than Featured (see Clarification 1).
- **FR-002**: The card MUST show the Claude icon, the connector name, the on/off switch and one row per account, plus the "Automatic" row (see Clarifications 2 and 3).
- **FR-003**: The connector's agents MUST appear in the session selector with the Claude icon.
- **FR-004**: The Claude icon MUST be obtained at runtime from Air itself, without embedding the logo file in the plugin. If Air does not offer it, the system MUST use an own Agent Seats icon (see Clarification 6).
- **FR-005**: The card MUST give access to all the plugin settings: account list with add, rename and remove; sign in and out through `claude auth login`; login status; path of `claude`; current project's account (see Clarification 4).
- **FR-006**: Opening a conversation through a connector agent MUST use Air's native chat and keep everything that already works:
  - one account per agent and several accounts in parallel;
  - Automatic mode;
  - permission requests;
  - skills in `/` and `$`;
  - announcement of the account in use.
- **FR-007**: When the native registration works, the system MUST avoid duplicate agents in the selector (see Clarification 7).
- **FR-008**: If Air's internal API does not exist or fails to load, the system MUST register the agents again through `acp.json` and show a notification explaining the reason.
- **FR-009**: The system MUST keep following the security rules of AGENTS.md:
  - official binary, unmodified;
  - no SDK and no `claude-agent-acp`;
  - login only through the official flow;
  - no credential read or logged;
  - no process on the EDT.
- **FR-010**: All new texts MUST exist in English and in Brazilian Portuguese.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: After installing the zip and restarting Air, the Agent Seats card appears on the Agents screen with the Claude icon, without any manual edit.
- **SC-002**: In the session selector, 100% of the Agent Seats agents appear with the Claude icon, and none appears twice.
- **SC-003**: Adding a new account and starting its login takes at most 4 clicks from the Agents screen, without opening Settings.
- **SC-004**: The manual script in `docs/manual-test.md` and all the automated tests pass the same as before the change: chat, several accounts, Automatic, permissions and skills.
- **SC-005**: In an Air without the internal API (simulated in a test), the agents remain available through `acp.json` and the person receives a single notification.
- **SC-006**: No new interface text is left without a translation in English and in Brazilian Portuguese.

## User decisions (2026-12-13)

- **Card section:** the section that Air gives to plugin agents (Clarification 1, option A).
- **Card name:** "Claude Code - Air Claude Accounts" (Clarification 2).
- **Format:** one card with one row per account plus "Automatic" (Clarification 3, option A).
- **Settings:** all accessible from the card, with the page in Settings as a shortcut and fallback (Clarification 4, option A).
- **Fallback:** automatic return to `acp.json` (Clarification 5, option A).
- **Icon:** the Claude icon read from Air at runtime, with an own icon as fallback; exception recorded in AGENTS.md; no Marketplace without written authorization from Anthropic (Clarification 6, option A).
- **Duplicates:** no entries in `acp.json` while the native registration works (Clarification 7, option A).
- **Project name:** the plugin is now called only "Air Claude Accounts", everywhere visible, in the identifier, the packages and the data folder (US-008).
  - The user wrote "Air Cloud Accounts" and, in the same message, "Air Claude Accounts". The second one applies, which is the repository name (`air-claude-accounts`).
  - "Agent Seats" is removed from everything.
- **Autonomy:** the user asked to go on with design, plan and implementation to the end, making the decisions without waiting for answers.

### Requirements added by the rename

- **US-008**: As a user, I want the plugin to be called only "Air Claude Accounts" everywhere, including in the data folder.
- **FR-011**: The name "Agent Seats" MUST be removed from all visible texts, the plugin name, the plugin identifier, the packages, the bridge jar name and the data folder.
- **FR-012**: The data folder MUST become `~/.air-claude-accounts`. On the first run, if `~/.agentseats` exists and the new folder does not, the system MUST move the old folder to the new one without reading or changing credential files, keeping the accounts' logins.
- **FR-013**: The `acp.json` entries written by the old version (bridge `agentseats-bridge.jar`) MUST be recognized and removed or replaced, without leaving duplicates.

## Clarification Needed

All answered on 2026-12-13; see "User decisions".

1. **Card section.** Featured is fixed in Air's code. Should the card go to the section that Air gives to agents registered by a plugin (probably Installed)? Recommended: accept that section.
2. **Card name.** "Claude Code (Agent Seats)", "Agent Seats" or another? Recommended: "Claude Code · Agent Seats", which follows the pattern of the current agents.
3. **Card format.** Recommended: a single card, with one row per account plus "Automatic". The alternative is one card per account.
4. **Settings.** Recommended: the card opens all the settings, and the page in Settings keeps existing as a shortcut, because it serves as a fallback if the internal API changes. The alternative is to remove the Settings page.
5. **Fallback through `acp.json`.** Recommended: automatically return to the current mode when the internal API is missing, as described in FR-008.
6. **Claude icon.** The user asked for the Claude icon, and this goes against the icon rule of AGENTS.md. Recommended:
   - use the Claude icon that Air itself already ships, read at runtime, and an own icon when it does not exist;
   - update AGENTS.md to record the exception;
   - do not publish on the Marketplace with this icon without written authorization from Anthropic.
7. **Agents in `acp.json` when the native registration works.** Recommended: remove the Agent Seats entries from `acp.json` so as not to duplicate the selector, and recreate them only in the fallback mode.

## Notes

- **Main technical risk:** it is not yet known whether the extension point `com.intellij.air.agent` lets a plugin reuse Air's native ACP chat or whether it requires assembling the session from scratch. The research was interrupted at the user's request. `/codeadvisor-dev:design` must close this point first. If the chat cannot be reused, the scope grows considerably.
- **Card section:** the design must also confirm whether an agent registered by a plugin gets a card and in which section. The native ones get a card because they are on the fixed list.
- **Internal API:** it changes without notice. The design must isolate its use in a small module, loaded optionally, so that a break does not bring down the plugin.
- **Marketplace:** it usually refuses plugins that use an internal API. Until there is a public API, distribution tends to be through the zip.
- **Settings in the card:** `com.intellij.air.settingsContributor` is the candidate. If it does not work, the card may get an item in the "⋮" menu that opens a plugin dialog.
