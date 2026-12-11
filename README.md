<p align="center">
  <img src="playstore/icon-512.png" width="96" alt="Proxmie">
</p>

<h1 align="center">Proxmie</h1>

<p align="center">
  <strong>Proxmox VE, without the browser tab.</strong><br>
  Live lab status, guests, consoles, backups and Community Scripts from your phone.<br>
  No account, no relay, no analytics.
</p>

<p align="center">
  <a href="https://play.google.com/store/apps/details?id=com.prady.proxmie"><img src="playstore/badges/google-play.png" alt="Get it on Google Play" height="52"></a>&nbsp;
  <a href="https://github.com/PradyX/proxmie/releases/download/v1.3.0/Proxmie-1.3.0.apk"><img src="playstore/badges/download-android.svg" alt="Download the APK for Android" height="52"></a>&nbsp;
  <a href="https://github.com/PradyX/proxmie/releases/download/v1.3.0/Proxmie-1.3.0.dmg"><img src="playstore/badges/download-macos.svg" alt="Download the DMG for macOS" height="52"></a>&nbsp;
  <a href="https://github.com/PradyX/proxmie/releases/download/v1.3.0/Proxmie-1.3.0.deb"><img src="playstore/badges/download-linux.svg" alt="Download the DEB package for Linux" height="52"></a>
</p>

<p align="center">
  <a href="https://proxmie.prady.tech">proxmie.prady.tech</a>
</p>

<p align="center">
  <img src="playstore/screenshots/01-home.png" width="23%" alt="Home with the lab status">
  <img src="playstore/screenshots/02-guests.png" width="23%" alt="VM and LXC list">
  <img src="playstore/screenshots/04-nodes.png" width="23%" alt="Node vitals and storage">
  <img src="playstore/screenshots/05-scripts.png" width="23%" alt="Community Scripts catalogue">
</p>
<p align="center">
  <sub>Home &nbsp;·&nbsp; Guests &nbsp;·&nbsp; Node &nbsp;·&nbsp; Scripts</sub>
</p>

Proxmie is a companion for Proxmox VE. It calls your own server's API directly. There is no Proxmie account and nothing in the middle, and your credentials stay in the platform's secure storage.

## Everything in the app

<table>
  <tr><td>✓ Nodes, guests and load at a glance</td><td>✓ Every reading carries its read time</td></tr>
  <tr><td>✓ Search and filters across all guests</td><td>✓ Start, stop, reboot and shut down</td></tr>
  <tr><td>✓ Snapshots, clone and rollback</td><td>✓ Configuration edits you review first</td></tr>
  <tr><td>✓ Backups, and the tasks they produced</td><td>✓ VM graphical console, LXC terminal</td></tr>
  <tr><td>✓ Community Scripts, installed from the app</td><td>✓ Storage pools and SMART disk health</td></tr>
  <tr><td>✓ Notification history and quiet hours</td><td>✓ Three launcher widgets</td></tr>
  <tr><td>✓ Light, dark and 32 accents</td><td>✓ Phone and tablet, text to 200%</td></tr>
</table>

**Home.** Nodes online, guests running, CPU load, memory and the services you open every day. A "needs you" band says whether anything is wrong before it offers anything to do. Every figure prints the time it was read, so last-known data never passes for live.

**Guests.** One list for every VM and LXC, with search, type and state filters. A row expands in place to its CPU, memory, root disk, uptime and network counters, and to the power actions for that guest.

**Guarded changes.** Start, stop, reboot, snapshot, clone, restore, backup and configuration edits name the target first and check your role. Proxmie follows the task to the result it reached and keeps the receipt in History, including the tasks that ended uncertain. A change that a running guest takes at its next start is stated as such.

**Consoles.** A graphical console for a VM and a terminal for a container, with the keys a touch screen needs. The session is short-lived and the task list shows what it produced.

**Community Scripts.** Browse hundreds of install scripts, read what each one needs, and install it as a new LXC or VM while the terminal runs inside the app.

**Storage and disks.** Pools and their usage, per-disk health through SMART, and backup schedules you can read and edit.

**Alerts.** A history timeline, per-category preferences and quiet hours. Run the optional observer on your own host to watch backups while the app is closed; events go to your own ntfy or Gotify, never through a Proxmie service.

**Widgets.** Three for the Android launcher: lab status, favorite guests and the last backup. Read-only, resizable, refreshed when you ask.

**Appearance.** System, light or dark, 32 accents, solid or frosted surfaces, and text that stays readable at 200%.

## How it connects

The phone calls your Proxmox VE API itself. You approve the server's certificate fingerprint once, and Proxmie checks it on every connection. Sign in with a password and two-factor authentication, or with an API token, over your LAN, a VPN or Tailscale.

## Install

| Platform | How | Notes |
|---|---|---|
| Android | Google Play, or the APK from [Releases](https://github.com/PradyX/proxmie/releases) | Android 7 (API 24) and newer. The AAB is for Play Console only |
| macOS | DMG from [Releases](https://github.com/PradyX/proxmie/releases) | Apple silicon. Not notarised, so right-click then Open the first time |
| iOS | Xcode archive from [Releases](https://github.com/PradyX/proxmie/releases), or build from source | Unsigned; sign with your team in Xcode to run it. No App Store build yet |
| Linux | DEB from [Releases](https://github.com/PradyX/proxmie/releases) | Debian and Ubuntu on x86_64. Installs to `/opt` with a menu entry; no Java needed on the target |
| Windows | Build from source | No MSI is published; it needs a Windows host to package |

Every release carries the APK, the AAB, the macOS DMG, the Linux DEB and the iOS archive together, with `SHA256SUMS.txt` beside them.

## Build from source

Android builds need a JDK 21 and the Android SDK:

```sh
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"

sh gradlew :androidApp:assembleDebug                  # debug APK
sh gradlew :androidApp:bundleRelease                  # signed AAB, needs androidApp/key.properties
```

The shared module holds all the UI and logic: Compose Multiplatform, Koin, Ktor and SQLDelight, one codebase for Android, desktop and iOS.

```sh
sh gradlew :shared:jvmTest                            # common tests
sh gradlew :desktopApp:run                            # desktop window, dev
sh gradlew :desktopApp:createDistributable            # runnable image, current OS
sh gradlew :desktopApp:packageDistributionForCurrentOS # installer: Dmg, Msi or Deb
sh gradlew :desktopApp:packageDeb                     # Linux .deb, needs fakeroot
sh gradlew :shared:linkDebugFrameworkIosSimulatorArm64 # iOS framework
```

Desktop packaging runs on its own host: Windows needs WiX 3.x and Linux needs fakeroot. For the iOS app, open `iosApp/iosApp.xcodeproj` in Xcode, set your team, and Run. `CODE_SIGNING_ALLOWED=NO` works for a local simulator build.

## Where your data lives

Connections, cached reads, receipts and appearance settings stay on the device. Desktop keeps them in `~/.proxmie/`; Android and iOS keep them inside the app's private storage. Credentials go to the platform's secure storage: Keychain, Keystore or the OS keyring. Nothing is uploaded, and no reply is generated anywhere but your own server.

## Privacy

- The app talks only to the Proxmox VE server you add.
- No account, no analytics, no advertising, no telemetry. Play's Data safety entry reports no data collected.
- There is no Proxmie backend to send anything to.

## Documentation

- [Architecture](ARCHITECTURE.md) — feature layers and the offline cache recipe.
- [AGENTS.md](AGENTS.md) — build, branch and device notes.
- [Privacy policy](https://prady.website/privacy/proxmie/)
- [Proxmie website](https://proxmie.prady.tech)

## Credits and licence

- [Compose Multiplatform](https://www.jetbrains.com/compose-multiplatform/) — UI framework.
- [Ktor](https://ktor.io) — HTTP client.
- [SQLDelight](https://sqldelight.github.io/sqldelight/) — local store.
- Lucide icons — ISC licence, see [`LICENSES/lucide-isc.txt`](LICENSES/lucide-isc.txt).

Released under the **GNU GPL v3**. See [LICENSE](LICENSE).

Proxmie is an independent client. Proxmox VE is a trademark of Proxmox Server Solutions GmbH, and this app is not affiliated with or endorsed by it.
