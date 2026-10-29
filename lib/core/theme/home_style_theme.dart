import 'package:flutter/material.dart';

import 'appearance_preferences.dart';
import 'theme.dart';

/// Home's two worlds, each with its own palette.
///
/// A style is not a recolour of the app theme: Bento keeps the warm light brand
/// palette, and Rack is a graphite instrument panel with an amber signal. The
/// rest of the app keeps the selected accent and light/dark mode; only Home —
/// including its app bar, rail and bottom navigation while Home is open — uses
/// its style's world.
ThemeData homeStyleTheme(ThemeData base, HomeStyle style) => switch (style) {
  HomeStyle.bento => _withScheme(base, _bentoScheme),
  HomeStyle.rack => _withScheme(base, _rackScheme),
};

/// The comp's warm blush field, white tiles and brick/ink signal.
final ColorScheme _bentoScheme = MaterialTheme.lightScheme();

/// The comp's graphite rack: near-black field, hairline steel, amber signal.
const ColorScheme _rackScheme = ColorScheme(
  brightness: Brightness.dark,
  primary: Color(0xFFE9A63C),
  onPrimary: Color(0xFF17130A),
  primaryContainer: Color(0xFF3A2B10),
  onPrimaryContainer: Color(0xFFFFDCA8),
  secondary: Color(0xFFBFD0E2),
  onSecondary: Color(0xFF101820),
  secondaryContainer: Color(0xFFE9A63C),
  onSecondaryContainer: Color(0xFF17130A),
  tertiary: Color(0xFFCFD8E2),
  onTertiary: Color(0xFF14181D),
  tertiaryContainer: Color(0xFF2F3841),
  onTertiaryContainer: Color(0xFFE8EDF2),
  error: Color(0xFFFF8A80),
  onError: Color(0xFF2B0A08),
  errorContainer: Color(0xFF4A1512),
  onErrorContainer: Color(0xFFFFDAD6),
  surface: Color(0xFF11151A),
  onSurface: Color(0xFFE8EDF2),
  onSurfaceVariant: Color(0xFF9AA4AE),
  surfaceDim: Color(0xFF0B0D10),
  surfaceBright: Color(0xFF2F3841),
  surfaceContainerLowest: Color(0xFF0C1014),
  surfaceContainerLow: Color(0xFF151A20),
  surfaceContainer: Color(0xFF1A2028),
  surfaceContainerHigh: Color(0xFF20272F),
  surfaceContainerHighest: Color(0xFF28313A),
  outline: Color(0xFF5A6672),
  outlineVariant: Color(0xFF2F3841),
  shadow: Color(0xFF000000),
  scrim: Color(0xFF000000),
  inverseSurface: Color(0xFFE8EDF2),
  onInverseSurface: Color(0xFF17130A),
  inversePrimary: Color(0xFF8A5B00),
);

/// Replace a theme's colour roles while keeping its geometry and text scale.
/// Text colours are re-applied because [ThemeData.textTheme] bakes the previous
/// scheme's on-surface colour into each style.
ThemeData _withScheme(ThemeData base, ColorScheme scheme) {
  final text = base.textTheme
      .apply(bodyColor: scheme.onSurface, displayColor: scheme.onSurface)
      .copyWith(
        titleLarge: base.textTheme.titleLarge?.copyWith(
          color: scheme.onSurface,
        ),
        titleMedium: base.textTheme.titleMedium?.copyWith(
          color: scheme.onSurface,
        ),
      );
  return base.copyWith(
    brightness: scheme.brightness,
    colorScheme: scheme,
    scaffoldBackgroundColor: scheme.surface,
    canvasColor: scheme.surface,
    textTheme: text,
    primaryTextTheme: base.primaryTextTheme.apply(
      bodyColor: scheme.onSurface,
      displayColor: scheme.onSurface,
    ),
    iconTheme: base.iconTheme.copyWith(color: scheme.onSurfaceVariant),
    appBarTheme: base.appBarTheme.copyWith(
      backgroundColor: scheme.surface,
      foregroundColor: scheme.onSurface,
      surfaceTintColor: Colors.transparent,
      titleTextStyle: base.appBarTheme.titleTextStyle?.copyWith(
        color: scheme.onSurface,
      ),
      iconTheme: IconThemeData(color: scheme.onSurfaceVariant),
      actionsIconTheme: IconThemeData(color: scheme.onSurfaceVariant),
    ),
    dividerTheme: base.dividerTheme.copyWith(color: scheme.outlineVariant),
    listTileTheme: base.listTileTheme.copyWith(
      iconColor: scheme.onSurfaceVariant,
      textColor: scheme.onSurface,
    ),
    // Leave the bar's icon/label state colours to the scheme so the selected
    // destination keeps its indicator and on-indicator contrast.
    navigationBarTheme: base.navigationBarTheme.copyWith(
      backgroundColor: scheme.surfaceContainerLow,
      indicatorColor: scheme.secondaryContainer,
    ),
    bottomNavigationBarTheme: base.bottomNavigationBarTheme.copyWith(
      backgroundColor: scheme.surfaceContainerLow,
      selectedItemColor: scheme.primary,
      unselectedItemColor: scheme.onSurfaceVariant,
    ),
  );
}
