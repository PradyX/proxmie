# Phase 8 — Backup lifecycle and health alerts

Selected and delivered on 2026-10-03. This phase extends foreground history and
current attention with server task evidence and opt-in health policies.
Phases 9–14 remain separate pending work.

## Backup observation

`BackupObserver` uses successful shared inventory ticks while the selected
connection, verified route and visible resource monitoring are active. It has no
independent timer, hidden/background transport or mutation API. Settings/Servers
pause reads; recent successful evidence keeps its original freshness window.
Disconnect, removal, route/credential changes and disposal cancel pending reads;
late responses cannot replace another connection's state.

The observer rotates through at most two online nodes per tick (at most 64
tracked nodes). Each node reads one active page and up to three archived pages
of 50 `vzdump` tasks. Archive catch-up keeps a frozen time window and resumes its
offset on the next eligible tick. The initial/repeated window is eight days;
active tasks use a bounded 30-day query. Restart begins pagination again while
secure checkpoints suppress repeat history. The offset stops at 10,000; unread,
partial or capped history stays unknown. Reads are serial, with at most eight
list requests, two exact node-permission reads and eight exact status requests
per tick. Failures back off from
one minute to at most five minutes on existing inventory ticks.

External tasks never enter Proxmie's power-operation journal. A strict parser
matches UPID structure, node, task type, guest ID when present and start time.
Active lists may use `RUNNING`; exact status uses `running` or `stopped` with
`exitstatus`. Only matching exact stopped/OK evidence reports successful
completion. `WARNINGS: N`, failed and unknown results remain distinct. Deferred
or denied terminal status reads expose **unknown**, even if a list says OK.
Missing active tasks remain eligible for an exact read; disappearance is not
success. Memory holds at most 128 tasks; a capped cache cannot certify coverage.

History uses a task-identity hash and phase, not a raw UPID (which contains the
initiating user). Old terminal observations import quietly as read history.
New short jobs have a terminal event with the available original server time,
without an invented start. Starts mean **first observed running**, not “started
now.” Available matching list start/end times give duration; exact status alone
has no documented end time, so unavailable times/durations are left absent.
A nonempty task guest ID is labeled **Guest ID**: `vzdump` alone does not verify
VM versus LXC. Multi-VM jobs have no per-guest success claim. No logs, raw exit
text, usernames, URLs or secrets enter event persistence.

## Health policies and coverage

Settings → Alert preferences → **Backup and health monitoring** offers:

- Opt-in storage and CPU/memory pressure, with 80%, 90% or 95% thresholds.
- Two, three (default) or five distinct fresh observations to confirm pressure,
  storage availability, selected guest changes and backup-age guidance.
- A 15-, 30- or 60-minute repeat-alert cooldown. Changes still enter history,
  with a cooldown policy label. Pressure recovers below the threshold minus ten
  percentage points; unavailable metrics never stand in for a healthy value.
- Explicit VM/LXC selection for observed running/stopped changes and for backup
  expectations of one, three or seven days. Up to 64 identities per selection.

Only fresh inventory owned by the selected connection and verified route feeds
health evaluation. Missing resources break pending confirmation streaks without
inventing a stopped/unavailable transition. Policy changes reset their health
checkpoints. Existing fresh node offline/online and connection/trust observations
remain in use; reachability lost/recovered is specifically app-to-address
reachability and does not diagnose hardware or VPN failure.

Backup-age guidance uses successful exact task evidence naming the selected
guest ID, not an integrity/restore test. Positive recent evidence can be shown
without claiming complete protection. An overdue expectation requires all
visible nodes online, complete inventory, sufficiently old visible archive
records, drained pages, effective audit grants read on each exact node path and recent complete task
windows. Multi-VM jobs, unknown results, missing result times, denied reads,
partial parsing, insufficient retention or capped caches leave coverage unknown.
An empty list never proves “no backup.” Even a fully read audited task window is
not a guarantee of file retention, per-guest job contents or restorability.

Current attention adds fresh confirmed health issues, observation failures and
latest warning/failed/unknown tasks per node/guest scope within the last day.
History has a dedicated **Backups** filter and links to storage/backups or the
selected resource. Reading, clearing, category mute or alert severity never
resolves these current issues. Starts and ordinary successes remain information
history below the default warning alert threshold. OS delivery is still pending.

## Secure schema and boundaries

The existing `proxmie.notification.history.v1` key and connection Keychain
namespace are unchanged. The payload is schema **2**, reading schema-1 records
and upgrading on the next verified write. It adds the closed event vocabulary,
validated optional storage/duration scope, opt-in policies and source candidate
counts/cooldown times. Existing event IDs and operation records remain intact.
Corrupt/newer data is preserved; no plaintext/reset fallback is added. Connection
removal continues to verify history/preferences/checkpoint deletion before
journal/profile removal. No dependency, native plugin, signing or server grant
was changed. Real connections remain macOS-only.

## Validation — 2026-10-03

- Clean `flutter analyze`; **226 Flutter tests pass**. New fixtures cover task
  status variants, identity/time validation, multi-VM scope, missed starts,
  duplicates/clear, bounded pagination, deferred status reconciliation, denied
  history/backoff, pause/disconnect/late responses and connection replacement.
  Health tests cover opt-in defaults, sustained distinct reads, hysteresis,
  cooldown, missing metrics/gaps, selected identities, coverage and schema
  migration/corruption. UI checks cover filters, evidence and persisted controls.
  Two existing clock-boundary auth fixtures now use their injected clocks.
- Actual Flutter desktop, phone, light/dark and 200% renders were inspected,
  including enabled thresholds, expanded expectations and scaled event cards.
  See [history](previews/phase-eight-history.png),
  [dark history](previews/phase-eight-history-dark.png),
  [phone settings](previews/phase-eight-preferences-phone.png) and
  [scaled evidence](previews/phase-eight-history-scaled-evidence.png).
- The isolated native Keychain validator passes verified write/restore,
  duplicate suppression, schema-2 preferences, operation-journal separation and
  corrupt/future-byte preservation, then deletes only its random namespace.
- The designated saved macOS/Proxmox VE **9.2.3** connection returned one fresh
  node, **17 VM/LXC entries** and **10 historical backup tasks**. Matching exact
  reads verified **8 stopped/OK** and **2 failed** results. The initial eight-read
  budget left two outcomes unknown; later visible refresh reconciled both. One
  fully read audited window became available. This discovers historical server
  outcomes; it does not diagnose today's backup protection or restorability.
- A full debug-process relaunch and subsequent hot restart retained **15 history
  events** (13 backup-related) and both completed power records, without replay;
  no operation was pending. The final native read check passes. The debug app
  uses real providers/profile; its safe developer report emits counts and closed
  result categories only.

Live active/short/warning jobs, physical outages, native mouse-driven visual
review, large-cluster load, archive rotation during pagination and other server
versions/platforms remain unverified. Those state transitions have fixture
coverage; no backup, power request, restore, prune, ACL change, background/OS
notification or release package was executed. Local commit only; no push.

## Primary contracts

Reviewed upstream contracts are separate from the designated 9.2.3 checks:
[task API](https://github.com/proxmox/pve-manager/blob/master/PVE/API2/Tasks.pm),
[UPID/status handling](https://github.com/proxmox/pve-common/blob/master/src/PVE/UPID.pm)
and [recent cluster tasks](https://github.com/proxmox/pve-manager/blob/master/PVE/API2/Cluster.pm).
No endpoint widening or privileged log read was needed.
