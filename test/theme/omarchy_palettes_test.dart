import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/core/theme/appearance_preferences.dart';
import 'package:proxmie/core/theme/omarchy_palettes.dart';
import 'package:proxmie/core/theme/theme.dart';

double contrast(Color a, Color b) {
  final x = a.computeLuminance(), y = b.computeLuminance();
  return x > y ? (x + .05) / (y + .05) : (y + .05) / (x + .05);
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('pinned catalog contains the entire 23-palette stock inventory', () {
    const slugs = [
      'catppuccin',
      'catppuccin-latte',
      'ethereal',
      'everforest',
      'flexoki-light',
      'gruvbox',
      'hackerman',
      'kanagawa',
      'last-horizon',
      'lumon',
      'lupine',
      'matte-black',
      'miasma',
      'nord',
      'osaka-jade',
      'retro-82',
      'ristretto',
      'rose-pine',
      'solitude',
      'starship',
      'tokyo-night',
      'vantablack',
      'white',
    ];
    expect(OmarchyPalettes.all.map((p) => p.slug), slugs);
    expect(
      OmarchyPalettes.revision,
      'c582e1d7f89887ec0be65f34081565a43e211d6a',
    );
    final choices = AccentColor.values.where((a) => a.palette != null);
    expect(choices.map((a) => a.palette), OmarchyPalettes.all);
    expect(AccentColor.values.length, 32);
    for (final palette in OmarchyPalettes.all) {
      expect(palette.sourceSha256, matches(RegExp(r'^[a-f0-9]{64}$')));
      expect(
        palette.sourceUrl,
        contains(
          '/${OmarchyPalettes.revision}/themes/${palette.slug}/colors.toml',
        ),
      );
      expect(
        palette.colors.keys,
        containsAll(['accent', 'background', 'foreground', 'blue', 'magenta']),
      );
      expect(palette.colors.keys.any((k) => k.startsWith('hyprland')), isFalse);
      expect(
        () => palette.colors['accent'] = Colors.red,
        throwsUnsupportedError,
      );
    }
    expect(OmarchyPalettes.tokyoNight.accent, const Color(0xff7aa2f7));
    expect(
      OmarchyPalettes.catppuccin.colors['background'],
      const Color(0xff1e1e2e),
    );
    expect(OmarchyPalettes.rosePine.originalBrightness, Brightness.light);
  });

  test(
    'every stable choice round trips without losing independent preferences',
    () {
      final ids = <String>{};
      for (final accent in AccentColor.values) {
        final preferences = AppearancePreferences(
          accent: accent,
          surfaceStyle: SurfaceStyle.frosted,
          contrast: 1.35,
          glassOpacity: .91,
        );
        final restored = AppearancePreferences.fromJson(
          jsonDecode(jsonEncode(preferences.toJson())),
        );
        expect(restored.toJson(), preferences.toJson());
        expect(restored.accent, accent);
        ids.add(accent.storageId);
        if (accent.palette == null) {
          expect(accent.storageId, accent.name);
        } else {
          expect(accent.storageId, 'omarchy.${accent.palette!.slug}');
        }
      }
      expect(ids.length, AccentColor.values.length);
      final unknown = AppearancePreferences.fromJson({
        'accent': 'omarchy.removed',
        'surfaceStyle': 'frosted',
        'contrast': 1.5,
        'glassOpacity': .92,
      });
      expect(unknown.accent, AccentColor.proxmie);
      expect(unknown.surfaceStyle, SurfaceStyle.frosted);
      expect(unknown.contrast, 1.5);
      expect(unknown.glassOpacity, .92);
    },
  );

  test(
    'every palette adapts readable roles to either mode and contrast floor',
    () {
      for (final accent in AccentColor.values.where((a) => a.palette != null)) {
        for (final brightness in Brightness.values) {
          for (final level in [0.0, .35, 1.0]) {
            final theme = MaterialTheme(const TextTheme(), accent: accent);
            final scheme = theme.scheme(brightness, contrastLevel: level);
            expect(scheme.brightness, brightness);
            for (final (fg, bg) in [
              (scheme.onPrimary, scheme.primary),
              (scheme.onPrimaryContainer, scheme.primaryContainer),
              (scheme.onSecondary, scheme.secondary),
              (scheme.onSecondaryContainer, scheme.secondaryContainer),
              (scheme.onTertiary, scheme.tertiary),
              (scheme.onTertiaryContainer, scheme.tertiaryContainer),
              (scheme.onSurface, scheme.surface),
              (scheme.onSurfaceVariant, scheme.surfaceContainerHighest),
              (scheme.onError, scheme.error),
            ]) {
              expect(
                contrast(fg, bg),
                greaterThanOrEqualTo(4.5),
                reason: '${accent.storageId} $brightness $level',
              );
            }
            if (level == 1) {
              expect(
                contrast(scheme.onSurface, scheme.surface),
                greaterThanOrEqualTo(7),
              );
              expect(
                scheme,
                MaterialTheme(
                  const TextTheme(),
                  accent: accent,
                  contrast: 2,
                ).scheme(brightness),
              );
            }
            final baseline = MaterialTheme(
              const TextTheme(),
              accent: AccentColor.blue,
            ).scheme(brightness, contrastLevel: level);
            expect(scheme.error, baseline.error);
            expect(scheme.connectionOnline, baseline.connectionOnline);
            expect(scheme.resourceStopped, baseline.resourceStopped);
          }
        }
      }
    },
  );

  test(
    'all palettes retain shared geometry and independent surface opacity',
    () {
      for (final accent in AccentColor.values.where((a) => a.palette != null)) {
        for (final brightness in Brightness.values) {
          final baseline = const MaterialTheme(TextTheme());
          final solid = MaterialTheme(const TextTheme(), accent: accent);
          for (final opacity in [.5, .78, 1.0]) {
            final frosted = MaterialTheme(
              const TextTheme(),
              accent: accent,
              surfaceStyle: SurfaceStyle.frosted,
              glassOpacity: opacity,
            );
            final colors = solid.scheme(brightness);
            final rendered = frosted.theme(colors);
            expect(rendered.colorScheme, colors);
            expect(rendered.cardTheme.color!.a, closeTo(opacity, .005));
            expect(
              rendered.cardTheme.shape,
              baseline.theme(colors).cardTheme.shape,
            );
            expect(
              rendered.filledButtonTheme.style?.shape,
              baseline.theme(colors).filledButtonTheme.style?.shape,
            );
            expect(rendered.textTheme, solid.theme(colors).textTheme);
          }
        }
      }
    },
  );

  test(
    'bundled licenses retain the source permission and author notices',
    () async {
      final notices = await rootBundle.loadString(
        'assets/licenses/omarchy.txt',
      );
      expect(notices, contains(OmarchyPalettes.revision));
      expect(notices, contains('Copyright (c) David Heinemeier Hansson'));
      expect(notices, contains('Permission is hereby granted'));
      expect(notices, contains('Copyright (c) 2026 Erik Johansson'));
    },
  );
}
