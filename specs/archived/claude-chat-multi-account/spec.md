# Feature Specification: Claude in the Air chat with multiple accounts

**Feature Branch**: `claude-chat-multi-account`
**Input**: User request in the Claude Code chat on 2026-12-13: use Claude in JetBrains Air through the IDE interface instead of the terminal, switch quickly between accounts with one tab per account, and have the interface in English and Portuguese.

## Context and Understanding

JetBrains Air (plugin "Air in IDEs", built into JetBrains IDEs from 2026.3 and a replacement for AI Assistant, which stops receiving support on 2027-01-08) offers two ways to use Claude:

- **Chat**: accepts only JetBrains AI or an Anthropic API key. According to JetBrains, the Claude subscription does not work there because the chat uses an SDK integration, and Anthropic's terms do not allow subscriptions in that case ([Air: Claude subscription](https://www.jetbrains.com/help/air/air-in-ides-claude-subscription.html)).
- **Terminal**: runs Claude Code in an editor tab and accepts login with the subscription, but the interaction is the terminal's.

The user has two Claude accounts, one personal and one professional, and wants:

1. talk to Claude through the IDE's chat interface using their own subscription, without the terminal screen;
2. have tabs open at the same time, each one tied to an account, to work on personal and professional projects in parallel;
3. switch accounts quickly;
4. have the plugin's interface in English and in Portuguese.

Today, to use two accounts you have to sign out and sign in again (`/login`) or keep separate terminals, and neither of the two gives the IDE chat interface.

**Terms restriction** (verified in [Claude Code: Legal and compliance](https://code.claude.com/docs/en/legal-and-compliance) on 2026-12-13):

- **Allowed:** the person signs in with their own subscription in the unmodified Claude Code binary.
- **Prohibited:** product developers offering the Claude.ai login, forwarding third-party requests with plan credentials, or collecting, storing or brokering Claude.ai credentials and session tokens. The login must end in Anthropic's own flow.
- **Plan limits:** the announced limits of the Pro, Max and Ultra plans assume "common and individual use of Claude Code and the Agent SDK".
- **Team account:** follows the Commercial Terms.

That is why the feature runs the official binary, never touches credentials, and follows the distribution rules of Decision 2.

## Feature Description

A plugin for JetBrains IDEs with Air that:

- registers in Air one "Claude" agent per configured account (for example "Claude · Personal" and "Claude · KSFREITAS");
- uses Air's native chat, without a chat window of its own;
- runs the Claude Code installed on the machine, without modifications, with each account's login isolated from the others.

The person opens a chat tab choosing the account, keeps tabs of different accounts open at the same time and sees in each tab which account is in use. An account manager lets them add, rename, remove, sign in and sign out of each account; signing in opens Anthropic's official login flow. The whole plugin interface exists in English and in Brazilian Portuguese.

The value is in working on personal and professional projects in the same IDE, with the chat interface (diffs, editor context, session history), without mixing billing or history between accounts and without the friction of switching logins.

## Requirements *(mandatory)*

### Proposed solution

- **US-001**: As a developer, I want to talk to Claude Code through the IDE's chat interface using my subscription, so that I don't depend on the terminal interface.
- **US-002**: As a developer with more than one Claude account, I want to register each account with a name of my own (for example "Personal" and "KSFREITAS"), so that I can choose between them without memorizing paths or commands.
- **US-003**: As a developer, I want to open a chat tab tied to an account and keep tabs of different accounts open at the same time, so that I can work on a personal and a professional project in parallel.
- **US-004**: As a developer, I want to see in each tab which account it uses, so that I don't spend the quota of the wrong account.
- **US-005**: As a developer, I want to sign in and out of each account through Anthropic's official login inside the plugin, without opening a terminal.
- **US-006**: As a developer, I want the open project to already suggest the right account, so that I don't have to choose it every time.
- **US-007**: As a developer, I want the plugin interface in English or Portuguese.

### Functional Requirements

- **FR-001**: The system MUST allow talking to Claude Code in Air's native chat, without showing the Claude Code terminal interface, registering one agent per profile.
- **FR-002**: The system MUST run the official Claude Code binary installed on the machine, without modifying it or disabling any of its authentication methods.
- **FR-003**: The system MUST allow adding, renaming and removing account profiles, each with a display name.
- **FR-004**: The system MUST keep each profile's login and session history isolated from the others, so that signing in or out of one profile does not affect the others, and MUST share among the profiles the global instructions (user's CLAUDE.md), the skills and the plugins of Claude Code.
- **FR-005**: The system MUST allow simultaneous sessions of different profiles in the same IDE window, each session tied to the profile chosen when it was opened. (Amendment 2026-12-15: the **Account** selector can move the session to another profile; see `specs/switch-chat-account.md`.)
- **FR-006**: The system MUST show the name of the profile in use in each tab or session.
- **FR-007**: The system MUST allow opening a new session by choosing the profile in at most two actions.
- **FR-008**: The system MUST start a profile's login through Anthropic's official flow (browser and Claude Code's own `/login`) and MUST NOT read, copy, store, log or transmit credentials or session tokens.
- **FR-009**: The system MUST show the login state of each profile (connected, disconnected, expired) and offer login when needed.
- **FR-010**: The system MUST present all of its own interface texts in English and in Brazilian Portuguese, always following the language set in the IDE (English when the IDE language is neither of the two), without a language setting of its own.
- **FR-011**: The system MUST work on Windows, macOS and Linux.
- **FR-014**: The system MUST follow the interface guidelines and conventions of the JetBrains platform (components, settings, notifications, internationalization), without visual standards of its own.
- **FR-012**: The system MUST warn, without blocking, when Claude Code is not installed or is on an unsupported version, indicating how to install or update it.
- **FR-013**: The system MUST remember the last profile used in each project and suggest it when opening a new session, and MUST allow pinning a default profile per project.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: With two profiles connected to different accounts, two sessions open at the same time in the same window each answer through their own account, checked by the `/status` (or equivalent) of each session and by the usage of each account.
- **SC-002**: Opening a new session in an already connected profile takes at most 2 actions and less than 5 seconds until the chat accepts the first message.
- **SC-003**: An inspection of the plugin's storage, settings and logs finds no Claude token, cookie or credential.
- **SC-004**: The hash of the Claude Code binary is the same before and after installing and using the plugin.
- **SC-005**: 100% of the plugin's interface texts have an English and a Brazilian Portuguese version.
- **SC-006**: Signing out of one profile does not disconnect any other profile, checked by the state shown in the manager and by a session open in the other profile.
- **SC-007**: Global instructions, skills and plugins added to Claude Code are available in all profiles without an extra step.
- **SC-008**: Criteria SC-001 to SC-006 pass on Windows, macOS and Linux.

## Clarification Needed

None pending. The decisions are recorded below.

## Decisions

User answers on 2026-12-13:

1. **Interface:** Air's native chat, with one agent per profile. No chat window of its own.
2. **Distribution:** public (open source and JetBrains Marketplace), so that other people can use it, without violating Anthropic's or JetBrains' terms. Reviewed by the user on 2026-12-13, after the initial decision for personal use. Mandatory rules:
   - run only the official `claude` binary, installed by the user, without modifying it or disabling any of its login methods;
   - each user signs in with their own account through Anthropic's flow; the plugin never reads, stores, logs or transmits credentials and does not pay, resell or broker usage;
   - name, icon and identifier of the plugin without "Claude", "Anthropic" or JetBrains trademarks; the text may say that it runs Claude Code;
   - README and Marketplace page warn that the plugin is not official and not endorsed by Anthropic or JetBrains, and that each person uses their own account, subject to Anthropic's terms;
   - before publication, ask Anthropic for written confirmation (contact given on the terms page for authentication methods). Publication depends on that answer; development does not.
3. **Isolation:** login and history separated per profile; global instructions, skills and plugins shared.
4. **Language and conventions:** always the IDE's default and conventions; the language follows the IDE's, with no setting of its own.
5. **Project profile:** remember the last profile used in each project and allow pinning a default.
6. **Platforms:** Windows, macOS and Linux.
7. **Professional account:** it belongs to the Team plan, and the user is the administrator or already has approval for this use.
8. **Bridge with Claude Code (path B):** the plugin talks directly to the official `claude` binary through the documented programmatic mode (input and output in stream-json), without the Agent SDK and without the `claude-agent-acp` adapter. The side that talks to the Air chat (ACP) is implemented by the project itself. Reasons: the subscription login works with the official `claude`, and the design fits the "product that runs Claude Code without modifications" that Anthropic's terms allow, serving both personal use and a possible publication.

## Notes

- **Main technical risk:** with path B (Decision 8), the project's own bridge must cover what the ready-made adapter would do: messages, tool permission requests, edit diffs and session resumption. The design must confirm which parts of the `claude` programmatic mode are documented and stable, mainly the permission request.
- **Account isolation:** Claude Code stores configuration and credentials in a config directory that can be changed through an environment variable. This indicates that each profile can have its own config directory. The design must confirm on each platform where the token is kept (on macOS it may go to the Keychain, and not to the directory) and how to share CLAUDE.md, skills and plugins between different directories (Decision 3).
- **Custom agents in Air:** Air accepts custom ACP agents through `acp.json` (`C:\Users\<usuário>\.jetbrains\acp.json`, key `agent_servers`), but it requires restarting the IDE after editing. This affects FR-007 if registering a profile requires a new entry.
- **Stability:** Air's documentation says it is "in active development"; the plugin API and the `acp.json` format may change.
- **Usage posture:** the feature starts from the unmodified binary and from the login through Anthropic's flow. Any decision that departs from this (asking for a token, storing a credential, using the Agent SDK) must be reviewed against the terms.
- **Name:** the repository `air-claude-accounts` was created before the decision to publish; the public name of the plugin and of the published repository cannot contain "Claude" or "Air" (see Decision 2).
- **KSFREITAS conventions:** comments in English; strings in Portuguese marked with `// I18N`.
