# Proxmie project instructions

**Repository:** `PradyX/proxmie` — Flutter / Dart.
**Direction:** A Proxmox companion app with a modern, adaptive interface and useful monitoring and management workflows. ProxUI is a reference for product and UI ideas.
**Experience:** A helpful companion that greets, guides setup, suggests useful next steps, and explains recovery. See [Companion Experience](</Users/prady/Vault/Projects/proxmie/Companion Experience.md>) for the user-selected direction and the optional local fallback for Tailscale setup.
**Current state:** Phase 1 UI reviewed and refined. Phase 2 is validated for the user's macOS app and designated Proxmox VE 9.2.3 server, including secure API tokens, scoped trust and verified local fallback. Restart is user-confirmed; native disconnect/removal and controlled route-failure checks used isolated Keychain copies. Phase 3 Home/Nodes/Guests use shared live read-only inventory: the audited token now returns 1 node, 1 VM and 16 containers with metrics on both verified routes. The user selected read-only storage/backup visibility next, ahead of guest actions: capacity, recent server-wide backup tasks and token-visible file metadata are implemented. The existing native app returned 5 storage mounts, 2 backup-capable mounts, 6 reported-OK backup tasks and empty file lists; PVEAuditor can hide individual backup volumes. Inventory defaults to 60-second visible refresh, 3-minute freshness and at most 5-minute backoff; task/file lists load lazily with manual refresh. Native populated-file/guest-screen review, physical outages, release installation and broader compatibility remain unverified; intermittent TLS/read failures and browser slowness remain undiagnosed. Real profiles have no synthetic inventory; demos are session-only. See [Storage and backups](docs/storage-and-backups.md), [Live resources](docs/phase-three.md) and [Connection setup](docs/phase-two.md).

## Project knowledge

- Obsidian project directory: `/Users/prady/Vault/Projects/proxmie/`.
- Start with [Project Map](</Users/prady/Vault/Projects/proxmie/Project Map.md>) and [Proxmie](</Users/prady/Vault/Projects/proxmie/Proxmie.md>), then read the notes relevant to the task.
- [Code Repository](</Users/prady/Vault/Projects/proxmie/Code Repository.md>) records code landmarks and the starter's limitations. Inspect current code and tests before relying on these pointers.
- [Road Map 1](</Users/prady/Vault/Projects/proxmie/Road Map 1.md>) follows the user-selected order: product UI with demo data, one real server connection, live read-only screens, then a dependable first version. [Road Map 2](</Users/prady/Vault/Projects/proxmie/Road Map 2.md>) holds later management phases and ideas. Work by phase deliverables and completion criteria; do not assume weekly availability or calendar deadlines. Follow the user's assigned scope; roadmap entries alone do not authorize implementation.
- Keep durable designs, decisions, research, validation results, and implementation status in this Obsidian directory. Update the project map when adding or renaming a note.
- Use project-scoped Obsidian links such as `[[Projects/proxmie/Connections and Security|Connections and Security]]` to avoid collisions with other projects.
- Distinguish implemented behavior, verified observations, proposals, and open questions. Record dated outcomes in the relevant topic note; preserve roadmap contents unless the user asks to revise them or update their progress.
- Current code and verified Proxmox API behavior take precedence over conceptual examples. If the vault is unavailable, continue independent repository work and report any documentation that remains unsaved.

## Product and UI

- Build and review the core product UI before real server integration. Keep demo data and simulated outcomes explicit; replace fixtures with verified server data in subsequent phases. Existing starter login/profile screens and the brand theme do not count as completed Proxmox product UI.
- Start onboarding with a welcome and server address. Offer correctable address-type hints and an optional local backup for likely Tailscale addresses; make skipping easy. Treat primary and backup addresses as routes to one server profile, with clear active-route and recovery feedback. Build this flow with fixtures in the UI phase before live integration.
- Keep common workflows quick: understand health, find a guest, inspect a problem, and follow an operation to completion.
- Design adaptive layouts for phone and desktop use, with accessible contrast, text scaling, keyboard navigation where applicable, and light/dark themes. Platform release priorities are still undecided.
- Brand tokens and component styles live in `lib/core/theme/theme.dart`: brick `#BB3A29`, rose `#CC768F`, and blush `#DBB4C8`. Use semantic theme roles for readable content and the source colors for brand artwork.
- Reuse `ProxmieLogo` and the vectors in `assets/branding/`. The supplied wordmark reads “Proxie” and is preserved as provided; the app name is Proxmie. Generate native branding with `dart run tool/generate_branding.dart` to preserve Xcode settings and browser zoom.
- Use the full SVG wordmark in the toolbar, with a compact connection-status/active-URL popup on the right. Navigation order is Home, Nodes, Guests, Servers, Settings. Core page changes are immediate, without overlapping transitions; connection state remains explicitly simulated during Phase 1.
- Show the selected connection, node, guest, data freshness, and operation state clearly. Keep advanced settings discoverable without overloading the default screens.
- Use ProxUI as inspiration; create Proxmie's own Flutter implementation. Review the upstream license before reusing any source or assets.
- Core access should work against the user's own infrastructure without a mandatory hosted account. Proposed cloud services, telemetry, and remote relays need a separate product decision.

## Connections, credentials, and operations

- Isolate credentials and clients by connection. Key guest identity and cached state by connection plus guest type and ID; never assume a VM ID is globally unique.
- Keep passwords, API-token secrets, tickets, and other credentials in platform secure storage. Never put them in Git, `.env` assets, Obsidian, exports, fixtures, logs, or crash reports.
- The starter's verbose HTTP logger is disabled. The Proxmox client has no payload/header logger and returns fixed, safe errors. Preserve this boundary; sanitize future diagnostics and crash reporting too.
- Firebase setup is deferred by the user. Its packages remain installed, but startup and Crashlytics are disabled unless `ENABLE_FIREBASE=true` is passed after generating matching Proxmie configuration. Never restore the old starter registrations as a shortcut.
- Verify TLS by default. Any self-signed certificate trust flow must be explicit and scoped to the connection; never add a global certificate bypass.
- Before using a saved fallback, verify endpoint identity and route-specific trust. The current direct client pins the primary leaf certificate and enables backup only when its SHA-256 fingerprint matches. This proves possession of the same TLS key, not unique hardware identity behind shared proxy certificates. Different-certificate pairing is unimplemented. Address ranges are hints, not proof of Tailscale or local reachability. Do not forward credentials to an unverified replacement or replay an uncertain mutation through another address.
- Respect server permissions and capabilities. Explain unavailable actions; do not assume root access or use UI visibility as the authorization boundary.
- Confirm destructive/disruptive actions in the app with the exact target and consequence. A task to implement an operation does not authorize executing it on live infrastructure.
- Treat an accepted request and a completed server task as separate states. Track task identifiers and results when the API provides them. Do not blindly retry mutations after a timeout or uncertain outcome.
- Mark stale/offline data visibly. Never report a disconnected node as healthy or an unverified operation as successful.

## Architecture and data

- Extend the existing feature-first `data/`, `domain/`, and `presentation/` structure. Add an application/service layer where orchestration warrants it.
- Keep widgets separate from transport, credential handling, persistence, polling, and task tracking. Reuse Riverpod, Dio, GoRouter, secure storage, and existing theme/i18n conventions where appropriate.
- The current package is `proxmie`, with unused template login flows and a DummyJSON network fallback. Real connections use the separate `features/connections/` client/controller/store, not the starter's auth/network stack. `features/inventory/` owns live resource models/parsing, connection-owned memory snapshots and refresh orchestration; it never populates the demo inventory provider. `features/storage/` owns storage/backup models, whitelist parsers and lazy cancellable task/content controllers. Recent task results are server-wide and separate from per-mount files; read-only ACLs may suppress files without an HTTP error. Do not broaden permissions to fill an empty list.
- Use cancellable, lifecycle-aware polling with bounded concurrency and backoff. Prevent responses from an old connection overwriting the active connection's state.
- Version persisted connection/settings schemas and test migrations when introducing or changing them. Preserve existing user data and handle corrupt/partial records explicitly.
- Isolate platform differences. Platform folders are scaffolds, not evidence that every target builds or supports each dependency. Verify affected targets and API versions.
- macOS plugins use Swift Package Manager; CocoaPods integration was removed. Secure storage uses v10 so existing v9 Android data has a migration path, with backup migration enabled and automatic error resets disabled. Connections use a separate `proxmie.connections.v1` macOS login Keychain namespace (`usesDataProtectionKeychain: false`) with write/read verification, without changing the appearance store or existing signing. Removal persists disabled auto-connect before deleting records; failed deletion remains retryable. Real saved-token restoration after restart is user-confirmed; full Flutter/native disconnect, restore and removal passed using an isolated Keychain copy. Never add a plaintext fallback.

## Work and validation

- Inspect Git status and the owning modules before editing. Preserve unrelated changes and local configuration; avoid broad rewrites, dependency upgrades, or generated-file edits unrelated to the task.
- Give a concise plan for substantial work and implement the smallest coherent, reviewable unit. Continue within the user's authorized scope without adding routine approval gates.
- Regenerate from source when changing annotations or translations: `dart run build_runner build --delete-conflicting-outputs` and/or `dart run slang`. Some generated files are tracked despite ignore patterns. The starter's generator/analyzer versions currently fail under Dart 3.13; preserve existing generated outputs for mechanical changes until that toolchain is migrated.
- For Dart changes, format touched files, run `flutter analyze`, and run relevant tests (`flutter test` for the full suite when present). Add meaningful coverage for API parsing, connection isolation, authentication failure, task states, permissions, and persistence as those features are introduced.
- For documentation-only changes, check links, paths, consistency, and the diff; no Flutter build is required. Do not claim device, native-build, or live-server validation without performing it.
- Use deterministic fixtures and mocks by default. Integration checks against a real server need an explicitly authorized environment and operation scope.
- Check maintenance, license, platform support, and existing alternatives before adding dependencies. Do not change global toolchains to complete a routine task.
- Update topic notes when behavior or a lasting decision changes. Mark a roadmap unit complete only after its acceptance criteria and relevant validation are satisfied; record limitations honestly.
- Stage/commit only relevant files when requested or when an assigned workflow requires a commit. Never push, rewrite history, or discard user changes without authorization.
- The user requests local commits for completed work, with no push. Reuse the existing VS Code macOS debug session where possible; native plugin changes require a full Stop/Run, while UI changes can refresh the same app process.
- Report the result, validation, and material limitations concisely. Detailed workflow: [Engineering Workflow](</Users/prady/Vault/Projects/proxmie/Engineering Workflow.md>).
