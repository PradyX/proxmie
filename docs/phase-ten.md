# Phase 10 — Background monitoring and OS delivery

Status: **in progress**, selected 2026-10-04. The first increment adds opt-in
foreground system delivery on Android/macOS. Background collection remains
unavailable; Phase 9 is complete and its per-item evidence limits are recorded in its note.

## Delivered first increment

Settings → Notifications offers **System alerts while the app is visible**,
off by default and scoped to the saved server. Its separate schema-1 preference
uses `proxmie.notification.delivery.v1` in the existing secure-storage namespace,
with verified writes, Android migration/no-reset options and preservation of
corrupt/newer records. A failed read offers Retry; a failed save leaves this
session off and offers Save Off. If saving Off fails, an older enabled choice
may remain on disk; the UI explains this explicitly.

Permission is requested only after enabling or selecting **Send local preview**.
Denied/revoked permission suppresses delivery while preserving history and the
inbox. The preview uses only native notification APIs; it does not initiate a
server read, change alert preferences or start collection. Android channels are
Backup activity, Health, Security and connection, and Diagnostics. Both native
bridges use generic content with no server/resource names, endpoints or secrets.
Android also provides a generic public lock-screen version.

The history controller publishes new events only after a verified save. Loading,
marking read or restoring history does not replay alerts. Initial baselines,
cooldown and suppressed events do not post. Delivery rechecks current mute,
severity, snooze, quiet-hour and maintenance rules. Each commit is limited to
at most eight candidate events; skipped/failed delivery is not retried or replayed.
This is best effort, not exactly-once or guaranteed notification delivery.

A serial delivery queue and native generation guard invalidate late results
when disabled, disconnected, removed or hidden. Explicit disconnect/removal
persists delivery Off; hidden/visible transitions retain the chosen preference
but invalidate queued delivery. No additional polling is introduced. The
existing foreground inventory/task observers remain the only collection source.
The native bridge has no credential, network or mutation API.

Notification taps contain only opaque connection/event IDs. Dart validates those
IDs and resolves them against the selected saved server and local history. A
matching tap opens its inbox, which provides existing resource links. Removed or
other-server links are ignored. Expired/removed events lead to the owned inbox;
no notification executes a mutation or accepts a caller-supplied route.

## Delivered second increment (in progress)

- Added `workmanager` for background periodic scheduling (15/30/60 minute intervals).
- Implemented `CrossProcessLock` using a file-based lock in the system temporary directory (`proxmie_history.lock`) to safely coordinate reads/writes between the Flutter UI, WorkManager isolates, and widget instances.
- UI settings updated to allow enabling background monitoring and setting the interval. Disabling it explicitly cancels registered `workmanager` tasks.
- Background worker uses a headless Riverpod container, `headlessModeProvider` bypasses UI 2FA challenges, letting it safely fail on expired password sessions or 2FA prompts instead of deadlocking.
- macOS opt-in background checking is now handled by `MacBackgroundMonitor`, which runs a Dart `Timer.periodic` whenever background checks are enabled and the main app is running.

## Still required for Phase 10

- Native event-tap/process-death checks and resource-specific navigation where supported; foreground event posting has deterministic coverage so far.
- Designated physical tests for denied/revoked permission, no network, Doze, revoked credentials, reboot, process death, force-stop and OS timing limits. Emulator testing remains excluded by the user's instruction.

The full acceptance criteria remain in [Roadmap](roadmap-next.md), with the
original background design in [Background monitoring plan](background-monitoring-plan.md).
No worker dependency, hosted account, Firebase enablement, foreground service,
widget, live power request, ACL change or release build is added.

## Validation — 2026-10-04

Clean analysis and 250 Flutter tests pass, including 20 new tests for defaults,
schemas, failed/corrupt persistence, contextual permission/denial, no history
replay, opt-out races, lifecycle invalidation, disconnect/removal and safe links.
Actual Flutter desktop/phone light/dark and 200% text renders are inspected.
Android and macOS debug builds pass; Android retains existing Gradle/Kotlin
future-compatibility warnings. No dependency or toolchain upgrade is made.

Native delivery validation is recorded below separately from fixture/build checks.

Primary platform contracts:
[Android notification permission](https://developer.android.com/develop/ui/compose/notifications/notification-permission),
[Android notification channels](https://developer.android.com/develop/ui/views/notifications/channels),
[Apple UserNotifications](https://developer.apple.com/documentation/usernotifications),
[Android WorkManager timing](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work).

### Physical Android first-increment check

The final debug app is installed in place on the designated wireless Android 13
phone. It restores the real saved connection and displays the foreground-delivery
switch as Off. The local preview opens the contextual OS permission dialog, and
with permission allowed, Android posts notification ID 1010 with the exact
generic preview title/body. Only that app's generated notification is inspected;
no other app notifications, credentials or endpoints are recorded.

A temporary AppOps notification-block setting was restored to its original
Default mode. This exercise did **not** establish runtime permission-denied
suppression on this device; that assertion remains covered by fixtures, with
physical denial/revocation still pending. It is not recorded as a passing denial
test. Production system alerts stay Off; the preview does not enable them.

Native foreground event delivery/taps and macOS OS permission/delivery remain
unverified. A successful native build alone is not runtime acceptance. No emulator
or release package is used, and no server write or permission change is performed.

The final in-place installation and full force-stop/relaunch again restore the
saved connection; visual inspection confirms the system-alert switch remains
Off. The phone is left on Home. This validates default-Off restoration, not a
native On→Off preference write (verified by secure-storage fixtures). Temporary
phone screenshots remain outside the repository and vault.
