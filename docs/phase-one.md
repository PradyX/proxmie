# Archived Phase 1 companion prototype

Demo/sample product mode was removed on 2026-10-03. The instructions, code
landmarks and previews below describe the original prototype and are historical;
these entry points are no longer available. Current setup is documented in
[Connection setup](phase-two.md). Synthetic fixtures remain in tests/developer
preview tools.

The original core UI was implemented with synthetic data. The user reviewed it positively;
requested toolbar, navigation and transition changes were applied on 2026-10-02,
then the user asked to proceed. Phase 2 connection setup is documented in
[Connection setup](phase-two.md). The sections below describe sample mode.

## Original review flow

Run `flutter run` from this repository. Firebase remains disabled by default.
Start with **Explore with a sample server**. To try custom sample addresses, use
**Add sample profile** in Servers:

1. Enter an http/https server address and a nickname.
2. Review the suggested address type; correct it if needed.
3. Add a local backup for the same server, or **Skip for now**.
4. Review the addresses and open the demo companion.
5. Browse **VMs & LXCs**, search/filter, inspect a VM/LXC or its node, and edit/remove a
   server in **Servers**. **Settings** has appearance and demo situations.

A missing scheme becomes `https://`; an explicit scheme and port are preserved.
No port is guessed. This prototype accepts a server origin, without page paths,
queries, fragments, or embedded credentials. Classification is a correctable
hint, not proof of Tailscale, local reachability, or endpoint identity.

Profiles and scenarios are held in memory and reset on restart/reload. Appearance
retains the existing secure-storage preference. There are no server probes,
credential forms, live health claims, or guest write operations.

## Preview connection situations

In Settings, choose **Primary unreachable**, then return Home and select
**Try local backup**. The preview progresses through **Trying local backup** to
**Using local backup** after a short simulated delay. Both addresses still belong
to one profile. Switching/editing/removing the profile cancels an obsolete result.

Also available: loading, empty inventory, refresh failed, both addresses
unavailable, offline with last-known values, sign-in expired, permission denied,
and identity/trust failure. Local outcomes are unavailable without a saved backup.
Failed states hide current inventory; stale snapshots retain explicit labels and
the sample timestamp. Error previews do not automatically attempt fallback.

## Code boundary

- `lib/features/companion/domain/`: address parsing/hints, profile/resource models,
  and the repository interface. Totals and the sample memory heads-up are derived
  from inventory, not separate widget fixtures.
- `lib/features/companion/data/`: deterministic mock repository with two synthetic
  nodes and four guests. Every demo profile uses this same sample inventory.
- `lib/features/companion/presentation/`: Riverpod session/scenario state, adaptive
  shell, home, nodes, guests, settings, and shared inventory-state gate.
- `lib/features/connections/presentation/`: first-run/add/edit and saved profiles.
- `lib/shared/widgets/companion_widgets.dart`: panels, labels, metrics, adaptive
  tiles, state messages, and accessible/selectable detail text.
- `lib/core/navigation/app_router.dart`: core routes. Legacy account routes
  redirect to welcome; the older auth/network scaffold remains unreachable from
  the companion and is not Proxmox authentication.

New providers/models use ordinary Riverpod/Dart classes. No new annotations or
generated-model migration was needed. The subsequent secure-storage upgrade is
recorded below. Copy is an English UI
prototype; the existing Slang foundation remains available for localization.

## Data contract to verify during integration

| UI needs | Prototype representation | Verify against the designated server |
| --- | --- | --- |
| Server connection | Profile ID, nickname, primary URL, correctable kind, optional local URL, demo scenario | Authentication method, endpoint identity, route trust, reachability categories, versioned persistence |
| Node inventory | Node ID/name, synthetic online state | Stable identity, permissions and partial/offline nodes |
| Node resources | CPU fraction, used/total memory in GiB, used/total storage in GiB | API units, missing values and per-storage accounting; node storage aggregate is invented sample data |
| Node details | Display uptime and software text | Actual version fields and duration formatting |
| Guests | Type plus ID, name, owning node, running/stopped, CPU/memory, disk allocation | API status vocabulary, units, capabilities and connection-scoped identity |
| Guest address/uptime | Optional sample address, display uptime | Whether guest-agent/network data is available and permitted; handle absent values |
| Home context | Memory heads-up at 85% allocation, node totals, running counts, unweighted mean node CPU | This threshold is a demonstration rule, not an accepted monitoring/alert policy; decide meaningful aggregation |
| Freshness | Fixed `10:42 · sample snapshot` | Actual captured/last-successful timestamps, refresh/lifecycle and stale policy |

No listed sample value or software version is a verified Proxmox API response.

## Validation and visual review

The test suite exercises URL/range boundaries and rejection, one-profile backup
editing, scenario isolation, obsolete fallback cancellation, first-run skip/add,
search/type/status filters, detail navigation, hint correction, address semantics,
keyboard submission, Firebase-free startup, and phone/desktop layouts at 200%
text scaling in both themes. Release JavaScript web compilation is also checked.
Live Proxmox connections have not been checked. Native build checks for the
review update are recorded below. The existing Cupertino dependency-font warning
remains; the preview uses Material icons and the JavaScript renderer. Optional
Wasm support has not been evaluated for this update.

Actual Flutter screenshots are in `docs/previews/phase-one-*.png`. Regenerate:

```bash
flutter test tool/preview_companion.dart --dart-define=FLUTTER_SDK=/path/to/flutter
```

The user reviewed the UI positively, the requested refinements below were
applied, and the user asked to proceed to Phase 2. Further feedback can continue
through the connection and live-resource phases.

## User review update — 2026-10-02

The user liked the overall UI and requested these refinements:

- Full supplied SVG wordmark in the toolbar.
- Green **Connected** status for current demo scenarios. Click it for a small
  popup showing the active primary/local URL and an explicit demo note. Offline,
  stale, connecting and error previews show their corresponding state.
- Navigation order: **Home, Nodes, Guests, Servers, Settings**.
- Immediate core page changes; the previous page is removed without an
  overlapping transition.

`flutter analyze` passed; all **20 tests** passed. Added coverage checks the
toolbar/route popup, disconnection label, navigation order, immediate removal of
the previous page, and the popup at 320px width with 200% text. Screenshots were
regenerated and inspected. Android debug and release JavaScript web builds pass.
The complete macOS arm64 Debug app compiled successfully with `xcodebuild` into
`/private/tmp/proxmie-native-validation`, retaining the original signing setup.
The running app binary was not replaced by this validation build.

Secure storage was upgraded from 9.2.4 to 10.3.4, replacing the legacy macOS
plugin with the Swift Package Manager capable Darwin implementation. v10 retains
the v9 Android migration path; backup migration is enabled and automatic reset on
error is disabled. Apple service/accessibility/data-protection defaults remain
the same. macOS now uses Swift Package Manager for every plugin; obsolete
CocoaPods integration was removed. Configuration validation succeeds without
the reported macOS plugin warning. Real stored-data migration is not yet tested.

The UI was hot-restarted through the user's existing VS Code debug service;
the native app process stayed the same. Native dependency changes need one full
**Stop / Run** in VS Code. No additional app instance was launched.


## Inventory naming and order — 2026-10-02

The user requested explicit VM/LXC terminology and moved the inventory ahead of
Nodes, superseding the earlier Nodes-first refinement. Current navigation is
**Home, VMs & LXCs, Nodes, Servers, Settings** on desktop and phone. Search says
**Find a VM or LXC**, filters are **VMs** and **LXCs**, and list actions say
**VM details** or **LXC details**. Home, node details, Activity, backup lists and
connection guidance use the same terminology. Internal `/guests` routes, resource
identities and persisted keys are preserved.

Validation: clean analysis and all 114 tests passed, including type filters,
detail navigation and responsive layouts. Current Flutter fixture renders were
inspected on desktop and phones in both themes, including 320px width at 200%
text. The existing navigation test also verifies that the second and third
positions open the correct pages and remove the outgoing page immediately.

The UI was hot-reloaded into the existing macOS process. Native widget inspection
confirmed the new navigation order, search and both VM/LXC detail labels without
starting another app. No live power action was invoked for this UI update.
