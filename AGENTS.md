# Proxmie agent entrypoint

Read and follow [Project Instructions](</Users/prady/Vault/Projects/proxmie/Project Instructions.md>), then [Project Map](</Users/prady/Vault/Projects/proxmie/Project Map.md>) and the notes relevant to the task.

All project Markdown documentation belongs only in `/Users/prady/Vault/Projects/proxmie/`. Do not create repository documentation, or duplicate notes. This file is only the operational pointer to the vault. Keep generated logs, JSON reports, screenshots, preview PNGs and fixtures in temporary storage outside the vault. Retain a specific attachment only when the user explicitly requests it.

If the vault is unavailable, continue independent code work and report documentation as unsaved; do not create a repository fallback.

## Phase completion rule

Completing a phase is not finished until the app version is bumped and the work is pushed. Bump both
the version name and the build code in `pubspec.yaml` (for example `0.1.0` → `0.2.0+1`), then commit
all of the phase's changes and push them to the remote. Never leave a completed phase as an
uncommitted working tree or a local-only commit.

## Testing cleanup rule

Before completing work, remove all data and resources created for testing, including disposable VMs/LXCs, temporary snapshots, synthetic notifications, test-only receipts and temporary node files. Verify exact ownership before deletion, preserve user-owned resources, settings and genuine operation audit records, and verify cleanup after it finishes. Do not leave testing data behind unless the user explicitly asks to retain it. If cleanup is blocked or uncertain, report the exact remaining artifacts and do not claim testing is complete.
