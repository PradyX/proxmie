# Proxmie

A Flutter companion app for Proxmox with a modern, adaptive interface. The reviewed UI includes secure macOS API-token and username/password connections and live read-only Home, VMs & LXCs, Nodes, storage capacity and recent backup activity, with refresh, stale-data handling and permission guidance.

[Guest actions and local activity](docs/guest-actions.md) add Start and Graceful shutdown with target confirmations, secure operation recovery and server task results. One authorized CT100 graceful-shutdown/Start cycle is verified in the native macOS app, with completed server tasks and secure journal readback. Optional power roles require both VM.Audit and VM.PowerMgmt on the guest path for the user, and the separated token if using one; monitoring uses PVEAuditor. [First-version scope and local macOS release](docs/first-version.md) records installation and field acceptance still to verify.

Product and UI references: [ProxUI demo](https://demo.proxui.app/) and [ProxUI repository](https://github.com/greenlogles/ProxUI). Project knowledge lives in `/Users/prady/Vault/Projects/proxmie/`; start with its `Project Map.md`.

[Backup lifecycle and health alerts](docs/phase-eight.md) adds bounded foreground task observation, a Backups inbox filter and opt-in health/backup-age policies. Task success is verified separately from coverage and restorability.

The [next roadmap](docs/roadmap-next.md) plans richer notifications, backup lifecycle alerts, real Android connections, opt-in background monitoring, widgets and journal/kernel diagnostics. Phases 7–8 are complete; [Phase 9 Android connections](docs/phase-nine.md) is in progress using a wireless physical device; Phases 10–14 remain pending; release packages are built only on explicit request.

On Android or macOS, start with your server's HTTPS address, then choose a dedicated API token (recommended) or username/password with a realm dropdown on the same setup screen, with an optional local backup. Saved connections restore from secure storage. Password accounts with configured 2FA receive an in-app prompt for available authenticator codes, recovery keys or Yubico OTP. WebAuthn/U2F remains unsupported. Both methods share the same app screens and server-permission checks; see [Authentication](docs/authentication.md).

Demo/sample mode has been removed from the product. Synthetic data remains only in tests and developer preview tools. Real connections are enabled on Android and macOS; Android field validation is in progress. Other platforms show availability guidance. The older authentication screens and DummyJSON API remain unused scaffolding.

See [Connection setup](docs/phase-two.md) to connect your server, and the [archived Phase 1 review guide](docs/phase-one.md) for the original prototype. One real server, authenticated version/permission reads, secure storage and certificate-scoped local fallback are validated on the user's macOS app with Proxmox VE 9.2.3. Restart restoration is user-confirmed; disconnect/removal and controlled recovery checks passed in the existing app using isolated saved-state copies. Physical VPN/LAN outages and broader compatibility remain unverified. [Live-resource implementation and validation](docs/phase-three.md) covers Phase 3; the audited token now returns 1 node, 1 VM and 16 containers with metrics. [Storage and backup visibility](docs/storage-and-backups.md) adds capacity and recent task results; PVEAuditor may hide individual backup files.

---

## Existing foundation

- **Riverpod** state management with code generation (`riverpod_annotation`)
- **GoRouter** for declarative, type-safe navigation
- **Material 3** rose, brick, and blush theming with Light/Dark/System modes and high contrast support
- **Dio** HTTP client; starter logging disabled, with an unused token-refresh skeleton
- **Firebase** Core + Crashlytics integration retained for later setup, disabled by default
- **Secure Storage** for persisting tokens and preferences
- **Edge-to-Edge** display support for Android 15+
- **Internationalization** via `slang` (strongly-typed, no build_runner needed)
- **Structured Logging** via `talker_flutter`, with optional Crashlytics after Firebase setup
- **Environment Variables** via `flutter_dotenv`
- **Splash Screen & App Icon** automation via `flutter_native_splash` & `flutter_launcher_icons`
- **Utility Extensions** for Snackbars, Dialogs, Pickers, Clipboard, Validation, Masking, Debouncing, etc.

---

## Project Structure

```
lib/
├── main.dart                          # App entry point
├── app.dart                           # MaterialApp.router with theming
├── firebase_initializer.dart          # Firebase setup
├── core/
│   ├── error/
│   │   └── app_exception.dart         # Custom exception classes
│   ├── navigation/
│   │   └── app_router.dart            # GoRouter + route constants
│   ├── network/
│   │   ├── api_client.dart            # API client abstraction
│   │   ├── api_result.dart            # Result wrapper
│   │   └── dio_provider.dart          # Dio setup, logger, auth interceptor
│   ├── state/
│   │   └── base_state.dart            # Sealed AsyncState<T> pattern
│   ├── theme/
│   │   ├── theme.dart                 # Brand palette and shared Material 3 components
│   │   └── theme_provider.dart        # ThemeMode notifier + persistence
│   └── utils/
│       ├── app_utils.dart             # Extensions & utilities
│       └── logger.dart                # AppLogger (Talker + Crashlytics)
├── features/
│   ├── companion/                     # Companion UI and saved-server context
│   │   ├── data/                      # Deterministic resource repository
│   │   ├── domain/                    # Address/profile/resource models
│   │   └── presentation/              # Shell, home, guests, nodes, settings
│   ├── connections/                   # Pinned transport, secure store, connection orchestration and setup
│   ├── inventory/                     # Live read-only models, parsing, refresh orchestration and screens
│   ├── operations/                    # Guest confirmations, secure journal and task tracking
│   ├── notifications/                 # Current attention items and connection-owned operation updates
│   ├── home/                          # Unused starter below
│   │   └── presentation/
│   │       ├── home_page.dart         # Drawer + BottomNav + AppBar
│   │       ├── home_controller.dart
│   │       └── settings_page.dart     # Theme switching UI
│   ├── login/
│   │   ├── data/                      # API + Repository implementation
│   │   ├── domain/                    # Repository interface + models
│   │   └── presentation/
│   │       ├── login_page.dart
│   │       ├── login_controller.dart
│   │       ├── forgot_password_page.dart
│   │       └── otp_login_page.dart
│   └── sign_up/
│       ├── data/
│       ├── domain/
│       └── presentation/
├── i18n/
│   ├── en.i18n.yaml                   # English strings
│   ├── strings.g.dart                 # Generated translations
│   └── strings_en.g.dart
├── shared/
│   └── providers.dart                 # Shared Riverpod providers
└── storage/
    └── secure_storage.dart            # SecureStorage wrapper
```

---

## Getting Started

### Prerequisites

- Flutter 3.47 or later (Dart SDK constraint: `^3.10.8`)
- Android builds: JDK 25, Gradle 9.3.1, AGP 9.1.0, and Kotlin 2.4.0
- Optional Firebase setup: Firebase CLI and FlutterFire CLI

### Setup

```bash
# 1. Clone the repo
git clone https://github.com/PradyX/proxmie.git
cd proxmie

# 2. Install dependencies
flutter pub get

# 3. Create your .env file (copy from example)
cp .env.example .env

# 4. Run the app (Firebase is disabled by default)
flutter run
```

The existing generated Riverpod/Freezed files are committed. The starter's older
generator/analyzer dependencies currently fail with Dart 3.13; preserve those
outputs until the generator toolchain is migrated. Translation generation works
with `dart run slang`.

### Firebase setup later

The copied starter registrations have been removed from the active app. Firebase
packages remain installed, and `lib/firebase_options.dart` is an unconfigured
placeholder. Configure your own Firebase apps with Android/iOS/macOS identifier
`com.prady.proxmie`; do not reuse the starter's app IDs.

Run `flutterfire configure` for the platforms you intend to enable. This replaces
the placeholder options and creates matching native configuration files. Verify
that Apple config files are included in the corresponding Xcode resource targets.
Android applies the Google services plugin when `android/app/google-services.json`
exists.

After configuration, explicitly enable Firebase:

```bash
flutter run --dart-define=ENABLE_FIREBASE=true
```

Use the same define for a Firebase-enabled build. Crashlytics reports only after
successful Firebase initialization on Android, iOS, or macOS.

---

## Guides

### 🎨 Brand theme

The supplied SVG and rose-background reference define the base palette:

- Brick red `#BB3A29` for primary light-mode actions.
- Dusty rose `#CC768F` for brand surfaces and launcher backgrounds.
- Blush pink `#DBB4C8` for secondary containers and dark-mode accents.

`ProxmieColors` and `MaterialTheme` in `lib/core/theme/theme.dart` own the palette,
readable light/dark surfaces, typography, and shared component styles. Controls use
14px corners, panels use 24px corners, and primary buttons have a 52px minimum
height. Material tonal palettes provide medium/high contrast variants; the app
automatically uses high contrast themes when the operating system requests them.

Use `ProxmieLogo` from `lib/shared/widgets/proxmie_logo.dart` for the full SVG
wordmark or its compact P-and-dot variant. The corrected artwork says **Proxmie**;
the missing **m** uses the original Brandmark-Earth-Form typeface. The original
supplied SVG is kept as an unused archive.

**Theme switching** (System / Light / Dark) is available in **Settings**.

---

### 🌐 Internationalization (i18n)

This app uses [slang](https://pub.dev/packages/slang) for strongly-typed translations.

**Adding a new language (e.g., Hindi):**

1. Create `lib/i18n/hi.i18n.yaml`:
```yaml
login:
  welcome: "वापसी पर स्वागत है"
  subtitle: "जारी रखने के लिए साइन इन करें"
  signIn: "साइन इन"
  # ... add all keys from en.i18n.yaml
```

2. Regenerate:
```bash
dart run slang
```

3. Use in code:
```dart
import 'package:proxmie/i18n/strings.g.dart';

Text(t.login.welcome)  // Strongly typed!
```

---

### 🖼️ App Icon & Splash Screen

Vectors and native PNG exports live in `assets/branding/`. Launcher icons are
configured for Android, iOS, macOS, Windows, and web. Android/iOS/web splash
screens follow system light/dark appearance. Android 12 uses the compact mark to
fit its circular splash mask; other splash screens use the corrected Proxmie wordmark.

After editing the vector sources, regenerate the exports and native resources:

```bash
dart run tool/generate_branding.dart
```

Use this wrapper to preserve Xcode settings and browser zoom after the generators
run. See `assets/branding/README.md` for source provenance and export details.

---

### 🔐 Environment Variables

Environment variables are managed via `flutter_dotenv`.

- `.env` — Your local environment (git-ignored)
- `.env.example` — Committed template for team members

**Available variables:**
| Variable | Description | Default |
|---|---|---|
| `API_BASE_URL` | Backend API base URL | `https://dummyjson.com/auth` |

**Accessing in code:**
```dart
import 'package:flutter_dotenv/flutter_dotenv.dart';

final baseUrl = dotenv.env['API_BASE_URL'];
```

---

### 🌐 Network Layer (Dio)

The unused starter Dio client (`lib/core/network/dio_provider.dart`) contains:

- **Pretty Dio Logger** — verbose request/response logging; redact before real infrastructure use
- **Auth Interceptor Skeleton** — `TODO` placeholders for:
  - Injecting Bearer tokens from Secure Storage
  - Handling 401 responses with token refresh logic

---

### 📊 Logging & Crash Reporting

`lib/core/utils/logger.dart` provides `AppLogger`:

```dart
AppLogger.info('User logged in');
AppLogger.debug('Fetching data...');
AppLogger.warning('Rate limit approaching');
AppLogger.error('API failed', exception, stackTrace);
AppLogger.fatal('Critical failure', error, stackTrace);
```

| Mode | Behavior |
|---|---|
| **Debug** | Beautiful console logs via Talker |
| **Release** | Crashlytics only when Firebase is configured and enabled on a supported platform |

Uncaught Flutter and async errors are automatically captured via `AppLogger.initCrashlytics()` in `main.dart`.

---

### 🛠️ Utility Extensions (`app_utils.dart`)

All utilities are in `lib/core/utils/app_utils.dart`:

| Category | Usage |
|---|---|
| **Snackbars** | `context.showShortSnackBar('Saved!')` |
| **Alert Dialogs** | `context.showAlertDialog(message: '...', onPositiveClick: () {})` |
| **API Dialogs** | `context.showApiAlertDialog(isError: true, ...)` |
| **Date Picker** | `DateTime? d = await context.openDateChooser()` |
| **Time Picker** | `TimeOfDay? t = await context.openTimePicker()` |
| **Clipboard** | `await context.copyToClipboard('text')` |
| **Keyboard** | `context.hideKeyboard()` |
| **String Validation** | `if (value.isValid) { ... }` |
| **Mobile Validation** | `if (phone.isValidMobile) { ... }` |
| **String Masking** | `'password'.mask()` → `pass****` |
| **Color Hex** | `'#FF0000'.toColor()` / `Colors.red.toHexString()` |
| **Date Formatting** | `DateUtilsExt.formatDateTime(...)` |
| **Debouncer** | `Debouncer(milliseconds: 500).run(() => ...)` |
| **Screen Size** | `context.screenWidth` / `context.screenHeight` |
| **Theme Check** | `context.isDarkMode` |

**Constants** (e.g., mobile number length) are centralized in `AppConstants` for easy modification across the entire app.

---

### 🏗️ Code Generation

This project uses code generation for Riverpod providers and Freezed models.

The current generator versions fail with Dart 3.13. Keep the committed generated
outputs until a separate generator migration is completed; the commands below are
for use with a compatible generator/SDK toolchain.

**Run after modifying annotated files:**
```bash
dart run build_runner build --delete-conflicting-outputs
```

**Watch mode (auto-regenerate on save):**
```bash
dart run build_runner watch --delete-conflicting-outputs
```

---

### Companion routes

| Route | Experience |
|---|---|
| `/` | Welcome and guided server setup |
| `/home` | Contextual companion home |
| `/home/notifications` | Current connection/resource warnings and saved Proxmie power-action updates |
| `/home/storage`, `/home/storage/:node/:storage` | Storage capacity, recent backup activity and visible backup files |
| `/nodes`, `/nodes/:id` | Node inventory and details |
| `/guests`, `/guests/:id` | VMs & LXCs: search/filter inventory and VM/LXC details |
| `/connections` | Securely saved server, connection checks and removal |
| `/connections/new`, `/connections/edit/:id` | Add/edit primary and optional local addresses |
| `/settings` | Appearance and about Proxmie |

Legacy `/login`, `/login-otp`, `/forgot-password`, and `/signup` links redirect to welcome. A hosted app account is not required.

---

## Dependencies

### Runtime
| Package | Purpose |
|---|---|
| `flutter_riverpod` | State management |
| `riverpod_annotation` | Provider code generation |
| `dio` | HTTP client |
| `go_router` | Declarative routing |
| `flutter_secure_storage` | Encrypted key-value storage |
| `flutter_svg` | Vector logo rendering |
| `freezed_annotation` | Immutable data classes |
| `json_annotation` | JSON serialization |
| `firebase_core` | Firebase SDK |
| `firebase_crashlytics` | Crash reporting |
| `intl` | Date/Number formatting |
| `flutter_dotenv` | Environment variables |
| `pretty_dio_logger` | Network request logging |
| `slang` / `slang_flutter` | i18n translations |
| `talker_flutter` | Structured logging |

### Dev
| Package | Purpose |
|---|---|
| `build_runner` | Code generation runner |
| `riverpod_generator` | Riverpod provider generation |
| `freezed` | Immutable class generation |
| `json_serializable` | JSON code generation |
| `flutter_launcher_icons` | App icon automation |
| `flutter_native_splash` | Splash screen automation |

---

## License

This project is open source. Feel free to use it as a template for your own projects.
