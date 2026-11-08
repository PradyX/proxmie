package com.prady.proxmie.presentation.theme

import androidx.compose.foundation.isSystemInDarkTheme
import com.prady.proxmie.domain.appearance.isDark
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
    val dark = requested.isDark(isSystemInDarkTheme())
    val dynamic = if (dynamicColor) rememberDynamicColorScheme(dark) else null
    val base = dynamic
        ?: AccentScheme.build(
            if (dark) Brightness.Dark else Brightness.Light,
            requested.accent,
            requested.contrast,
        )
    val rack = requested.homeStyle == com.prady.proxmie.domain.appearance.HomeStyle.rack
    val neutral = if (rack) rackNeutrals(base, dark) else base
    // Frosted lowers the container alphas by the glass slider; solid keeps them opaque.
    val colorScheme = if (requested.surface == com.prady.proxmie.domain.appearance.SurfaceStyle.frosted) {
        val alpha = requested.glassOpacity
        neutral.copy(
            surfaceContainerLowest = neutral.surfaceContainerLowest.copy(alpha = alpha),
            surfaceContainerLow = neutral.surfaceContainerLow.copy(alpha = alpha),
            surfaceContainer = neutral.surfaceContainer.copy(alpha = alpha),
            surfaceContainerHigh = neutral.surfaceContainerHigh.copy(alpha = alpha),
            surfaceContainerHighest = neutral.surfaceContainerHighest.copy(alpha = alpha),
        )
    } else {
        neutral
    }
    val typography = proxmieTypography(rack = rack)
    val home = rememberHomeDesign(colorScheme, requested.homeStyle, dark)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val scaled = androidx.compose.ui.unit.Density(
        density = density.density,
        fontScale = density.fontScale * requested.effectiveTextScale,
    )

    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides scaled,
        LocalHomeDesign provides home,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            shapes = if (rack) RackShapes else AppShapes,
            content = content,
        )
    }
}

/** Flutter's cool Rack neutral ramp, leaving every accent role untouched. */
private fun rackNeutrals(base: ColorScheme, dark: Boolean): ColorScheme {
    return base.copy(
        surface = androidx.compose.ui.graphics.Color(if (dark) 0xFF0C0E10 else 0xFFF2F3F5),
        onSurface = androidx.compose.ui.graphics.Color(if (dark) 0xFFE9EDF1 else 0xFF16191C),
        onSurfaceVariant = androidx.compose.ui.graphics.Color(if (dark) 0xFF98A2AC else 0xFF535D66),
        surfaceDim = androidx.compose.ui.graphics.Color(if (dark) 0xFF080A0B else 0xFFE3E6EA),
        surfaceBright = androidx.compose.ui.graphics.Color(if (dark) 0xFF2A3138 else 0xFFFFFFFF),
        surfaceContainerLowest = androidx.compose.ui.graphics.Color(if (dark) 0xFF101316 else 0xFFFFFFFF),
        surfaceContainerLow = androidx.compose.ui.graphics.Color(if (dark) 0xFF14181C else 0xFFF7F8F9),
        surfaceContainer = androidx.compose.ui.graphics.Color(if (dark) 0xFF191E23 else 0xFFEDEFF2),
        surfaceContainerHigh = androidx.compose.ui.graphics.Color(if (dark) 0xFF1F252B else 0xFFE7EAEE),
        surfaceContainerHighest = androidx.compose.ui.graphics.Color(if (dark) 0xFF262D34 else 0xFFDFE3E8),
        outline = androidx.compose.ui.graphics.Color(if (dark) 0xFF6A747E else 0xFF616B75),
        outlineVariant = androidx.compose.ui.graphics.Color(if (dark) 0xFF2A3138 else 0xFFCDD2D8),
        inverseSurface = androidx.compose.ui.graphics.Color(if (dark) 0xFFE9EDF1 else 0xFF23282E),
    )
}
