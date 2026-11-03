package com.prady.proxmie.presentation.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

internal val lightScheme = lightColorScheme(
    primary = primaryLight,
    onPrimary = onPrimaryLight,
    primaryContainer = primaryContainerLight,
    onPrimaryContainer = onPrimaryContainerLight,
    inversePrimary = inversePrimaryLight,
    secondary = secondaryLight,
    onSecondary = onSecondaryLight,
    secondaryContainer = secondaryContainerLight,
    onSecondaryContainer = onSecondaryContainerLight,
    tertiary = tertiaryLight,
    onTertiary = onTertiaryLight,
    tertiaryContainer = tertiaryContainerLight,
    onTertiaryContainer = onTertiaryContainerLight,
    background = backgroundLight,
    onBackground = onBackgroundLight,
    surface = surfaceLight,
    onSurface = onSurfaceLight,
    surfaceVariant = surfaceVariantLight,
    onSurfaceVariant = onSurfaceVariantLight,
    surfaceTint = surfaceTintLight,
    inverseSurface = inverseSurfaceLight,
    inverseOnSurface = inverseOnSurfaceLight,
    error = errorLight,
    onError = onErrorLight,
    errorContainer = errorContainerLight,
    onErrorContainer = onErrorContainerLight,
    outline = outlineLight,
    outlineVariant = outlineVariantLight,
    scrim = scrimLight,
    surfaceBright = surfaceBrightLight,
    surfaceDim = surfaceDimLight,
    surfaceContainerLowest = surfaceContainerLowestLight,
    surfaceContainerLow = surfaceContainerLowLight,
    surfaceContainer = surfaceContainerLight,
    surfaceContainerHigh = surfaceContainerHighLight,
    surfaceContainerHighest = surfaceContainerHighestLight,
    primaryFixed = primaryFixed,
    primaryFixedDim = primaryFixedDim,
    onPrimaryFixed = onPrimaryFixed,
    onPrimaryFixedVariant = onPrimaryFixedVariant,
    secondaryFixed = primaryFixed,
    secondaryFixedDim = primaryFixedDim,
    onSecondaryFixed = onPrimaryFixed,
    onSecondaryFixedVariant = onPrimaryFixedVariant,
    tertiaryFixed = primaryFixed,
    tertiaryFixedDim = primaryFixedDim,
    onTertiaryFixed = onPrimaryFixed,
    onTertiaryFixedVariant = onPrimaryFixedVariant,
)

internal val darkScheme = darkColorScheme(
    primary = primaryDark,
    onPrimary = onPrimaryDark,
    primaryContainer = primaryContainerDark,
    onPrimaryContainer = onPrimaryContainerDark,
    inversePrimary = inversePrimaryDark,
    secondary = secondaryDark,
    onSecondary = onSecondaryDark,
    secondaryContainer = secondaryContainerDark,
    onSecondaryContainer = onSecondaryContainerDark,
    tertiary = tertiaryDark,
    onTertiary = onTertiaryDark,
    tertiaryContainer = tertiaryContainerDark,
    onTertiaryContainer = onTertiaryContainerDark,
    background = backgroundDark,
    onBackground = onBackgroundDark,
    surface = surfaceDark,
    onSurface = onSurfaceDark,
    surfaceVariant = surfaceVariantDark,
    onSurfaceVariant = onSurfaceVariantDark,
    surfaceTint = surfaceTintDark,
    inverseSurface = inverseSurfaceDark,
    inverseOnSurface = inverseOnSurfaceDark,
    error = errorDark,
    onError = onErrorDark,
    errorContainer = errorContainerDark,
    onErrorContainer = onErrorContainerDark,
    outline = outlineDark,
    outlineVariant = outlineVariantDark,
    scrim = scrimDark,
    surfaceBright = surfaceBrightDark,
    surfaceDim = surfaceDimDark,
    surfaceContainerLowest = surfaceContainerLowestDark,
    surfaceContainerLow = surfaceContainerLowDark,
    surfaceContainer = surfaceContainerDark,
    surfaceContainerHigh = surfaceContainerHighDark,
    surfaceContainerHighest = surfaceContainerHighestDark,
    primaryFixed = primaryFixed,
    primaryFixedDim = primaryFixedDim,
    onPrimaryFixed = onPrimaryFixed,
    onPrimaryFixedVariant = onPrimaryFixedVariant,
    secondaryFixed = primaryFixed,
    secondaryFixedDim = primaryFixedDim,
    onSecondaryFixed = onPrimaryFixed,
    onSecondaryFixedVariant = onPrimaryFixedVariant,
    tertiaryFixed = primaryFixed,
    tertiaryFixedDim = primaryFixedDim,
    onTertiaryFixed = onPrimaryFixed,
    onTertiaryFixedVariant = onPrimaryFixedVariant,
)

/** Wallpaper-based scheme where the platform supports it (Android 12+; null on iOS). */
@Composable
expect fun rememberDynamicColorScheme(darkTheme: Boolean): ColorScheme?

/**
 * Proxmie type scale: the Material 3 defaults with the Flutter theme's weight and
 * tracking hierarchy — semibold, tightly tracked headings over a neutral body.
 * No Omarchy or other third-party font faces are bundled.
 */
private val ProxmieTypography: Typography = AppTypography.copy(
    displayLarge = AppTypography.displayLarge.copy(
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-2.2).sp,
    ),
    displayMedium = AppTypography.displayMedium.copy(
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-1.8).sp,
    ),
    displaySmall = AppTypography.displaySmall.copy(
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-1.4).sp,
    ),
    headlineLarge = AppTypography.headlineLarge.copy(
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-1.2).sp,
    ),
    headlineMedium = AppTypography.headlineMedium.copy(
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-1.0).sp,
    ),
    headlineSmall = AppTypography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
    titleLarge = AppTypography.titleLarge.copy(
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.3).sp,
    ),
    titleMedium = AppTypography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    labelSmall = AppTypography.labelSmall.copy(
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.9.sp,
    ),
)

/**
 * App theme — Material 3 scheme built from the Proxmie seed (brick `#BB3A29`).
 *
 * @param darkTheme follow system dark mode.
 * @param dynamicColor use wallpaper-based colors where the platform supports them.
 *   Off by default: the Flutter app keeps the brand palette on every device, so
 *   wallpaper tinting would break the 1:1 parity roadmap 10 asks for.
 */
@Composable
fun ProxmieTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    preferences: com.prady.proxmie.domain.appearance.AppearancePreferences =
        com.prady.proxmie.domain.appearance.AppearancePreferences.Default,
    content: @Composable () -> Unit,
) {
    val requested = preferences.normalised()
    val dark = when (requested.mode) {
        com.prady.proxmie.domain.appearance.ThemeMode.system -> isSystemInDarkTheme()
        com.prady.proxmie.domain.appearance.ThemeMode.light -> false
        com.prady.proxmie.domain.appearance.ThemeMode.dark -> true
    }
    val dynamic = if (dynamicColor) rememberDynamicColorScheme(dark) else null
    val base = dynamic
        ?: AccentScheme.build(
            if (dark) Brightness.Dark else Brightness.Light,
            requested.accent,
            requested.contrast,
        )
    // Frosted lowers the container alphas by the glass slider; solid keeps them opaque.
    val colorScheme = if (requested.surface == com.prady.proxmie.domain.appearance.SurfaceStyle.frosted) {
        val alpha = requested.glassOpacity
        base.copy(
            surfaceContainerLowest = base.surfaceContainerLowest.copy(alpha = alpha),
            surfaceContainerLow = base.surfaceContainerLow.copy(alpha = alpha),
            surfaceContainer = base.surfaceContainer.copy(alpha = alpha),
            surfaceContainerHigh = base.surfaceContainerHigh.copy(alpha = alpha),
            surfaceContainerHighest = base.surfaceContainerHighest.copy(alpha = alpha),
        )
    } else {
        base
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val scaled = androidx.compose.ui.unit.Density(
        density = density.density,
        fontScale = density.fontScale * requested.effectiveTextScale,
    )

    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides scaled,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = ProxmieTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}
