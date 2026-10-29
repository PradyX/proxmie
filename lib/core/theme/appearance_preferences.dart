import 'package:flutter/material.dart';

import 'omarchy_palettes.dart';

enum SurfaceStyle { solid, frosted }

/// Home's composition. Purely presentational: both styles render the same
/// sections, actions and destinations, and take every colour from the active
/// accent scheme.
enum HomeStyle { bento, rack }

enum AccentColor {
  proxmie(Color(0xffbb3a29)),
  green(Color(0xff4c662b)),
  blue(Color(0xff3568c0)),
  purple(Color(0xff7952b3)),
  teal(Color(0xff008577)),
  pink(Color(0xffb74786)),
  orange(Color(0xffbd651c)),
  amber(Color(0xffa47716)),
  grey(Color(0xff60636a)),
  omarchyCatppuccin.omarchy(OmarchyPalettes.catppuccin),
  omarchyCatppuccinLatte.omarchy(OmarchyPalettes.catppuccinLatte),
  omarchyEthereal.omarchy(OmarchyPalettes.ethereal),
  omarchyEverforest.omarchy(OmarchyPalettes.everforest),
  omarchyFlexokiLight.omarchy(OmarchyPalettes.flexokiLight),
  omarchyGruvbox.omarchy(OmarchyPalettes.gruvbox),
  omarchyHackerman.omarchy(OmarchyPalettes.hackerman),
  omarchyKanagawa.omarchy(OmarchyPalettes.kanagawa),
  omarchyLastHorizon.omarchy(OmarchyPalettes.lastHorizon),
  omarchyLumon.omarchy(OmarchyPalettes.lumon),
  omarchyLupine.omarchy(OmarchyPalettes.lupine),
  omarchyMatteBlack.omarchy(OmarchyPalettes.matteBlack),
  omarchyMiasma.omarchy(OmarchyPalettes.miasma),
  omarchyNord.omarchy(OmarchyPalettes.nord),
  omarchyOsakaJade.omarchy(OmarchyPalettes.osakaJade),
  omarchyRetro82.omarchy(OmarchyPalettes.retro82),
  omarchyRistretto.omarchy(OmarchyPalettes.ristretto),
  omarchyRosePine.omarchy(OmarchyPalettes.rosePine),
  omarchySolitude.omarchy(OmarchyPalettes.solitude),
  omarchyStarship.omarchy(OmarchyPalettes.starship),
  omarchyTokyoNight.omarchy(OmarchyPalettes.tokyoNight),
  omarchyVantablack.omarchy(OmarchyPalettes.vantablack),
  omarchyWhite.omarchy(OmarchyPalettes.white);

  const AccentColor(Color seed) : _seed = seed, palette = null;
  const AccentColor.omarchy(this.palette) : _seed = null;

  final Color? _seed;
  final OmarchyPalette? palette;
  Color get seed => _seed ?? palette!.accent;

  /// Legacy identifiers remain byte-for-byte compatible with schema 1.
  String get storageId => palette == null ? name : 'omarchy.${palette!.slug}';
}

/// Cosmetic preferences are independent of the existing theme-mode setting.
class AppearancePreferences {
  const AppearancePreferences({
    this.surfaceStyle = SurfaceStyle.solid,
    this.homeStyle = HomeStyle.bento,
    this.accent = AccentColor.proxmie,
    this.contrast = defaultContrast,
    this.glassOpacity = defaultGlassOpacity,
  });

  static const defaultContrast = 1.0;
  static const minContrast = 1.0;
  static const maxContrast = 2.0;
  static const defaultGlassOpacity = 0.78;
  static const minGlassOpacity = 0.5;
  static const maxGlassOpacity = 1.0;

  final SurfaceStyle surfaceStyle;
  final HomeStyle homeStyle;
  final AccentColor accent;
  final double contrast;
  final double glassOpacity;

  AppearancePreferences copyWith({
    SurfaceStyle? surfaceStyle,
    HomeStyle? homeStyle,
    AccentColor? accent,
    double? contrast,
    double? glassOpacity,
  }) => AppearancePreferences(
    surfaceStyle: surfaceStyle ?? this.surfaceStyle,
    homeStyle: homeStyle ?? this.homeStyle,
    accent: accent ?? this.accent,
    contrast: _boundedNumber(
      contrast ?? this.contrast,
      minContrast,
      maxContrast,
      defaultContrast,
    ),
    glassOpacity: _boundedNumber(
      glassOpacity ?? this.glassOpacity,
      minGlassOpacity,
      maxGlassOpacity,
      defaultGlassOpacity,
    ),
  );

  Map<String, dynamic> toJson() => {
    'surfaceStyle': surfaceStyle.name,
    'homeStyle': homeStyle.name,
    'accent': accent.storageId,
    'contrast': contrast,
    'glassOpacity': glassOpacity,
  };

  factory AppearancePreferences.fromJson(Map<String, dynamic> json) =>
      AppearancePreferences(
        surfaceStyle: SurfaceStyle.values.firstWhere(
          (style) => style.name == json['surfaceStyle'],
          orElse: () => SurfaceStyle.solid,
        ),
        homeStyle: HomeStyle.values.firstWhere(
          (style) => style.name == json['homeStyle'],
          orElse: () => HomeStyle.bento,
        ),
        accent: AccentColor.values.firstWhere(
          (accent) =>
              accent.storageId ==
              (json['accent'] == 'red' ? 'pink' : json['accent']),
          orElse: () => AccentColor.proxmie,
        ),
        contrast: _boundedNumber(
          json['contrast'],
          minContrast,
          maxContrast,
          defaultContrast,
        ),
        glassOpacity: _boundedNumber(
          json['glassOpacity'],
          minGlassOpacity,
          maxGlassOpacity,
          defaultGlassOpacity,
        ),
      );
}

double _boundedNumber(Object? value, double min, double max, double fallback) =>
    value is num && value.isFinite
    ? value.toDouble().clamp(min, max)
    : fallback;
