# Live read-only resources

Phase 3 connects **Home, Nodes and Guests** to the saved macOS connection.
Sample mode still uses its own synthetic inventory. See [Connection setup](phase-two.md)
for the API token and certificate-trust flow.

## What the screens show

- Home keeps the companion greeting and useful inspection links. Counts cover
  only resources visible to the token. CPU is weighted by logical CPU count
  across visible online nodes; memory totals require complete values for those
  nodes. Neither is a claim that the entire cluster is healthy.
- Nodes show reported online/offline/unknown status and available CPU, memory,
  root filesystem capacity and uptime. Details link to visible guests on that node.
- Guests support name/ID/node search, type and status filters, templates, locks,
  and read-only details linked to their node. Identity includes the connection,
  guest type and ID.
- API bytes are formatted with binary units (GiB, etc.); CPU is a fraction shown
  as a percentage and uptime is in seconds formatted as days/hours/minutes.
  Missing values stay **Unavailable**, including metrics on offline/unknown
  nodes and current usage on stopped/unknown/template guests. Genuine zero use
  remains zero.
- The guest root-disk capacity excludes other disk allocations. This inventory
  does not supply guest IPs, guest-agent health or individual node software
  versions. Node root-filesystem capacity is separate from cluster storage.
- A reported guest memory ratio at or above 85% can produce a contextual
  heads-up. This Proxmie heuristic alone does not diagnose a problem.

The field/permission contract was checked against the primary
[cluster resource API](https://github.com/proxmox/pve-manager/blob/master/PVE/API2/Cluster.pm)
and [resource extraction](https://github.com/proxmox/pve-manager/blob/master/PVE/API2Tools.pm).
No upstream source or assets were copied.

## Refresh, recovery and access

One pinned, authenticated `GET /api2/json/cluster/resources` is shared across
resource screens. There is at most one inventory request in flight. A completed
read schedules the next in 15 seconds. Failures back off to 30, 60 and at most
120 seconds; a successful read resets the interval. Native requests retain the
existing 10-second transport timeouts and cannot follow redirects.

Polling stops on Servers, Settings, setup and hidden/paused/detached app states.
An inactive but visible desktop window still refreshes. Cancellation and request
generations reject obsolete connection/route responses. Returning to a resource
screen immediately refreshes an authenticated connection. Snapshots stay in
memory. The application reuses the verified token only for its owning session,
clears it on disconnect/demo/removal/auth or certificate failure, and rejects
stale verifications. Polling does not repeatedly read Keychain. No persisted
schema or credentials store changes were needed.

The timestamp is the successful client read, not the age of each server metric:
Proxmox can return cached statistics. A failed read, paused refresh or a read
older than 45 seconds marks values as last-known. Invalid rows/metrics produce
an explicit partial-data warning; malformed whole responses fail rather than
becoming an empty inventory. Unknown status never becomes stopped or healthy.

Network failures invalidate the toolbar's Connected claim. Automatic recovery
uses the Phase 2 verifier, so only a verified same-certificate local backup can
be tried after an unreachable primary. Authentication/certificate failures do
not automatically retry or switch routes; a denied inventory read stops polling
until an explicit refresh. Manual disconnect remains disconnected.

If Proxmox reports no `VM.Audit` or `Sys.Audit` grant, the app explains the
limited visibility and opens **Connection help**. Assign read-only permissions
to both the user and its privilege-separated token, then choose **Recheck access**
to reread permissions and inventory. An empty successful response does not prove
the cluster is empty. Narrowly scoped tokens remain usable.

## Validation — 2026-10-02

Static analysis and **65 Flutter tests** pass. Fixture coverage includes API
units/optional fields, unknown states, templates, partial records, malformed
responses, weighted aggregation, stale expiry, backoff, cancellation, maximum
concurrency, connection isolation, verified fallback, disconnect/removal,
permission recheck, navigation/filtering and small 200% text layouts in both themes.
A synthetic HTTPS server checks the inventory's pin/auth/redirect/cancellation
boundaries. Actual Flutter fixture screens were rendered and visually reviewed
in `docs/previews/phase-three-*.png`; these are not live-server screenshots.

The macOS Debug build and launch succeeded. The earlier VS Code process had
ended, so one native instance was launched and subsequent changes hot-reloaded
in that process (PID 9781). The user confirmed connection after saved-state
restoration. Real reads against VE **9.2.3** returned one visible node, no guests
and no node metrics, matching the raw API counts with zero skipped rows/invalid
metrics. Authenticated permissions reported neither audit grant. Manual refresh,
node detail navigation, the empty guest screen, Settings pause beyond the polling
interval, and Home resume passed in that same app. Only safe counts/booleans left
app memory; no private payloads or credentials were exported.

**Acceptance still pending:** guest inventory/details and actual metrics on the
designated server after read permissions are granted. An additional direct-backup inventory probe did not finish within the validation
window and is inconclusive; fixture fallback and Phase 2 backup evidence remain
separate. Physical network outages,
large-cluster load, broader versions/platforms, historical charts, storage/backup
detail and management operations remain outside this increment.
