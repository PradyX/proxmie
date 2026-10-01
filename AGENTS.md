# Proxmie project instructions

**Repository:** `PradyX/proxmie` — Flutter / Dart.
**Direction:** A Proxmox companion app with a modern, adaptive interface and useful monitoring and management workflows. ProxUI is a reference for product and UI ideas.
**Current state:** Flutter foundation with Proxmie branding and light/dark themes; Proxmox integration and product features are proposed, not implemented.

## Project knowledge

- Obsidian project directory: `/Users/prady/Vault/Projects/proxmie/`.
- Start with [Project Map](</Users/prady/Vault/Projects/proxmie/Project Map.md>) and [Proxmie](</Users/prady/Vault/Projects/proxmie/Proxmie.md>), then read the notes relevant to the task.
- [Code Repository](</Users/prady/Vault/Projects/proxmie/Code Repository.md>) records code landmarks and the starter's limitations. Inspect current code and tests before relying on these pointers.
- [Road Map 1](</Users/prady/Vault/Projects/proxmie/Road Map 1.md>) proposes the foundation and first usable release. [Road Map 2](</Users/prady/Vault/Projects/proxmie/Road Map 2.md>) holds later ideas. Follow the user's assigned scope; roadmap entries alone do not authorize implementation.
- Keep durable designs, decisions, research, validation results, and implementation status in this Obsidian directory. Update the project map when adding or renaming a note.
- Use project-scoped Obsidian links such as `[[Projects/proxmie/Connections and Security|Connections and Security]]` to avoid collisions with other projects.
- Distinguish implemented behavior, verified observations, proposals, and open questions. Record dated outcomes in the relevant topic note; preserve roadmap contents unless the user asks to revise them or update their progress.
- Current code and verified Proxmox API behavior take precedence over conceptual examples. If the vault is unavailable, continue independent repository work and report any documentation that remains unsaved.

## Product and UI

- Keep common workflows quick: understand health, find a guest, inspect a problem, and follow an operation to completion.
- Design adaptive layouts for phone and desktop use, with accessible contrast, text scaling, keyboard navigation where applicable, and light/dark themes. Platform release priorities are still undecided.
- Brand tokens and component styles live in `lib/core/theme/theme.dart`: brick `#BB3A29`, rose `#CC768F`, and blush `#DBB4C8`. Use semantic theme roles for readable content and the source colors for brand artwork.
- Reuse `ProxmieLogo` and the vectors in `assets/branding/`. The supplied wordmark reads “Proxie” and is preserved as provided; the app name is Proxmie. Generate native branding with `dart run tool/generate_branding.dart` to preserve Xcode settings and browser zoom.
- Show the selected connection, node, guest, data freshness, and operation state clearly. Keep advanced settings discoverable without overloading the default screens.
- Use ProxUI as inspiration; create Proxmie's own Flutter implementation. Review the upstream license before reusing any source or assets.
- Core access should work against the user's own infrastructure without a mandatory hosted account. Proposed cloud services, telemetry, and remote relays need a separate product decision.

## Connections, credentials, and operations

- Isolate credentials and clients by connection. Key guest identity and cached state by connection plus guest type and ID; never assume a VM ID is globally unique.
- Keep passwords, API-token secrets, tickets, and other credentials in platform secure storage. Never put them in Git, `.env` assets, Obsidian, exports, fixtures, logs, or crash reports.
- The starter logs HTTP headers and bodies. Redact or disable those logs before connecting real infrastructure; sanitize errors and crash reporting too.
- Firebase setup is deferred by the user. Its packages remain installed, but startup and Crashlytics are disabled unless `ENABLE_FIREBASE=true` is passed after generating matching Proxmie configuration. Never restore the old starter registrations as a shortcut.
- Verify TLS by default. Any self-signed certificate trust flow must be explicit and scoped to the connection; never add a global certificate bypass.
- Respect server permissions and capabilities. Explain unavailable actions; do not assume root access or use UI visibility as the authorization boundary.
- Confirm destructive/disruptive actions in the app with the exact target and consequence. A task to implement an operation does not authorize executing it on live infrastructure.
- Treat an accepted request and a completed server task as separate states. Track task identifiers and results when the API provides them. Do not blindly retry mutations after a timeout or uncertain outcome.
- Mark stale/offline data visibly. Never report a disconnected node as healthy or an unverified operation as successful.

## Architecture and data

- Extend the existing feature-first `data/`, `domain/`, and `presentation/` structure. Add an application/service layer where orchestration warrants it.
- Keep widgets separate from transport, credential handling, persistence, polling, and task tracking. Reuse Riverpod, Dio, GoRouter, secure storage, and existing theme/i18n conventions where appropriate.
- The current package is `proxmie`, with template login flows and a DummyJSON network fallback. Treat these as scaffolding, not Proxmox authentication. Rename/configure them only within an assigned implementation task.
- Use cancellable, lifecycle-aware polling with bounded concurrency and backoff. Prevent responses from an old connection overwriting the active connection's state.
- Version persisted connection/settings schemas and test migrations when introducing or changing them. Preserve existing user data and handle corrupt/partial records explicitly.
- Isolate platform differences. Platform folders are scaffolds, not evidence that every target builds or supports each dependency. Verify affected targets and API versions.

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
- Report the result, validation, and material limitations concisely. Detailed workflow: [Engineering Workflow](</Users/prady/Vault/Projects/proxmie/Engineering Workflow.md>).
