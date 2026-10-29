import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/core/theme/appearance_preferences.dart';
import 'package:proxmie/core/theme/home_style_theme.dart';
import 'package:proxmie/core/theme/theme.dart';

void main() {
  final base = ThemeData(
    useMaterial3: true,
    colorScheme: MaterialTheme.lightScheme(),
  );

  test(
    'Rack is the graphite instrument panel regardless of the app scheme',
    () {
      final theme = homeStyleTheme(base, HomeStyle.rack);
      expect(theme.brightness, Brightness.dark);
      expect(theme.colorScheme.primary, const Color(0xFFE9A63C));
      expect(theme.colorScheme.surface, const Color(0xFF11151A));
      expect(theme.colorScheme.onSurface, const Color(0xFFE8EDF2));
      expect(theme.scaffoldBackgroundColor, const Color(0xFF11151A));
      expect(theme.colorScheme.secondaryContainer, const Color(0xFFE9A63C));
      expect(theme.colorScheme.onSecondaryContainer, const Color(0xFF17130A));
      // Text styles must not keep the light scheme's on-surface colour.
      expect(theme.textTheme.bodyMedium?.color, const Color(0xFFE8EDF2));
    },
  );

  test('Bento is the warm light brand field', () {
    final theme = homeStyleTheme(base, HomeStyle.bento);
    expect(theme.brightness, Brightness.light);
    expect(theme.colorScheme.primary, ProxmieColors.brick);
    expect(theme.colorScheme.surface, const Color(0xFFFFF8F7));
    expect(theme.scaffoldBackgroundColor, const Color(0xFFFFF8F7));
  });

  test('style themes leave the base geometry alone', () {
    for (final style in HomeStyle.values) {
      final theme = homeStyleTheme(base, style);
      expect(theme.cardTheme.shape, base.cardTheme.shape);
      expect(
        theme.textTheme.bodyMedium?.fontSize,
        base.textTheme.bodyMedium?.fontSize,
      );
      expect(theme.visualDensity, base.visualDensity);
    }
  });
}
