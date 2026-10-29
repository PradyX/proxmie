import 'package:flutter/material.dart';

import 'appearance_preferences.dart';

/// Home's two worlds. A style owns its neutral treatment — Bento's warm
/// blush/ink field, Rack's graphite/steel panel — while brightness and the
/// accent's primary/secondary roles keep following Settings. Switching
/// light/dark or accent therefore changes Home too, and both styles are still
/// visually distinct from each other and from the rest of the app.
ThemeData homeStyleTheme(ThemeData base, HomeStyle style) => switch (style) {
  HomeStyle.bento => _withScheme(base, _bento(base.colorScheme)),
  HomeStyle.rack => _withScheme(base, _rack(base.colorScheme)),
};

/// Warm brand field: blush in light, deep ink in dark. Accent roles are kept.
ColorScheme _bento(ColorScheme base) {
  final dark = base.brightness == Brightness.dark;
  return base.copyWith(
    surface: dark ? const Color(0xFF1B1216) : const Color(0xFFFFF8F7),
    onSurface: dark ? const Color(0xFFF6E6E9) : const Color(0xFF302326),
    onSurfaceVariant: dark ? const Color(0xFFD5BCC5) : const Color(0xFF6D555D),
    surfaceDim: dark ? const Color(0xFF140D10) : const Color(0xFFE9D9DE),
    surfaceBright: dark ? const Color(0xFF49373F) : const Color(0xFFFFF8F7),
    surfaceContainerLowest: dark ? const Color(0xFF160F12) : Colors.white,
    surfaceContainerLow: dark
        ? const Color(0xFF241B1F)
        : const Color(0xFFFFF0F2),
    surfaceContainer: dark ? const Color(0xFF2B2024) : const Color(0xFFF8ECEF),
    surfaceContainerHigh: dark
        ? const Color(0xFF35282E)
        : const Color(0xFFF2E2E7),
    surfaceContainerHighest: dark
        ? const Color(0xFF423238)
        : const Color(0xFFEDDAE1),
    outline: dark ? const Color(0xFFA58A95) : const Color(0xFF8D727B),
    outlineVariant: dark ? const Color(0xFF614B55) : const Color(0xFFE3CDD5),
    inverseSurface: dark ? const Color(0xFFF6E6E9) : const Color(0xFF35282E),
    onInverseSurface: dark ? const Color(0xFF302326) : const Color(0xFFF6E6E9),
  );
}

/// Instrument panel: graphite in dark, cool paper in light. Accent roles are
/// kept, so the signal colour is whatever accent Settings selected.
ColorScheme _rack(ColorScheme base) {
  final dark = base.brightness == Brightness.dark;
  return base.copyWith(
    surface: dark ? const Color(0xFF11151A) : const Color(0xFFF3F4F6),
    onSurface: dark ? const Color(0xFFE8EDF2) : const Color(0xFF1B1F24),
    onSurfaceVariant: dark ? const Color(0xFF9AA4AE) : const Color(0xFF57616B),
    surfaceDim: dark ? const Color(0xFF0B0D10) : const Color(0xFFE4E7EB),
    surfaceBright: dark ? const Color(0xFF2F3841) : const Color(0xFFFFFFFF),
    surfaceContainerLowest: dark
        ? const Color(0xFF0C1014)
        : const Color(0xFFFFFFFF),
    surfaceContainerLow: dark
        ? const Color(0xFF151A20)
        : const Color(0xFFEAEDF1),
    surfaceContainer: dark ? const Color(0xFF1A2028) : const Color(0xFFEFF1F4),
    surfaceContainerHigh: dark
        ? const Color(0xFF20272F)
        : const Color(0xFFE6E9ED),
    surfaceContainerHighest: dark
        ? const Color(0xFF28313A)
        : const Color(0xFFDDE1E6),
    outline: dark ? const Color(0xFF5A6672) : const Color(0xFF6F7A85),
    outlineVariant: dark ? const Color(0xFF2F3841) : const Color(0xFFCDD3DA),
    inverseSurface: dark ? const Color(0xFFE8EDF2) : const Color(0xFF2A2E34),
    onInverseSurface: dark ? const Color(0xFF17130A) : const Color(0xFFF3F4F6),
  );
}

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
