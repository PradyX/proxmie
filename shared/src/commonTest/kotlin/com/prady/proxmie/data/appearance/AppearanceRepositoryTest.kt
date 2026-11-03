package com.prady.proxmie.data.appearance

import com.prady.proxmie.domain.appearance.Accent
import com.prady.proxmie.domain.appearance.AppearancePreferences
import com.prady.proxmie.domain.appearance.SurfaceStyle
import com.prady.proxmie.domain.appearance.ThemeMode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AppearanceRepositoryTest {

    @Test
    fun writesAreNormalisedBeforeTheyReachTheTheme() = runTest {
        val repository = AppearanceRepository()
        repository.setAccent(Accent.omarchyGruvbox)
        repository.setMode(ThemeMode.dark)
        repository.setSurface(SurfaceStyle.frosted)
        repository.setContrast(99f)
        repository.setGlassOpacity(-1f)
        repository.setTextScale(3f)
        val state = repository.state.value
        assertEquals(Accent.omarchyGruvbox, state.accent)
        assertEquals(ThemeMode.dark, state.mode)
        assertEquals(SurfaceStyle.frosted, state.surface)
        assertEquals(AppearancePreferences.MaxContrast, state.contrast)
        assertEquals(AppearancePreferences.MinGlassOpacity, state.glassOpacity)
        assertEquals(AppearancePreferences.MaxTextScale, state.textScale)
    }

    @Test
    fun aWholeRecordReplacesTheCurrentOne() = runTest {
        val repository = AppearanceRepository()
        repository.replaceAll(AppearancePreferences(mode = ThemeMode.light, accent = Accent.amber))
        assertEquals(ThemeMode.light, repository.state.value.mode)
        assertEquals(Accent.amber, repository.state.value.accent)
    }
}
