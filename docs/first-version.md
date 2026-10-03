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
  permissions, a secure journal and task tracking. One authorized CT100 shutdown/Start
  cycle is verified; use the read-only token for normal monitoring.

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

## Android UI build

```sh
flutter build apk --release
```

The APK is `build/app/outputs/flutter-apk/app-release.apk`. The current build is
also copied to `build/releases/Proxmie-0.1.0-android.apk`. It uses the existing
debug signing key for local installation; store release signing is unconfigured.
Real connection support is currently enabled only on macOS. Demo/sample mode
was removed from the source on 2026-10-03; unsupported platforms show macOS
availability guidance. Android device installation, secure-storage migration
and live runtime behavior remain untested.

## Sample-free release refresh — 2026-10-03

Product demo/sample mode was removed at the user's request. Clean Flutter
analysis and all **117 tests** pass. Current source passes release macOS, APK
and JavaScript web builds. Local artifacts were refreshed at the paths above:
the 20,502,074-byte macOS ZIP passes extracted deep/strict signature verification;
the 56,068,012-byte APK passes signature verification with its existing local
debug key. Signing settings and dependency versions are unchanged.

The first APK build with `--no-pub` encountered stale development plugin
registration. A standard `flutter build apk --release` regenerated release
plugin metadata and passed without source/SDK/dependency changes. Use the normal
release command when switching from development tooling so Flutter can exclude
development-only native plugins correctly.

The already-running macOS debug process was updated without launching the release
app. Its saved real connection and two completed operation records restored.
Native widget inspection confirmed the cleaned Settings and 17 real VM/LXC
cards; the hidden app kept polling paused and values last-known. No live power
operation or release installation was performed. Android/web still display
availability guidance because real connection support remains macOS-only.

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

## Requested rebuilds and live read-only check — 2026-10-02

Release APK and macOS builds both passed after the wordmark correction. APK
metadata reports **Proxmie**, **com.prady.proxmie**, version **0.1.0**, minimum
Android API 24, and arm64-v8a/armeabi-v7a/x86_64 binaries. Its signature verifies;
the 56.4 MB APK uses the existing debug key. The 20.6 MB macOS ZIP passes extracted
deep/strict signature verification and contains x86_64/arm64. Both bundled SVGs
match the corrected production source. Build success is not device/installation
validation. Existing Kotlin-plugin migration and Cupertino font warnings remain;
no dependency or signing settings were changed for these builds.

No native app was running when this check began. One normal macOS debug instance
was launched and restored the saved connection; that same instance was used for
all live reads. CT100 initially read as running, and real action preflight denied
missing VM.PowerMgmt. The user then selected **Keep access read-only**. A later
fresh inventory omitted CT100 and its status GET was permission-denied. Root audit
and version reads still worked. No power request, permission change or operation
journal entry was made. CT100’s state at that check could not be verified with the token.

## Authorized CT100 cycle and corrected help — 2026-10-02

The user renewed the CT100 test request, superseding the previous read-only-only
choice for this exact test. Effective audit/power grants were verified after role
correction. In the existing app, a graceful shutdown and Start each completed
with matching stopped/OK server tasks; authoritative status GETs verified stopped
then running. The real journal reloaded both completed records in the same process.
No other guest action, force stop, ACL write or duplicate submission occurred.
Full application-restart restoration and Heimdall HTTP-service health were not
validated. See [guest actions](guest-actions.md) for the scope and evidence.

The in-app guide now includes VM.Audit in the scoped power role so guest-path
ACLs retain read visibility. Clean analysis and all 114 tests pass. Refreshed
release APK/macOS builds pass, APK signature verification passes, and the extracted
macOS package passes deep/strict verification with x86_64/arm64. Both packaged
wordmarks still match the corrected SVG. The packaging helper re-sealed only its
staging copy's outer app. Signing and Android's macOS-only live-connection gate
are unchanged; these are local builds without fresh installation validation.

## Acceptance still requiring a real environment

- Review populated native guest/storage views; fixture rendering is already tested.
- On the initial platform, test a physical primary-route outage with the verified
  local network available, then both routes unavailable, and recovery. Controlled
  route failures against the real backup have passed; physical outages have not.
- Open the release app, allow Keychain if needed, reconnect/restart, and verify
  disconnect/removal. Prior native checks used isolated saved-state copies and
  preserved the user's original token; do not remove a real setup casually.
- Restore real operation history after a full app restart and verify live
  failure/delay recovery on an explicitly authorized target. The CT100
  shutdown/Start happy path and same-process secure journal reload now pass.
  See [guest validation](guest-actions.md); this does not authorize more actions.

Intermittent TLS/read failures and Proxmox browser slowness remain undiagnosed.
The client reports observed errors without attributing a network or server cause.
Phase 4 field acceptance and the remaining Phase 5 restart/failure checks stay
open until actually performed. The subsequent feature backlog has no
defined phase scope and is not treated as a completed release.
