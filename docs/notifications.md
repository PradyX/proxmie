# Notifications

The toolbar bell opens Notifications, with **Current attention** and **History**.
The bell counts current actionable issues; unread history has a separate inbox
count. Both views offer category/severity filters. Reading, dismissing, clearing,
muting or filtering history does not resolve an active issue or reduce the bell.
A filtered empty view explains that other current issues still need attention.

Current attention derives from connection, shared inventory, power-operation
and bounded foreground backup observation providers. It includes safe sign-in/trust/access guidance,
stale/failed/partial reads, freshly reported offline nodes, secure-history/journal errors
and uncertain power outcomes. Only fresh inventory owned by the selected
connection and active verified route can report node states. Accepted requests,
confirmed matching stopped/OK tasks and explicit user reviews remain distinct.

Phase 7 adds bounded, connection-owned local event history, stable source
checkpoints and verified secure persistence under a separate version-1 Keychain
key. Initial resource reads quietly establish baselines; old operation records
are imported as read history. Repeated/reordered observations and restart do not
replay retained events. History records observation/task times, evidence, scope,
policy decisions and detection gaps, without credentials, URLs, UPIDs or raw
server/log bodies. Clearing history preserves duplicate-suppression checkpoints;
connection removal verifies deletion of its history/preferences/checkpoints
before existing journal/profile removal. Disconnect retains local history.

Settings → Notifications exposes category mute, minimum severity, snooze,
maintenance, configurable quiet hours, a separate opt-in critical bypass and
7/30/90-day retention (30 days and up to 200 events by default). These preferences
classify history events. Phase 10 adds optional foreground OS alerts; background collection remains unavailable.
Suppressed events remain inspectable. No new network collector or polling loop
is added; collection stops while hidden/paused. Corrupt/newer history stays
preserved with recovery guidance, while current attention remains available.

Refresh stays inside Connected, with last successful read time/cadence and
existing reconnect/access recheck. Settings/Servers → **Open Home and refresh**
resumes the shared read. Pausing retains a recent read until its original
three-minute expiry; stale warnings clear only after a successful new read.
Hidden apps remain paused. The five main navigation destinations stay unchanged.

Details, schema, acceptance evidence and actual Flutter previews:
[Phase 7](phase-seven.md). These additions supersede the earlier foreground
inbox's lack of general history. Backup lifecycle/health collection is Phase 8;
Android connections are complete (Phase 9, user acceptance with stated evidence limits). Phase 10 foreground OS delivery is implemented; scheduled background reads remain pending. See [Phase 10](phase-ten.md).

Actual Flutter preview command:

```sh
flutter test tool/preview_companion.dart --dart-define=FLUTTER_SDK=/path/to/flutter --dart-define=PHASE_SEVEN_PREVIEW=true
```

## Validation — 2026-10-03

Analysis is clean and all 125 tests pass. Actual Flutter desktop, phone, dark
and 200% text previews were inspected. The existing macOS process (PID 82738)
was updated; native widget inspection confirmed the bell, popup-only refresh,
17 real VM/LXC entries and two completed operation notices. It remained connected
with no pending operation and was left on Notifications. No live power request
was submitted. Mouse-driven native review and release installation remain separate.


## Navigation badge correction — 2026-10-03

Settings/Servers previously paused polling and immediately marked the cache
stale, producing a badge that vanished when Notifications resumed a read. A
recent successful read now retains its original freshness deadline across a
pause. Expired-data warnings remain during a pending refresh and clear only
after success. No additional polling, credential changes or persistence were
introduced; power preparation/submission still rejects paused inventory.

Clean analysis and all 171 tests pass. Regression coverage checks healthy zero
counts across Home/Settings/Servers/Notifications, persistent offline warnings,
expiry without paused network reads, pending-refresh warning visibility and
paused power-action rejection. Auth UI fixtures now dispose their container
before the widget timer invariant runs.

The same macOS debug process (PID 82738) was hot restarted and brought forward.
Rendered-widget inspection found 17 VM/LXC entries and a consistent count of one
across all four pages, corresponding to the existing unverified-local-backup
notice shown in Notifications. Two completed operation records were visible and
none was pending. No live power action or release build was performed. Native
mouse-driven review remains with the user. Release packages are now built only
on explicit request; routine checks may run/refresh the debug app.


## Phase 7 delivery — 2026-10-03

The user selected Phase 7. Durable connection-owned history, checkpoints, inbox
category/severity filters, read/remove/clear controls, category mute, severity,
snooze, maintenance, quiet hours, opt-in critical bypass and retention are now
implemented. The bell retains current-attention semantics; muted/dismissed events
cannot hide active issues. Collection uses only existing foreground providers and
stops while hidden. Separate schema-1 secure history preserves the operation
journal and corrupt/newer records, with specific safe recovery guidance.

Clean analysis and all 202 tests pass. Actual Flutter desktop/phone, light/dark
and 200% renders were inspected. An isolated native Keychain check passed and
cleaned up its fixtures. The production debug app fully restarted: the same two
read history identities restored without duplication, both completed operation
records stayed intact, and 17 VM/LXC entries were fresh with no pending operation.
The new process was left on Notifications. No live power request, Proxmox ACL
change, release build, new backup/log source or background/OS delivery occurred.
Native mouse-driven review and previously recorded platform/field limits remain.

Implementation and acceptance details: [Phase 7](phase-seven.md).


## Phase 8 extension — 2026-10-03

Backup task starts/exact outcomes and a Backups category now join history.
Opt-in pressure, selected guest changes and backup-age expectations live in Alert
preferences; missing coverage stays unknown. The payload is schema 2, reading
schema 1 under the unchanged secure key. Foreground reads pause with monitoring.
Clean analysis, 226 tests, inspected Flutter renders, isolated native storage and
designated VE 9.2.3 read-only task checks pass. No OS delivery or live mutation.
Details: [Backup and health alerts](phase-eight.md).
