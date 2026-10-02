# Guest actions and local activity

Open a guest under **Guests** for **Start**, **Graceful shutdown** and **Activity**.
The activity route is `/guests/activity`; it shows operations requested from
Proxmie for the selected connection, separate from server-wide backup activity.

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
   as `ProxmiePower` containing only **VM.PowerMgmt**.
2. Add a **User Permission** at `/vms/{id}` for the dedicated user and this role.
3. With privilege separation enabled, add an **API Token Permission** at the same
   guest path for its token and the same role. Keep the existing auditor grants.
4. Use **Recheck permissions** in Proxmie. Availability is checked per guest.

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

## Validation status — 2026-10-02

Synthetic tests cover exact targets, effective permissions, templates/locks/HA,
stale inventory, expiring confirmations, journal reservation/readback, interrupted
requests, rejected/malformed replies, task completion/failure, bounded tracking,
route replacement and removal with a late response. Actual Flutter confirmation,
activity and 200% phone layouts are exercised with fixtures. Demo actions are
session-only simulations and make no server requests.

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
The earlier running observation does not establish its current state after the
status read was denied. Live start/shutdown acceptance remains deferred.

Read-only validation does not prove a mutation succeeds.
Real operation journal restoration after an application restart and physical
network-outage checks remain separate from the isolated native plugin check,
mocked persistence and controlled recovery coverage.
