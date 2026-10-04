# Connect your Proxmox server

Phase 2 adds one saved, read-only connection to the **macOS app**. It verifies
your sign-in and reads Proxmox VE permissions and version. The same setup step
now supports recommended API tokens or username/password; see [Authentication](authentication.md). [Phase 3 resource
screens](phase-three.md) use real inventory. Demo/sample mode was removed on
2026-10-03; browser and other unsupported platforms show macOS availability
guidance without a simulated connection option.

## Demo retirement — 2026-10-03

At the user's request, product demo/sample mode is removed across welcome/setup,
Servers, Settings, inventory, storage/backups and action outcomes. Old `?demo=1`
links use the regular connection setup; an obsolete sample profile ID shows the missing
server message. UI server context is projected only from secure saved metadata,
with synchronous notifications so removal/replacement cancels pending reads.
No persistence schema, credential namespace, trust flow or server permission is
changed. Synthetic transports/data remain confined to tests/developer previews.

Clean Flutter analysis and all **117 tests** pass, including real setup/edit/
removal paths, correctable hints and optional fallback, restoration, connection
isolation, canceled late reads, exact-target operations and scaled phone layouts.
Current welcome/token and settings fixture renders were visually reviewed.

The same macOS process (PID 82738) was hot restarted; its secure saved connection
restored and its real inventory still contains 17 VMs/LXCs. Native widget
inspection found Appearance/About without sample controls, and the real operation
journal restored both completed records with no pending operation. The OS window
was hidden, so polling remained paused and inventory visibly last-known. Debug
warm-up frames were used only for widget inspection; mouse-driven review remains
separate. The app was left on VMs & LXCs. No live power request was executed.

## Start in VS Code

Use **Stop**, then **Run** once. Hot reload/restart cannot apply the new native
outbound-network entitlement or the earlier secure-storage plugin update.
The existing macOS app was reused for UI refreshes during development.
Firebase remains disabled by default.

1. Enter your server's HTTPS origin, including its port, such as
   `https://192.168.1.10:8006`. Without a scheme, HTTPS is assumed; no port is
   guessed. Paths, queries, fragments and credentials in URLs are rejected.
2. Review the address hint. A likely Tailscale address offers an optional local
   backup for the same server. You can skip it or correct the hint.
3. Choose **API token · Recommended** or **Username & password** on the same step.
   For token sign-in, enter a full **API token ID**, such as `companion@pve!proxmie`, and its secret
   **in the app**. Use a dedicated user/token with read-only permissions. With
   privilege separation, the token's permissions are limited by both its own
   and its user's permissions. For password sign-in, enter `user@realm` and that
   user's password. If the server requires 2FA, the shared dialog offers its
   configured authenticator codes, recovery keys or Yubico OTP. WebAuthn/U2F
   security keys remain unsupported; API token stays recommended. Keep 2FA enabled.
4. Review and select **Connect and save**. The connection is confirmed only
   after authenticated reads and verified secure-storage writes succeed.

Token guidance: [Proxmox user-management documentation](https://github.com/proxmox/pve-docs/blob/master/pveum.adoc).
Core use requires no hosted Proxmie account or Firebase sign-in.

## Create a read-only API token

Select **Connection help** above the token fields for an in-app, scrollable
guide. Opening it preserves your entered fields and does not contact the server.
In the Proxmox web interface, use an account that can manage users and permissions:

1. **Datacenter / Permissions / Users / Add**: create `proxmie` in the
   **Proxmox VE authentication server (`pve`)** realm, set/confirm its password
   there, and leave **Enabled** checked. An existing dedicated user can keep its
   actual name/realm; use `@pam` throughout if that is its realm.
2. **Datacenter / Permissions / Add / User Permission**: choose path `/`, user
   `proxmie@pve`, role **PVEAuditor** and **Propagate** checked. PVEAuditor is in
   this Role dropdown; creating a custom role is unnecessary.
3. **Datacenter / Permissions / API Tokens / Add**: choose that user, enter just
   `proxmie` as the short **Token ID**, keep **Privilege Separation** checked and
   choose a suitable expiry. Copy the secret shown after adding the token; it is
   displayed once.
4. **Datacenter / Permissions / Add / API Token Permission**: choose path `/`,
   token `proxmie@pve!proxmie`, role **PVEAuditor** and **Propagate** checked.
   Privilege separation requires permission grants on both the user and token.
5. In Proxmie, enter the full ID `proxmie@pve!proxmie` and the token secret. For an
   existing PAM user, the equivalent example is `proxmie@pam!proxmie`.

This setup permits read-only visibility across the Datacenter. The **Permissions**
window under Users shows existing grants; add them from the main Datacenter
Permissions page. The help also explains missing-permission and token-rejection
checks. No Proxmox user, token or permission is created automatically by Proxmie.
Menu/field names were checked against Proxmox's
[ACL interface](https://github.com/proxmox/pve-manager/blob/master/www/manager6/dc/ACLView.js),
[user form](https://github.com/proxmox/pve-manager/blob/master/www/manager6/dc/UserEdit.js)
and [token form](https://github.com/proxmox/pve-manager/blob/master/www/manager6/dc/TokenEdit.js).

## Certificate trust

System TLS verification is the default. For an untrusted certificate, compare
the displayed SHA-256 fingerprint with the certificate on your server using an
independent trusted route before choosing **Trust this certificate**. Trust
applies to that address and certificate. Expired/not-yet-valid certificates
must be renewed, and changed certificates require review in **Edit connection**.

The client checks the exact leaf fingerprint during each TLS handshake before
credentials are sent. HTTP and redirects are blocked. No global trust bypass is
installed. Routine renewal also changes a pinned certificate and requires review.

## Optional local backup

The backup is checked without credentials. Automatic fallback is enabled only
when its certificate fingerprint matches the verified primary certificate. An
unreachable or different-certificate backup is saved as **unverified**, allowing
the primary connection to work. **Verify local backup** lets you check it later.

On startup or **Check connection**, the client tries the primary. A transport
reachability failure permits one attempt on a verified backup, with the active
address shown in Servers and the toolbar popup. Authentication, permissions,
certificate or response errors do not trigger route switching. Local fallback
still requires a network route to that address.

Matching certificates establish the same TLS key identity. Shared proxy/wildcard
certificates can represent several services, so configure both addresses to the
intended Proxmox server. Pairing endpoints with different certificates is deferred.

## Saved connection and recovery

- **Check connection** repeats the verification; **Connected** reflects the last
  completed check, with its timestamp in Home. Background monitoring and refresh
  are Phase 3 work.
- **Disconnect** cancels current checks and disables automatic reconnection after
  restart. **Check connection** enables it again after a successful check.
- **Edit connection** can retain the existing secret by leaving the secret field
  empty when the method and identity are unchanged. Changing either requires its secret.
- **Remove connection** disconnects and deletes only this profile's saved metadata
  and credentials. It does not revoke access on Proxmox or erase appearance settings.
  Automatic reconnection is disabled before deletion, so an interrupted deletion
  remains disconnected and can be retried. If Keychain cannot save that change,
  the error explains that automatic reconnection may still be enabled.
- Setup, Servers and Settings have no sample-profile or connection-preview controls.
  Only the securely saved real server supplies product data.

Metadata now has schema version 2; legacy version 1 remains readable as token
metadata and upgrades on the next write. Token secrets and passwords have
separate secure-storage keys (see [Authentication](authentication.md));
neither is written to a plaintext file. macOS connections use the login Keychain
service `proxmie.connections.v1`, separately from the existing appearance store.
Failed saves attempt rollback; storage failures never claim a confirmed save.
Unknown/corrupt formats are preserved rather than reset automatically. Locked or
denied Keychain access produces a recoverable storage error with no plaintext
fallback. Raw HTTP payloads, credential headers and transport errors are not logged.

### Repeated Keychain prompts during development — 2026-10-02

The user reports repeated macOS password prompts for `proxmie.connections.v1`.
This is authorization to read the saved item in the **login Keychain**; enter the
login Keychain password in the macOS dialog. [Apple explains that Allow grants
one access and Always Allow remembers access](https://support.apple.com/guide/keychain-access/kyca1243/mac).

Inspection of the current Debug app confirms valid **ad-hoc** signing, no Team ID,
and a designated requirement tied to the executable's code hash. A changed
rebuild can therefore change the identity trusted by Keychain; remembered access
may not carry over. This is an explanation consistent with the build evidence,
not an inspection of the user's item ACL or proof of every prompt's cause.
[Apple documents stable identity across updates](https://developer.apple.com/library/archive/documentation/Security/Conceptual/CodeSigningGuide/Procedures/Procedures.html).
Use Always Allow for this app if available, and reuse hot reload during development.
Stable certificate-based signing and persistent access across rebuilds remain
to be configured and verified. Existing saved items may require approval once
for the new identity. No signing, Keychain ACL, storage options or saved secrets
were changed during this investigation.

## Implementation and validation — 2026-10-02

- `lib/features/connections/domain/`: token validation, saved profile, trust and
  connection-result models.
- `data/`: connection-scoped native TLS/HTTP transport, safe API parsing and a
  serialized secure store. Browser transport explicitly rejects real connections.
- `application/`: cancellation/generation ownership, save/restore, reconnect,
  disconnect/remove and bounded verified fallback.
- `presentation/`: guided token/certificate flow, last verification, active route
  and recovery actions. Synthetic fixtures remain restricted to tests and developer previews.

The only authenticated API operations are `GET /api2/json/access/permissions` and
`GET /api2/json/version`. Permission values describe propagation, including zero
for a granted non-propagating privilege; they are not grant/deny booleans. Source
checks used [AccessControl.pm](https://github.com/proxmox/pve-access-control/blob/master/src/PVE/API2/AccessControl.pm)
and [API2.pm](https://github.com/proxmox/pve-manager/blob/master/PVE/API2.pm).

Static analysis and 39 Flutter tests passed. Tests cover local HTTPS certificate
rejection/pinning before headers, redirects, safe authentication/permission
errors, malformed responses, obsolete checks, fallback boundaries, save rollback,
corrupt metadata, disconnect/removal and large-text UI. Flutter previews under
`docs/previews/phase-two-*.png` use explicit synthetic transports/storage; their
displayed version and permission values are fixtures. macOS arm64 Debug native
compilation and release JavaScript web compilation passed.
An Xcode-hosted test also wrote, read, updated and deleted a unique synthetic
item in the connection's login Keychain namespace with the app's existing local
signing and sandbox. It did not access existing credentials.

## User-reported server check — 2026-10-02

After user/API-token permission setup, the user confirmed that Proxmie connected
and restored the saved connection automatically after restarting the macOS app.
This records a user-observed check, rather than an agent-run live integration test.
No endpoint, token secret or private response data was collected in this record;
the deployed Proxmox version has not been reported.

## Designated-server recovery checks — 2026-10-02

Phase 2 is validated for the existing macOS debug app and the user's designated
**Proxmox VE 9.2.3** server. The agent reused the VS Code app, hot-reloaded the
removal fix with the same native process, and invoked the production controller,
client and Flutter secure-storage plugin through its local debug service.

The token stayed inside the app and Keychain. An isolated Keychain namespace held
a temporary profile/token copy for validation; the user's original profile,
credential and connected session were preserved. Only safe check results and the
version were returned. Temporary validation records were removed.

- Authenticated primary and verified local-backup reads returned version 9.2.3.
- Disconnect remained disconnected after recreating the provider container and
  restoring from native storage. Manual reconnect enabled auto-connect again.
- Removal left no profile or credential after restoration and preserved an
  unrelated synthetic Keychain entry. Full app restart was already user-confirmed.
- A controlled unreachable primary in the isolated profile recovered through the
  real, pinned local backup. Controlled unreachable routes also covered both
  unavailable and no backup; an unverified backup was refused.
- A deliberately mismatched pin against the real primary failed with a certificate
  error; a synthetic invalid token was rejected. Neither enabled fallback.
- A regression test first reproduced interrupted deletion retaining auto-connect.
  Removal now persists disabled auto-connect before deletion, preserves other
  profiles/corrupt records, and explains failure to persist removal intent.

Clean `flutter analyze` and **42 Flutter tests** passed after the fix. Native
storage checks used the full Flutter/plugin path; earlier native/web builds remain
the build evidence. No guest, server configuration, ACL or VPN state was changed.
Physical Tailscale/LAN outages, an actual certificate rotation and live ACL-denial
checks were not performed; permission errors and TLS protection also have local
HTTPS/fixture coverage. No broader server-version or platform range is claimed.

Original Phase 2 boundary (2026-10-02; later increments are linked above):
live inventory, polling, multiple live servers, password/2FA sign-in, guest
operations and additional shipping platforms are separate work.

## API help UI follow-up — 2026-10-02

The API entry screen now includes the guide above. Desktop, phone, dark and
200% text layouts were rendered and inspected. A widget check verifies scrolling,
closing without losing the token fields, no transport/storage activity from help,
and successful normal submission afterwards. Clean analysis and **43 Flutter
tests** passed. The existing VS Code macOS process was hot-reloaded; no native
plugin/build change or live permission modification was needed.


## Keychain prompt rechecked — 2026-10-04

The user again reports the `proxmie.connections.v1` login-Keychain dialog during
icon verification. The newly built Debug app is still ad-hoc signed with no Team
ID; rebuild identity changes remain the likely explanation. Its saved-item ACLs
were not inspected. The icon task did not alter signing, secure-storage options,
Keychain ACLs or credentials. Allow is a single access; Always Allow remembers
that app identity, which an ad-hoc rebuild may change. Stable certificate-based
development signing remains the durable follow-up; an existing item can require
one approval for that new identity. The dialog takes the local login-Keychain
password, never a code/chat input. No attempt to answer the dialog was made.
[Apple signing requirements](https://developer.apple.com/documentation/technotes/tn3127-inside-code-signing-requirements),
[Apple Keychain choices](https://support.apple.com/guide/keychain-access/kyca1243/mac).
