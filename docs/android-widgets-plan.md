# Android widgets — proposed first set

**Status:** Phase 11 selected and in progress, 2026-10-04. Native Lab status is
implemented first; favorites, backup status, periodic network refresh and full
launcher acceptance remain pending. Real Android connections are available;
Phase 9 retains open field checks and Phase 10's background collector is unfinished.
The following widget set preserves the original plan.

## First useful widgets

| Widget | Suggested size; adapts to launcher | Content |
| --- | --- | --- |
| Lab status | Compact 2×2, expandable | Server nickname, observed connectivity, running/stopped counts, attention count, last check |
| Favorite VMs/LXCs | Wide 4×2, resizable | Selected VM/LXC names/types, running/stopped/unknown, available CPU/memory and timestamps |
| Backup status | Wide 4×2 | Current observed backup or last visible result, time, and permission/history gaps |

Size proposals are starting layouts, not universal pixel dimensions. Configuration
selects server/favorites, detail privacy and manual/periodic refresh. Each widget
instance retains its own identity. Start with Lab status, then favorites and
backup status as separate increments inside Phase 11.

Use Proxmie's palette and typography where native widget rendering permits.
Running/stopped have filled green/red indicators plus text; unknown/last-known
states never rely on color alone. Support light/dark, launcher resizing, scaling,
loading and unavailable values.

## Actions and data

- Tap opens Home, the selected VM/LXC, backups or Notifications for the correct
  server. A removed server shows setup guidance instead of choosing another.
- Refresh requests one bounded shared collection; simultaneous widget/app
  refreshes coalesce. No polling per widget instance or VM/LXC.
- Power shortcuts, if later added, open the app's normal exact-target preflight/
  confirmation. There is no direct widget Start/Stop POST in the initial scope.
- Read an app-private, versioned snapshot containing only whitelisted display
  values and freshness. Credential references are resolved inside the collector;
  tokens/passwords/tickets never go in widget preferences or intent extras.
- Clear or mark snapshots unavailable after removal, identity change or failed
  authentication. A saved running count with an expired timestamp is last-known,
  not current health. Hidden backup metadata remains unknown.
- Review retention/privacy because the launcher itself displays personal lab
  names. Offer counts-only/minimal labels; no sensitive raw logs on widgets.

## Refresh expectations

Update from new foreground reads and authorized widget interactions; optional
periodic refresh shares the background scheduler. Android's built-in widget
periodic mechanism has a 30-minute floor. WorkManager is an alternative for
periodic refresh, with its own scheduling limits; the launcher is not a live
dashboard while the app is closed.
[Android widget updates](https://developer.android.com/develop/ui/views/appwidgets/advanced).

Always display the check time. Monitoring alerts and automatic widget refresh
have separate switches so disabling alerts cannot silently restart a monitor.
Turning both off leaves cached/manual widgets usable with honest freshness.

## Engineering choice and acceptance

Evaluate native RemoteViews/Glance integration against a maintained Flutter bridge
when this phase starts; no dependency is chosen just for planning. Verify license,
maintenance, platform support, background initialization, secure-store access and
isolate/native ownership before integration. Widgets require native Android
components, not a Flutter page copied into the home screen.

Test multiple launcher instances, resizing, dark/light, large text, restart,
screen lock, data expiry, revoked access, absent VPN, disabled refresh, removal,
deep-link isolation and no direct power submission. Review on a physical phone
as well as emulator fixtures. Debug runs are allowed; release APKs are built only
when the user asks.


## First increment — 2026-10-04

Native RemoteViews, sanitized version-1 private display snapshots, per-instance
counts-only privacy, last-known counts/check time and safe Home/refresh links are
implemented without a new dependency. Refresh opens the foreground app; native
periodic updates redraw cached data only. No power action or background network
collector is added. Full Phase 11 acceptance remains pending.

Implementation and validation: [Phase 11](phase-eleven.md).

Validation: clean analysis, 256 passing tests, Android debug builds and isolated
native storage checks; inspected physical-device RemoteViews fixtures in light,
dark and 200% text (expanded/compact). Actual launcher acceptance remains open.
