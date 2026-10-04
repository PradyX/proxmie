# One setup screen, two sign-in methods

The authentication step offers **API token · Recommended** (the default) and
**Username & password**. Both use the same server profile, optional local backup,
Home, VMs & LXCs, Nodes, storage/backups, Notifications and Activity screens.
Available power actions follow effective server permissions, with an exact-target
preflight and confirmation; password sign-in does not itself unlock any action.

## Username and password

Enter the username and select its **Realm**, just as in the Proxmox website.
**Linux PAM** is the initial password choice: enter `root` for the built-in root
account. Select **Proxmox VE** for a user created in the pve realm. **Custom realm**
accepts an explicitly configured password realm ID; browser SSO is unsupported.
The app composes the API identity internally. An existing `user@realm`
identity also works: its realm updates the selector, and Continue splits the
username into its separate field. Saved identities also
restore into those fields, preserving the existing schema and secure secret keys.

Enter the password **in the app**. Password whitespace is preserved. For PAM,
the Linux user must exist on the host and have a password; adding a user record
in Proxmox alone does not create a Linux account. Changing username or realm
requires a new password when editing an existing connection.

**Connection help** adapts to the selected method. For read-only monitoring, grant
the user **PVEAuditor** at `/` with **Propagate**. API-token sign-in also needs the
same grant for the separated token. Optional Start/Graceful shutdown needs
**VM.Audit + VM.PowerMgmt** at `/vms/ID` for the user, and its separated token when
using token sign-in. Existing audit grants should remain. The server is the
permission authority; Proxmie never provisions users or broadens ACLs.

## Conditional two-factor authentication

On 2026-10-03 the user requested 2FA for accounts that have it configured. The
existing password flow now opens one in-app dialog **only after Proxmox returns
its signed modern second-factor challenge**. Users without a challenge finish
normally; API-token access remains recommended/default and has no code prompt.
No separate login route, factor enrollment, permission expansion or mandatory
app-level 2FA is introduced.

The dialog offers only factors advertised in the challenge: **authenticator
(TOTP) codes**, available **single-use recovery keys**, and **Yubico OTP**.
Empty recovery-key lists are unavailable. WebAuthn/U2F security-key authentication
and old legacy challenge formats remain unsupported, with API-token/web-interface
guidance. Other realm types and interactive SSO are not live-validated.

A partial ticket never becomes a request cookie/session. After verifying the
same origin and current leaf pin, the second POST to `/access/ticket` sends
`username`, the signed ticket in `tfa-challenge`, and the typed factor response
in `password`; it does not resend the account password. A complete matching
session, version and effective permission read are required before saving a new
connection. Challenges and codes stay private/in memory; observable state holds
only the account, verified address, factor choices, local expiry and safe errors.
The input clears on submission/switch/disposal. Neither codes nor challenges are
persisted or exported.

The prompt has a conservative local five-minute limit. Cancellation, expiry,
new sign-in, disconnect/removal and disposal invalidate it. Late responses cannot
save or lend a session. Concurrent clicks submit once. An authentication rejection
allows a **manual** retry; transport uncertainty closes the pending challenge
without replay or fallback, including a possibly consumed recovery key. Reachability
failures after the challenge starts, including post-factor version/permission
reads, never restart login through the backup route. Saved
password restoration can request a fresh factor, since tickets are not persisted.
Navigation waits for sign-in resolution so restoration does not dismiss the prompt.

## Transport and sessions

After HTTPS origin/certificate verification, `POST /api2/json/access/ticket`
sends the username and password as form fields. A full matching ticket and CSRF
value are required. Reads use `Cookie: PVEAuthCookie=...`; non-GET requests also
use `CSRFPreventionToken`. Token requests retain the existing API-token header.
Credential-bearing handshakes enforce the exact current leaf pin, origin and
port; HTTP and redirects remain blocked.

Tickets stay in application memory, outside observable state, logs, exports and
snapshots. Before a request, a session nearing its two-hour expiry renews once
through the verified active route using the **full existing ticket** as the
renewal credential. This avoids repeating the second factor while the ticket is
valid. Concurrent reads share one renewal. If the ticket has expired, password
login may require a fresh challenge: active reads stop with sign-in guidance,
and explicit reconnect opens the shared prompt. An operation is never queued
or resumed automatically after factor completion. Renewal uses the earlier of
the ticket timestamp and receipt time, with a five-minute margin. There is no background login timer and
no login/renewal retry after a rejected or uncertain power POST. Existing
reservation, confirmation and server-task rules still apply.

Absent optional credential keys are read-checked before deletion. An isolated
macOS login-Keychain check reproduced plugin error `-34018` on an absent item;
cleanup now treats absence as a no-op, including rollback and interrupted removal.

The application caches credentials only for their owning connection, method,
principal and trusted routes, avoiding repeated Keychain reads during polling.
Disconnect, removal, disposal and authentication/certificate failures clear the
session. Canceled or obsolete renewal replies cannot reattach it. Fallback stays
limited to a previously verified same-certificate route after reachability
failure; bad credentials or 2FA requirements do not switch routes.

## Persistence compatibility

Catalog **schema version 2** adds the authentication method and username. Version
1 remains readable as API-token metadata; it is upgraded on a subsequent metadata
write/save. Unknown and corrupt versions are preserved. Existing connection IDs,
API-token keys, operation-journal schema and Keychain namespace remain intact.

Token secrets retain `proxmie.connection.token.v1.<id>`; passwords use the
separate `proxmie.connection.password.v1.<id>` key in the same platform secure
store (`proxmie.connections.v1` macOS login Keychain). Catalog metadata contains
neither password, token secret, ticket nor CSRF token. Method changes read-verify
the new secret and catalog before deleting the obsolete secret; failures attempt
rollback of all owned records. Removal disables auto-connect before deleting both
credential kinds and the catalog. There is no plaintext fallback or crash-atomic
multi-item storage claim.

When editing, an empty secret retains the saved credential only if **method and
identity are unchanged**. Changing either requires a new secret. Switching the
selector clears the hidden secret field. Inventory and backup cache ownership
includes method and identity so one sign-in cannot lend data to another.

## Shared-credential validation — 2026-10-03

The original shared-credential increment passed clean Flutter analysis and
**147 tests**. Added checks cover native loopback HTTPS login form encoding, cookie/CSRF use, certificate-before-password,
redirect/401 boundaries, rejection of malformed/expired/TFA tickets, single-flight
renewal, canceled late renewal, shared exact-target power permissions and
confirmations, v1 compatibility, method-switch rollback/removal and the unified
form at 200% text in both themes. Fixture power tests never touch live guests.
Actual Flutter desktop/phone/light/dark/large-text auth renders were reviewed;
synthetic fixtures are restricted to tests and developer previews.

The existing macOS debug process (PID 82738) was hot restarted and restored its
saved API-token connection. An isolated native Keychain namespace verified
synthetic token save, password write/read, switching back with password deletion,
and full removal; it was cleaned up and no production credential was copied.
The native absent-item failure reproduced before the guard and disappeared after
it. One UI-inspection callback inadvertently re-saved the existing token profile,
exposing that cleanup failure; the secure token survived and restoration passed
after correction. The same native setup widget showed token fields, then password fields, then
returned to token mode. The saved connection remained connected and both
completed operation records restored with zero pending operations. The app was
left on the authentication step for review. No live guest power request was executed.

macOS release builds/signature verification and a web authentication build pass;
the final native cleanup also passes clean analysis and all 147 tests.
Live password authentication, PAM/pve realm compatibility and long-lived real
ticket renewal still need user-entered credentials in the app. Password secure
storage/restoration has native synthetic coverage; real saved-password
restoration is not claimed. Real server connections remain macOS-only. No
additional live power operation is authorized.

## Two-factor validation — 2026-10-03

Clean analysis and **166 tests** pass. New coverage checks challenge parsing,
configured/empty factor choices, mismatched/malformed/expired challenges,
no-2FA and API-token regressions, form/cookie boundaries on native loopback pinned
HTTPS, ticket-only renewal, explicit wrong-code retries, uncertain recovery
responses, cancellation/late replies/new owners, saved-password challenges,
expiry before submission, and shared desktop/phone/light/dark/200% text UI.
Power preparation is blocked during pending 2FA; completing it performs no
VM/LXC POST, reservation or implicit action replay. No live power request was made.

Actual Flutter prompt previews were rendered and reviewed. The existing macOS
debug process (PID 82738) was hot restarted and restored its saved API-token
connection. Native widget inspection confirmed both auth field sets and
conditional 2FA guidance, two completed operation records and none pending; the
app is left on the unified auth step. No password/code was entered or production
credential copied for this check.

The final macOS release build and deep/strict ad-hoc signature verification pass.
Its generated bundle was recreated to correct a stale incremental App.framework
seal; signing settings were unchanged. The web release build also passes
(`--no-wasm-dry-run`); its existing Cupertino font-family warning remains. These
builds do not validate live password/2FA authentication or additional platforms.
Live password/2FA sign-in, actual realm behavior, hardware OTP devices and
long-lived real ticket renewal remain unverified; credentials and codes must
be entered by the user inside the app. No server account or factor settings were
changed. Real connections remain macOS-only.

## Primary sources

- [Proxmox ticket login API](https://github.com/proxmox/pve-access-control/blob/master/src/PVE/API2/AccessControl.pm): full username, form password, NeedTFA and returned ticket/CSRF fields.
- [Proxmox access control](https://github.com/proxmox/pve-access-control/blob/master/src/PVE/AccessControl.pm): two-hour lifetime and legacy/modern partial tickets.
- [Proxmox second-factor dialog](https://github.com/proxmox/proxmox-widget-toolkit/blob/master/src/window/TfaWindow.js): server-offered factors and challenge response form.
- [Proxmox HTTP authentication](https://github.com/proxmox/pve-manager/blob/master/PVE/HTTPServer.pm): ticket/token handling and CSRF requirements.
- [Ticket formats](https://github.com/proxmox/pve-common/blob/master/src/PVE/Ticket.pm) and [cookie encoding](https://github.com/proxmox/pve-http-server/blob/master/src/PVE/APIServer/Formatter.pm).

Preview: [password setup](previews/auth-password.png), [token setup](previews/auth-token.png),
[phone](previews/auth-password-phone.png), [dark](previews/auth-password-dark.png),
[large text](previews/auth-password-scaled.png).

Two-factor previews: [desktop](previews/auth-2fa.png), [phone](previews/auth-2fa-phone.png),
[dark](previews/auth-2fa-dark.png), [large text](previews/auth-2fa-scaled.png).


## Realm selection and validation — 2026-10-04

The user requested a website-style realm selector after bare `root` was rejected
by the old full-identity form. Password setup now separates Username and Realm
(Linux PAM, Proxmox VE, Custom realm), with an explicit PAM default. The password
field validates its own value independently, avoiding false password errors when
the identity is invalid. Full pasted/saved identities remain compatible; review
shows the composed API identity. Credential examples are neutral: `example` for
username and `example@pam!token-name` for a complete API-token ID. Help uses
synthetic example users/tokens, never a saved secret.

Coverage checks bare root/PAM advancement, password preservation and empty-value
rejection, PVE/custom realm selection/validation, pasted identities, edit retention
and neutral placeholders. Physical Android hot reload retains entered fields,
and Continue now reaches review with the correct composed identity. Live sign-in,
2FA and network recovery were covered by the completed Phase 9 acceptance (user-reported passes with stated evidence limits).
