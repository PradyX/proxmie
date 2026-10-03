# Phase 7 — Event history and notification controls

Selected by the user on 2026-10-03. This phase adds local history and controls
around existing foreground observations. Phases 8–14 remain separate work.

## Inbox and current attention

The bell still counts current connection, resource and uncertain-operation
issues. Notifications has **Current attention** and **History**, with category
(Connection, Resources, Power actions) and severity filters. Filtering, reading,
removing, clearing or muting history never changes that count or resolves an
active issue. An empty filtered list explains that other current issues remain.
Unread history has its own count inside the inbox. Initial stored power records
are imported as read history. Existing accepted/running/failed/rejected/unknown/
reviewed/completed states retain their separate meanings.

History cards show the observed time in device-local time, available recorded
task-state time, evidence, resource scope, observation gaps and the alert policy
that applied when observed. They link to Servers, overview, node, Activity and
VM/LXC details as appropriate. They do not execute or retry an operation.

## Foreground observations and checkpoints

`notification_observations.dart` watches existing connection, shared inventory
and scoped operation state; it has no transport, task/archive reads or polling
loop. Busy/removed profiles have no observation batch. Only fresh inventory
owned by the selected connection and its active verified route can report node
states. Stopped VMs/LXCs and historical backups are not new event sources here.

First non-operation reads establish silent source baselines, including initial
offline nodes or limited permissions. Later observed state changes create
history. Operation events use connection + operation ID + phase identities;
other transitions use connection + source + state + observation revision.
Persisted checkpoints reject older source revisions and observation batches,
and prevent duplicate reads, route fallback or restart from replaying history.
Terminal task phases cannot regress into earlier progress. Clearing/removing
history retains checkpoints, so dismissed retained journal records stay gone.

A foreground lifecycle monitor stops collection while hidden/paused. Disconnect
retains local history/preferences and stops inventory/task reads through their
existing controllers. Resume/restart changes disclose that an interval was not
observed; intervals over three minutes also mark a detection gap. Observed
changes do not provide an exact server outage time or an inferred cause. Task
success is imported only from the existing matching stopped/OK result; explicit
review is not successful completion.

## Secure persistence and removal

`SecureNotificationStore` uses `proxmie.notification.history.v1` in the existing
`proxmie.connections.v1` login Keychain namespace, with the established platform
secure-storage options. It does not alter connection catalog schema 2 or
operation journal schema 1, keys or records. The version-1 ledger contains only
closed event/evidence/policy enums, IDs, UTC timestamps, validated node/VM/LXC
scope, read state, checkpoints and per-connection preferences. It excludes
credential identities/secrets, tickets/codes, route URLs, certificate data,
UPIDs, arbitrary server messages and raw log bodies. No export or logger is added.

The ledger is limited to 200 events, 256 source checkpoints and eight connection
owners; the app still supports its existing single saved profile. Operation
checkpoints take priority over optional node checkpoints. Retention is 30 days
by default, with 7/30/90-day choices. Expired events are pruned on load and later
observations/preferences writes, including a verified save on restore.

Writes are serialized and read back for verification. A failed write stops its
queued successors. Loading/retry is single-flight and blocks concurrent writes.
Unknown/newer/corrupt records are preserved without reset or overwrite; current
attention still works and offers safe recovery. Connection removal first
forgets its history, checkpoints and preferences, rejects late observations,
and verifies that deletion before proceeding with the existing journal/profile
removal. Storage failure keeps the profile available for a removal retry.

## Notification preferences

Settings → Notifications and the inbox's **Alert preferences** action expose
per-category mute, minimum severity, 15-minute/one-hour snooze, a one-hour
maintenance window with early end, configurable overnight quiet hours in device
local time, and a separate critical bypass. Defaults use Warning severity,
no snooze/maintenance/quiet hours and critical bypass off. Category mute always
wins, including for critical alerts. Suppressed events remain in history with
the reason recorded at observation time; later preference changes do not rewrite
that evidence. Quiet hours/snooze do not retroactively send old events.

These controls classify local history now. OS delivery/background monitoring
remain unavailable until their selected later phase; muting cannot hide current
attention. No dependency, platform entitlement, permission, Proxmox ACL or live
write operation is introduced.

## Validation and previews

## Completed and validated — 2026-10-03

All Phase 7 implementation/acceptance checks pass: clean `flutter analyze`, all
202 tests, actual Flutter light/dark/phone/200% renders, schema/corruption and
source ownership/order tests, retention/removal/read controls and paused-route
badge agreement. Visual inspection corrected narrow large-text switch descriptions
and the History count label. The isolated native Keychain validator passed
verified writes, fresh-store restoration, preferences/checkpoints, duplicate
suppression, journal separation and corrupt/newer record preservation, then
removed its synthetic items.

The prior VS Code macOS process was already closed. A newly launched production
debug app (PID 92035) restored the real saved profile, 17 VM/LXC entries and both
completed operation records. Both imported notification events were marked read.
After stopping only that debug process and launching the app again (PID 8886),
the same two event identities and read states restored, with the identical
identity digest and no additional event. Both operation records remained; none
was pending. The app was connected with fresh inventory and one existing
attention item, and was left on `/home/notifications` for user review.

No live power request, new backup/log collector, Proxmox permission change,
background/OS delivery, release package or push was performed. Native mouse-driven
review, Android/other real-connection support, physical outages and prior broader
compatibility/installation checks retain their existing unverified status.
Retained history is a bounded record of this device's observations, not a complete
server archive. The duration limit uses observation time, including quietly
imported older power records. Corrupt/newer history intentionally blocks forgetting
unknown records until it can be recovered/read; normal local removal is verified
with fixtures, and no real connection was removed for this phase.

```sh
flutter analyze
flutter test
flutter test tool/preview_companion.dart --dart-define=FLUTTER_SDK=/path/to/flutter --dart-define=PHASE_SEVEN_PREVIEW=true
flutter run -d macos -t tool/validate_native_notification_store.dart
```

The native validator uses only synthetic records in a random isolated Keychain
namespace and cleans them up; it makes no network requests. Fixture previews
cover current attention, history, muted events, limited access, observation gaps,
unreadable persistence, phone/desktop, light/dark and 200% text. Source schema
fixtures distinguish corrupt and newer payload preservation.

- [History](previews/phase-seven-history.png)
- [Dark history](previews/phase-seven-history-dark.png)
- [Phone history](previews/phase-seven-history-phone.png)
- [Preferences](previews/phase-seven-preferences.png)
- [Large-text preferences](previews/phase-seven-preferences-scaled-retention.png)
- [Unavailable history](previews/phase-seven-history-unavailable.png)
- [Limited access](previews/phase-seven-limited-access.png)
- [Corrupt history](previews/phase-seven-history-corrupt.png)
- [Newer history](previews/phase-seven-history-newer.png)

Related: [Notifications](notifications.md), [Next roadmap](roadmap-next.md),
[Guest actions](guest-actions.md).
