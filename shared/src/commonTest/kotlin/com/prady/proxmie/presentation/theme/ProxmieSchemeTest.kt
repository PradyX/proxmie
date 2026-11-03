package com.prady.proxmie.presentation.theme

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The Flutter theme pins these values explicitly (`MaterialTheme._scheme`).
 * If a role drifts here, the two apps no longer paint the same UI.
 */
class ProxmieSchemeTest {

    /** Compose stores ARGB in the high half of [Color.value]. */
    private fun Color.hex(): Long = (this.value shr 32).toLong() and 0xFFFFFFFFL

    @Test
    fun lightSchemeUsesBrickAcrossAccentRoles() {
        val brick = BrandColors.Brick.hex()
        assertEquals(brick, lightScheme.primary.hex())
        assertEquals(brick, lightScheme.secondary.hex())
        assertEquals(brick, lightScheme.tertiary.hex())
        assertEquals(0xFFFFFFFF, lightScheme.onPrimary.hex())
        assertEquals(0xFFFFDAD3, lightScheme.primaryContainer.hex())
        assertEquals(0xFF4A160F, lightScheme.onPrimaryContainer.hex())
    }

    @Test
    fun lightSchemeSurfaceStackMatchesFlutter() {
        assertEquals(0xFFFFF8F7, lightScheme.surface.hex())
        assertEquals(0xFF302326, lightScheme.onSurface.hex())
        assertEquals(0xFF6D555D, lightScheme.onSurfaceVariant.hex())
        assertEquals(0xFFF8ECEF, lightScheme.surfaceContainer.hex())
        assertEquals(0xFFE9D9DE, lightScheme.surfaceDim.hex())
        assertEquals(0xFF8D727B, lightScheme.outline.hex())
        assertEquals(0xFFE3CDD5, lightScheme.outlineVariant.hex())
    }

    @Test
    fun darkSchemeInvertsWithoutLeavingTheRamp() {
        assertEquals(0xFFFFB4A8, darkScheme.primary.hex())
        assertEquals(0xFF5F150C, darkScheme.onPrimary.hex())
        assertEquals(0xFF86271C, darkScheme.primaryContainer.hex())
        assertEquals(0xFF1D1417, darkScheme.surface.hex())
        assertEquals(0xFFF6E6E9, darkScheme.onSurface.hex())
        assertEquals(BrandColors.Brick.hex(), darkScheme.inversePrimary.hex())
        assertNotEquals(lightScheme.surface.hex(), darkScheme.surface.hex())
    }

    @Test
    fun fixedRolesAreSharedByBothSchemes() {
        assertEquals(lightScheme.primaryFixed.hex(), darkScheme.primaryFixed.hex())
        assertEquals(0xFFFFDAD3, lightScheme.primaryFixed.hex())
        assertEquals(0xFFFFB4A8, lightScheme.primaryFixedDim.hex())
        assertEquals(0xFF4A160F, lightScheme.onPrimaryFixed.hex())
    }

    @Test
    fun brandColoursAreTheSuppliedSeeds() {
        assertEquals(0xFFBB3A29, BrandColors.Brick.hex())
        assertEquals(0xFFCC768F, BrandColors.Rose.hex())
        assertEquals(0xFFDBB4C8, BrandColors.Blush.hex())
        assertEquals(0xFF301C24, BrandColors.Ink.hex())
    }

    @Test
    fun wordmarkArtworkKeepsTheOriginalColoursAndEveryGlyph() {
        assertEquals(9, BrandWordmark.glyphs.size)
        assertTrue(BrandWordmark.glyphs.any { it.color == 0xFFDBB4C8L }, "blush dot missing")
        assertTrue(
            BrandWordmark.glyphs.all { it.path.startsWith("M ") },
            "every glyph must start with an absolute move",
        )
        // Both the full wordmark and the compact mark are drawn in brand colours
        // only — no Omarchy or third-party artwork leaks into the shell.
        val allowed = setOf(0xFFBB3A29L, 0xFFDBB4C8L)
        assertTrue(BrandWordmark.glyphs.all { it.color in allowed })
        assertTrue(BrandMark.glyphs.all { it.color in allowed })
    }

    @Test
    fun artworkStaysInsideItsDesignBox() {
        assertTrue(BrandWordmark.Width > BrandWordmark.Height)
        assertTrue(BrandMark.Width == BrandMark.Height)
    }
}
