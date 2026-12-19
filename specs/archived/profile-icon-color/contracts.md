# Contracts: Per-account mascot color

## Data Models

### Profile (`profiles.json`, `profiles[]`)

Purpose: one Claude account. New attribute:

| Field | Type | Rule |
|---|---|---|
| `iconColor` | string | One of `orange`, `blue`, `green`, `purple`, `rose`, `gray`. Missing, null, non-string or unknown values read as `orange`; the file is not rewritten just to add it. |

Written by `ProfileStore.add` (first key not used by another account, `orange` when all are taken) and `ProfileStore.setIconColors`. Unknown fields stay as they are; plugin 0.1.42 and older ignore the field.

```json
{
  "version": 1,
  "claudePath": null,
  "promptSuggestions": false,
  "profiles": [
    { "id": "default", "name": "Personal", "configDir": "~/.cc-agents-seats-for-air/profiles/default/claude", "createdAt": "2026-12-13T12:00:00Z", "useTerminalMcp": true, "iconColor": "orange" },
    { "id": "codebit-3fa1", "name": "Codebit", "configDir": "~/.cc-agents-seats-for-air/profiles/codebit-3fa1/claude", "createdAt": "2026-12-14T09:00:00Z", "useTerminalMcp": true, "iconColor": "blue" }
  ]
}
```

### MascotColor (`shared`)

Order: `orange #D4704F`, `blue #2F80ED`, `green #2B8C1A`, `purple #B852A8`, `rose #D63E6E`, `gray #8C8C8C`. Invariants checked by `MascotColorTest`: WCAG contrast ≥ 3.0 against `#FFFFFF`, `#F7F8FA`, `#1E1F22`, `#2B2D30`; CIEDE2000 ≥ 8.0 between every pair, under normal vision and Machado 2009 protanopia, deuteranopia and tritanopia (severity 1.0).

## API Contracts

### `GET /cc-agents-seats/<version>/icon.svg` and `GET /cc-agents-seats/<version>/icon-<key>.svg` (local catalog server, 127.0.0.1)

- `<version>` matches `[0-9A-Za-z][0-9A-Za-z._+-]*` (any version, ADR-014 update of 2026-12-17).
- `icon.svg` → the orange mascot; `icon-<key>.svg` → the mascot with its single fill set to the key's hex. `200`, `Content-Type: image/svg+xml`.
- Unknown key → `404`. Nothing published yet → `404`. Non-GET → `405`.
- Every variant passes the existing well-formed checks (root `svg`, `xmlns`, `viewBox`, no comments, script, `onload` or DOCTYPE).

## Integration Contracts

### Catalog entry (`registry-<hash>.json`, `agents[]`)

| Account color | `version` | `icon` |
|---|---|---|
| `orange` | `<pluginVersion>` (unchanged) | `http://127.0.0.1:<port>/cc-agents-seats/<pluginVersion>/icon.svg` (unchanged) |
| other `<key>` | `<pluginVersion>+<key>` | `http://127.0.0.1:<port>/cc-agents-seats/<pluginVersion>+<key>/icon-<key>.svg` |

`distribution.binary.<platform>.archive` keeps the plugin-version URL. An all-orange account list produces the same bytes, and so the same file name, as plugin 0.1.42. (The exact suffix format is confirmed by the Phase 1 spike.)

### Chat tab color

`AccountColorIndex.colorOf(agentId, sessionId)`: `session-accounts.json` `pending` if it is a known profile, else `account` if known, else the profile of the catalog agent id, else none (base icon kept).

## State Transitions

```
profile color [orange] --pick + Apply--> [blue]   : catalog version 0.1.42 -> 0.1.42+blue, tabs/widget repaint
profile color [blue]   --pick + Cancel--> [blue]  : nothing written
chat tab [account A color] --Account select B--> [B color] (within ~0.5 s, from pending)
chat tab [B color] --switch fails (cancelSwitch clears pending)--> [A color]
```
