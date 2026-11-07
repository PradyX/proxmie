package com.prady.proxmie.domain.appearance

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AppearancePreferencesTest {

    @Test
    fun theCollectionCarriesThirtyTwoAccents() {
        assertEquals(32, AppearancePreferences.Count)
        assertEquals(32, Accent.entries.map { it.storageId }.toSet().size)
    }

    @Test
    fun storageIdsStayByteCompatibleWithSchemaOne() {
        assertEquals("proxmie", Accent.proxmie.storageId)
        assertEquals("green", Accent.green.storageId)
        assertEquals("omarchy.catppuccin", Accent.omarchyCatppuccin.storageId)
        assertEquals("omarchy.tokyo-night", Accent.omarchyTokyoNight.storageId)
        assertEquals(Accent.proxmie, Accent.byStorageId("proxmie"))
        assertEquals(Accent.omarchyNord, Accent.byStorageId("omarchy.nord"))
        assertEquals(Accent.proxmie, Accent.byStorageId(null))
        assertEquals(Accent.proxmie, Accent.byStorageId("no-such-accent"))
    }

    @Test
    fun bentoIsTheDefaultHomeStyle() {
        assertEquals(HomeStyle.bento, AppearancePreferences.Default.homeStyle)
        assertEquals(HomeStyle.bento, AppearancePreferences().normalised().homeStyle)
    }

    @Test
    fun contrastAndGlassFollowTheFlutterRanges() {
        assertEquals(1f, AppearancePreferences.DefaultContrast)
        assertEquals(2f, AppearancePreferences.MaxContrast)
        assertEquals(0.78f, AppearancePreferences.DefaultGlassOpacity)
        val clamped = AppearancePreferences(contrast = 9f, glassOpacity = 0f, textScale = 9f)
            .normalised()
        assertEquals(2f, clamped.contrast)
        assertEquals(0.5f, clamped.glassOpacity)
        assertEquals(2f, clamped.textScale)
    }

    @Test
    fun anExplicitThemeModeWinsOverTheDevice() {
        assertTrue(AppearancePreferences(mode = ThemeMode.dark).isDark(systemDark = false))
        assertTrue(!AppearancePreferences(mode = ThemeMode.light).isDark(systemDark = true))
    }

    @Test
    fun theSystemModeFollowsTheDevice() {
        assertTrue(AppearancePreferences(mode = ThemeMode.system).isDark(systemDark = true))
        assertTrue(!AppearancePreferences(mode = ThemeMode.system).isDark(systemDark = false))
    }

    @Test
    fun nonFiniteValuesFallBackInsteadOfCrashingTheTheme() {
        val settled = AppearancePreferences(
            contrast = Float.NaN,
            glassOpacity = Float.POSITIVE_INFINITY,
            textScale = Float.NaN,
        ).normalised()
        assertEquals(AppearancePreferences.DefaultContrast, settled.contrast)
        assertEquals(AppearancePreferences.DefaultGlassOpacity, settled.glassOpacity)
        assertEquals(1f, settled.textScale)
    }
}
