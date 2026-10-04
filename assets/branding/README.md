# Proxmie branding

The user supplied `proxie.svg` and a rose-background logo reference on 2026-10-01.

- `proxie-original.svg` archives the supplied file unchanged; its missing **m** was corrected at the user's request on 2026-10-02.
- `wordmark.svg` is the production **Proxmie** wordmark. It preserves the original visible outlines/colors, adds the lowercase **m** from the exact **Brandmark-Earth-Form** font identified in the source SVG, and moves the existing **i/e** right to make room. All lettering is outlined; no font is required at runtime.
- `mark.svg` reuses the wordmark's P outline with a blush dot for compact placements and launcher icons.
- Android `ic_notification.xml` is generated from the same P-and-dot outline as a white alpha silhouette, with transparent background and P counter. Android applies the system notification tint.
- `app-icon-macos.png` adds a rounded rose tile and transparent outer margins for the macOS AppIcon catalog; other launcher artwork keeps its existing source.
- PNG exports are generated from these vectors with Flutter's SVG renderer. Native platform icon and splash files are generated from the PNGs.

| Token | sRGB | Source / use |
| --- | --- | --- |
| Brick | `#BB3A29` | SVG lettering; primary light-mode actions |
| Rose | `#CC768F` | Reference background, converted from its embedded display profile to sRGB; brand panels and launcher background |
| Blush | `#DBB4C8` | SVG dots; secondary containers and dark-mode accents |

Readable surface and foreground shades are defined in `lib/core/theme/theme.dart`.
The original logo colors are preserved in both modes.

The missing glyph was extracted from the original editor's public font resource:
`https://chat.brandmark.io/fonts/fonts/Brandmark-Earth-Form.otf`.
The font file is not bundled or committed. The corrected canvas is
1016.1063 × 206; the PNG export is 932 × 189 to preserve the lettering's proportions.

Regenerate exports, launcher icons, and splash screens from the repository root:

```sh
dart run tool/generate_branding.dart
```

The wrapper preserves Xcode's asset-symbol generation booleans (which the installed icon generator otherwise overwrites) and leaves browser zoom enabled after splash generation. Web icons have extra clearance for circular masks; Android adaptive icons use their own foreground padding. Android 12 uses a compact, circle-safe splash mark; older Android, iOS, and web use the full wordmark.


## Icon correction — 2026-10-04

Replaced the generic Android notification/server glyph with the existing brand
mark. macOS no longer receives the edge-to-edge square source: its own rounded
rose tile is generated from the same vector, with 10% outer margins. Colors,
lettering and mark proportions are preserved. All seven macOS icon sizes are
regenerated through the normal branding wrapper, preserving Xcode settings.

Android notification assets follow the platform small-icon path:
[Android notification icons](https://developer.android.com/develop/ui/views/notifications/build-notification).

Validation: branding regeneration succeeds; clean `flutter analyze` and all 256
Flutter tests pass. Android/macOS debug builds pass. The macOS packaged ICNS has
the rounded rose tile and transparent corners; all seven PNG sizes are checked.
The same debug bundle identity initially retained its old square in the Dock.
The app now loads its bundled ICNS directly before Flutter/plugin startup can
wait on a Keychain dialog. This updates the app's Dock icon without resetting
global Dock/Finder caches or changing signing.

The final running macOS Dock is visually verified beside Docker and Tailscale:
Proxmie now has matching visible tile size and rounded edges. Android's real
local-preview notification shows the P-and-dot icon in the status bar and grouped
notification card. The final macOS debug signature verifies; signing remains
ad-hoc, so Keychain authorization across changed builds is still a separate issue.
No release package, credential/ACL change or global Dock preference change was
made. Screenshots stay outside Git and the vault.
