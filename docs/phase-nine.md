# Phase 9 — Android connections

Status: in progress, selected 2026-10-04. Android uses the shared native HTTPS,
authentication, inventory, storage, operations and foreground history screens.
Physical-phone acceptance is required before marking this phase complete.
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

## Acceptance still to verify

- Controlled primary-unavailable fallback and Wi-Fi/mobile/Tailscale changes.
- Permission-denied physical account and additional native connection-isolation
  checks (shared deterministic suites already cover these boundaries).
- Real connection disconnect/removal using isolated saved copies.
- Narrow/portrait native navigation, keyboard, text scaling and light theme.
- Actual pre-v10 Android cipher migration and physical backup/transfer behavior.
- Live conditional 2FA and long-lived ticket renewal.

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
remain unverified. Phase 9 remains in progress.

Full force-stop/relaunch again restores the real saved password connection and
fresh 17-entry inventory without a new password prompt. The inbox count remains
9 history events before/after restart; exact event identities were not exported
or inspected. Brief Android Home/background and foreground return are also
checked without changing OS networking. The final app is left connected on Home.
