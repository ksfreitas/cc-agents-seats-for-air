# ADR-014: Accounts as Air agents through a local merged catalog, with a signed official base

**Status:** Accepted
**Date:** 2026-12-15
**Feature:** air-plugin-only-connector (catalog mode)
**Spec:** [Archived spec](../../specs/archived/air-plugin-only-connector/spec.md)

## Context

Since [ADR-005](005-air-agent-connector.md), each account is registered only through `~/.jetbrains/acp.json`. Air shows those agents with its generic icon, without a card on the Agents screen and without the native chat, because Air gives the native chat only to ids of the official registry (`acp.registry.*`). Getting a plugin into the Agents screen the normal way means a pull request to the public registry repository, and the owner does not want to depend on that. The plugin also cannot use Air's internal registration modules, and [ADR-013](013-marketplace-clean-build.md) removed the last reflection on them.

Inspection of Air 263.8311.190 on 2026-12-15 (read-only, no runtime test) found:

- Two Registry keys that change where Air reads its catalog, both applied without a restart: `air.acp.registry.path` (a local JSON file, with the highest precedence) and `air.acp.registry.url` (a JSON or signed ZIP URL). JetBrains does not document either one.
- The catalog accepts `binary` and `npx` distributions. The `local` distribution is not read from the catalog.
- The default catalog is a signed ZIP from `resources.jetbrains.com` with `registry.json`, `registry.json.asc` and `keys.gpg`.
- The key replaces the catalog instead of merging with it. This is inferred from the key's description and not confirmed in the bytecode.

## Decision

- The plugin writes a local catalog file, `registry-<hash>.json`, that holds the whole official `registry.json` plus one `binary` entry per account. It points `air.acp.registry.path` at that file through the public `Registry` API, and only `AirRegistryKey` does this.
- Each account entry uses `binary` with an absolute `cmd` (the IDE's Java) and the same `args` as in `acp.json` (`-jar <bridge> --profile <id>`). The `archive` and the `icon` are served by `LocalCatalogServer` on `127.0.0.1` only. The `sha256` is the hash of the minimal archive, which holds one `README.txt`.
- The official base is the signed ZIP, verified with OpenPGP. The JetBrains master key is embedded in the plugin and its fingerprint is checked on load. A subkey in `keys.gpg` is trusted only when the newest of its binding signatures that verifies with the master key (a newer one that does not verify is skipped) allows signing, carries a valid cross-certification by the subkey itself, and the subkey is neither revoked nor expired. Then `registry.json.asc` must verify over the exact bytes of `registry.json`. Any failure makes the copy invalid. The last valid copy is kept in `catalog/official/`.
- The mode is on by default and can be switched off in Settings. When a condition fails, the plugin falls back to `acp.json` (ADR-005), shows one notification per IDE session, and does not change a Registry setting that another source set.
- BouncyCastle (`bcpg-jdk18on`) is bundled, because the copy in the platform is internal.

## Alternatives Considered

- **Pull request to the official registry:** the owner declined it, and it depends on a third-party repository.
- **`local` distribution:** Air does not read it from the catalog.
- **`npx` or `uvx`:** needs a published package, which the owner declined.
- **Own server through the IDE's built-in web server (`httpRequestHandler`, port 63342):** public API, but the user can turn that server off, and its access rules change between versions. The plugin's own loopback server does not depend on it.
- **Copy Air's cache (`acp-agents\registry.json`):** an internal Air file that can go stale.
- **`air.acp.registry.url` pointing at the local server:** same effect, but the organization policy may also use that key.
- **Write Air's internal overlay file:** a private file, rejected.
- **Use the platform's BouncyCastle (`intellij.libraries.bouncy.castle.pgp`):** the module is `visibility="internal"`, rejected.
- **Keep `acp.json` only:** no card, no native chat, generic icon.

## Consequences

- Each account needs one **Install** click, on its first appearance under **Available**. The entries are not marked `"bundled": true`; the composer adds that flag only when it is switched on, and the engine leaves it off.
- `air.acp.registry.path` is not documented and may change or disappear in an Air update. The plugin then falls back to `acp.json` and tells the user.
- While the mode is active, the plugin opens one port on `127.0.0.1`. It answers `GET` for two fixed paths only.
- The plugin archive grows by about 1.5 MB, the estimate for the bundled BouncyCastle.
- Conversations keep working, because the bridge ties each chat to the `--profile` id and not to the Air agent id. Air binds each saved chat row to the `acp.json` agent id derived from the key, so removing the entries left rows that could not be deleted, and the catalog agent imported the same chats a second time. The plugin therefore keeps a legacy `acp.json` agent per account with the same key, running the bridge with `--legacy` (`session/list` is empty, `session/delete` keeps the transcript, and `session/new`, `session/load`, `session/resume` and `session/prompt` are refused), kept automatically for 14 days after the update (see ADR-015, Update 2026-12-16).
- The plugin cannot see whether Air accepted the catalog. FR-008 asks for a fallback when Air rejects it or the plugin's agents do not appear, but Air has no public API for either, so the plugin detects only its own failures. If Air rejects the catalog, the state stays Active. The way out is to clear **Show the accounts as connectors in Air** in Settings, which gives the accounts back to `acp.json`.
- The revocation of the master key and of the subkeys, and the expiry of the subkeys, come from `keys.gpg` in the same downloaded zip. The expiry of the JetBrains master key is not checked. There is no anti-rollback check: a validly signed `registry.json` older than the cached copy is accepted when it is downloaded, and replaces the cached copy.

## Non-Obvious Constraints

- Air reads the catalog file only when the value of `air.acp.registry.path` changes. The file name therefore holds the first 12 hex digits of the SHA-256 of its content (`CatalogComposer.fileName`). New content gives a new file and a new key value, and the older `registry-*.json` files are deleted.
- `air.acp.registry.path` has precedence over `air.acp.registry.url`, confirmed in the bytecode. Its precedence over the organization policy is not confirmed, and the plugin cannot see that policy.
- The plugin hands the key back on `appWillBeClosed` and on unload (`dispose`), and only when its value lies inside `catalog/` (or is a catalog file written on another machine or OS, because Settings Sync copies the key). A killed IDE process runs neither, so the key must be reset by hand (README, Catalog mode).
- Air installs a catalog agent by downloading its archive, and it checks the `sha256` when one is given. The archive is served and hashed at each start, and its URL contains the plugin version, so a new version gets a new URL.

- Superseded in part by [ADR-018](018-catalog-only-connector.md): the Settings option and the fallback to `acp.json` are gone; when the catalog cannot start, the state is `Failed` and the accounts are not in Air.

- Update 2026-12-17: the icon path accepts any version segment (`/cc-agents-seats/<version>/icon.svg`), because on the first start after an update Air reads the previous catalog, whose icon URL names the old version, and does not fetch the icon again after a 404. The archive stays at the published version only.
