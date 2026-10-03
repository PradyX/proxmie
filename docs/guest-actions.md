# Guest actions and local activity

Open a VM or LXC under **VMs & LXCs** for **Start**, **Graceful shutdown** and **Activity**.
The activity route is `/guests/activity`; it shows operations requested from
Proxmie for the selected connection, separate from server-wide backup activity.
Both [authentication methods](authentication.md) use these same screens,
per-target permission checks, confirmations and task tracking.

VM/LXC inventory cards also expose outlined icon-only Start and Graceful shutdown
controls at their top right. They use the same preflight, confirmation, journal
and task tracking as the details screen. The stop icon requests graceful
shutdown. Tooltips explain disabled controls, including stale data, locks,
templates, current status, missing per-target permissions and unresolved work.
After submission, an Activity shortcut lets the user follow the outcome; the
notice does not claim successful completion. Preflight failures appear in a safe
message. Long confirmation titles and contents scroll on small or scaled screens.

## Scope and confirmation

The first action set supports ordinary VMs and containers on a confirmed-online
node. Templates, locked/unknown guests, stale inventory and HA-managed guests are
unavailable. A confirmation identifies the server, active address, guest name,
type, ID and node, with the consequence of the selected action. Closing it sends
no mutation. It expires after 30 seconds or a verified-session change.

Before confirmation and again before submission, the app reads the effective
permissions at `/vms/{id}` and the guest's current status. It checks identity,
name when supplied, status, locks and HA management. State is checked again after
the journal write. Server permission/precondition checks remain authoritative;
another administrator can change a guest between a read and submission.

Shutdown sends `forceStop=0` and `timeout=60`. Start sends no extra flags. There
is no force-stop, reset, reboot, lock bypass, deletion or bulk operation. Guest
services must support clean shutdown; the task can fail or time out.

## Permissions

**PVEAuditor remains sufficient for monitoring.** Power actions stay disabled
with the read-only token. To opt into power management for a particular guest:

1. In Proxmox **Datacenter → Permissions → Roles → Create**, create a role such
   as `ProxmiePower` containing **VM.Audit** and **VM.PowerMgmt**.
2. Add a **User Permission** at `/vms/{id}` for the dedicated user and this role.
3. With privilege separation enabled, add an **API Token Permission** at the same
   guest path for the exact token used by the app and the same role. Keep the
   existing PVEAuditor grants at `/` and privilege separation.
4. Use **Recheck permissions** in Proxmie. Availability is checked per guest.

A role assigned at a guest path can replace roles inherited from `/`; including
VM.Audit retains guest visibility and status reads. Separated tokens use the
intersection of user and token privileges, so both assignments are required.
See the official [permission inheritance and token rules](https://github.com/proxmox/pve-docs/blob/master/pveum.adoc#inheritance).

This privilege also permits other power operations through Proxmox's API; the
Proxmie interface exposes only the two actions above. Do not broaden permissions
on `/` merely to test one guest. Credentials stay in the app/Keychain.

Contracts were inspected in the official [Proxmox API definitions](https://pve.proxmox.com/pve-docs/api-viewer/apidoc.js),
[container status API](https://github.com/proxmox/pve-container/blob/master/src/PVE/API2/LXC/Status.pm)
and [task status API](https://github.com/proxmox/pve-manager/blob/master/PVE/API2/Tasks.pm).
No upstream implementation or assets were copied.

## Submission, tasks and recovery

A version-1 journal in the existing macOS login Keychain namespace is written
and read back **before** the single POST. It first reserves an uncertain outcome,
so interruption cannot silently remove the duplicate-action block. Once a valid
task reference is received, the record becomes accepted. Only a matching task
status of `stopped` with `exitstatus=OK` marks the server task completed.
Non-OK results are shown with a fixed error description; raw task errors, logs,
user fields and credentials are not displayed or logged.

One power request/task workflow is active per connection. An uncertain operation
also blocks further actions on its guest. A POST is never retried or replayed
through another address. A known task can be read through the owning verified
primary/local routes with the same certificate pin. Repointing a profile cannot
send its old task reference to a replacement endpoint.

Task reads run every five seconds while the app is visible, one at a time. They
pause when hidden and resume when eligible. After five minutes of a running task,
or an unconfirmed read, automatic tracking stops and **Check task status** remains
available. Closing the app or a page does not cancel server work. Restart restores
the journal and never resubmits an action. Corrupt/future-version journals are
preserved and disable power actions until readable; there is no plaintext fallback.

Without a usable task reference, inspect the guest and its tasks in Proxmox. Only
after confirming the operation is no longer running, use **I reviewed this in
Proxmox**. This records a user review and releases the block without claiming
verified success. Confirmed task completion refreshes the shared inventory.

The journal keeps up to 50 records, retaining unresolved entries when pruning
older completed records. Removing a connection explicitly forgets its local
operation history and token; it does not stop server tasks or revoke the token
in Proxmox. Failed journal cleanup leaves the connection disconnected for retry.

## Card action entry points — 2026-10-03

The user's UI refinement adds Start/Graceful shutdown icons to VM/LXC cards and
outlined details links. Cached availability uses the closest known target grant;
a power grant for another VM/LXC cannot enable the control. Authoritative
per-target checks before confirmation/submission remain unchanged. This increment
changes no operation transport, persistence, task polling or live authorization.

Clean Flutter analysis and all **119 tests** pass. New fixtures verify exact-target
card confirmations, cancellation without POST, a single tracked fixture request,
other-target permission isolation and rejected preflight without submission.
Long titles fit 320px/200% text in both themes. Actual Flutter fixture previews
were visually checked. The existing macOS app was updated and its card control
counts/availability inspected; no additional live power action was executed.

## Validation status — 2026-10-02

Synthetic tests cover exact targets, effective permissions, templates/locks/HA,
stale inventory, expiring confirmations, journal reservation/readback, interrupted
requests, rejected/malformed replies, task completion/failure, bounded tracking,
route replacement and removal with a late response. Actual Flutter confirmation,
activity and 200% phone layouts are exercised with fixtures. Demo action
simulations were removed from the product on 2026-10-03; fixture transports
exercise the real operation flow without touching live infrastructure.

Final validation: **114 tests passed**, clean Flutter analysis, release macOS and
JavaScript web builds passed. The native secure-storage plugin passed an isolated
synthetic journal round trip, interrupted-submission restoration and preservation
of a future schema. Its test item was removed; zero network requests were made.
Light/dark desktop and phone action/activity previews were visually checked.

The user designated container **100**, **heimdall-dashboard**, on node
**proxmox** for a live check. The normal macOS app initially read it as running
and fresh. Its real read-only action preflight rejected the missing effective
**VM.PowerMgmt** grant. No POST was sent and no operation was journaled.

The user then chose **Keep access read-only**, superseding the power-cycle test.
No power action or ACL change was performed. A later fresh inventory omitted
CT100 (16 visible guests), and its exact status GET returned permission-denied.
The token could still read the server version and root audit metadata. The cause
of CT100's changed visibility is unconfirmed; review its effective **VM.Audit**
for the user and separated token, retaining PVEAuditor without adding power access.
The earlier running observation did not establish its state after that denied
status read. At that point, live start/shutdown acceptance was deferred.

Read-only validation does not prove a mutation succeeds.
Real operation journal restoration after an application restart and physical
network-outage checks remain separate from the isolated native plugin check,
mocked persistence and controlled recovery coverage.

## Authorized CT100 live validation — 2026-10-02

The user subsequently reported the permission setup done and explicitly asked
to test CT100 again. This renews the scope for one graceful shutdown and Start
of the designated Heimdall container, ending in its prior running state; other
infrastructure remains outside the operation scope.

The first exact permissions GET reported neither privilege. After the user
updated assignments, VM.PowerMgmt appeared but VM.Audit was still absent and
status reads were denied. After the role correction, both privileges were
verified at `/vms/100`; CT100 returned to fresh inventory. The earlier power-only
guide missed guest-path ACLs replacing inherited audit roles. The in-app help and
this guide now require VM.Audit plus VM.PowerMgmt for both the user and exact
separated token, while retaining the root auditor grants.

The same normal macOS app completed the authorized test through its production
Flutter controls and exact-target confirmations, invoked through the debug API:

1. An initial confirmation expired before submission; the app showed the fixed
   expiry error and created no journal entry or POST.
2. A fresh **Graceful shutdown** confirmation sent one non-forced shutdown.
   The matching server task returned `stopped` / `OK`, and the exact current-status
   GET confirmed CT100 **stopped**.
3. After refreshing inventory, **Start** sent one request for the same container.
   Its matching task returned `stopped` / `OK`; an authoritative status GET
   confirmed CT100 **running** again with renewed uptime.
4. After pending journal writes settled, reloading the real Keychain journal in
   the same app recovered both completed records, with no duplicate action.

Only these two power requests were sent. No forced stop, action on another guest,
ACL write or app replacement was performed. The inventory briefly retained the
pre-shutdown running value after task completion; the status endpoint was checked
before Start. This validates one native happy path and the real permission/expiry
boundaries. Full application-restart journal restoration, physical outages,
mouse-driven visual review, failed/delayed live tasks and broader compatibility
remain unverified. Heimdall's HTTP service itself was not probed.

The help correction passes clean analysis and all **114 tests**. Refreshed APK and
macOS release builds pass; package signatures and corrected bundled logo bytes
are verified. Android remains sample-UI only. See [release details](first-version.md).
