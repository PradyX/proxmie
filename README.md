# Proxmie

Proxmie is a Flutter companion app for monitoring and managing a Proxmox VE home lab from Android and macOS. It connects directly to your server; there is no required Proxmie account or hosted relay.

> **Project status:** Version `0.2.1+2`. Live Proxmox connections are supported on Android and macOS. Other Flutter targets are scaffolds or previews and do not currently provide the live connection workflow.

## Features

- Connect to Proxmox VE with an API token or username and password, including supported second-factor prompts.
- Save multiple server profiles and an optional local backup address, with explicit certificate verification and connection-scoped trust.
- Browse nodes, VMs, containers, storage capacity, recent backup tasks, and files visible to the connected account.
- Monitor guest and node health, history, notifications, and scheduled foreground checks; customize dashboards, service links, maintenance windows, and guest filters.
- Start and gracefully shut down guests when the account has permission, with confirmation and tracked task results.
- Create supported LXC containers and VMs from ISO, open an in-app LXC terminal or VM graphical console, review guest backups, and edit selected backup-job settings.
- Use Android home-screen widgets for lab status, guest favorites, and backup status.

The app follows server permissions. Console access is interactive, and guest creation and power actions change server state. Review each in-app confirmation before submitting an operation. Proxmie stores connection credentials in platform secure storage and does not send them to a Proxmie service.

## Requirements

- Flutter SDK compatible with the Dart constraint in [`pubspec.yaml`](pubspec.yaml) (Dart `^3.10.8`).
- Android Studio/Android SDK for Android builds; Xcode on macOS for macOS builds.
- A reachable Proxmox VE server and an account/token with the permissions for the views or actions you want to use.

## Set up a development build

1. Install Flutter and the platform toolchains, then check them with `flutter doctor`.
2. Clone this repository and enter its directory.
3. Create the local environment asset and fetch dependencies:

   ```sh
   cp .env.example .env
   flutter pub get
   ```

   `.env.example` contains the starter authentication endpoint. The Proxmox connection flow is configured in the app itself. `.env` is bundled into the app, so do not put passwords, API-token secrets, signing credentials, or other private keys there.

4. Run on a supported target:

   ```sh
   flutter run -d macos
   flutter run -d <android-device-id>
   ```

   Find available device IDs with `flutter devices`. Android requires Internet access in the app manifest. First-party live Proxmox connections are currently enabled only on Android and macOS.

   On macOS, [`tool/run.sh`](tool/run.sh) wraps `flutter run`: it defaults to the desktop build, checks Flutter, `.env` and Xcode first, and passes other `flutter run` arguments through. Run `./tool/run.sh --check` to test the toolchain without launching the app.

To build locally without publishing, use Flutter's normal release commands, for example `flutter build apk --release` or `flutter build macos --release`. Android release signing requires the existing private release keystore configuration in ignored `android/key.properties`; without it, Android release output is not signed with the app's release key.

## GitHub releases

On a configured macOS build host, run:

```sh
./tool/release.sh
```

The script selects the next stable patch version and build number, checks the app with `flutter analyze` and `flutter test`, and builds:

- A signed Android APK for direct installation.
- A signed Android App Bundle (AAB) for a later Google Play upload.
- A macOS ZIP using the project's current ad-hoc signing setup.

It verifies Android signatures, adds SHA-256 checksums, commits the version change, pushes the current branch and version tag, then uploads the assets to a GitHub release. It requires a clean working tree, macOS with Xcode and the Android SDK, `jarsigner`, GitHub CLI (`gh`) authenticated with repository push/release access, and the existing Android release signing key. The macOS ZIP is not notarized. The AAB is not submitted to Google Play automatically.

Useful options:

```sh
./tool/release.sh --dry-run
./tool/release.sh --bump minor
./tool/release.sh --bump major
./tool/release.sh --version 1.0.0
./tool/release.sh --resume v1.0.0
```

If publishing is interrupted after a successful build, `--resume` retries with the retained assets in `build/releases/<tag>/`. See [`tool/release.py`](tool/release.py) for the implementation and argument details. The script publishes the branch's existing commits as well as the release version commit, so review and commit the intended app changes before running it.

## Development checks

```sh
flutter analyze
flutter test
```

Release-script tests:

```sh
python3 -m unittest discover -s test/tool -p '*_test.py'
```

## Platform support

| Platform | App builds | Live Proxmox connection |
| --- | --- | --- |
| Android | Yes | Yes |
| macOS | Yes | Yes |
| iOS | Scaffold/preview | Not enabled |
| Linux | Scaffold/preview | Not enabled |
| Windows | Scaffold/preview | Not enabled |
| Web | Preview | Not enabled |

Building a Flutter target does not by itself mean its secure storage, TLS handling, background work, or connection features have been validated there.

## License

No repository license file is currently provided. Contact the project owner before redistributing this project or its assets.
