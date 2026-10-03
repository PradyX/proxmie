# Notifications

The toolbar bell, immediately left of **Connected**, opens Notifications.
Inventory refresh now lives inside the Connected popup. The popup shows the
last successful inventory read and keeps the existing reconnect/access-recheck
behavior. On Settings/Servers, **Open Home and refresh** returns to a monitored
resource screen and resumes its shared read. Hidden apps remain paused.

Notifications uses existing state for the saved server:

- **Needs attention:** connection/sign-in/certificate failures, missing audit
  grants, unverified local backup, failed/stale/partial inventory reads, freshly
  reported offline nodes, journal failures and uncertain power-action outcomes.
- **Updates & activity:** the current verified local route and saved Proxmie
  power requests, with accepted/running/completed/failed/rejected/reviewed states.
- Each item links to Servers, Home, Nodes or Activity for inspection/recovery.
  The page never executes or retries a power action.

The bell count describes current attention items, not unread messages. Failed
historical tasks remain in activity without a permanent attention badge.
Opening Settings/Servers pauses reads without making a recent successful read
stale. That read expires at its original three-minute deadline, including while
polling is paused. An expired-data warning stays visible during a refresh until
new data succeeds. Navigation alone therefore cannot create or dismiss a warning.
Warnings recompute from current state; there is no new notification store,
threshold policy, OS push delivery or server-wide event subscription. Existing
Keychain operation records remain the source of power history. The current
single saved-server scope and existing 50-record journal limit are unchanged.

Only a fresh inventory owned by the saved connection and read through its
active verified route can report an offline node. Cached offline observations
become last-known warnings rather than current outage claims. A failed connection
deduplicates its corresponding read failure. Removing/replacing the saved server
removes its feed items. Accepted requests and user-reviewed uncertain outcomes
never appear as verified successful task completions.

The page sits under Home at `/home/notifications`; the five main navigation
destinations retain their order. It shares resource-screen lifecycle polling,
with no additional fetch loop. The bell itself derives state without network
requests. Small/light/dark layouts, large text and popup recovery are covered by
deterministic fixtures in `test/notifications/` and existing inventory UI tests.

Actual Flutter preview command:

```sh
flutter test tool/preview_companion.dart --dart-define=FLUTTER_SDK=/path/to/flutter --dart-define=NOTIFICATIONS_PREVIEW=true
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
