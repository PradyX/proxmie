import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/core/theme/appearance_preferences.dart';
import 'package:proxmie/core/theme/home_design.dart';
import 'package:proxmie/core/theme/theme.dart';

void main() {
  test('both styles follow the selected brightness', () {
    for (final style in HomeStyle.values) {
      for (final brightness in Brightness.values) {
        final scheme = MaterialTheme(
          const TextTheme(),
          homeStyle: style,
        ).scheme(brightness);
        expect(scheme.brightness, brightness, reason: style.name);
        expect(
          HomeDesign.resolve(scheme, style).isDark,
          brightness == Brightness.dark,
        );
      }
    }
  });

  test('Rack uses graphite in dark and cool paper in light', () {
    final dark = MaterialTheme(
      const TextTheme(),
      homeStyle: HomeStyle.rack,
    ).scheme(Brightness.dark);
    expect(dark.surface, const Color(0xFF0C0E10));
    expect(dark.onSurface, const Color(0xFFE9EDF1));

    final light = MaterialTheme(
      const TextTheme(),
      homeStyle: HomeStyle.rack,
    ).scheme(Brightness.light);
    expect(light.surface, const Color(0xFFF2F3F5));
    expect(light.onSurface, const Color(0xFF16191C));
  });

  test('Bento keeps its blush paper and deep ink for the brand accent', () {
    final light = MaterialTheme(
      const TextTheme(),
      homeStyle: HomeStyle.bento,
    ).scheme(Brightness.light);
    expect(light.surface, const Color(0xFFFFF8F7));
    expect(light.surfaceContainerLowest, Colors.white);

    final dark = MaterialTheme(
      const TextTheme(),
      homeStyle: HomeStyle.bento,
    ).scheme(Brightness.dark);
    expect(dark.surface, const Color(0xFF1D1417));
    expect(dark.onSurface, const Color(0xFFF6E6E9));
  });

  test('Bento surfaces follow the selected accent', () {
    final brand = MaterialTheme(
      const TextTheme(),
      homeStyle: HomeStyle.bento,
    ).scheme(Brightness.dark);
    final blue = MaterialTheme(
      const TextTheme(),
      accent: AccentColor.blue,
      homeStyle: HomeStyle.bento,
    ).scheme(Brightness.dark);
    expect(blue.surface, isNot(brand.surface));
    expect(blue.surfaceContainerLow, isNot(brand.surfaceContainerLow));

    final design = HomeDesign.resolve(blue, HomeStyle.bento);
    expect(design.field, blue.surface);
    expect(design.tile, blue.surfaceContainerLow);
    expect(design.chrome, blue.surfaceContainerLow);
  });

  test('the selected accent still owns the main colour in both styles', () {
    for (final style in HomeStyle.values) {
      final scheme = MaterialTheme(
        const TextTheme(),
        accent: AccentColor.blue,
        homeStyle: style,
      ).scheme(Brightness.dark);
      final design = HomeDesign.resolve(scheme, style);
      expect(design.signal, scheme.primary, reason: style.name);
      expect(design.onSignal, scheme.onPrimary);
    }
  });

  test('the two styles have distinct type and geometry', () {
    final scheme = MaterialTheme(const TextTheme()).scheme(Brightness.light);
    final rack = HomeDesign.resolve(scheme, HomeStyle.rack);
    final bento = HomeDesign.resolve(scheme, HomeStyle.bento);
    expect(rack.display.fontFamily, 'Archivo');
    expect(rack.label.fontFamily, 'IBM Plex Mono');
    expect(bento.display.fontFamily, 'Bricolage Grotesque');
    expect(bento.body.fontFamily, 'Hanken Grotesk');
    expect(rack.display.fontSize, lessThan(bento.display.fontSize!));
    expect(rack.tileRadius.topLeft.x, lessThan(bento.tileRadius.topLeft.x));
    expect(rack.field, isNot(bento.field));
  });

  test('rendered themes expose the Home design and the style type', () {
    for (final style in HomeStyle.values) {
      final material = MaterialTheme(
        Typography.material2021().black,
        homeStyle: style,
      );
      final theme = material.light();
      expect(theme.extension<HomeDesign>()?.style, style);
      expect(
        theme.textTheme.displayLarge?.fontFamily,
        style == HomeStyle.rack ? 'Archivo' : 'Bricolage Grotesque',
      );
      expect(
        theme.textTheme.bodyMedium?.fontFamily,
        style == HomeStyle.rack ? 'Archivo' : 'Hanken Grotesk',
      );
    }
  });
}
