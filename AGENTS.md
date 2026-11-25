## Proxmie agent entrypoint

Read and follow [Product](</Users/prady/Vault/Projects/proxmie/PRODUCT.md>), the [architecture and runtime notes](</Users/prady/Vault/Projects/proxmie/Architecture and Runtime.md>) and the [code repository map](</Users/prady/Vault/Projects/proxmie/Code Repository.md>), then [Project Status](</Users/prady/Vault/Projects/proxmie/Project Status.md>) and the current [Roadmap](</Users/prady/Vault/Projects/proxmie/Roadmap 10.md>) and the notes relevant to the task.

All project Markdown documentation belongs only in `/Users/prady/Vault/Projects/proxmie/`. Do not create repository documentation, or duplicate notes. This file is only the operational pointer to the vault. Keep generated logs, JSON reports, screenshots, preview PNGs and fixtures in temporary storage outside the vault. Retain a specific attachment only when the user explicitly requests it.

If the vault is unavailable, continue independent code work and report documentation as unsaved; do not create a repository fallback.

## Phase completion rule

Completing a phase means committing all of its changes and pushing them to the
remote. Never leave a completed phase as an uncommitted working tree or a
local-only commit.

**Do not bump the app version for ordinary work.** `proxmie.versionName` and
`proxmie.versionCode` in `gradle.properties` change only when the user asks for
a release build (AAB, Play upload) — bump both in that same request, and never
as part of an unrelated commit. The current baseline is `1.0` / `150`; every
release build steps the code by one.

## Testing cleanup rule

Before completing work, remove all data and resources created for testing, including disposable VMs/LXCs, temporary snapshots, synthetic notifications, test-only receipts and temporary node files. Verify exact ownership before deletion, preserve user-owned resources, settings and genuine operation audit records, and verify cleanup after it finishes. Do not leave testing data behind unless the user explicitly asks to retain it. If cleanup is blocked or uncertain, report the exact remaining artifacts and do not claim testing is complete.

## Agent Guide for app architecture

Clean modern Android base template: clean MVVM with Jetpack Compose.
Package: `com.prady.proxmie`. Clone as the starting point for new apps.
New projects keep the `com.prady` prefix and only replace the trailing
`.base` segment (package dirs, `namespace`/`applicationId`, manifest names).
- Architecture overview: `ARCHITECTURE.md` in this repo.
- Offline caching is the default for GET endpoints: `ApiCache.getOrFetch(key, ttl) { api call }`
  (`core/database/`), per the ARCHITECTURE.md feature recipe.

## Theme and colour rules

- **Never make a faint colour with `Color.copy(alpha = …)`.** `copy` *replaces*
  the alpha, it does not scale it: `design.hairline.copy(alpha = .7f)` turned an
  8 % ink hairline into a 70 % black frame around every detail card (1.19.107).
  Use the token unchanged for a hairline, or scale it explicitly with
  `hairline.copy(alpha = hairline.alpha * factor)` when a softer line is wanted.
- Detail cards (`GuestDetailPanel`) and their frames draw **no** stroke;
  separation comes from the `design.tile` fill against `design.field`. Do not
  reintroduce a border there.
- Any card, panel or border change is not done until it has been looked at on a
  device or a rendered capture: dark frames, clipped corners and invisible
  hairlines do not show up in a compile or a test run.

## Branches

- `main` — Flutter app / pre-rewrite history. Reference only.
- `new` — the Android-only Kotlin template (single `app/` module). Reference
  only; it is not this app.
- `cmp` — Compose Multiplatform app (Android, iOS, desktop). All work goes here.

## Build & run

- Build: `sh gradlew :app:assembleDebug` (use `sh`; `gradlew` may lack exec bit).
- App module is `app/`, catalog in `gradle/libs.versions.toml`.

### `cmp` branch (Compose Multiplatform)

- Modules are `shared` (KMP lib, fused `com.android.kotlin.multiplatform.library`
  plugin — no top-level `android {}` block, Android config lives in
  `kotlin { android { } }`; plus a `jvm()` target for desktop), `androidApp`
  (shell), `desktopApp` (macOS runner, plain `kotlin("jvm")` + compose.desktop),
  `iosApp` (Xcode project). There is no `app/` module here.
- Android: `sh gradlew :androidApp:assembleDebug`. iOS framework:
  `sh gradlew :shared:linkDebugFrameworkIosSimulatorArm64`; full iOS app via
  Xcode (`iosApp/iosApp.xcodeproj`, simulator, `CODE_SIGNING_ALLOWED=NO`
  works for local builds).
- Room is replaced by SQLDelight (KSP issue google/ksp#2476); schema + queries
  in `shared/src/commonMain/sqldelight/`, package dir must match `packageName`.
  JVM driver is the JDBC `sqlite-driver` artifact (desktop DB + session files
  live in `~/.proxmie/`); Main dispatcher on desktop comes from
  coroutines-swing.
- Desktop (macOS/Windows/Linux via the `jvm()` target): `sh gradlew
  :desktopApp:run` (dev), `:desktopApp:createDistributable` (runnable image),
  `:desktopApp:packageDistributionForCurrentOS` (installer for the current OS:
  Dmg/Msi/Deb; WiX 3.x needed on Windows, fakeroot on Linux; unsigned).
- CMP ships no vector icons — do not add icon artifacts; Home uses letter avatars.
- This Mac has no standalone JDK — point at Studio's bundled runtime:
  `export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"`
  plus `export ANDROID_HOME=~/Library/Android/sdk`. If the wrapper cannot reach
  services.gradle.org from the JVM, reuse a cached Gradle
  (`~/.gradle/wrapper/dists/`) for verification only — do not change the
  wrapper pin in the repo.
- Inside Android Studio, Gradle runs on an auto-provisioned Java 21 toolchain
  (`gradle/gradle-daemon-jvm.properties` + foojay resolver in
  `settings.gradle.kts`); Studio itself runs on its newer bundled JBR. Keep
  both files — removing them breaks sync with "Incompatible Gradle JVM".
- This Mac has only 8 GB RAM: stop Gradle daemons when builds are done
  (`sh gradlew --stop`, or `kill` idle `GradleDaemon` PIDs) — do not leave
  them running overnight. `~/.gradle/gradle.properties` sets a 30-minute
  daemon idle timeout as a backstop.

## Android skills (`skills/`)

Vendored copy of https://github.com/android/skills (Apache 2.0, see
`skills/LICENSE.txt`). Each skill is a `SKILL.md` with task-specific instructions.
Consult the relevant skill before doing the task it covers:

| Task | Skill |
|---|---|
| Compose migration (XML → Compose) | `skills/jetpack-compose/migration/migrate-xml-views-to-jetpack-compose` |
| Navigation work | `skills/navigation/navigation-event`, `skills/navigation/navigation-3` |
| Edge-to-edge, widgets | `skills/system/edge-to-edge`, `skills/system/glance-*` |
| AGP upgrades, R8, ANR, profiling | `skills/build-system/agp/*`, `skills/performance/*`, `skills/profilers/*` |
| Tests | `skills/testing/testing-setup` |
| CLI workflows (build/test/devices/skills) | `skills/devtools/android-cli` |

Keep it fresh: the vendored commit is recorded in `skills/.upstream-sha`.
Before starting Android work, always check for updates and refresh when behind:

- `sh tools/update-android-skills.sh --check` (exit 0 = current, 1 = behind)
- `sh tools/update-android-skills.sh` to re-copy upstream when behind
  (refuses to overwrite local `skills/` edits unless passed `--force`)

The `android skills update --all` command only refreshes CLI-installed copies
in agent directories, not this repo's vendored `skills/` — use the script.

## Android CLI

The `android` CLI is installed (`~/.local/bin/android`). Prefer it for device and
build workflows per `skills/devtools/android-cli/SKILL.md`:

- `android skills add <id> --project=.` / `android skills add --all --project=.`
- `android skills update --all`

## Device testing (emulator vs physical device)

- Before launching an emulator, check total RAM (`sysctl hw.memsize` on macOS,
  `/proc/meminfo` on Linux). On machines with **8 GB RAM or less, never start
  an emulator by default** — always ask the user first whether to test on the
  emulator. On machines with more than 8 GB RAM, emulators may be started freely.
- Context: this primary Mac has exactly 8 GB RAM, so the ask-first rule applies
  here. The user's Linux machines have plenty of RAM — emulators may be started
  freely on those.
- Prefer a physical device over the emulator, and use the wireless adb device
  at static IP `192.168.1.57`. For wireless debugging, ask the user for the
  pairing code from the device's Wireless debugging screen, then
  `adb pair <host>:<pairing-port>` followed by `adb connect <host>:5555`.
  Never guess the pairing port — always ask.

## Git rules

- Work on branch `cmp` unless told otherwise.
- **Never add a co-author footer, `Co-Authored-By` trailer, or any
  "Generated with" attribution line to commit messages.** Write one or two
  concise sentences on why the change was made.
- Do not push, reset, or rewrite published history unless explicitly asked.
