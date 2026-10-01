# Proxmie branding

The user supplied `proxie.svg` and a rose-background logo reference on 2026-10-01.

- `proxie-original.svg` preserves the supplied file unchanged. Its outlined wordmark reads **Proxie**; the application display name remains **Proxmie**.
- `wordmark.svg` retains the visible paths and colors, trims the empty canvas, and removes the invisible font-dependent text layer.
- `mark.svg` reuses the wordmark's P outline with a blush dot for compact placements and launcher icons.
- PNG exports are generated from these vectors with Flutter's SVG renderer. Native platform icon and splash files are generated from the PNGs.

| Token | sRGB | Source / use |
| --- | --- | --- |
| Brick | `#BB3A29` | SVG lettering; primary light-mode actions |
| Rose | `#CC768F` | Reference background, converted from its embedded display profile to sRGB; brand panels and launcher background |
| Blush | `#DBB4C8` | SVG dots; secondary containers and dark-mode accents |

Readable surface and foreground shades are defined in `lib/core/theme/theme.dart`.
The original logo colors are preserved in both modes.

Regenerate exports, launcher icons, and splash screens from the repository root:

```sh
dart run tool/generate_branding.dart
```

The wrapper preserves Xcode's asset-symbol generation booleans (which the installed icon generator otherwise overwrites) and leaves browser zoom enabled after splash generation. Web icons have extra clearance for circular masks; Android adaptive icons use their own foreground padding. Android 12 uses a compact, circle-safe splash mark; older Android, iOS, and web use the full wordmark.
