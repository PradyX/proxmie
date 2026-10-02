# Proxmie branding

The user supplied `proxie.svg` and a rose-background logo reference on 2026-10-01.

- `proxie-original.svg` archives the supplied file unchanged; its missing **m** was corrected at the user's request on 2026-10-02.
- `wordmark.svg` is the production **Proxmie** wordmark. It preserves the original visible outlines/colors, adds the lowercase **m** from the exact **Brandmark-Earth-Form** font identified in the source SVG, and moves the existing **i/e** right to make room. All lettering is outlined; no font is required at runtime.
- `mark.svg` reuses the wordmark's P outline with a blush dot for compact placements and launcher icons.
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
