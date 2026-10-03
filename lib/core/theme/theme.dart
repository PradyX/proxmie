import 'package:flutter/material.dart';

/// Source colors from the supplied SVG and its rose background reference.
abstract final class ProxmieColors {
  static const brick = Color(0xFFBB3A29);
  static const rose = Color(0xFFCC768F);
  static const blush = Color(0xFFDBB4C8);
  static const brandInk = Color(0xFF301C24);
}

/// Shared Material 3 foundation for every Proxmie screen.
class MaterialTheme {
  const MaterialTheme(this.textTheme);
  final TextTheme textTheme;

  static ColorScheme lightScheme() => _scheme(Brightness.light);
  static ColorScheme darkScheme() => _scheme(Brightness.dark);
  static ColorScheme lightMediumContrastScheme() =>
      _scheme(Brightness.light, contrastLevel: 0.5);
  static ColorScheme lightHighContrastScheme() =>
      _scheme(Brightness.light, contrastLevel: 1);
  static ColorScheme darkMediumContrastScheme() =>
      _scheme(Brightness.dark, contrastLevel: 0.5);
  static ColorScheme darkHighContrastScheme() =>
      _scheme(Brightness.dark, contrastLevel: 1);

  ThemeData light() => theme(lightScheme());
  ThemeData dark() => theme(darkScheme());
  ThemeData lightMediumContrast() => theme(lightMediumContrastScheme());
  ThemeData lightHighContrast() => theme(lightHighContrastScheme());
  ThemeData darkMediumContrast() => theme(darkMediumContrastScheme());
  ThemeData darkHighContrast() => theme(darkHighContrastScheme());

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
    final rose = tones(ProxmieColors.rose);
    final blush = tones(ProxmieColors.blush);
    final scheme = brick.copyWith(
      secondary: rose.primary,
      onSecondary: rose.onPrimary,
      secondaryContainer: rose.primaryContainer,
      onSecondaryContainer: rose.onPrimaryContainer,
      secondaryFixed: rose.primaryFixed,
      secondaryFixedDim: rose.primaryFixedDim,
      onSecondaryFixed: rose.onPrimaryFixed,
      onSecondaryFixedVariant: rose.onPrimaryFixedVariant,
      tertiary: blush.primary,
      onTertiary: blush.onPrimary,
      tertiaryContainer: blush.primaryContainer,
      onTertiaryContainer: blush.onPrimaryContainer,
      tertiaryFixed: blush.primaryFixed,
      tertiaryFixedDim: blush.primaryFixedDim,
      onTertiaryFixed: blush.onPrimaryFixed,
      onTertiaryFixedVariant: blush.onPrimaryFixedVariant,
    );
    // Let Material's tonal algorithm increase contrast for accessibility modes.
    if (contrastLevel != 0) return scheme;
    return isDark
        ? scheme.copyWith(
            primary: const Color(0xFFFFB4A8),
            onPrimary: const Color(0xFF5F150C),
            primaryContainer: const Color(0xFF86271C),
            onPrimaryContainer: const Color(0xFFFFDAD3),
            secondary: ProxmieColors.blush,
            onSecondary: const Color(0xFF422838),
            secondaryContainer: const Color(0xFF513343),
            onSecondaryContainer: const Color(0xFFFFDDEB),
            tertiary: const Color(0xFFE9B9D6),
            onTertiary: const Color(0xFF472438),
            tertiaryContainer: const Color(0xFF603C51),
            onTertiaryContainer: const Color(0xFFFFD8EC),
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
            secondary: const Color(0xFF94425F),
            onSecondary: Colors.white,
            secondaryContainer: ProxmieColors.blush,
            onSecondaryContainer: const Color(0xFF3D2330),
            tertiary: const Color(0xFF82506C),
            onTertiary: Colors.white,
            tertiaryContainer: const Color(0xFFF5D6E7),
            onTertiaryContainer: const Color(0xFF3D2330),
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
    const controlRadius = BorderRadius.all(Radius.circular(14));
    const panelRadius = BorderRadius.all(Radius.circular(24));
    final typography = textTheme
        .apply(bodyColor: colors.onSurface, displayColor: colors.onSurface)
        .copyWith(
          headlineMedium: textTheme.headlineMedium?.copyWith(
            color: colors.onSurface,
            fontWeight: FontWeight.w700,
            letterSpacing: -0.8,
          ),
          titleLarge: textTheme.titleLarge?.copyWith(
            color: colors.onSurface,
            fontWeight: FontWeight.w600,
            letterSpacing: -0.3,
          ),
          titleMedium: textTheme.titleMedium?.copyWith(
            color: colors.onSurface,
            fontWeight: FontWeight.w600,
          ),
        );
    final buttonShape = RoundedRectangleBorder(borderRadius: controlRadius);
    return ThemeData(
      useMaterial3: true,
      brightness: colors.brightness,
      colorScheme: colors,
      textTheme: typography,
      scaffoldBackgroundColor: colors.surface,
      canvasColor: colors.surface,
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
        border: const OutlineInputBorder(borderRadius: controlRadius),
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
        shape: const RoundedRectangleBorder(borderRadius: controlRadius),
        side: BorderSide(color: colors.outlineVariant),
        labelStyle: typography.labelLarge,
        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 6),
      ),
      dialogTheme: DialogThemeData(
        backgroundColor: colors.surfaceContainerLow,
        surfaceTintColor: Colors.transparent,
        shape: const RoundedRectangleBorder(borderRadius: panelRadius),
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
