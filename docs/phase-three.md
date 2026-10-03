# Live read-only resources

Phase 3 connects **Home, VMs & LXCs and Nodes** to the saved macOS connection.
Demo/sample mode was removed on 2026-10-03. Synthetic inventory is now restricted
to tests and developer previews. See [Connection setup](phase-two.md) for the shared
API-token/password setup and certificate-trust flow. The inventory tab is named
**VMs & LXCs** and comes before **Nodes**, with VMs/LXCs filters and type-specific
detail links. Internal guest models, `/guests` routes and connection-owned cache
identities are unchanged.

## What the screens show

- Home keeps the companion greeting and useful inspection links. Counts cover
  only resources visible to the token. CPU is weighted by logical CPU count
  across visible online nodes; memory totals require complete values for those
  nodes. Neither is a claim that the entire cluster is healthy.
  Refresh is inside the Connected popup, with the last successful read time
  and cadence in its tooltip. The toolbar bell opens Notifications.
  Connection metadata remains in Servers and the toolbar popup. Resource pages
  omit repeated connection-details cards. Stale/error/access notices remain
  visible, and refresh retains reconnect/recheck behavior.
- Shared card rows match the tallest card at their available column width,
  including Home and node/VM/LXC resource metrics. Layout keeps the existing
  responsive column counts and 16px gaps; narrow single-column cards fit their
  content. Card height adapts to wrapped text and optional usage bars.
- Nodes show reported online/offline/unknown status and available CPU, memory,
  root filesystem capacity and uptime. Details link to visible guests on that node.
- The VMs & LXCs screen supports name/ID/node/pool/tag search, type and status
  filters, templates, locks and read-only details linked to their node. Identity
  includes the connection, guest type and ID. Large layouts use two equally sized
  card columns; narrow layouts use one. Fresh running/stopped states have filled
  green/red dots with explicit labels; stale states retain a history icon and
  **Last-known** label.
- VM/LXC cards have outlined details links and top-right Start/Graceful shutdown
  icons. Disabled actions explain the reason in tooltips. Available actions reuse
  the existing exact-target confirmation and tracked workflow; see
  [Guest actions](guest-actions.md). Cached permission hints are scoped to the
  target rather than a grant for another VM/LXC.
- Cards include CPU use/count, memory use/allocation, root-disk capacity (plus
  reported LXC root use), uptime and network byte totals. Stopped entries show
  configured CPU/memory/disk values without inventing current usage. Optional
  pool membership and tags appear only when supplied by the API. Details also
  include disk-read/write byte totals. Network/disk counters are cumulative
  **since start**, not throughput rates. All fields use the existing shared
  inventory read, without per-VM/LXC polling or additional permission grants.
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

## Richer VM/LXC cards — 2026-10-03

The user requested clearer running/stopped indicators and more useful inventory
cards on large screens. The updated list shows configured resources and available
usage, root-disk capacity, uptime, network totals, pool membership and tags in up
to two equal-height columns. Details add cumulative disk-read/write totals. Search
also matches pool names and tags. Semantic green/red filled dots accompany fresh
status text in both themes; stale data keeps history icons and Last-known labels.
The parser retains genuine zero counters, rejects invalid counters and malformed
labels, and omits current usage for stopped/unknown/template entries.

Validation: clean Flutter analysis and all **116 tests** pass, including API units,
optional/invalid counters, metadata parsing/search, status colors in both themes,
stale labeling, equal desktop card sizes and narrow 200% text layouts. Actual
Flutter fixture previews were rendered and reviewed on desktop and phone.

The existing macOS process (PID 82738) was updated with a Flutter hot restart for
the model changes, followed by hot reload for the final theme refinement. Its
saved connection restored successfully, with 17 entries, configured CPU/memory/
disk values on all 17, and network counters on 14. The window was hidden, so
polling remained paused and values were visibly last-known. One debug warm-up
frame verified 17 real-data cards and two equally sized first-row cards, each
516.5 × 444 logical pixels. This is native widget inspection, not a mouse-driven
visual review. No live power action, permission/credential change, extra per-card
request or release rebuild was part of this increment.

## Toolbar refresh and card actions — 2026-10-03

Historical placement: refresh subsequently moved inside the Connected popup;
the toolbar bell now opens [Notifications](notifications.md).

At the user's request, live Home, VM/LXC, node and storage routes share one
icon-only toolbar refresh immediately left of Connected. Resource subpages no
longer repeat the server's connection-details card. Servers and the toolbar
popup retain connection metadata, while stale/error/permission notices remain
visible. Existing inventory polling, recovery and request concurrency are
unchanged. VM/LXC details links are outlined, with top-right Start/Graceful
shutdown icons using the existing operation flow.

Validation: clean Flutter analysis and all **119 tests** pass. Fixtures cover
toolbar placement, missing duplicate metadata, exact-target confirmation,
cancellation, one tracked submission, denied permission/preflight and a long
confirmation title at 200% text in light/dark phone layouts. Actual Flutter
desktop/phone inventory and confirmation previews were rendered and reviewed.

The existing macOS process (PID 82738) was hot restarted without launching a new
app. Its saved connection restored, with fresh inventory and visible monitoring.
Native widget inspection found toolbar refresh left of Connected, no repeated
metadata, 17 outlined details buttons and 17 pairs of power icons. One shutdown
control was enabled by the scoped permission; no operation was pending. The app
was left on VMs & LXCs for review. No live power request, ACL/credential change,
schema change or release rebuild was performed for this increment.

## Refresh, recovery and access

One pinned, authenticated `GET /api2/json/cluster/resources` is shared across
resource screens. There is at most one inventory request in flight. A completed
read schedules the next in 60 seconds. Failures back off to 120, 240 and at most
300 seconds; a successful read resets the interval. Manual refresh stays available.
Native requests retain the existing 10-second transport timeouts and cannot
follow redirects.

Polling stops on Servers, Settings, setup and hidden/paused/detached app states.
An inactive but visible desktop window still refreshes. Cancellation and request
generations reject obsolete connection/route responses. Returning to a resource
screen immediately refreshes an authenticated connection. Snapshots stay in
memory. The application reuses the verified token only for its owning session,
clears it on disconnect/removal/auth or certificate failure, and rejects
stale verifications. Polling does not repeatedly read Keychain. No persisted
schema or credentials store changes were needed.

The timestamp is the successful client read, not the age of each server metric:
Proxmox can return cached statistics. A failed read or a read older than three
minutes marks values as last-known. Pausing polling preserves a recent read until
its original expiry; it never extends freshness or permits a paused power action.
Invalid rows/metrics produce an explicit partial-data warning; malformed whole
responses fail rather than becoming an empty inventory. Unknown status never becomes stopped or healthy.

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

## Refresh follow-up — 2026-10-02

The user requested a calmer companion default. The normal interval changed from
15 to 60 seconds (four scheduled inventory reads per minute becomes one, plus
explicit refresh/resume reads). Retry delays are now 2, 4 and at most 5 minutes;
successful data ages out after 3 minutes. The displayed cadence comes from the
same policy as the scheduler. Failures and pauses still mark data last-known
immediately. All 65 tests and analysis pass; the lifecycle test verifies no read
at 15 or 59 seconds, a read at 60, and no background/Settings reads over 2 minutes.
Fixture previews were regenerated.

Browser slowness remains **undiagnosed**. Source inspection confirms one shared,
non-overlapping inventory GET, but that does not measure server impact. There
was no accessible Proxmox browser tab or running native debug process during this
follow-up, so no live timing, hot reload or new native launch was performed.
The user is unsure whether LAN and Tailscale behave differently. Compare both
addresses on the same LAN with Proxmie polling paused before attributing the
slowdown to the app. If only Tailscale is slow, check its direct/relay connection
type; [Tailscale documents the performance difference](https://tailscale.com/docs/reference/connection-types).

The supplied permissions screenshot shows propagated `Sys.Audit` and `VM.Audit`
on the **user**. It does not show the token's effective permissions or validate
the pending live guest/metric acceptance.

## Completion recheck — 2026-10-02

Before proceeding to the next integration, checked for an existing macOS app:
none was running. One Debug instance was built and launched (PID 16542). Saved
connection restoration completed, with a verified session token cached only in
app memory. The active route was the already verified local backup.

One pinned, authenticated inventory GET completed in 6,315 ms. The raw response
contained **1 node, 0 VMs and 0 containers**; the parser returned the same counts
with zero skipped rows or invalid metrics. No node or guest CPU/memory values
were available. The effective token permissions still contained neither
`VM.Audit` nor `Sys.Audit`. The application used the new 60-second refresh policy;
resource monitoring was paused during this direct read. Only counts, permission
flags, timing and version **9.2.3** left the application, with no secrets, URLs,
guest names or raw API payloads exported.

This verifies a real inventory read through the saved backup route; the earlier
direct-backup timeout remains a historical, inconclusive attempt. One API timing
sample does not diagnose the browser slowdown. No guest, permission, server or
network changes were made. Guest details and real metrics still need the token's
ACL and full live validation, so Phase 3 remains open and the next integration
has not started. In Datacenter / Permissions / Add / API Token Permission,
assign the app's exact token `PVEAuditor` at `/` with Propagate enabled, retain
Privilege Separation, then choose **Recheck access** in Proxmie.


## Audited-token check and selected next integration — 2026-10-02

The user added the API token permission entry and requested a check. Effective
VM.Audit and Sys.Audit grants are now present. Pinned reads through the primary
and already verified local backup each returned **1 node, 1 VM and 16 containers**
with CPU/memory metrics, zero skipped rows and zero invalid metrics. Those two
samples took 1,685 ms and 1,454 ms respectively. The production inventory
controller independently refreshed the primary successfully, with correct
connection/type/ID identity and guest-to-node relationships.

Several preceding attempts produced fixed TLS/read failures before succeeding;
their cause is unmeasured. This does not prove a certificate actually changed,
and no trust boundary was weakened. Browser slowness remains undiagnosed.
Live core data acceptance is now supported; populated native guest-screen
navigation was not independently reviewed in this check. Physical outages,
release installation and broader compatibility remain first-version validation.

The user explicitly selected **Storage and backup visibility (read-only)** next,
ahead of guest actions. It extends the shared inventory with storage mounts and
adds lazy read-only backup activity/content views. See
[Storage and backups](storage-and-backups.md) for behavior, permission limits and
live/fixture evidence. This supersedes the earlier missing-token-grant status;
historical failed/limited-access observations above remain recorded.
