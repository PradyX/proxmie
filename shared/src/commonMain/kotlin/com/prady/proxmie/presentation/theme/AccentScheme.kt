package com.prady.proxmie.presentation.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.prady.proxmie.domain.appearance.Accent
import com.prady.proxmie.domain.appearance.AppearancePreferences
import kotlin.math.pow

/**
 * Builds a scheme for a chosen accent without Material's tonal (HCT) utilities.
 *
 * Chromatic roles come from the accent seed; containers and muted surfaces are
 * the accent blended into the brand surface ramp, so any accent keeps the same
 * elevation order. [AppearancePreferences.contrast] runs 1–2 like the Flutter
 * record: 1 is the base ramp, 2 pushes containers and outlines towards the
 * seed, which keeps text legible at every slider position.
 */
/** Which brand ramp a scheme is built from. */
enum class Brightness { Light, Dark }

object AccentScheme {
    fun build(brightness: Brightness, accent: Accent, contrast: Float): ColorScheme {
        val base = if (brightness == Brightness.Dark) darkScheme else lightScheme
        if (accent == Accent.proxmie) return base
        val level = ((contrast - 1f) / 1f).coerceIn(0f, 1f)
        return if (brightness == Brightness.Dark) {
            darkScheme.copy(
                primary = accent.seed,
                onPrimary = readableOn(accent.seed),
                primaryContainer = lerp(base.surfaceContainerHigh, accent.seed, 0.45f + level * 0.25f),
                onPrimaryContainer = lerp(base.onSurface, accent.seed, 0.1f),
                secondary = accent.seed,
                onSecondary = readableOn(accent.seed),
                secondaryContainer = lerp(base.surfaceContainer, accent.seed, 0.35f + level * 0.2f),
                onSecondaryContainer = base.onSurface,
                tertiary = accent.seed,
                onTertiary = readableOn(accent.seed),
                tertiaryContainer = lerp(base.surfaceContainer, accent.seed, 0.3f + level * 0.2f),
                onTertiaryContainer = base.onSurface,
                surfaceTint = accent.seed,
                inversePrimary = accent.seed,
                outline = lerp(base.outline, accent.seed, 0.25f + level * 0.3f),
                outlineVariant = lerp(base.outlineVariant, accent.seed, 0.15f + level * 0.2f),
                surface = base.surface,
                onSurface = base.onSurface,
                surfaceContainer = base.surfaceContainer,
                surfaceContainerHigh = base.surfaceContainerHigh,
                error = base.error,
                onError = base.onError,
                errorContainer = base.errorContainer,
                onErrorContainer = base.onErrorContainer,
            )
        } else {
            lightColorScheme(
                primary = accent.seed,
                onPrimary = readableOn(accent.seed),
                primaryContainer = lerp(base.primaryContainer, accent.seed, 0.25f + level * 0.2f),
                onPrimaryContainer = lerp(base.onPrimaryContainer, accent.seed, 0.15f),
                secondary = accent.seed,
                onSecondary = readableOn(accent.seed),
                secondaryContainer = lerp(base.surfaceContainer, accent.seed, 0.2f + level * 0.2f),
                onSecondaryContainer = base.onSurface,
                tertiary = accent.seed,
                onTertiary = readableOn(accent.seed),
                tertiaryContainer = lerp(base.surfaceContainer, accent.seed, 0.15f + level * 0.2f),
                onTertiaryContainer = base.onSurface,
                surfaceTint = accent.seed,
                inversePrimary = accent.seed,
                outline = lerp(base.outline, accent.seed, 0.2f + level * 0.25f),
                outlineVariant = lerp(base.outlineVariant, accent.seed, 0.1f + level * 0.2f),
                surface = base.surface,
                onSurface = base.onSurface,
                surfaceContainer = base.surfaceContainer,
                surfaceContainerHigh = base.surfaceContainerHigh,
                error = base.error,
                onError = base.onError,
                errorContainer = base.errorContainer,
                onErrorContainer = base.onErrorContainer,
            )
        }
    }

    /** White or ink, whichever keeps the label legible on the accent itself. */
    fun readableOn(background: Color): Color =
        if (luminance(background) > 0.45f) Color(0xFF201A1C) else Color(0xFFFFFFFF)

    /** WCAG relative luminance, so the choice above is measurable in a test. */
    fun luminance(color: Color): Float {
        fun channel(value: Float): Float {
            val c = value.coerceIn(0f, 1f)
            return if (c <= 0.03928f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
        }
        return 0.2126f * channel(color.red) + 0.7152f * channel(color.green) + 0.0722f * channel(color.blue)
    }
}
