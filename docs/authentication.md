# One setup screen, two sign-in methods

The authentication step offers **API token · Recommended** (the default) and
**Username & password**. Both use the same server profile, optional local backup,
Home, VMs & LXCs, Nodes, storage/backups, Notifications and Activity screens.
Available power actions follow effective server permissions, with an exact-target
preflight and confirmation; password sign-in does not itself unlock any action.

## Username and password

Enter a full Proxmox username including its realm, such as `proxmie@pve` or
`proxmie@pam`, and that user's password **in the app**. Password whitespace is
preserved. For `@pam`, the Linux user must exist on the host and have a password;
adding a user record in Proxmox alone does not create a Linux account.

**Connection help** adapts to the selected method. For read-only monitoring, grant
the user **PVEAuditor** at `/` with **Propagate**. API-token sign-in also needs the
same grant for the separated token. Optional Start/Graceful shutdown needs
**VM.Audit + VM.PowerMgmt** at `/vms/ID` for the user, and its separated token when
using token sign-in. Existing audit grants should remain. The server is the
permission authority; Proxmie never provisions users or broadens ACLs.

Server-required two-factor authentication is **not supported by password sign-in
in this increment**, at the user's request. Partial/challenge tickets are rejected
before authenticated reads or persistence. The app recommends an API token while
keeping Proxmox 2FA enabled. No second-factor setup or separate login pages are
introduced. Other realm types are not live-validated; interactive SSO is outside
this flow.

## Transport and sessions

After HTTPS origin/certificate verification, `POST /api2/json/access/ticket`
sends the username and password as form fields. A full matching ticket and CSRF
value are required. Reads use `Cookie: PVEAuthCookie=...`; non-GET requests also
use `CSRFPreventionToken`. Token requests retain the existing API-token header.
Credential-bearing handshakes enforce the exact current leaf pin, origin and
port; HTTP and redirects remain blocked.

Tickets stay in application memory, outside observable state, logs, exports and
snapshots. Before a request, a session nearing its two-hour expiry renews once
through the verified active route using the securely saved password. Concurrent
reads share one renewal. Renewal uses the earlier of the ticket timestamp and
receipt time, with a five-minute margin. There is no background login timer and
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

## Validation — 2026-10-03

Clean Flutter analysis and **147 tests** pass. Added checks cover native loopback
HTTPS login form encoding, cookie/CSRF use, certificate-before-password,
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

## Primary sources

- [Proxmox ticket login API](https://github.com/proxmox/pve-access-control/blob/master/src/PVE/API2/AccessControl.pm): full username, form password, NeedTFA and returned ticket/CSRF fields.
- [Proxmox access control](https://github.com/proxmox/pve-access-control/blob/master/src/PVE/AccessControl.pm): two-hour lifetime and legacy/modern partial tickets.
- [Proxmox HTTP authentication](https://github.com/proxmox/pve-manager/blob/master/PVE/HTTPServer.pm): ticket/token handling and CSRF requirements.
- [Ticket formats](https://github.com/proxmox/pve-common/blob/master/src/PVE/Ticket.pm) and [cookie encoding](https://github.com/proxmox/pve-http-server/blob/master/src/PVE/APIServer/Formatter.pm).

Preview: [password setup](previews/auth-password.png), [token setup](previews/auth-token.png),
[phone](previews/auth-password-phone.png), [dark](previews/auth-password-dark.png),
[large text](previews/auth-password-scaled.png).
