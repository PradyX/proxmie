# Next roadmap — Alerts, Android and a more useful companion

**Created:** 2026-10-03. **Status:** Phases 7–9 complete; Phases 10–11 in progress from 2026-10-04; Phases 12–14 pending.
Work by deliverables and acceptance criteria, without calendar deadlines or
assumed weekly availability. This roadmap defines future work, not authorization
to execute live server operations or change permissions.

The original core implementation is the starting point. Remaining installation,
physical-outage, live password/2FA and broader compatibility checks retain their
existing status; creating this roadmap does not mark them complete. Previous
roadmaps used Phases 1–6, so new work starts at **Phase 7**.

## Creation and console extension — 2026-10-04

[VM/LXC creation and console roadmap](creation-and-console-roadmap.md) adds proposed Phases 15–19 after documentation/code research. It covers contract/security foundations, LXC terminal and creation, VM console and ISO-based creation, with separate acceptance criteria. Those units can be selected independently of background/widget work; Phases 7–14 retain their current scope and status. No new implementation or live operation is authorized by this planning record.

## Current baseline

- macOS has real connections, conditional password/2FA, live resources,
  read-only storage/recent backup activity and confirmed Start/Graceful shutdown.
- Notifications derives current warnings and saved Proxmie power history,
  with bounded secure event history, source checkpoints and notification controls.
  Collection remains foreground-only; Phase 10 adds opt-in local OS delivery, with background monitoring pending.
- The storage activity view reads the recent cluster task cache lazily. Phase 8
  also observes bounded active/archived node tasks on visible inventory ticks. It is
  not continuous backup observation or a complete archive.
- Phase 9 delivers Android shared native connections and main-manifest
  Internet/HTTPS settings with backup/transfer exclusions. Complete on
  2026-10-04 by user acceptance: wireless physical-device PAM restore,
  live reads and restart are natively evidenced; controlled fallback,
  network transitions, restricted account, narrow/a11y, disconnect/removal,
  old-cipher migration and live 2FA/ticket renewal are user-reported passes
  with limited exported evidence. No emulator is run at the user's request. Notification
  permission, workers and widgets remain outside this phase.
- Latest completed change: Phase 8, with clean analysis and 226 passing tests,
  inspected Flutter renders, isolated Keychain validation and designated VE 9.2.3
  read-only task contracts. Restart retains 15 history events and both completed
  operation records. Backup/health collection uses existing foreground ticks.
  No live power request, release package or OS/background delivery was added.

## Recommended sequence

| Phase | Deliverable | Prerequisite | Status |
| --- | --- | --- | --- |
| 7 | Durable event history and notification controls | Current app | Complete |
| 8 | Backup lifecycle and useful health alerts | 7 | Complete |
| 9 | Real Android server connections | Existing connection layer; 7 for shared history | Complete 2026-10-04 |
| 10 | Opt-in background checks and OS notifications | 7–9 for Android; 7–8 for macOS | In progress |
| 11 | Android home-screen widgets | 9; reuse 10's scheduler for periodic refresh | In progress — Lab status first increment |
| 12 | Journal/kernel diagnostics and selected error alerts | 7 plus verified log capability/permission; 10 for background delivery | Pending |
| 13 | Daily lab brief and everyday shortcuts | 7–8; platform support from 9 | Pending |
| 14 | Optional self-hosted monitoring and push delivery | 7–10; explicit delivery/setup decision | Pending |

Each phase starts with fixture-based UI and user review, then contract checks,
integration and complete-workflow validation. Fixtures stay in tests/developer
tools; production sample mode stays removed. Phases 7–9 are complete. Phases 10–11 are selected and in progress; Phase 10 background scheduling remains required. Phase 12
need not delay useful Android widgets; Phase 14 is an optional branch.

## Phase 7 — An event history users can trust

**Goal:** remember what happened and let people control alert noise.

**Status:** complete on 2026-10-03. Implementation, acceptance evidence and
remaining platform/field limits: [Phase 7](phase-seven.md).

- [x] Design one inbox with Current attention and History, category/severity
  filters, server/VM/LXC links, readable timestamps and useful next steps.
- [x] Keep the toolbar badge counting current actionable issues. Reading or
  dismissing history must not claim that an active problem is fixed; unread
  history can have a separate indicator within the inbox.
- [x] Define a versioned, bounded event store and source checkpoints, isolated
  by connection. Preserve existing power-operation journal schema/records.
- [x] Give source events stable identities; preserve occurrence and observation
  times, evidence, scope and detection gaps. Distinguish an observation from an
  inferred transition or a confirmed task result.
- [x] Establish initial baselines without notifying about every historical
  backup or stopped VM/LXC. Repeated reads, restart and route fallback must not
  generate duplicate events. Disconnect/removal cancels its work and handles
  its retained history explicitly.
- [x] Add per-category preferences, severity, mute/snooze, quiet hours and a
  maintenance window. Critical bypass is a separate opt-in; defaults stay quiet.
- [x] Add fixture previews for history, active issues, muted events, missing
  permission, corrupt/newer persistence and monitoring gaps.

**Complete when:** history survives restart, duplicate/reordered data converges
to one event per source transition, badge/page agree on every route, and local
retention/removal settings work. No credentials or raw log bodies enter ordinary
history, diagnostic logs or exports. No background collection in this phase.

## Phase 8 — Backup lifecycle and health alerts

**Status:** Complete on 2026-10-03. Evidence, limits and defaults: [Phase 8](phase-eight.md).

**Goal:** “Your backup finished” and “This needs attention” from server evidence.

- [x] Observe allowed active/recent/archived tasks with bounded reads, pagination
  and per-node catch-up. Reuse existing task-status logic where appropriate;
  keep externally initiated tasks separate from Proxmie's mutation journal.
- [x] Add backup first-observed-running, completed, warning, failed and unknown
  results. Validate task-list status variants; a list marker and an exact task
  status need not use the same encoding.
- [x] Show duration and VM/LXC scope only when actually available. A multi-VM
  backup job must not be presented as a verified backup of every guest.
- [x] When a task finishes between checks, show its verified outcome with the
  original event time. Do not send a stale “started now” notification. A task
  disappearing from a limited list is not proof of success.
- [x] Add reachability lost/recovered, reported node offline/online, selected
  VM/LXC state changes, storage nearly full/unavailable and sustained resource
  pressure. Use configured thresholds, consecutive observations, recovery
  hysteresis and cooldowns; distinguish app/VPN reachability from server failure.
- [x] Add backup-age guidance only for user-selected protected VM/LXCs and
  sufficiently visible history. Incomplete ACL/history means “coverage unknown,”
  not “no backup.” Do not claim that a successful task proves restorability.

**Default proposal:** failures/recovery deserve alerts; backup starts and normal
successes appear in history, with individual push or a digest chosen by the user.
Thresholds and VM/LXC state alerts are opt-in. No backup initiation, restore,
pruning or automatic remediation.

**Complete when:** fixtures cover starts, terminal results, missed starts,
duplicates, short jobs, pagination, denied/partial history and recovery. A
designated read-only environment verifies task contracts; naturally occurring
backups can validate observation without triggering one.

## Phase 9 — Android becomes a real companion

**Status:** complete on 2026-10-04 by user acceptance. Evidence and limits: [Android connections](phase-nine.md). Emulator validation is excluded by the user's instruction.

**Goal:** use the same app screens on a phone against the user's infrastructure.

- [x] Validate Android Internet access, direct HTTPS, certificate inspection,
  explicit scoped pinning and verified primary/local fallback. Check DNS,
  Wi-Fi/mobile transitions and Tailscale availability without assuming VPN access.
- [x] Enable Android only after secure token/password restore, migration/error
  handling, shared auth/conditional 2FA, permissions and connection isolation pass.
- [x] Validate live inventory, storage/history and safe read-only recovery on a
  designated physical phone (emulator excluded). Keep unsupported capabilities honest.
- [x] Review phone navigation, touch targets, keyboard, scaling, foreground/
  background transitions and process recreation. Widget/background work remains
  off until its separate phase.

**Complete when:** the phone can connect, restart and recover with the same trust
and secret-storage guarantees as macOS. A permission-denied account still uses
the supported screens correctly. Release signing/distribution is separate; run
debug apps as needed and build release packages only when explicitly requested.

## Phase 10 — Optional background monitoring and OS delivery

**Status:** in progress, selected 2026-10-04. Foreground local-delivery foundation is implemented; scheduled/background collection and full native acceptance remain pending. Original completion criteria below are preserved.

**Goal:** a clear on/off switch, predictable noise and honest delivery limits.

- [ ] Add Settings → Notifications → Background monitoring, **off by default**,
  with selected server/categories and actual status: off, scheduled, checking,
  paused by OS/network, sign-in needed or unavailable.
- [ ] Use Android WorkManager for best-effort checks. Proposed choices are
  15/30/60 minutes, with **30 minutes** as the initial battery-friendly default;
  these are check intervals, not promised delivery times.
- [ ] Ask for OS notification permission in context. Add channels for backup
  activity, health, security/connection and diagnostics; provide a local preview
  test without contacting Proxmox. Permission denied must not disable the inbox.
- [ ] Share collection/event logic and bounded scheduling across foreground app,
  worker and widget refresh. Never run one loop per widget or per VM/LXC.
- [ ] Turning monitoring off cancels scheduled/running collectors, rejects late
  results/OS posts and stops future polling. Quiet hours or muted channels affect
  delivery separately. Preserve opted-in widget refresh as a clearly separate
  setting; it must not re-enable background alerts.
- [ ] Background work cannot ask for TLS trust, passwords or 2FA. Require an
  already trusted credential/session; if renewal cannot complete without user
  input, pause and link to sign-in. Recommend API tokens for unattended reads.
- [ ] On macOS, offer monitoring while the app remains running, optional tray/
  menu-bar status and a pause switch. Quitting ends local monitoring; automatic
  login launch is a separate opt-in, not an installed daemon by default.

**Optional later experiment:** a user-started, time-limited “Watch this task”
Android foreground service with a persistent notification and Stop action, only
if the correct service type/platform policy permits it. Do not promise an
unlimited always-running polling service or use an unrelated service type.

**Complete when:** opt-out remains effective after restart, notification actions
open the correct server/resource without executing mutations, and device tests
cover permission denial, Doze, no network, revoked credentials, reboot, process
death, force-stop and OS/service limits. See [background plan](background-monitoring-plan.md).

## Phase 11 — Android home-screen widgets

**Status:** selected 2026-10-04; Lab status first increment implemented. Favorites, backup status, periodic network refresh and full launcher acceptance remain pending. Original completion criteria are preserved.

**Goal:** understand the lab without opening the whole app.

- [x] Build a compact Lab status widget: observed connection, running/stopped
  counts, attention count and last check. Labels always show when data is old.
- [ ] Add a resizable VM/LXC favorites widget with status and selected resource
  values; tap goes to the matching detail screen.
- [ ] Add Backup status: current observed job or most recent visible result and
  time, with unknown/permission/unavailable states.
- [ ] Configure server/favorites, privacy and refresh per widget instance;
  support multiple instances, light/dark, launcher resizing and text scaling.
- [x] Project sanitized, non-secret display snapshots into app-private widget
  storage. Widgets never embed credentials in intents, extras or display files.
  Refresh uses the shared collector and cannot bypass trust or sign-in.
- [x] Provide refresh and deep links. Start/stop shortcuts initially open the app
  and its normal exact-target confirmation; never perform a power POST directly.

**Complete when:** offline/restart/removal shows honest last-known or unavailable
data, instances retain their own scope, and Android launcher/device checks pass.
The OS owns periodic timing; no second-by-second background widget promise. See
[widget plan](android-widgets-plan.md).

## Phase 12 — Journal, kernel and service diagnostics

**Goal:** explain selected host errors with evidence and a useful review path.

- [ ] Start with node Journal/System log screens: bounded reads, severity/source/
  time filters, search and an explicit permission-unavailable state.
- [ ] Verify deployed endpoint parameters, response/stream framing and effective
  `Sys.Syslog` permission at `/nodes/{node}` for the user and any separated token.
  Explain optional read-only log access; do not request Administrator/root access.
- [ ] Detect available kernel journal records for the user's “dmesg errors”
  request. Label these as kernel journal observations, not a complete live dmesg
  ring buffer. Current upstream filters are not a verified VE 9.2.3 contract.
- [ ] Start with a small reviewed rule set: OOM kills, storage I/O failures,
  filesystem/ZFS faults and selected repeated service failures, where evidence
  is actually exposed. Prefer structured severity to keyword-only “error” scans.
- [ ] Group repeated messages, retain boot/cursor identity, handle log rotation,
  clock changes and unavailable fields, and avoid re-alerting old boot errors.
- [ ] Keep raw messages transient by default. Whitelist/redact previews and
  show user-reviewed content before any export. Logs may include sensitive data.
  Missing access means “not monitored,” never “zero errors.”

**Complete when:** reviewed fixtures and designated read-only log samples prove
useful classification, bounded catch-up and low noise. If the API lacks necessary
kernel/severity fields, ship the supported viewer first; a narrowly scoped
optional collector is separate work. Arbitrary SSH/shell execution is excluded.

## Phase 13 — Everyday companion features

**First useful increment:** a daily lab brief assembled from collected evidence,
favorites and user-configured service links. A greeting can explain last night's
backups, ongoing issues and what changed since the last visit. Stale or missing
coverage stays explicit; this does not need AI or a cloud account.

- [ ] Design Home's brief and “Why am I seeing this?” explanations.
- [ ] Favorite/pin VM/LXCs and save filters. Open a configured Heimdall/Jellyfin/
  other service URL without scanning the network or assuming a port.
- [ ] Add a maintenance note/window with expiry and a small recovery checklist.
- [ ] Validate restart, scope, privacy, deep links and stale/empty histories.

**Complete when:** the first brief/shortcut workflow saves navigation and all
claims link to observed evidence. Do not bundle the entire candidate list below
into this phase.

| Additional candidate | Useful first increment / dependency |
| --- | --- |
| Historical CPU/memory/network charts | Read-only RRD capability check; distinguish rates from cumulative counters |
| Multiple servers | Versioned catalog migration and independent credentials, selection, collectors, history and widgets |
| Guest IP/configuration | Permission-aware reads; guest-agent absence and stopped VM/LXC states remain explicit |
| Backup protection view | User-selected expectations, history coverage and next schedule when verified |
| Replication/HA/service health | Read-only capability/ACL checks and genuine error states |
| Storage SMART/ZFS health | Hardware/backend-specific data and optional scoped permissions |
| Proxmox Backup Server | Separate authentication, datastore access and verify/prune/GC task contracts |
| Console/snapshots/backup initiation | Separate reviewed action phase with live scope and exact-target confirmations |

## Phase 14 — Optional self-hosted continuous monitoring

**Goal:** observe server events when the phone or desktop app is closed.

- [ ] Decide the deployment and delivery transport explicitly. Compare a small
  self-hosted observer, existing Proxmox notification targets and user-owned
  delivery such as Gotify/ntfy; native push integrations require separate review.
  No mandatory hosted account, automatic Firebase enablement or public API relay.
- [ ] Receive authenticated backup result webhooks where supported and observe
  tasks for starts; journal/kernel and health observation require their own source.
- [ ] Use a dedicated least-privilege read-only credential, pairing/revocation,
  event deduplication, bounded retention, heartbeat and coverage indicators.
- [ ] Deploy outside the monitored host if host-down detection is required. A
  monitor on the failed Proxmox node cannot report that node's loss by itself.
- [ ] Review what leaves the LAN before enabling push. Send minimal metadata;
  retrieve sensitive details only after authorized reconnection in the app.
- [ ] Test delivery gaps, observer/server outage, reconnect, removal and mobile
  permission/force-stop limitations. Continuous observation and push receipt are
  separate guarantees; never promise guaranteed instantaneous phone delivery.

**Complete when:** the chosen observer independently collects while clients are
closed, reports its own coverage, and can be disabled/revoked cleanly. This is
optional; direct app monitoring, background checks and widgets remain useful.

## Notification contract and evidence

| Event | Evidence / qualification |
| --- | --- |
| Backup started | Newly observed active task; label a missed start honestly |
| Backup finished/failed | Matching terminal task result; unavailable outcome stays unknown |
| Backup overdue | User-selected expectation plus sufficiently visible history |
| Server unreachable/recovered | Client/observer reachability, not proof of a hardware failure |
| Node offline/online | Fresh verified inventory observation |
| VM/LXC state changed | Stable identity plus consecutive fresh observations; no invented cause |
| Resource/storage pressure | Available metrics, user policy, sustained threshold and recovery hysteresis |
| Journal/kernel error | Authorized log entry, boot/time/source and supported classification |
| Session/trust problem | Safe failure category; user sign-in/trust required, no automatic bypass |

No event launches a write operation, expands an ACL or restarts a service. All new
checkpoints, preferences and caches need schema/version/corruption tests. Keep
secrets in platform secure storage, raw payloads out of telemetry and exports,
and request budgets/backoff bounded.

## Feasibility research — checked 2026-10-03

These are upstream contracts, not live validation of the designated server:

- Proxmox exposes a recent cluster task list plus node task history/status;
  node tasks offer active/archive selection and audit-dependent visibility.
  [Cluster API source](https://github.com/proxmox/pve-manager/blob/master/PVE/API2/Cluster.pm),
  [task API source](https://github.com/proxmox/pve-manager/blob/master/PVE/API2/Tasks.pm).
- Proxmox documents backup success/failure notifications and webhook targets;
  that event table does not establish a backup-start push event.
  [Notification documentation source](https://github.com/proxmox/pve-docs/blob/master/notifications.adoc).
- Upstream node journal/syslog reads use `Sys.Syslog`. Modern journal options
  include structured/priority/kernel filtering; probe the deployed version
  before using them. [Node API source](https://github.com/proxmox/pve-manager/blob/master/PVE/API2/Nodes.pm).

Android scheduling, OS delivery and widget limitations are recorded with primary
sources in the two linked platform plans. No new dependency was selected or
installed. No server, permissions or release artifacts were changed.


## Phase 7 delivery record — 2026-10-03

The user selected Phase 7 after this planning record. Its deliverables and
acceptance checks are implemented and validated in [Phase 7](phase-seven.md):
secure bounded history/checkpoints, current-attention and history filters,
notification controls, retention/removal, 202 passing tests, inspected Flutter
renders, an isolated native Keychain check and a real debug-app restart with
unchanged history identities. The Phase 7 checklist above now records completed
work; the scope and acceptance criteria for Phases 8–14 are preserved.
Phases 8–14 remain pending and are not authorized by this Phase 7 task. No live
mutation, release package or background/OS notification delivery was added.


## Phase 8 delivery record — 2026-10-03

The user selected Phase 8. Backup lifecycle observation, opt-in health policies,
selected backup-age guidance and schema-2 history migration are delivered.
Clean analysis, 226 tests, inspected Flutter renders and isolated Keychain checks
pass. The designated VE 9.2.3 read-only check verifies 10 historical tasks
(8 successful, 2 failed), one audited window, 17 fresh VM/LXCs and unchanged
power records. Restart retains 15 history events without replay. See [Phase 8](phase-eight.md).
Phases 9–14 remain pending. No live mutation, ACL change, release package or
background/OS delivery was added. Original phase criteria are preserved.


## Phase 9 selected — 2026-10-04

The user selected Android connections and explicitly requested wireless ADB
pairing with a physical phone, excluding emulator runs. Phase 9 is complete
as of 2026-10-04 on user acceptance, with per-item evidence limits recorded in
[Android connections](phase-nine.md); Phases 10–14 remain pending. The original acceptance criteria above are preserved,
with emulator validation excluded by this user instruction. See [Android connections](phase-nine.md).
