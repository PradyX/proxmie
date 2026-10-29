import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/core/theme/appearance_preferences.dart';
import 'package:proxmie/core/theme/home_style_theme.dart';
import 'package:proxmie/core/theme/theme.dart';

void main() {
  ThemeData base(Brightness brightness) =>
      ThemeData(colorScheme: MaterialTheme(TextTheme()).scheme(brightness));

  test('both styles follow the selected brightness', () {
    for (final style in HomeStyle.values) {
      expect(
        homeStyleTheme(base(Brightness.light), style).brightness,
        Brightness.light,
        reason: style.name,
      );
      expect(
        homeStyleTheme(base(Brightness.dark), style).brightness,
        Brightness.dark,
        reason: style.name,
      );
    }
  });

  test(
    'Rack has graphite neutrals in dark and a cool paper field in light',
    () {
      final dark = homeStyleTheme(base(Brightness.dark), HomeStyle.rack);
      expect(dark.colorScheme.surface, const Color(0xFF11151A));
      expect(dark.colorScheme.onSurface, const Color(0xFFE8EDF2));
      expect(dark.scaffoldBackgroundColor, const Color(0xFF11151A));

      final light = homeStyleTheme(base(Brightness.light), HomeStyle.rack);
      expect(light.colorScheme.surface, const Color(0xFFF3F4F6));
      expect(light.colorScheme.onSurface, const Color(0xFF1B1F24));
      expect(light.scaffoldBackgroundColor, const Color(0xFFF3F4F6));
    },
  );

  test('Bento is blush in light and deep ink in dark', () {
    final light = homeStyleTheme(base(Brightness.light), HomeStyle.bento);
    expect(light.colorScheme.surface, const Color(0xFFFFF8F7));
    expect(light.colorScheme.surfaceContainerLowest, Colors.white);

    final dark = homeStyleTheme(base(Brightness.dark), HomeStyle.bento);
    expect(dark.colorScheme.surface, const Color(0xFF1B1216));
    expect(dark.colorScheme.onSurface, const Color(0xFFF6E6E9));
    expect(dark.colorScheme.surfaceContainerLowest, const Color(0xFF160F12));
  });

  test('the selected accent still owns the main colour', () {
    final scheme = MaterialTheme(
      const TextTheme(),
      accent: AccentColor.blue,
    ).scheme(Brightness.dark);
    final themed = homeStyleTheme(
      ThemeData(colorScheme: scheme),
      HomeStyle.rack,
    );
    expect(themed.colorScheme.primary, scheme.primary);
    expect(themed.colorScheme.secondaryContainer, scheme.secondaryContainer);
  });

  test('style themes leave the base geometry alone', () {
    for (final brightness in Brightness.values) {
      for (final style in HomeStyle.values) {
        final source = base(brightness);
        final theme = homeStyleTheme(source, style);
        expect(theme.cardTheme.shape, source.cardTheme.shape);
        expect(
          theme.textTheme.bodyMedium?.fontSize,
          source.textTheme.bodyMedium?.fontSize,
        );
        expect(theme.visualDensity, source.visualDensity);
      }
    }
  });
}
