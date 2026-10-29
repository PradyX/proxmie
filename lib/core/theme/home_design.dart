import 'package:flutter/material.dart';

import 'package:proxmie/shared/widgets/home_style_scope.dart';

import 'appearance_preferences.dart';
import 'appearance_surfaces.dart';

/// The neutral field for each Home style. Brightness and the accent palette
/// still come from Settings; only the neutral ramp belongs to the style.
///
/// Rack is a cool instrument panel: graphite in dark, paper in light.
/// Bento is the warm brand field: deep ink in dark, blush paper in light.
ColorScheme homeStyleScheme(ColorScheme base, HomeStyle style) =>
    switch (style) {
      HomeStyle.rack => _rackNeutrals(base),
      HomeStyle.bento => _bentoNeutrals(base),
    };

ColorScheme _bentoNeutrals(ColorScheme base) {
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

ColorScheme _rackNeutrals(ColorScheme base) {
  final dark = base.brightness == Brightness.dark;
  return base.copyWith(
    surface: dark ? const Color(0xFF0C0E10) : const Color(0xFFF2F3F5),
    onSurface: dark ? const Color(0xFFE9EDF1) : const Color(0xFF16191C),
    onSurfaceVariant: dark ? const Color(0xFF98A2AC) : const Color(0xFF535D66),
    surfaceDim: dark ? const Color(0xFF080A0B) : const Color(0xFFE3E6EA),
    surfaceBright: dark ? const Color(0xFF2A3138) : const Color(0xFFFFFFFF),
    surfaceContainerLowest: dark
        ? const Color(0xFF101316)
        : const Color(0xFFFFFFFF),
    surfaceContainerLow: dark
        ? const Color(0xFF14181C)
        : const Color(0xFFF7F8F9),
    surfaceContainer: dark ? const Color(0xFF191E23) : const Color(0xFFEDEFF2),
    surfaceContainerHigh: dark
        ? const Color(0xFF1F252B)
        : const Color(0xFFE7EAEE),
    surfaceContainerHighest: dark
        ? const Color(0xFF262D34)
        : const Color(0xFFDFE3E8),
    outline: dark ? const Color(0xFF6A747E) : const Color(0xFF616B75),
    outlineVariant: dark ? const Color(0xFF2A3138) : const Color(0xFFCDD2D8),
    inverseSurface: dark ? const Color(0xFFE9EDF1) : const Color(0xFF23282E),
    onInverseSurface: dark ? const Color(0xFF16191C) : const Color(0xFFF2F3F5),
  );
}

/// Home's visual language, resolved once per style and shared by the shell and
/// every Home module. The two styles differ in far more than colour: Rack is
/// an instrument panel (hairlines, mono labels, square geometry), Bento is a
/// warm editorial grid (soft tiles, display type, generous radii).
class HomeDesign extends ThemeExtension<HomeDesign> {
  const HomeDesign({
    required this.style,
    required this.isDark,
    required this.field,
    required this.tile,
    required this.tileMuted,
    required this.inkTile,
    required this.onInkTile,
    required this.hairline,
    required this.ink,
    required this.inkMuted,
    required this.signal,
    required this.onSignal,
    required this.track,
    required this.positive,
    required this.warning,
    required this.negative,
    required this.chrome,
    required this.chromeInk,
    required this.chromeMuted,
    required this.tileRadius,
    required this.panelRadius,
    required this.gap,
    required this.display,
    required this.title,
    required this.body,
    required this.label,
    required this.mono,
    required this.numeral,
    required this.unit,
  });

  final HomeStyle style;
  final bool isDark;

  final Color field, tile, tileMuted, inkTile, onInkTile;
  final Color hairline, ink, inkMuted;
  final Color signal, onSignal, track;
  final Color positive, warning, negative;
  final Color chrome, chromeInk, chromeMuted;

  final BorderRadius tileRadius, panelRadius;
  final double gap;

  final TextStyle display, title, body, label, mono, numeral, unit;

  bool get isRack => style == HomeStyle.rack;

  static HomeDesign of(BuildContext context) {
    final theme = Theme.of(context);
    return theme.extension<HomeDesign>() ??
        HomeDesign.resolve(theme.colorScheme, HomeStyleScope.of(context));
  }

  static HomeDesign resolve(ColorScheme colors, HomeStyle style) {
    final dark = colors.brightness == Brightness.dark;
    final rack = style == HomeStyle.rack;
    final signal = colors.primary;
    final positive = dark ? const Color(0xFF75D8A2) : const Color(0xFF247B4F);
    final negative = dark ? const Color(0xFFFF747A) : const Color(0xFFC62828);
    final warning = dark ? const Color(0xFFFFC24B) : const Color(0xFF8A5200);
    final field = rack
        ? (dark ? const Color(0xFF0C0E10) : const Color(0xFFF2F3F5))
        : (dark ? const Color(0xFF1B1216) : const Color(0xFFFFF8F7));
    final tile = rack
        ? (dark ? const Color(0xFF14181C) : Colors.white)
        : (dark ? const Color(0xFF241B1F) : Colors.white);
    final tileMuted = rack
        ? (dark ? const Color(0xFF101317) : const Color(0xFFF7F8FA))
        : (dark ? const Color(0xFF2B2024) : const Color(0xFFFBF0F2));
    final hairline = rack
        ? (dark ? const Color(0x1AFFFFFF) : const Color(0x14000000))
        : (dark ? const Color(0x1AF6E6E9) : const Color(0x14000000));
    final chrome = rack
        ? (dark ? const Color(0xFF08090A) : const Color(0xFFECEEF1))
        : (dark ? const Color(0xFF22181C) : const Color(0xFFFBF0F2));

    final displayFamily = rack ? 'Archivo' : 'Bricolage Grotesque';
    final bodyFamily = rack ? 'Archivo' : 'Hanken Grotesk';
    const monoFamily = 'IBM Plex Mono';
    final ink = colors.onSurface;
    final inkMuted = colors.onSurfaceVariant;

    return HomeDesign(
      style: style,
      isDark: dark,
      field: field,
      tile: tile,
      tileMuted: tileMuted,
      inkTile: dark ? const Color(0xFF0F0A0C) : const Color(0xFF241A1D),
      onInkTile: const Color(0xFFFBF2F0),
      hairline: hairline,
      ink: ink,
      inkMuted: inkMuted,
      signal: signal,
      onSignal: colors.onPrimary,
      track: dark ? const Color(0x1FFFFFFF) : const Color(0x14000000),
      positive: positive,
      warning: warning,
      negative: negative,
      chrome: chrome,
      chromeInk: dark ? const Color(0xFFF1EBED) : const Color(0xFF2D2226),
      chromeMuted: dark ? const Color(0xFFA99AA0) : const Color(0xFF75646A),
      tileRadius: BorderRadius.circular(rack ? 4 : 18),
      panelRadius: BorderRadius.circular(rack ? 2 : 26),
      gap: rack ? 10 : 16,
      display: TextStyle(
        fontFamily: displayFamily,
        fontSize: rack ? 26 : 42,
        height: rack ? 1.12 : 1.05,
        fontWeight: rack ? FontWeight.w500 : FontWeight.w600,
        letterSpacing: rack ? -0.5 : -1.6,
        color: ink,
      ),
      title: TextStyle(
        fontFamily: rack ? bodyFamily : displayFamily,
        fontSize: rack ? 14 : 18,
        height: 1.25,
        fontWeight: FontWeight.w600,
        letterSpacing: rack ? 0 : -0.3,
        color: ink,
      ),
      body: TextStyle(
        fontFamily: bodyFamily,
        fontSize: rack ? 13 : 13.5,
        height: 1.45,
        fontWeight: FontWeight.w400,
        color: ink,
      ),
      label: TextStyle(
        fontFamily: rack ? monoFamily : bodyFamily,
        fontSize: 10,
        height: 1.2,
        fontWeight: FontWeight.w600,
        letterSpacing: rack ? 1.5 : 1.2,
        color: inkMuted,
      ),
      mono: TextStyle(
        fontFamily: monoFamily,
        fontSize: 11,
        height: 1.35,
        fontWeight: FontWeight.w400,
        color: inkMuted,
        fontFeatures: const [FontFeature.tabularFigures()],
      ),
      numeral: TextStyle(
        fontFamily: rack ? 'Archivo' : displayFamily,
        fontSize: rack ? 28 : 30,
        height: 1,
        fontWeight: FontWeight.w600,
        letterSpacing: rack ? -0.8 : -0.9,
        color: ink,
        fontFeatures: const [FontFeature.tabularFigures()],
      ),
      unit: TextStyle(
        fontFamily: rack ? monoFamily : bodyFamily,
        fontSize: 10.5,
        height: 1.2,
        fontWeight: FontWeight.w500,
        color: inkMuted,
      ),
    );
  }

  /// Tile fill that still honours the solid/frosted surface setting.
  Color tileFill(BuildContext context, [Color? override]) =>
      appearanceSurfaceColor(context, override ?? tile);

  Color get signalTrack =>
      Color.alphaBlend(signal.withValues(alpha: isDark ? 0.22 : 0.14), track);

  @override
  HomeDesign copyWith({
    Color? field,
    Color? tile,
    Color? tileMuted,
    Color? inkTile,
    Color? onInkTile,
    Color? hairline,
    Color? ink,
    Color? inkMuted,
    Color? signal,
    Color? onSignal,
    Color? track,
    Color? positive,
    Color? warning,
    Color? negative,
    Color? chrome,
    Color? chromeInk,
    Color? chromeMuted,
    BorderRadius? tileRadius,
    BorderRadius? panelRadius,
    double? gap,
    TextStyle? display,
    TextStyle? title,
    TextStyle? body,
    TextStyle? label,
    TextStyle? mono,
    TextStyle? numeral,
    TextStyle? unit,
  }) => HomeDesign(
    style: style,
    isDark: isDark,
    field: field ?? this.field,
    tile: tile ?? this.tile,
    tileMuted: tileMuted ?? this.tileMuted,
    inkTile: inkTile ?? this.inkTile,
    onInkTile: onInkTile ?? this.onInkTile,
    hairline: hairline ?? this.hairline,
    ink: ink ?? this.ink,
    inkMuted: inkMuted ?? this.inkMuted,
    signal: signal ?? this.signal,
    onSignal: onSignal ?? this.onSignal,
    track: track ?? this.track,
    positive: positive ?? this.positive,
    warning: warning ?? this.warning,
    negative: negative ?? this.negative,
    chrome: chrome ?? this.chrome,
    chromeInk: chromeInk ?? this.chromeInk,
    chromeMuted: chromeMuted ?? this.chromeMuted,
    tileRadius: tileRadius ?? this.tileRadius,
    panelRadius: panelRadius ?? this.panelRadius,
    gap: gap ?? this.gap,
    display: display ?? this.display,
    title: title ?? this.title,
    body: body ?? this.body,
    label: label ?? this.label,
    mono: mono ?? this.mono,
    numeral: numeral ?? this.numeral,
    unit: unit ?? this.unit,
  );

  @override
  HomeDesign lerp(covariant HomeDesign? other, double t) => other == null
      ? this
      : HomeDesign(
          style: t < 0.5 ? style : other.style,
          isDark: t < 0.5 ? isDark : other.isDark,
          field: Color.lerp(field, other.field, t)!,
          tile: Color.lerp(tile, other.tile, t)!,
          tileMuted: Color.lerp(tileMuted, other.tileMuted, t)!,
          inkTile: Color.lerp(inkTile, other.inkTile, t)!,
          onInkTile: Color.lerp(onInkTile, other.onInkTile, t)!,
          hairline: Color.lerp(hairline, other.hairline, t)!,
          ink: Color.lerp(ink, other.ink, t)!,
          inkMuted: Color.lerp(inkMuted, other.inkMuted, t)!,
          signal: Color.lerp(signal, other.signal, t)!,
          onSignal: Color.lerp(onSignal, other.onSignal, t)!,
          track: Color.lerp(track, other.track, t)!,
          positive: Color.lerp(positive, other.positive, t)!,
          warning: Color.lerp(warning, other.warning, t)!,
          negative: Color.lerp(negative, other.negative, t)!,
          chrome: Color.lerp(chrome, other.chrome, t)!,
          chromeInk: Color.lerp(chromeInk, other.chromeInk, t)!,
          chromeMuted: Color.lerp(chromeMuted, other.chromeMuted, t)!,
          tileRadius: BorderRadius.lerp(tileRadius, other.tileRadius, t)!,
          panelRadius: BorderRadius.lerp(panelRadius, other.panelRadius, t)!,
          gap: gap + (other.gap - gap) * t,
          display: TextStyle.lerp(display, other.display, t)!,
          title: TextStyle.lerp(title, other.title, t)!,
          body: TextStyle.lerp(body, other.body, t)!,
          label: TextStyle.lerp(label, other.label, t)!,
          mono: TextStyle.lerp(mono, other.mono, t)!,
          numeral: TextStyle.lerp(numeral, other.numeral, t)!,
          unit: TextStyle.lerp(unit, other.unit, t)!,
        );
}
