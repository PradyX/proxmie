import 'package:flutter/material.dart';

import 'appearance_preferences.dart';
import 'appearance_surfaces.dart';
import 'home_design.dart';

/// Source colors from the supplied SVG and its rose background reference.
abstract final class ProxmieColors {
  static const brick = Color(0xFFBB3A29);
  static const rose = Color(0xFFCC768F);
  static const blush = Color(0xFFDBB4C8);
  static const brandInk = Color(0xFF301C24);
}

/// Shared Material 3 foundation for every Proxmie screen.
class MaterialTheme {
  const MaterialTheme(
    this.textTheme, {
    this.accent = AccentColor.proxmie,
    this.surfaceStyle = SurfaceStyle.solid,
    this.contrast = AppearancePreferences.defaultContrast,
    this.glassOpacity = AppearancePreferences.defaultGlassOpacity,
    this.homeStyle = HomeStyle.bento,
  });
  final TextTheme textTheme;
  final AccentColor accent;
  final SurfaceStyle surfaceStyle;
  final HomeStyle homeStyle;
  final double contrast, glassOpacity;

  // Paired palette previews and the app request the same immutable schemes.
  // Bound the cache so exploring contrast settings cannot grow it indefinitely.
  static final _schemes =
      <(AccentColor, Brightness, double, HomeStyle), ColorScheme>{};

  ColorScheme scheme(Brightness brightness, {double contrastLevel = 0}) {
    final userContrast = (contrast - 1).clamp(0.0, 1.0);
    // System accessibility contrast is a floor, independent of the slider.
    final effectiveContrast = userContrast > contrastLevel
        ? userContrast
        : contrastLevel;
    final key = (accent, brightness, effectiveContrast, homeStyle);
    final cached = _schemes[key];
    if (cached != null) return cached;
    final result = _accentScheme(brightness, effectiveContrast);
    if (_schemes.length >= 256) _schemes.remove(_schemes.keys.first);
    _schemes[key] = result;
    return result;
  }

  ColorScheme _accentScheme(Brightness brightness, double effectiveContrast) {
    // Only neutral roles are style-owned; the accent keeps every chromatic
    // role, so switching Home style never repaints the accent.
    return homeStyleScheme(
      _accentRoles(brightness, effectiveContrast),
      homeStyle,
    );
  }

  ColorScheme _accentRoles(Brightness brightness, double effectiveContrast) {
    if (accent == AccentColor.proxmie) {
      return _scheme(brightness, contrastLevel: effectiveContrast);
    }
    final palette = accent.palette;
    if (palette != null) {
      // Adapt only color roles. Typography, geometry, surface style and semantic
      // statuses still use the shared app theme. Missing brightness variants
      // are generated, never inferred from the host's desktop configuration.
      final neutral = HSVColor.fromColor(palette.accent).saturation < 0.05;
      ColorScheme tones(Color seed) => ColorScheme.fromSeed(
        seedColor: seed,
        brightness: brightness,
        contrastLevel: effectiveContrast,
        dynamicSchemeVariant: neutral
            ? DynamicSchemeVariant.monochrome
            : DynamicSchemeVariant.fidelity,
      );
      final primary = tones(palette.accent);
      final secondary = tones(palette.colors['blue']!);
      final tertiary = tones(palette.colors['magenta']!);
      return primary.copyWith(
        secondary: secondary.primary,
        onSecondary: secondary.onPrimary,
        secondaryContainer: secondary.primaryContainer,
        onSecondaryContainer: secondary.onPrimaryContainer,
        secondaryFixed: secondary.primaryFixed,
        secondaryFixedDim: secondary.primaryFixedDim,
        onSecondaryFixed: secondary.onPrimaryFixed,
        onSecondaryFixedVariant: secondary.onPrimaryFixedVariant,
        tertiary: tertiary.primary,
        onTertiary: tertiary.onPrimary,
        tertiaryContainer: tertiary.primaryContainer,
        onTertiaryContainer: tertiary.onPrimaryContainer,
        tertiaryFixed: tertiary.primaryFixed,
        tertiaryFixedDim: tertiary.primaryFixedDim,
        onTertiaryFixed: tertiary.onPrimaryFixed,
        onTertiaryFixedVariant: tertiary.onPrimaryFixedVariant,
      );
    }
    return ColorScheme.fromSeed(
      seedColor: accent.seed,
      brightness: brightness,
      dynamicSchemeVariant: accent == AccentColor.grey
          ? DynamicSchemeVariant.neutral
          : DynamicSchemeVariant.tonalSpot,
      contrastLevel: effectiveContrast,
    );
  }

  static ColorScheme lightScheme() =>
      const MaterialTheme(TextTheme()).scheme(Brightness.light);
  static ColorScheme darkScheme() =>
      const MaterialTheme(TextTheme()).scheme(Brightness.dark);
  static ColorScheme lightMediumContrastScheme() => const MaterialTheme(
    TextTheme(),
  ).scheme(Brightness.light, contrastLevel: .5);
  static ColorScheme lightHighContrastScheme() => const MaterialTheme(
    TextTheme(),
  ).scheme(Brightness.light, contrastLevel: 1);
  static ColorScheme darkMediumContrastScheme() => const MaterialTheme(
    TextTheme(),
  ).scheme(Brightness.dark, contrastLevel: .5);
  static ColorScheme darkHighContrastScheme() => const MaterialTheme(
    TextTheme(),
  ).scheme(Brightness.dark, contrastLevel: 1);

  ThemeData light() => theme(scheme(Brightness.light));
  ThemeData dark() => theme(scheme(Brightness.dark));
  ThemeData lightMediumContrast() =>
      theme(scheme(Brightness.light, contrastLevel: 0.5));
  ThemeData lightHighContrast() =>
      theme(scheme(Brightness.light, contrastLevel: 1));
  ThemeData darkMediumContrast() =>
      theme(scheme(Brightness.dark, contrastLevel: 0.5));
  ThemeData darkHighContrast() =>
      theme(scheme(Brightness.dark, contrastLevel: 1));

  static ColorScheme _scheme(
    Brightness brightness, {
    double contrastLevel = 0,
  }) {
    final isDark = brightness == Brightness.dark;
    ColorScheme tones(Color seed) => ColorScheme.fromSeed(
      seedColor: seed,
      brightness: brightness,
      contrastLevel: contrastLevel,
      dynamicSchemeVariant: DynamicSchemeVariant.fidelity,
    );
    final brick = tones(ProxmieColors.brick);
    final scheme = brick.copyWith(
      // Accent selections use secondary/tertiary roles too. Keep those
      // in the brick-red family at every contrast level, rather than
      // reintroducing the logo's decorative rose/blush colours into controls.
      secondary: brick.primary,
      onSecondary: brick.onPrimary,
      secondaryContainer: brick.primaryContainer,
      onSecondaryContainer: brick.onPrimaryContainer,
      secondaryFixed: brick.primaryFixed,
      secondaryFixedDim: brick.primaryFixedDim,
      onSecondaryFixed: brick.onPrimaryFixed,
      onSecondaryFixedVariant: brick.onPrimaryFixedVariant,
      tertiary: brick.primary,
      onTertiary: brick.onPrimary,
      tertiaryContainer: brick.primaryContainer,
      onTertiaryContainer: brick.onPrimaryContainer,
      tertiaryFixed: brick.primaryFixed,
      tertiaryFixedDim: brick.primaryFixedDim,
      onTertiaryFixed: brick.onPrimaryFixed,
      onTertiaryFixedVariant: brick.onPrimaryFixedVariant,
    );
    // Let Material's tonal algorithm increase contrast for accessibility modes.
    if (contrastLevel != 0) return scheme;
    return isDark
        ? scheme.copyWith(
            primary: const Color(0xFFFFB4A8),
            onPrimary: const Color(0xFF5F150C),
            primaryContainer: const Color(0xFF86271C),
            onPrimaryContainer: const Color(0xFFFFDAD3),
            secondary: const Color(0xFFFFB4A8),
            onSecondary: const Color(0xFF5F150C),
            secondaryContainer: const Color(0xFF86271C),
            onSecondaryContainer: const Color(0xFFFFDAD3),
            tertiary: const Color(0xFFFFB4A8),
            onTertiary: const Color(0xFF5F150C),
            tertiaryContainer: const Color(0xFF86271C),
            onTertiaryContainer: const Color(0xFFFFDAD3),
            surface: const Color(0xFF1D1417),
            onSurface: const Color(0xFFF6E6E9),
            onSurfaceVariant: const Color(0xFFD5BCC5),
            surfaceDim: const Color(0xFF1D1417),
            surfaceBright: const Color(0xFF49373F),
            surfaceContainerLowest: const Color(0xFF160F12),
            surfaceContainerLow: const Color(0xFF241B1F),
            surfaceContainer: const Color(0xFF2B2024),
            surfaceContainerHigh: const Color(0xFF35282E),
            surfaceContainerHighest: const Color(0xFF423238),
            outline: const Color(0xFFA58A95),
            outlineVariant: const Color(0xFF614B55),
            inverseSurface: const Color(0xFFF6E6E9),
            onInverseSurface: const Color(0xFF302326),
            inversePrimary: ProxmieColors.brick,
          )
        : scheme.copyWith(
            primary: ProxmieColors.brick,
            onPrimary: Colors.white,
            primaryContainer: const Color(0xFFFFDAD3),
            onPrimaryContainer: const Color(0xFF4A160F),
            secondary: ProxmieColors.brick,
            onSecondary: Colors.white,
            secondaryContainer: const Color(0xFFFFDAD3),
            onSecondaryContainer: const Color(0xFF4A160F),
            tertiary: ProxmieColors.brick,
            onTertiary: Colors.white,
            tertiaryContainer: const Color(0xFFFFDAD3),
            onTertiaryContainer: const Color(0xFF4A160F),
            surface: const Color(0xFFFFF8F7),
            onSurface: const Color(0xFF302326),
            onSurfaceVariant: const Color(0xFF6D555D),
            surfaceDim: const Color(0xFFE9D9DE),
            surfaceBright: const Color(0xFFFFF8F7),
            surfaceContainerLowest: Colors.white,
            surfaceContainerLow: const Color(0xFFFFF0F2),
            surfaceContainer: const Color(0xFFF8ECEF),
            surfaceContainerHigh: const Color(0xFFF2E2E7),
            surfaceContainerHighest: const Color(0xFFEDDAE1),
            outline: const Color(0xFF8D727B),
            outlineVariant: const Color(0xFFE3CDD5),
            inverseSurface: const Color(0xFF35282E),
            onInverseSurface: const Color(0xFFF6E6E9),
            inversePrimary: const Color(0xFFFFB4A8),
          );
  }

  ThemeData theme(ColorScheme colors) {
    final rack = homeStyle == HomeStyle.rack;
    final controlRadius = BorderRadius.circular(rack ? 6 : 14);
    final panelRadius = BorderRadius.circular(rack ? 8 : 24);
    final bodyFamily = rack ? 'Archivo' : 'Hanken Grotesk';
    final displayFamily = rack ? 'Archivo' : 'Bricolage Grotesque';
    final typography = textTheme
        .apply(
          fontFamily: bodyFamily,
          bodyColor: colors.onSurface,
          displayColor: colors.onSurface,
        )
        .copyWith(
          displayLarge: textTheme.displayLarge?.copyWith(
            fontFamily: displayFamily,
            color: colors.onSurface,
            fontWeight: FontWeight.w600,
            letterSpacing: rack ? -1.2 : -2.2,
          ),
          displayMedium: textTheme.displayMedium?.copyWith(
            fontFamily: displayFamily,
            color: colors.onSurface,
            fontWeight: FontWeight.w600,
            letterSpacing: rack ? -1 : -1.8,
          ),
          displaySmall: textTheme.displaySmall?.copyWith(
            fontFamily: displayFamily,
            color: colors.onSurface,
            fontWeight: FontWeight.w600,
            letterSpacing: rack ? -.8 : -1.4,
          ),
          headlineLarge: textTheme.headlineLarge?.copyWith(
            fontFamily: displayFamily,
            color: colors.onSurface,
            fontWeight: FontWeight.w600,
            letterSpacing: rack ? -.6 : -1.2,
          ),
          headlineMedium: textTheme.headlineMedium?.copyWith(
            fontFamily: displayFamily,
            color: colors.onSurface,
            fontWeight: FontWeight.w600,
            letterSpacing: rack ? -.5 : -1,
          ),
          headlineSmall: textTheme.headlineSmall?.copyWith(
            fontFamily: displayFamily,
            color: colors.onSurface,
            fontWeight: FontWeight.w600,
          ),
          titleLarge: textTheme.titleLarge?.copyWith(
            fontFamily: displayFamily,
            color: colors.onSurface,
            fontWeight: FontWeight.w600,
            letterSpacing: -.3,
          ),
          titleMedium: textTheme.titleMedium?.copyWith(
            fontFamily: displayFamily,
            color: colors.onSurface,
            fontWeight: FontWeight.w600,
          ),
          labelSmall: textTheme.labelSmall?.copyWith(
            fontFamily: rack ? 'IBM Plex Mono' : bodyFamily,
            color: colors.onSurfaceVariant,
            fontWeight: FontWeight.w600,
            letterSpacing: rack ? 1.1 : .9,
          ),
        );
    final buttonShape = RoundedRectangleBorder(borderRadius: controlRadius);
    final base = ThemeData(
      useMaterial3: true,
      brightness: colors.brightness,
      colorScheme: colors,
      textTheme: typography,
      scaffoldBackgroundColor: colors.surface,
      canvasColor: colors.surface,
      extensions: [
        SurfaceAppearance(surfaceStyle, glassOpacity: glassOpacity),
        HomeDesign.resolve(colors, homeStyle),
      ],
      appBarTheme: AppBarThemeData(
        backgroundColor: colors.surface,
        foregroundColor: colors.onSurface,
        surfaceTintColor: Colors.transparent,
        elevation: 0,
        scrolledUnderElevation: 0,
        centerTitle: false,
        titleTextStyle: typography.titleLarge,
      ),
      cardTheme: CardThemeData(
        color: colors.surfaceContainerLowest,
        surfaceTintColor: Colors.transparent,
        elevation: 0,
        margin: EdgeInsets.zero,
        shape: RoundedRectangleBorder(
          borderRadius: panelRadius,
          side: BorderSide(color: colors.outlineVariant),
        ),
        clipBehavior: Clip.antiAlias,
      ),
      inputDecorationTheme: InputDecorationThemeData(
        filled: true,
        fillColor: colors.surfaceContainerLow,
        contentPadding: const EdgeInsets.symmetric(
          horizontal: 18,
          vertical: 18,
        ),
        border: OutlineInputBorder(borderRadius: controlRadius),
        enabledBorder: OutlineInputBorder(
          borderRadius: controlRadius,
          borderSide: BorderSide(color: colors.outline),
        ),
        focusedBorder: OutlineInputBorder(
          borderRadius: controlRadius,
          borderSide: BorderSide(color: colors.primary, width: 2),
        ),
        errorBorder: OutlineInputBorder(
          borderRadius: controlRadius,
          borderSide: BorderSide(color: colors.error),
        ),
        focusedErrorBorder: OutlineInputBorder(
          borderRadius: controlRadius,
          borderSide: BorderSide(color: colors.error, width: 2),
        ),
      ),
      filledButtonTheme: FilledButtonThemeData(
        style: FilledButton.styleFrom(
          minimumSize: const Size(64, 52),
          padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 14),
          shape: buttonShape,
          textStyle: typography.labelLarge?.copyWith(
            fontWeight: FontWeight.w600,
          ),
        ),
      ),
      elevatedButtonTheme: ElevatedButtonThemeData(
        style: ElevatedButton.styleFrom(
          minimumSize: const Size(64, 52),
          shape: buttonShape,
          elevation: 0,
        ),
      ),
      outlinedButtonTheme: OutlinedButtonThemeData(
        style: OutlinedButton.styleFrom(
          minimumSize: const Size(64, 52),
          padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 14),
          shape: buttonShape,
          side: BorderSide(color: colors.outline),
        ),
      ),
      textButtonTheme: TextButtonThemeData(
        style: TextButton.styleFrom(
          minimumSize: const Size(48, 48),
          shape: buttonShape,
        ),
      ),
      chipTheme: ChipThemeData(
        backgroundColor: colors.surfaceContainerLow,
        selectedColor: colors.secondaryContainer,
        shape: RoundedRectangleBorder(borderRadius: controlRadius),
        side: BorderSide(color: colors.outlineVariant),
        labelStyle: typography.labelLarge?.copyWith(
          color: WidgetStateColor.resolveWith(
            (states) => states.contains(WidgetState.selected)
                ? colors.onSecondaryContainer
                : colors.onSurface,
          ),
        ),
        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 6),
      ),
      dialogTheme: DialogThemeData(
        backgroundColor: colors.surfaceContainerLow,
        surfaceTintColor: Colors.transparent,
        shape: RoundedRectangleBorder(borderRadius: panelRadius),
      ),
      bottomSheetTheme: BottomSheetThemeData(
        backgroundColor: colors.surfaceContainerLow,
        surfaceTintColor: Colors.transparent,
        showDragHandle: true,
        shape: const RoundedRectangleBorder(
          borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
        ),
      ),
      navigationBarTheme: NavigationBarThemeData(
        backgroundColor: colors.surfaceContainerLow,
        indicatorColor: colors.secondaryContainer,
        elevation: 0,
      ),
      bottomNavigationBarTheme: BottomNavigationBarThemeData(
        backgroundColor: colors.surfaceContainerLow,
        selectedItemColor: colors.primary,
        unselectedItemColor: colors.onSurfaceVariant,
        elevation: 0,
      ),
      drawerTheme: DrawerThemeData(
        backgroundColor: colors.surface,
        surfaceTintColor: Colors.transparent,
      ),
      dividerTheme: DividerThemeData(
        color: colors.outlineVariant,
        thickness: 1,
      ),
      snackBarTheme: SnackBarThemeData(
        backgroundColor: colors.inverseSurface,
        contentTextStyle: typography.bodyMedium?.copyWith(
          color: colors.onInverseSurface,
        ),
        actionTextColor: colors.inversePrimary,
        behavior: SnackBarBehavior.floating,
        shape: buttonShape,
      ),
    );
    if (surfaceStyle == SurfaceStyle.solid) return base;
    const defaultOpacity = AppearancePreferences.defaultGlassOpacity;
    final scaffoldOpacity = glassOpacity <= defaultOpacity
        ? glassOpacity * (0.54 / defaultOpacity)
        : 0.54 +
              (glassOpacity - defaultOpacity) * (0.46 / (1 - defaultOpacity));
    Color glass(Color color) => color.withValues(alpha: glassOpacity);
    return base.copyWith(
      scaffoldBackgroundColor: colors.surface.withValues(
        alpha: scaffoldOpacity,
      ),
      canvasColor: glass(colors.surface),
      appBarTheme: base.appBarTheme.copyWith(
        backgroundColor: colors.surface.withValues(alpha: scaffoldOpacity),
      ),
      cardTheme: base.cardTheme.copyWith(
        color: glass(colors.surfaceContainerLowest),
      ),
      navigationBarTheme: base.navigationBarTheme.copyWith(
        backgroundColor: glass(colors.surfaceContainerLow),
      ),
      bottomNavigationBarTheme: base.bottomNavigationBarTheme.copyWith(
        backgroundColor: glass(colors.surfaceContainerLow),
      ),
      drawerTheme: base.drawerTheme.copyWith(
        backgroundColor: glass(colors.surface),
      ),
      dialogTheme: base.dialogTheme.copyWith(
        backgroundColor: glass(colors.surfaceContainerLow),
      ),
      bottomSheetTheme: base.bottomSheetTheme.copyWith(
        backgroundColor: glass(colors.surfaceContainerLow),
      ),
      popupMenuTheme: base.popupMenuTheme.copyWith(
        color: glass(colors.surfaceContainerHigh),
        surfaceTintColor: Colors.transparent,
      ),
    );
  }
}

/// Semantic connection indicator colors, paired with a text status.
extension ConnectionStatusColors on ColorScheme {
  Color get connectionOnline => brightness == Brightness.dark
      ? const Color(0xFF75D8A2)
      : const Color(0xFF247B4F);
}

/// Filled resource-state dots, paired with an explicit text status.
extension ResourceStatusColors on ColorScheme {
  Color get resourceStopped => brightness == Brightness.dark
      ? const Color(0xFFFF747A)
      : const Color(0xFFC62828);
}
