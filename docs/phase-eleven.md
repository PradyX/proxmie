# Phase 11 — Android widgets

**Status — 2026-10-04:** selected and in progress. The first increment is a native
Lab status widget. Favorites, backup status, periodic network refresh and full
launcher acceptance remain pending. Phases 9 and 10 retain their open checks.

## First increment

- Native RemoteViews/AppWidgetProvider, using the existing platform channel;
  no new Flutter, Glance or worker dependency. Compared with Glance/Flutter
  bridges, this small display needs no Compose runtime or background isolate.
- Per-instance selected connection and counts-only privacy default. Reconfigure
  through the launcher; the current single saved-server catalog offers that server.
- Running/stopped/unknown VM/LXC counts (templates excluded), partial-read label,
  observed attention count and absolute check time. No guest names, server URLs,
  credential IDs, certificates, raw payloads or error messages in display storage.
- Version-1 app-private snapshot, rebuilt only from existing app providers.
  Unsupported/corrupt snapshots are unavailable and preserved on ordinary writes.
  Confirmed absence of a saved connection clears the display record. Instance
  deletion removes only its own scope/privacy settings.
- Trust/authentication/access failures and disabled auto-connect suppress counts.
  Missing/mismatched inventory is unavailable; reachable does not imply node health.
- All cached connectivity is labeled **Last-known**, even immediately after a read.
  Attention is **At check**, never a claim of continuous observation. Android may
  delay widget redraws; the label/time stays honest without a timer guarantee.
- Tap resolves the opaque instance ID to its saved scope and opens Home only when
  the app's active connection matches; absent/different scope opens Servers.
  Refresh opens the app and requests the existing bounded shared collector after
  Home resumes monitoring. Neither action submits power operations.
- Native 30-minute updates redraw cached data only. No network work runs while
  the app is closed; no widget setting re-enables system alerts. Automatic network
  refresh requires Phase 10's unfinished collector and remains unavailable.
- Light/night resources, resizable metadata and scalable text are implemented;
  compact large-text mode offers resize guidance; actual launcher sizing/text acceptance is still required.

## Validation and remaining acceptance

Dart projection/link fixtures cover field whitelist, templates/unknown counts,
connection and route isolation, stale state, disabled connection, authentication,
trust and access failures, removal and injected routes/actions. Native isolated
instrumentation exercises whitelist persistence, schema/corrupt preservation,
malformed counts, explicit clearing and independent instance deletion. It uses
a separate isolated preference namespace with redraw disabled, never real saved
credentials or widget data. Native RemoteViews are rendered from fixtures on the
physical device; light/dark at 240×240 dp and 200% text at 240×600 dp and compact
240×240 dp are inspected. Large-text compact view keeps time/Open visible and
asks for resizing to show full details.

Physical checks still required before completion: multiple placed widgets,
reconfiguration, minimum/resized layout, light/dark and large text, actual taps,
expiry while hidden, restart, removal and absent VPN/revoked access. No emulator
run, live mutation, ACL expansion, release package or background network read is
part of this increment. A process termination between saved-profile removal and
the next display projection can leave a cached last-known widget until the next
app launch; transactional native invalidation remains an acceptance follow-up.

## Platform references — checked 2026-10-04

- [Android RemoteViews widget model](https://developer.android.com/develop/ui/views/appwidgets)
- [Per-instance configuration and reconfiguration](https://developer.android.com/develop/ui/views/appwidgets/configuration)
- [Cached updates and timing limits](https://developer.android.com/develop/ui/views/appwidgets/advanced)

The implementation uses platform APIs rather than copying upstream source/assets.
See [widget plan](android-widgets-plan.md) and [roadmap](roadmap-next.md).


## Validation record — 2026-10-04

`flutter analyze` is clean; all **256 Flutter tests pass**. Android debug APK and
native debug instrumentation APK build successfully. The final debug app is
installed in place on the designated wireless Android 13 phone. Isolated native
checks pass for snapshot whitelist, malformed/unsupported/corrupt records,
explicit clearing and independent instance deletion; native render checks prove
content fits the selected allocations. Four physical-device fixture renders are
visually inspected: light/dark at 240×240 dp, 200% text expanded at 240×600 dp,
and 200% compact at 240×240 dp. Synthetic snapshots stay in a separate test
preference namespace with launcher redraw disabled. Screenshots stay outside
Git and the vault. No real connection removal, power request, ACL change, release
build, emulator run or hidden network collector was performed.

Android registers the Lab status provider with resizing and native configuration.
A widget was not placed on the launcher in this increment: actual multi-instance
placement, tap/refresh, resizing/reconfiguration and restart/removal field checks
remain unverified. Phase 11 is **in progress**, not complete.

After the final installed app restarted on Home, its real foreground read
published the designated connection's sanitized snapshot: **14 running,
3 stopped, 0 unknown VM/LXCs, 0 attention items**, with a check timestamp.
Only whitelisted display fields were inspected; credential storage was not read.
This verifies real projection persistence, not a placed launcher widget.
Feature commit: `ef2a69a` (`feat: start Android Lab status widgets`), local only.
