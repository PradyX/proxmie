# Roadmap — VM/LXC creation and console access

**Researched:** 2026-10-04. **Status:** proposal; no implementation phase selected.
The user requested documentation research and a roadmap. This does not authorize
creating guests, opening live interactive consoles, changing ACLs or installing
release packages. Phases 7–14 retain their existing scope and status. This
extension uses Phases **15–19**; numbers identify units, not mandatory scheduling.

## Feasibility and recommended order

Both features are feasible through the Proxmox VE API. Creation uses asynchronous
server tasks; consoles use a short-lived proxy session and WebSocket plus a
terminal or VNC renderer. No mandatory hosted service or app-side SSH login is
needed. Current upstream documentation is evidence of API availability, not
validation of the designated VE 9.2.3 installation.

| Capability | Documented route | First useful scope |
| --- | --- | --- |
| Create LXC | `POST /nodes/{node}/lxc` | Unprivileged Linux system container from an existing `vztmpl` volume |
| Create VM | `POST /nodes/{node}/qemu` | One disk and NIC, booting an existing ISO; guest OS installation stays separate |
| LXC terminal | `POST …/lxc/{vmid}/termproxy`, then `GET …/vncwebsocket` with WebSocket upgrade | Interactive terminal in VM/LXC details |
| VM graphical console | `POST …/qemu/{vmid}/vncproxy` with `websocket=1`, then `GET …/vncwebsocket` with WebSocket upgrade | VNC/RFB display, keyboard and pointer |
| VM serial terminal | `POST …/qemu/{vmid}/termproxy`, then `GET …/vncwebsocket` with WebSocket upgrade | Only for already configured serial hardware and guest OS console |
| SPICE | `POST …/qemu/{vmid}/spiceproxy` | Later external-client experiment; no initial embedded SPICE promise |

Paths in this table are relative to `/api2/json`. A terminal is not a VNC stream,
and a VM graphical console does not require SSH or the guest agent. A serial
console requires both VM hardware and guest OS configuration. LXC console mode
and template determine whether the user sees a login prompt or a shell; guest
login credentials are separate from Proxmox API credentials. Console access is
interactive control and may permit powerful commands, even when power actions
are unavailable. It must never be presented as read-only monitoring.

**Suggested delivery:** contract/security foundation → LXC terminal → LXC creation
→ VM graphical console → VM creation. LXC creation can proceed after the
foundation without waiting for a terminal renderer; VM creation can also proceed
without an embedded console if the user accepts completing installation in the
Proxmox web interface. Background monitoring, widgets and the optional observer
are not prerequisites for these foreground workflows.

## Evidence and compatibility limits

The official [API viewer](https://pve.proxmox.com/pve-docs/api-viewer/index.html)
and its published [schema](https://pve.proxmox.com/pve-docs/api-viewer/apidoc.js)
were inspected alongside the official container, VM, storage and access-control
manuals and upstream implementation on 2026-10-04.

### Console authentication needs an explicit contract check

The [user guide's API-token section](https://pve.proxmox.com/pve-docs/pveum-plain.html#pveum_tokens)
says VM/system console endpoints cannot be accessed using API tokens. However,
the current published API schema sets `allowtoken: 1` on the VM/LXC `termproxy`,
`vncproxy` and `vncwebsocket` endpoints. Upstream
[`/access/vncticket` verification](https://github.com/proxmox/pve-access-control/blob/master/src/PVE/API2/AccessControl.pm)
explicitly accepts a user or token identity. This is a documentation/version
conflict, not evidence that every deployed server supports token consoles.

Phase 15 must establish the full handshake on the designated version for each
supported authentication method: proxy POST, authenticated WebSocket upgrade,
resource/port-scoped ticket and inner terminal/VNC authentication. Test both a
separated API token and a password-ticket session with effective `VM.Console`.
A successful POST alone does not prove console access. If tokens fail, explain
that the installed server requires password sign-in or opening its web interface.
Never exchange a token for a normal login ticket: `/access/ticket` explicitly
disallows token authentication. Do not weaken token separation or suggest disabling
2FA. Changing a profile's authentication method currently invalidates its cache
ownership; any simultaneous extra console login would require a separately
designed credential/session boundary and is outside the initial plan.

### Documented permissions are necessary, but payload checks add requirements

| Scope | Permissions / checks to verify |
| --- | --- |
| Observe the new guest and its result | Effective `VM.Audit` on the guest and sufficient task visibility |
| Allocate a new VM/LXC | `VM.Allocate` at `/vms/{vmid}` or the selected `/pool/{pool}` |
| Configure initial resources | Payload-dependent `VM.Config.CPU`, `.Memory`, `.Disk`, `.Network`, `.Options`; VM hardware/media can also need `.HWType` and `.CDROM` |
| Allocate root disk / VM disk | `Datastore.AllocateSpace` on each destination `/storage/{storage}` |
| Select media/template | Storage visibility and volume-access checks; verify the exact selected `iso` / `vztmpl` volume is permitted and available on the node |
| Attach NIC | `SDN.Use` on the chosen bridge/vnet and applicable VLAN paths; derive the effective ACL path from the deployed contract |
| Open guest console | `VM.Console` on `/vms/{vmid}`; keep audit access for target/status verification |
| Optional subsequent Start | `VM.PowerMgmt` plus the existing power preflight |
| Download/upload media later | `Datastore.AllocateTemplate` on the selected storage |

Upstream QEMU and LXC create handlers call configuration-specific permission
checks. Do not offer a role containing only `VM.Allocate` and claim it covers the
wizard. Build an exact privilege matrix from the bounded request fields and
verify it against a restricted account. Separated tokens receive only the
intersection of their own grants and their user's grants. Preserve existing
audit access when adding an exact-path role; deeper ACLs can override inheritance.
Proxmie can explain missing permissions but never change ACLs automatically.

Explicitly send `unprivileged=1` for initial LXC creation. Upstream requires
`Sys.Modify` at `/` for privileged containers, and some passthrough/options are
root-only. Exclude those options from the first wizard. Creating a new guest
requires new allocation grants; the previously authorized CT100 power role is
not permission or authorization to create another guest.

## Current code and proposed architecture

Inspected owning code: `features/connections/data/proxmox_client.dart`, native
transport, `features/operations/` models/controller/store/parser, and storage
models/controllers. The transport exposes bounded reads and Start/Shutdown;
it has no creation or WebSocket interface. `GuestAction` contains only `start`
and `shutdown`; the version-1 journal and task parser bind those exact actions.
The package currently has no embedded terminal, VNC renderer or WebView dependency.

- Add `features/provisioning/{data,domain,application,presentation}` for typed
  creation plans, capability reads, validation, a single submission and progress.
  Reuse connection authentication/trust and safe task-read mechanics through
  explicit interfaces; avoid generic arbitrary-path POST APIs in UI code.
- Add `features/console/{data,domain,application,presentation}` for session
  preflight, native pinned WebSocket transport, protocol adapter and renderer.
  Bind each session to connection, principal, guest kind/ID, current node and
  verified route. Consoles do not become shared inventory pollers.
- Prefer a separate version-1 provisioning journal key within the existing
  connection secure-storage namespace. Preserve the power journal and its
  records. Extend Activity to render both record types and extend removal to
  verify deletion of both stores. Version and preserve corrupt/future records.
- Do not persist a raw creation payload: LXC root passwords and later cloud-init
  passwords must stay only in private memory and clear after submit/cancel.
  Journal only bounded, reviewed non-secret metadata and task references. Keep
  draft persistence out of the first increment; restored uncertain requests
  must be reconciled, never reconstructed and resubmitted.
- Keep console tickets, VNC passwords, login cookies, CSRF values and API tokens
  out of observable state, logs, history, exports, URLs opened in browsers and
  widget snapshots. Protocol-required ticket query strings remain confined to
  the transport and must be redacted from diagnostics.

### Console renderer and transport decision

Evaluate an existing Flutter terminal renderer against the upstream xterm.js
client; evaluate noVNC in a bundled local renderer against a maintained native
RFB option for VM graphics. Check licenses, notices, maintenance, packaging,
Android/macOS support, keyboard/input behavior and accessibility before choosing
or adding dependencies. No library is selected by this research.

A browser JavaScript WebSocket cannot supply arbitrary Authorization headers.
A WebView also does not automatically inherit Dio's scoped TLS trust or private
cookies. The preferred experiment is a native authenticated, pinned WSS channel
with a bounded byte bridge to a bundled renderer, keeping API credentials out of
JavaScript. Validate that bridge's framing/backpressure, navigation isolation and
native pin enforcement before choosing it. Reject remote content/navigation and
untrusted script bridges; do not enable global certificate bypasses. If the
candidate cannot meet these boundaries, use the Proxmox web interface handoff
while evaluating another renderer. An external browser has its own login and
trust; open a target link with no credentials/tickets or automatic login.

The upstream terminal client requests `termproxy`, opens `vncwebsocket` using the
`binary` subprotocol, sends an identity/ticket handshake, then framed UTF-8 input,
resize messages and keepalives. Mirror the verified deployed protocol; generic
SSH/terminal widgets cannot be assumed compatible. VNC requires the RFB protocol
and its own authentication; current responses may expose a separate `password`
with a legacy combined-ticket form. Keep upgrade authorization, `vncticket` and
RFB password distinct and validate version-specific behavior. Proxy tickets are
short-lived and resource/port bound; obtain and use immediately, do not cache.
The returned proxy `cert` is not permission to replace the connection's TLS pin.

## Phase 15 — Contract, permissions and safe foundations

**Prerequisite:** current native Android/macOS connections. **Status:** proposed.

- [ ] Define the supported server/version and exact first-wizard field sets;
  record read/POST/task/console contracts and authentication restrictions.
- [ ] Add bounded typed discovery for node availability, storage content types,
  eligible media, bridges/vnets, effective permissions and VM capabilities where
  needed. Filter node restrictions and storage enabled/active state. Partial
  visibility stays explicit; never manufacture a default `vmbr0` or storage ID.
- [ ] Use `GET /cluster/nextid` for a suggested cluster-wide VMID, optionally
  asserting a chosen ID with its `vmid` parameter. This is not a reservation:
  VM and LXC IDs share the cluster namespace and can race with another client.
- [ ] Design exact creation review, persistent reservation and recovery before
  exposing submission. Bind creation to connection, principal, node, kind, ID,
  certificate/routes and reviewed non-secret configuration.
- [ ] Prototype pinned native WSS and the terminal/VNC handshake with fixtures.
  Version-check token/password compatibility and the required ACL matrix.
- [ ] Specify Activity/history integration and verified local cleanup; retain
  existing power records, connection keys and catalog schemas.

**Complete when:** reviewed desktop/phone fixtures cover discovery and permission
limits; tests prove isolation, pin-before-authentication and no secret leakage;
contract differences are recorded. Read-only live discovery requires a designated
authorized scope. Even a console proxy POST creates server work, so full live
handshake validation needs explicit console scope; mocks do not close that check.
Creation must remain disabled until its field/permission contract is understood.

## Phase 16 — LXC terminal access

**Prerequisite:** Phase 15 console transport/security checks. **Status:** proposed.

- [ ] Add Console to a running LXC's details with clear connection, node, name
  and ID. Preflight current target, status, console configuration and permission.
- [ ] Request `termproxy` once for the explicit Open action and immediately open
  its WSS session. Show connecting, connected, session ended, sign-in needed,
  unavailable and permission-denied states without claiming a shell is ready.
- [ ] Implement UTF-8 output/input, resize, hardware/software keyboards, touch
  selection, zoom and a useful modifier/Esc/Tab/Ctrl key bar. Handle bounded
  output, backpressure, Unicode split frames and server close/errors.
- [ ] Show that typing controls the guest. Paste is explicit and reviewed,
  especially for multiline text; no automatic commands, saved passwords or
  clipboard synchronization. No terminal transcript is saved by default.
- [ ] Close on route change, connection switch/removal, backgrounding, navigation
  away or disposal. Reconnect requires a fresh explicit Open and ticket; never
  resend buffered input or transfer the session through fallback.
- [ ] A stopped guest offers the existing separate Start confirmation where
  permitted; Open Console never starts it automatically. Respect `cmode`,
  disabled console/TTY and guest login outcomes.

**Complete when:** deterministic protocol/lifecycle/security tests and inspected
phone/desktop light/dark/large-text renders pass. Explicitly authorized native
Android and macOS sessions verify input/output, resize, closure and both promised
authentication modes. Do not infer cross-platform support from one working client.

## Phase 17 — Guided LXC creation

**Prerequisite:** Phase 15 provisioning foundation; Phase 16 is useful but optional.
**Status:** proposed.

- [ ] Add Create → LXC in VMs & LXCs. Guide through server/node, ID/hostname,
  existing Linux `vztmpl`, root-disk storage/size, CPU, memory/swap, one NIC,
  DHCP or validated static CIDR/gateway, DNS and guest-login setup.
- [ ] Default explicitly to unprivileged, no start-after-create and no on-boot
  start. Exclude privileged containers, host bind/device mounts, arbitrary
  feature flags, hooks, OCI/application-container variants and restore.
- [ ] Keep a guest root password private in memory; allow public SSH keys only
  with verified template/parameter behavior. Explain that SSH keys do not supply
  a console login password; never suggest a built-in default password.
- [ ] Filter template/destination storage separately (`vztmpl` vs `rootdir`),
  show actual capacities and qualified estimates, and revalidate media, grants,
  VMID and node immediately before the final review expires/submission.
- [ ] Review the exact server/node/LXC ID, template, disk allocation, network
  exposure, resources and stopped result. Prevent duplicate taps and verify a
  durable uncertain reservation before one POST with the reviewed payload.
- [ ] Track the returned `vzcreate` UPID. Require matching stopped/OK task
  evidence and an exact new-guest/config read before reporting verified creation.
  Separate “task succeeded, guest read unavailable” from a verified result.
- [ ] On success link to details, console if supported, and the existing separate
  Start flow. On failure/timeout expose authoritative recovery and any visible
  partial resources; never automatically destroy a guest or delete volumes.

**Complete when:** collision, storage-full, denied/partial access, removed media,
validation error, failed task, lost response, restart, cancellation and ownership
races have meaningful coverage. After separate live authorization, create one
specified disposable LXC, verify the task/config/resources and inspect it on the
physical phone and macOS. Starting it, console commands and cleanup each need
explicitly included live scope. A fixture-only implementation remains unaccepted.

## Phase 18 — VM graphical console and optional serial access

**Prerequisite:** Phase 15; Phase 16 supplies shared session/input experience.
**Status:** proposed.

- [ ] Add a graphical Console to running VM details using `vncproxy(websocket=1)`
  and the matching `vncwebsocket`. Handle VNC password/ticket differences safely.
- [ ] Support BIOS/boot/installer views, scale-to-fit and zoom, touch pointer
  behavior, mouse buttons, keyboard modifiers and explicit special key actions.
  Ctrl-Alt-Delete and paste require deliberate user actions; no automatic input.
- [ ] Label display unavailable honestly for headless/passthrough/serial-only
  setups; do not silently change VM display hardware. Guest clipboard support
  is capability-dependent and remains off until reviewed.
- [ ] Offer Serial terminal only for already configured serial hardware and
  guest console, through `termproxy` with the selected supported serial index.
  No implicit hardware or OS reconfiguration.
- [ ] Apply the same pinning, authentication, lifecycle, memory-only credentials,
  bounded buffers and no-input-replay guarantees as the LXC terminal.

**Complete when:** RFB/protocol fixtures cover auth failures, frame sizes,
encodings, resize, Unicode/input and disconnect. Explicitly authorized native
VM sessions prove boot/installer and normal OS display, touch/hardware-keyboard
usability and the promised auth modes. Optional serial support needs its own
configured test VM. SPICE, USB passthrough, sound and file transfer remain later.

## Phase 19 — Guided VM creation from existing ISO

**Prerequisite:** Phase 15; Phase 18 recommended for an in-app install workflow.
**Status:** proposed.

- [ ] Add Create → VM: node/ID/name, supported OS preset, existing `iso` volume,
  disk storage/size, CPU/memory, one NIC and a compatible firmware/machine/display
  configuration. Start with a bounded Linux preset; do not claim Windows/TPM/
  Secure Boot or arbitrary architecture support without separate validation.
- [ ] Filter media and disk storage separately (`iso` vs `images`); use verified
  volume IDs and storage-specific disk formats/allocation syntax. Verify node
  machine capabilities and keep boot order/media/driver choices explicit.
- [ ] Default to stopped and no on-boot start. Review exact identity, disk
  allocation and network exposure; submit one `POST /nodes/{node}/qemu` only
  after a durable reservation and fresh preflight.
- [ ] Track matching `qmcreate` UPID and require stopped/OK plus exact config
  verification. “VM created” does not mean “OS installed” or “services ready.”
- [ ] Link to separate Start and Console/install guidance. If an embedded console
  is unavailable, offer a credential-free Proxmox web-interface link.

**Complete when:** provisioning recovery tests pass and an explicitly authorized
specified disposable VM is created and its configuration/task verified. OS
installation/boot testing requires separately included live scope; record guest
OS/ISO/firmware tested and platform evidence. Do not mark general Windows or
non-tested storage/backend support complete from a Linux happy-path result.

## Creation recovery contract

Proxmox create APIs do not provide an application idempotency key. VMID selection
is not an atomic reservation. Serialize Proxmie's own creation attempts by
**connection + cluster VMID**, across both guest kinds; server locks remain the
final authority for conflicts with other clients.

A durable local record must precede the single POST. A lost response can mean a
guest or some disks were created. Never retry that request or switch addresses
to repeat it. If UPID is known, resume bounded reads only after verifying the
owning connection/route; if UPID is absent, show uncertain and inspect authorized
task history/config evidence. An object at the same VMID or matching name is not
proof that it came from Proxmie. Do not attach a later unrelated guest to the
record. Require authoritative correlation or explicit user review, retaining the
uncertainty until then. Removing local records does not remove server resources.

Cancellation before submission cancels local work. After submission it only
stops local observation; explain that server creation may continue. No automatic
server task cancellation, rollback, volume deletion, boot or queued input occurs
on reconnect/restart. Persist no passwords in the recovery record. Disconnect
and removal reject late results and verify deletion of owned local journals.

## Later options and open decisions

- **Media management:** template download through `/nodes/{node}/aplinfo`, ISO
  upload/download and checksums need their own bounded transfer/task, permission
  and recovery unit. Existing server media keeps the first wizards smaller.
- **Templates/cloud-init:** template clone uses `…/{vmid}/clone`, `VM.Clone` at
  the source and allocation/storage/network grants at the destination. Full vs
  linked clones and cloud-init config/secrets need separate design and validation.
  Cloud-init does not install an OS into an empty VM.
- **Advanced guest types:** Windows UEFI/TPM/driver presets, additional disks/NICs,
  VLANs, IPv6, privileged LXCs, passthrough, restore and automatic provisioning
  scripts remain candidates with explicit compatibility/security decisions.
- **Platform priority:** propose Android and macOS, matching current real native
  connections. Browser/iOS and release packaging are separate decisions.
- **Account scope:** propose a dedicated permitted pool/storage/network plus
  retained audit visibility; verify pool and VMID-path grants before giving exact
  setup instructions. No blanket Administrator/root recommendation.
- **Acceptance environment:** choose disposable guest IDs, media, node, storage,
  network and resource budget when a phase is selected. Include authorized
  creation, start, console input and cleanup separately. No live server was
  contacted and no console session was opened for this research.

## Primary sources

Official manuals and API schema are moving references; `master` source can differ
from the deployed server. Recheck deployed contracts when a phase is selected.

- [Proxmox VE API overview](https://pve.proxmox.com/wiki/Proxmox_VE_API) — JSON API, tickets, CSRF and token authentication.
- [API viewer](https://pve.proxmox.com/pve-docs/api-viewer/index.html) / [schema](https://pve.proxmox.com/pve-docs/api-viewer/apidoc.js) — endpoint parameters, returns, permissions and token allowance.
- [Container manual](https://pve.proxmox.com/pve-docs/pct-plain.html) / [source](https://github.com/proxmox/pve-docs/blob/master/pct.adoc) — templates, creation, unprivileged containers and console behavior.
- [VM manual](https://pve.proxmox.com/pve-docs/qm-plain.html) / [source](https://github.com/proxmox/pve-docs/blob/master/qm.adoc) — hardware, display, serial console, SPICE and cloud-init.
- [Storage manual](https://pve.proxmox.com/pve-docs/pvesm-plain.html) — storage content types, backend support and volume identities.
- [Access-control manual](https://pve.proxmox.com/pve-docs/pveum-plain.html) / [source](https://github.com/proxmox/pve-docs/blob/master/pveum.adoc) — privileges, token intersection and the console-token warning.
- [LXC API](https://github.com/proxmox/pve-container/blob/master/src/PVE/API2/LXC.pm) / [configuration checks](https://github.com/proxmox/pve-container/blob/master/src/PVE/LXC.pm) — create/proxy/task logic and per-field permissions.
- [QEMU API](https://github.com/proxmox/qemu-server/blob/master/src/PVE/API2/Qemu.pm) — create/proxy/task logic, per-field checks and separate VNC password handling.
- [HTTP authentication](https://github.com/proxmox/pve-manager/blob/master/PVE/HTTPServer.pm) — Authorization/cookie auth, CSRF and token endpoint gating.
- [Ticket verification API](https://github.com/proxmox/pve-access-control/blob/master/src/PVE/API2/AccessControl.pm) / [ticket implementation](https://github.com/proxmox/pve-access-control/blob/master/src/PVE/AccessControl.pm) — user/token identity and resource/port-scoped short-lived console tickets.
- [Proxmox terminal client](https://github.com/proxmox/pve-xtermjs/blob/master/xterm.js/src/main.js) — termproxy, binary WebSocket subprotocol, handshake, input/resize/keepalive framing.

**Validation of this planning change:** current code and primary-source review;
local document/link/diff checks. No Dart changes, Flutter build, device test,
credential use, ACL write or live guest mutation. Existing phase acceptance and
historical validation remain unchanged.
