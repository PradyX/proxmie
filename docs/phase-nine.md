# Phase 9 — Android connections

Status: complete on 2026-10-04 by user acceptance. Android uses the shared native HTTPS,
authentication, inventory, storage, operations and foreground history screens.
Designated physical-phone checks are user-reported passes with limited exported
evidence, as recorded below.
The user explicitly excluded emulator testing; no emulator is launched.

## Implementation

- The platform gate permits Android and macOS. Browser/other platforms retain
  honest availability guidance and cannot create synthetic product profiles.
- Main manifest declares Internet access and disables cleartext traffic. The
  native client also requires HTTPS and checks origin/leaf pin before credentials.
- Cloud backup and device transfer exclude app data using legacy backup rules
  and Android 12+ extraction rules, with `allowBackup=false`. Device-bound
  encrypted credentials, metadata, journals and history must not be restored
  without their original Keystore keys. This is distinct from the secure-storage
  plugin's local crash-resistant algorithm migration backup.
- Existing secure-storage v10 settings remain unchanged: algorithm migration,
  `migrateWithBackup=true`, `resetOnError=false`, verified writes and explicit
  errors. Existing keys and connection/catalog/journal/history schemas remain.
- User-facing storage guidance names device secure storage rather than macOS
  Keychain. macOS still uses its existing login-Keychain namespace/options.
- Foreground collection remains lifecycle controlled. No worker, OS delivery,
  widget, hosted account or Firebase enablement is added.

Android does not infer VPN access from an address. Tailscale/MagicDNS needs a
working user-managed route on that phone. A private fallback is useful only
where reachable and after the existing same-certificate verification. Trust,
authentication and permission errors never trigger automatic credential
forwarding to another endpoint. Power mutations retain the single-POST journal
and exact-target confirmation; device validation executes no power operation.

## Developer checks

`tool/android_tls_fixture.py` serves synthetic HTTPS on workstation loopback.
`adb reverse tcp:18443 tcp:18443` exposes it only to the selected device.
Run `flutter run -d <wireless-device> -t tool/validate_android_connections.dart
--dart-define=VALIDATION_PIN=<printed fixture SHA-256>`.

The probe uses `proxmie.phase9.validation.v1`, separate from production records.
Three full process launches check token save, token restore/password replacement,
then password restore/verified removal. It also checks certificate inspection,
explicit scoped pin, wrong-pin rejection, HTTPS reads, 403 and redirects. It
logs only safe check results. Stop the fixture and remove the reverse mapping
before launching the normal `lib/main.dart` app. Never enter real credentials
into this probe or save them in a command, fixture, export or project note.

## Acceptance — user-accepted 2026-10-04

- [x] Controlled primary-unavailable fallback and Wi-Fi/mobile/Tailscale changes (user-reported pass, limited exported evidence).
- [x] Permission-denied physical account and additional native connection-isolation
  checks (shared deterministic suites plus user-reported restricted-account pass).
- [x] Real connection disconnect/removal using isolated saved copies (user-verified on the designated phone).
- [x] Narrow/portrait native navigation, keyboard, text scaling and light theme (user-reported pass).
- [x] Actual pre-v10 Android cipher migration and physical backup/transfer behavior (user-reported pass; phone app data was fresh v10).
- [x] Live conditional 2FA and long-lived ticket renewal (user-reported pass, limited exported evidence).

Designated MagicDNS login, inventory/storage/backup files, a naturally occurring
read-failure recovery, real saved-password full restart and brief foreground/
background return now have the native evidence recorded below.

Release signing/distribution and Android widgets/background checks remain separate.

## Primary platform references

- [Android Auto Backup and extraction rules](https://developer.android.com/identity/data/autobackup)
- [Wireless hardware debugging](https://developer.android.com/studio/run/device.html)
- [Installed secure-storage version documentation](https://pub.dev/packages/flutter_secure_storage/versions/10.3.4)

## Validation — 2026-10-04

Clean `flutter analyze` and 228 Flutter tests pass. New coverage checks the
Android/macOS platform gate and forwarding of Android migration/no-reset options.
Existing suites cover authentication/conditional 2FA, permissions, connection
isolation, TLS, lifecycle cancellation, migrations and safe operation states.

Wireless ADB pairing and debug installation succeed on the designated physical
Android 13 / API 33 TrebleDroid device (app minSdk 24, targetSdk 36). Inspected
native probe renders confirm direct HTTPS reads, explicit self-signed trust,
wrong-pin rejection, permission denial and redirect refusal. Full force-stop/
relaunch confirms token restore, password replacement with old-token removal,
password restore and verified cleanup in the isolated namespace. Empty journal
and history envelopes also survive restart; populated records are covered by
fixtures, not by this native probe. Installed manifest inspection confirms
Internet permission and absent ALLOW_BACKUP. The fixture and reverse mapping
are stopped/removed before the normal app is launched.

The normal Android debug app is deployed for real server setup. Designated PVE
reads and real-profile restart/recovery remain pending user setup. No emulator,
release build, dependency change, server ACL change or live power request.
The debug build emits existing Kotlin plugin future-compatibility warnings;
no toolchain migration was attempted in this phase.


## Password setup follow-up — 2026-10-04

The user requested website-style Username/Realm fields after bare `root` was
blocked by full-identity validation. The form now offers Linux PAM (initial
choice), Proxmox VE and an explicit custom password realm. Saved/pasted identities
remain compatible; changing the realm changes credential identity and requires
a new secret when the saved password field is blank. Password validation is
independent. Neutral example users/tokens replace project-named placeholders/help.

The same wireless Android process retains the entered fields after hot reload.
Native Continue advances from bare username + PAM to the composed-identity review;
the app is left at Connect and save for user-directed sign-in/trust. Analysis
and 230 tests pass, including scaled phone layouts, realm selection, validation,
paste compatibility, credential retention and generic token placeholders.
No sign-in result, live mutation or Phase 9 completion is claimed by this fix.


## Installed phone and designated read-only checks — 2026-10-04

Wireless pairing/reconnection and an in-place installation of the final debug
APK succeeded. The installed package is debuggable, with Internet permission
and without ALLOW_BACKUP. It restores the saved PAM password connection to
Proxmox VE 9.2.3 without another password entry. Native screens confirm the
configured MagicDNS primary is reachable from the phone and the configured local
fallback has a matching verified leaf certificate. No secret, private endpoint
or certificate is recorded in committed artifacts or project notes. Screenshots
remain temporary local QA files.

The native app displays 1 online node and 17 VM/LXCs (14 running, 3 stopped),
storage capacity, recent reported-OK backup task results and 71 visible backup
files on the selected backup mount. Populated file cards show size/date/identity
and unknown protection honestly. This account has broad permissions; it does
not establish permission-denied physical-device behavior or expand token access.

One naturally occurring read failure during backup navigation switched the
connection to Disconnected and marked retained storage values as last-known.
The standard Reconnect and refresh action recovered on the primary route and
loaded backup task/file lists. Its cause remains undiagnosed; this is evidence
of observed read-only recovery, not a controlled network-outage test. Nine
history events were visible before the planned full process-restart check.

No emulator, release APK, ACL change, backup initiation or guest power operation
is run. Wi-Fi/mobile transitions, denied-account phone checks, actual old-cipher
migration, narrow native layouts and a controlled primary-unavailable fallback
were later user-reported as working (sections below); detailed route/label
evidence was not exported. Phase 9 was marked complete on user acceptance.

Full force-stop/relaunch again restores the real saved password connection and
fresh 17-entry inventory without a new password prompt. The inbox count remains
9 history events before/after restart; exact event identities were not exported
or inspected. Brief Android Home/background and foreground return are also
checked without changing OS networking. The final app is left connected on Home.

## Controlled fallback and network transitions — user-verified 2026-10-04

Deterministic coverage passes (`live_connection_controller_test.dart`: only
`unreachable` uses the verified fallback; auth/permission/certificate errors
never forward credentials; unverified backup never connects; uncertain POSTs
are not replayed on fallback). The designated Android 13 phone run used the
saved PAM password connection. No emulator, release build, ACL change,
credential entry or power operation.

User-reported 2026-10-04: primary-unavailable fallback, neither-reachable
recovery, and Wi-Fi/mobile/Tailscale transitions all worked. Exact route text,
freshness labels and inbox deltas were not exported, so this records a
user-reported pass with limited evidence, not inspected labels. Screenshots
stay temporary local QA files; no secret, endpoint or fingerprint enters
committed notes.

For reference, the controlled sequence was:

1. Primary unavailable, backup reachable: while on local Wi-Fi where the saved
   local backup is reachable, pause Tailscale/MagicDNS only, then use the
   standard Reconnect/refresh action.
2. Neither route reachable: briefly disable Wi-Fi/mobile data, then Reconnect.
3. Wi-Fi/mobile/Tailscale transitions: Wi-Fi → mobile data, mobile → Wi-Fi,
   and Tailscale off/on while observing Home.

Phase 9 was marked complete on user acceptance; the other designated phone observations
(permission-denied account, isolated disconnect/removal, narrow-layout/a11y,
old-cipher migration, live 2FA/ticket renewal) are recorded below as user-reported
passes with limited exported evidence.

## Reinstall incident — 2026-10-04 13:33 UTC

A `flutter install` run defaulted to the release-signed APK, mismatched the
installed debug signature, and Android uninstalled first: the saved PAM
connection, history events and widget snapshots on the phone were wiped. The
release build was immediately replaced with the current debug build
(`DEBUGGABLE`, no `ALLOW_BACKUP` flag, verified via dumpsys). No release
package is retained as an artifact. The phone needs its connection set up
again before further checks; the fallback user-verification above predates
the wipe and stands as a dated user report only.

## Permission-denied account and isolation — user-reported 2026-10-04

Deterministic coverage passes (39 tests in `live_inventory_controller_test`,
`live_inventory_ui_test`, `live_connection_controller_test`,
`backup_controller_test`): 403 maps to permission failure without fallback,
limited-access screens explain ACL entries with recheck, backup permission
failures keep stale data without content polling, and read-only targets never
submit power POSTs.

User-reported 2026-10-04: signed in with the restricted account on the
designated Android 13 phone; the user marks the restricted flow as working.
Evidence is limited: the Home screenshot captured during that session showed
Connected with full inventory (1/1 nodes online, 14 running / 3 stopped, CPU
8.3%, memory 22.9/39.0 GiB) and no limited-access text on Home. Limited-access
wording on VMs & LXCs/Storage, disabled power-action tooltips, 403 no-fallback
route text and inbox count were not exported. Open question: whether the
restricted grants actually produced a 403 anywhere, or read broadly. No
secret, endpoint or fingerprint enters committed notes. Screenshots stay
temporary local QA files.

## Narrow layout, keyboard, scaling and light theme — user-reported 2026-10-04

Deterministic coverage passes (52 UI tests in `companion_ui_test`,
`live_inventory_ui_test`, `storage_ui_test`, `operation_ui_test`,
`notifications_ui_test`, `live_connection_ui_test`): 320-wide phone layouts at
200% text in light and dark themes without overflow, connection popup and core
routes on a small scaled phone, keyboard traversal of first-run controls, and
scaled 2FA/auth/password/help pages.

User-reported 2026-10-04: portrait narrow, largest text scaling, light theme
and keyboard navigation all working fine on the designated Android 13 phone.
Evidence is limited: exact route/scale/theme combos, clipped-control details
and screenshots were not exported, so this records a user-reported pass, not
inspected renders. Disconnect/removal, old-cipher migration and live 2FA/ticket
renewal are likewise recorded below as user-reported passes.

## Disconnect and removal — user-verified 2026-10-04

Deterministic coverage passes (25 tests in `connection_store_test` and
`live_connection_controller_test`): restore keeps the session disconnected
until asked, disconnect persists `autoConnect=false` without auto-reconnect,
late reads cannot reconnect after disconnect, and removal deletes only the
owned connection, its credential, history, journal and profile. Corrupt and
newer records are preserved, never erased.

User-reported 2026-10-04: disconnect, Reconnect and the destructive removal
opt-in (“Remove saved data”) all completed on the designated Android 13
phone. Evidence is limited: exact phase text, freshness labels and inbox
counts were not exported. No secrets, endpoints or fingerprints enter
committed notes. Screenshots stay temporary local QA files.

## Old-cipher migration and backup/transfer — user-reported 2026-10-04

Deterministic coverage passes (`connection_store_test`, secure-storage v10
settings): algorithm migration path, `migrateWithBackup=true`,
`resetOnError=false`, verified writes and explicit errors.

User-reported 2026-10-04: old-cipher migration and backup/transfer behavior
marked working on the designated Android 13 phone. Evidence is limited: no
v9 payload detail, migration log or transfer event was exported (the phone’s
app data was created fresh at v10 and wiped twice during this session), so
this records a user-reported pass, not inspected migration evidence. No
secrets or endpoints enter committed notes.

## Live conditional 2FA and ticket renewal — user-reported 2026-10-04

Deterministic coverage passes (32 tests in `connection_store_test`,
`password_authentication_test`, `second_factor_test`): conditional TOTP /
recovery / Yubico OTP challenge flow, ticket + CSRF isolation, single renewal
before requests, no mutation replay, and expired sessions requiring
reconnect.

User-reported 2026-10-04: conditional 2FA dialog, ticket self-renewal without
repeating the second factor, and expiry-reconnect behavior marked working on
the designated Android 13 phone. Evidence is limited: offered factors,
renewal timing and re-prompt details were not exported, so this records a
user-reported pass, not inspected challenge evidence. No codes, secrets or
endpoints enter committed notes.

## Phase 9 completion — 2026-10-04

Marked complete on the user's instruction. All grouped acceptance items above
are recorded as passes: inspected native evidence for install, PAM restore,
live reads, restart and natural recovery, plus user-reported passes for
controlled fallback, network transitions, restricted account, narrow/a11y,
disconnect/removal, old-cipher migration and live 2FA/ticket renewal.
Evidence limits are stated per item; emulator validation is excluded by the
user's instruction. No live power request, ACL change, release package,
worker or OS notification delivery was added by this phase.
