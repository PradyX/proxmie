# Current implementation — 2026-10-04

Phase 10 is selected and in progress. Off-by-default foreground system alerts,
contextual permission, Android channels, a local preview, verified-commit delivery
and safe inbox links are implemented. See [Phase 10](phase-ten.md).
Scheduled workers, shared cross-process ownership and hidden macOS reads remain
pending. The design below retains its original proposals and acceptance criteria.
Emulators remain excluded by the user's instruction.

# Background monitoring — proposed behavior

**Status:** planning, 2026-10-03. Current production monitoring remains visible-
screen based. See [next roadmap](roadmap-next.md), Phase 10 and optional Phase 14.

## User controls

Settings → Notifications → **Background monitoring: Off / On**, initially Off.
Enabling explains selected server, categories, expected cadence, reachability and
battery cost. Display last successful check and actual status rather than an
always-green “running” label. Android system notification permission is separate.

Keep these controls separate:

| Control | Effect |
| --- | --- |
| Background monitoring off | Stop collectors and future alert posting; ordinary in-app reads still work |
| Category mute / quiet hours | Suppress selected delivery while preserving event history |
| OS notification permission denied | Keep the inbox usable; explain delivery is unavailable |
| Widget automatic refresh | Separate opt-in snapshot checks; never re-enable alert delivery |
| Remove/disconnect server | Cancel its scheduled work and late delivery; no secret/trust prompts in background |

Turning off increments a durable scheduling generation, cancels work and prevents
a late response from restarting collection or posting an alert. Serial ownership
or a verified cross-process lease shares the collector across app/worker/widgets.
New persistence needs migration, failure and restart tests.

## Platform modes

| Mode | Proposed first behavior | Limit |
| --- | --- | --- |
| App visible | Existing shared reads plus selected event collection | Connected, verified and permission-visible sources only |
| Android scheduled checks | WorkManager; proposed 30-minute default, 15/30/60-minute choices | OS timing is approximate; rapid tasks may finish between checks |
| macOS app running in background | Opt-in bounded checks and local notifications; optional menu-bar status | Quitting stops monitoring; optional login launch is separate |
| Watch one task on Android | Later feasibility-gated, user-started temporary foreground service | Persistent notification/Stop action; service type and timeout restrictions |
| Optional self-hosted observer | Collect independently of phone/app lifetime | Separate deployment, pairing, network and delivery choices |

Android periodic WorkManager has a 15-minute minimum and system-dependent timing.
Use it for occasional reads, not a seconds-scale event subscription.
[Android work requests](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work).

Foreground services require an appropriate declared type and visible service
notification, with restrictions on starting from background. A proposed watch
session must meet the actual use-case rules; unrelated types are not a workaround.
[Android service launch](https://developer.android.com/develop/background-work/services/fgs/launch).

For apps targeting Android 15+, background `dataSync` foreground services have a
shared six-hour budget in 24 hours. This prevents treating that service as an
unlimited server-polling daemon.
[Android service timeouts](https://developer.android.com/develop/background-work/services/fgs/timeout).

Doze can defer network/background work. Test force-stop and OEM battery settings,
and do not promise that a toggle defeats OS restrictions.
[Android Doze guidance](https://developer.android.com/training/monitoring-device-state/doze-standby).

Android 13+ notification permission is user controlled; ask when the user enables
delivery and retain the app's inbox if it is denied.
[Android notification permission](https://developer.android.com/develop/ui/compose/notifications/notification-permission).

## Source and delivery behavior

Read server tasks and supported resources through the existing connection's
explicit trust/credential boundaries. Use bounded catch-up and persistent source
identities to avoid repeat posts across route switches or restarts. Show source
time and observation time. Initial history import is silent, and delayed short-
task discovery sends an outcome summary rather than obsolete start/end bursts.

OS notifications use stable IDs and deep links to the correct server/resource.
Opening them never submits an operation. Keep lock-screen content minimal by
default; full names/details are an opt-in. Mutes, quiet hours and per-category
channels govern noise. Alert failures should not recursively generate alerts.

API tokens are recommended for unattended reads. Password sessions may renew
where supported, but an expired/2FA-required session must pause for foreground
sign-in. Never store a second-factor code, bypass trust or automatically replay a
power action. If the phone cannot reach the LAN/Tailscale server, record a gap.

Optional continuous observation belongs in Phase 14. Proxmox backup-result
webhooks can supply one source; task starts and kernel errors require additional
observation. Delivery transport, Firebase use, relay hosting and private payload
handling are decisions to make before that implementation, not accepted choices.

## Acceptance checks

Fixtures first, then emulator and physical phone: scheduler deduplication, off/
cancel races, app restart, revoked credentials, required 2FA, trust change,
permission denial, quiet hours/time-zone changes, Doze, lost VPN/network, reboot,
force-stop, service limits and server removal. Measure request counts and battery
cost. Verify macOS notification permission and quitting behavior separately.

No implementation, dependency selection, new automation or release build was
performed for this design.
