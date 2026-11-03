package com.prady.proxmie.presentation.theme

import androidx.compose.ui.graphics.Color
import com.prady.proxmie.domain.appearance.Accent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AccentSchemeTest {

    @Test
    fun theBrandAccentKeepsThePinnedSchemes() {
        assertEquals(lightScheme, AccentScheme.build(Brightness.Light, Accent.proxmie, 1f))
        assertEquals(darkScheme, AccentScheme.build(Brightness.Dark, Accent.proxmie, 1f))
    }

    @Test
    fun anotherAccentRecoloursTheChromaticRoles() {
        val scheme = AccentScheme.build(Brightness.Light, Accent.blue, 1f)
        assertEquals(Accent.blue.seed, scheme.primary)
        assertEquals(Accent.blue.seed, scheme.secondary)
        // The surface ramp stays on the brand, not the accent.
        assertEquals(lightScheme.surface, scheme.surface)
    }

    @Test
    fun higherContrastPushesContainersTowardsTheSeed() {
        val low = AccentScheme.build(Brightness.Dark, Accent.teal, 1f)
        val high = AccentScheme.build(Brightness.Dark, Accent.teal, 2f)
        // Both are between the surface ramp and the seed; the higher contrast
        // is nearer the seed.
        fun closeness(color: Color): Float {
            val base = darkScheme.surfaceContainerHigh
            return (color.red - base.red) * (Accent.teal.seed.red - base.red) +
                (color.green - base.green) * (Accent.teal.seed.green - base.green) +
                (color.blue - base.blue) * (Accent.teal.seed.blue - base.blue)
        }
        assertTrue(closeness(high.primaryContainer) >= closeness(low.primaryContainer))
    }

    @Test
    fun readableOnPicksWhiteForDarkSeedsAndInkForLightOnes() {
        assertEquals(Color(0xFFFFFFFF), AccentScheme.readableOn(Color(0xFF301C24)))
        assertEquals(Color(0xFF201A1C), AccentScheme.readableOn(Color(0xFFFFFFFF)))
        assertTrue(AccentScheme.luminance(Color.White) > AccentScheme.luminance(Color.Black))
        // Every accent keeps a legible label on itself.
        Accent.entries.forEach { accent ->
            val on = AccentScheme.readableOn(accent.seed)
            assertTrue(
                on == Color(0xFFFFFFFF) || on == Color(0xFF201A1C),
                "${accent.storageId} resolves to an unexpected on-colour",
            )
        }
    }
}
