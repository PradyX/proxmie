# First-version validation and macOS release

The initial target is **macOS**, using a direct API token against the designated
**Proxmox VE 9.2.3** server. This is a local development release; broader server
versions, platforms, public distribution and notarization have not been validated.
Firebase remains deferred and disabled by default.

## Available workflows

- Welcome → server URL → correctable address hint → optional local fallback →
  token help/entry → explicit certificate trust → connect and save.
- Home, Nodes and Guests show live inventory and current nullable metrics, with
  search/filter, manual refresh and clear partial/last-known values.
- Home → Storage and backups shows mount capacity, recent server-wide backup
  tasks and token-visible files with independent manual reads.
- Guest Start/Graceful shutdown and local Activity use confirmations, scoped
  permissions, a secure journal and task tracking. Live operation acceptance is
  still pending; use the read-only token for normal monitoring.

Guides: [Connection setup](phase-two.md), [live data](phase-three.md),
[storage and backups](storage-and-backups.md), [guest actions](guest-actions.md).

## Build and open locally

```sh
flutter build macos --release
```

The app is `build/macos/Build/Products/Release/Proxmie.app`. For a local ZIP:

```sh
bash tool/package_macos_release.sh
```

Quit the debug app before opening the release app; use the existing VS Code run
configuration for development. This uses the project's existing signing. A
development rebuild or different executable signature can cause macOS to request
Keychain access again. Enter the Mac login password only in the macOS prompt and
use **Always Allow** when appropriate. No password or API secret belongs in chat.

The helper accepts the project's local ad-hoc build, stages a copy and verifies
its nested signature. If the outer resource seal is stale, it re-seals the copied
outer app with the same ad-hoc identity while preserving its entitlements and
requirements. Project signing and the original build are unchanged. It requires
`rg`, already used in this project's development workflow. The ZIP is
`build/releases/Proxmie-0.1.0-macos.zip`.

Building and packaging do not establish fresh installation, Gatekeeper acceptance
or restoration under a different signing identity.

## Local validation — 2026-10-02

Clean Flutter analysis and **114 tests** pass. Release macOS and JavaScript web
builds pass. The local ZIP is approximately 20 MB; the extracted app passes
`codesign --verify --deep --strict` and contains Intel/Apple Silicon architectures.
The copied outer app was re-sealed after the original build's resource seal failed
verification; nested frameworks were not re-signed. Signing settings are unchanged.

An isolated native Keychain host verified a synthetic operation journal, restored
an interrupted submission as uncertain, and preserved unsupported schema bytes.
Its test item was removed, with zero network requests. The normal `lib/main.dart`
debug artifact was rebuilt afterward; no replacement monitoring instance was
launched. Real operation/release restart acceptance remains pending.

## Acceptance still requiring a real environment

- Review populated native guest/storage views; fixture rendering is already tested.
- On the initial platform, test a physical primary-route outage with the verified
  local network available, then both routes unavailable, and recovery. Controlled
  route failures against the real backup have passed; physical outages have not.
- Open the release app, allow Keychain if needed, reconnect/restart, and verify
  disconnect/removal. Prior native checks used isolated saved-state copies and
  preserved the user's original token; do not remove a real setup casually.
- Use an expressly authorized disposable guest to verify actual start and clean
  shutdown, task results and native journal restoration. Keep production guests
  and token permissions unchanged until that environment is designated.

Intermittent TLS/read failures and Proxmox browser slowness remain undiagnosed.
The client reports observed errors without attributing a network or server cause.
Phase 4 field acceptance and Phase 5 live-operation acceptance stay open until
these checks are actually performed. The subsequent feature backlog has no
defined phase scope and is not treated as a completed release.
