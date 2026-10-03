# Read-only storage and backups

Open **Home → Storage and backups**, then **View backups** on a backup-capable
mount. Navigation order is Home, VMs & LXCs, Nodes, Servers, Settings.

## What is available

Storage cards show the connection/node/storage identity, backend, reported
availability, sharing, content categories and nullable used/total/free bytes.
Shared mounts appear separately for each node; their capacities are never summed.
Unknown/offline node information and unavailable storage usage stay last-known or
unavailable. The timestamp is a client read; server statistics can be cached.

A backup mount offers two separate views:

- **Recent backup activity** shows the server-wide recent `vzdump` task cache,
  with node, optional guest ID, start/end times and a reported outcome. `OK` is
  shown only with a valid end time. An explicit running status is distinct from
  missing or inconsistent information. These tasks are not attributed to the
  selected storage and are not a complete history or evidence of restore readiness.
- **Backup files** lists only the volumes returned for the selected mount, with
  optional guest ID, creation date, size/approximate size, format and protection.
  Missing values stay unavailable. Search matches file name or guest ID. A file's
  presence is not an integrity or restore test.

Sample mode has separate session-only examples and performs no server reads.
There are no backup creation, scheduling, restore, download or deletion actions.
Separate PBS authentication, verification results and retention are not included.

## Requests, permissions and freshness

Capacity uses the existing shared `GET /api2/json/cluster/resources`, with a
60-second visible-screen interval. Opening a backup mount lazily loads one
`GET /api2/json/cluster/tasks` and one
`GET /api2/json/nodes/{node}/storage/{storage}/content?content=backup`.
Each view permits at most one request in flight; neither task nor content lists
poll on a timer or fan out across mounts. Each has its own manual refresh.

Requests reuse the owning verified session token and exact origin/certificate
pin, with redirects disabled. Hiding the app, leaving the view, a connection or
route change, or lost current inventory cancels obsolete reads. Returning to the
view/resuming refreshes eligible data once. Snapshots live only in memory and
become last-known on failure/pause or after three minutes, including while a
manual read is pending. Authentication/certificate failures invalidate connection
status; permission errors retain stale data and require explicit retry.

**Keep PVEAuditor for the read-only setup.** Storage visibility requires
Datastore.Audit; Sys.Audit at `/` exposes recent server-wide tasks. The backup
content API also filters individual volumes through checks beyond audit access.
Consequently, a successful empty list with PVEAuditor does not prove no backups
exist. Proxmie explains this limit and does not request broader write privileges.
The connection help dialog includes this guidance.

Primary contracts: [cluster resources and tasks](https://github.com/proxmox/pve-manager/blob/master/PVE/API2/Cluster.pm),
[storage extraction](https://github.com/proxmox/pve-manager/blob/master/PVE/API2Tools.pm),
[content listing](https://github.com/proxmox/pve-storage/blob/master/src/PVE/API2/Storage/Content.pm),
[volume access checks](https://github.com/proxmox/pve-storage/blob/master/src/PVE/Storage.pm)
and [recent task cache](https://github.com/proxmox/pve-cluster/blob/master/src/PVE/Cluster.pm).
Upstream source/assets were not copied.

## Validation — 2026-10-02

The existing macOS debug app (PID 16542) was reused and hot-reloaded. Production
controllers against the designated VE 9.2.3 connection returned **5 storage
mounts with capacity, 2 backup-capable mounts, and 6 recent backup tasks, all
reported OK with dates**. Both backup-capable mounts independently returned a
successful empty file list, with no parser errors. These observations describe
token-visible data; file suppression is possible and the absence of files is not
proven. Only counts, safe outcome/ownership flags and version left app memory.
No server permissions, guests, storage, jobs or network configuration were changed.

Populated backup-file metadata, failure/unknown outcomes, permissions, partial
responses, cancellation, route/profile isolation, expiry during a pending read,
manual refresh and phone layouts at 200% text are covered by deterministic
fixtures. All **89 Flutter tests passed**, `flutter analyze` reported no issues,
and macOS release and JavaScript web builds passed. Rendered Flutter
light/dark desktop/phone screens in
`docs/previews/storage-*.png` contain synthetic data. Native populated file lists,
physical outages, large-cluster load and additional versions/platforms remain
unverified. Native mouse-driven review was not performed in this check.

The cached router configuration was refreshed in the reused debug process. The
final reconnect to its debug service was refused, so a final hot reload and route
registration check could not be confirmed; no replacement app was launched.


## Foreground task observation — 2026-10-03

[Phase 8](phase-eight.md) adds bounded active/archive/exact node-task observation
on shared visible inventory ticks, a Backups history filter and opt-in health/
backup-age policies. Effective audit permission is read on each exact node path.
The existing mount-file and recent cluster-cache views remain lazy. Server task
success does not verify every guest, retained files or restorability; limited
coverage stays unknown. The designated VE 9.2.3 check verifies 10 historical
tasks (8 successful, 2 failed), with no server mutation or grant change.
