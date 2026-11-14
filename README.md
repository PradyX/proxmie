# App Base — Kotlin Multiplatform Starter Template (branch `cmp`)

Clean, modern KMP app template: **Compose Multiplatform + clean MVVM**, sharing
all UI and logic between Android and iOS. Same ideology as the Android-only
template on branch `new`. Package: `com.prady.proxmie` (Android app +
iOS bundle `com.prady.proxmie.ios`).

## Layout (May-2026 wizard structure)

- **`shared`** — KMP library: all shared code incl. Compose UI
  (`commonMain` + `androidMain` + `iosMain`). Android target uses the fused
  `com.android.kotlin.multiplatform.library` plugin (AGP 9.5, Gradle 9.7.1).
- **`androidApp`** — thin Android shell (Application + single Activity).
- **`iosApp`** — minimal Xcode project consuming `shared` as a static framework.
- **`desktopApp`** — macOS runner (`main()` opens the shared `App` in a window).

## Stack

| Concern | Choice |
|---|---|
| UI | Compose Multiplatform + Material 3 (teal seed `#006A60`), single NavHost |
| Navigation | `org.jetbrains.androidx.navigation:navigation-compose` 2.10.0, type-safe `@Serializable` routes |
| DI | Koin 4.2.2 (`initKoinAndroid` / `initKoinIOS`) |
| Async | Coroutines 1.11.0 + Flow + `StateFlow` |
| Network | Ktor 3.5.0 (OkHttp / Darwin) + kotlinx.serialization, auth plugin, BODY logging |
| Session | DataStore Preferences 1.3.0 (KMP, `createWithPath`) |
| Persistence | SQLDelight 2.3.2 (`ApiCache` stale-while-revalidate, same as Android) |
| Image | Coil 3.6.3 |
| Strings | Compose Multiplatform resources (`Res.string.*`) |

Android → KMP mapping: Hilt → Koin, Retrofit/Gson → Ktor/kotlinx.serialization,
Room → SQLDelight (Room is blocked on this toolchain by
[google/ksp#2476](https://github.com/google/ksp/issues/2476) — KSP doesn't
support the fused Android plugin yet), DataStore → DataStore KMP,
`hiltViewModel()` → `koinViewModel()`, string routes → `@Serializable` routes.

Deliberate omissions: vector icons (CMP ships none — Home uses tonal letter
avatars), runtime permissions (add Grant 2.5.0 per feature when needed).

## Build & run

```sh
sh gradlew :androidApp:assembleDebug            # Android APK
sh gradlew :shared:linkDebugFrameworkIosSimulatorArm64  # iOS framework
sh gradlew :desktopApp:run                     # desktop window (dev)
sh gradlew :desktopApp:createDistributable     # runnable image, current OS
sh gradlew :desktopApp:packageDistributionForCurrentOS  # installer, current OS
```

Desktop notes: same shared UI in a 1280×800 window on macOS, Windows and
Linux (`jvm()` target + `desktopApp` shell); session + cache live in
`~/.proxmie/` on all three; needs `Dispatchers.Main`, provided via
coroutines-swing. Package on each OS separately (`packageDmg` /
`packageMsi` / `packageDeb`; Windows needs WiX 3.x, Linux needs fakeroot).
Installers are unsigned — Gatekeeper / SmartScreen will ask on first open.

iOS app: open `iosApp/iosApp.xcodeproj` in Xcode and Run on a simulator
(`ARCHS` is pinned to `arm64` — Apple-Silicon only, matching CMP's targets).

## Starting a new app from this template

1. Use branch `cmp` (branch `new` is Android-only, `main` is legacy).
2. Replace the trailing `.base` package segment everywhere (`shared`,
   `androidApp`, Xcode bundle id, `AppConfig` hosts, app name, icons).
3. Add the real auth endpoint in `ApiService`; delete the demo token stub.
4. Add `.sqm` migrations once the schema stabilizes.

Details: [ARCHITECTURE.md](ARCHITECTURE.md), [AGENTS.md](AGENTS.md).
