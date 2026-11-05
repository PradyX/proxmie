package com.prady.proxmie.presentation.screens.settings

import com.prady.proxmie.data.appearance.AppearanceRepository
import com.prady.proxmie.domain.appearance.Accent
import com.prady.proxmie.domain.appearance.HomeStyle
import com.prady.proxmie.domain.appearance.SurfaceStyle
import com.prady.proxmie.domain.appearance.ThemeMode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SettingsViewModelTest {

    @Test
    fun controlsWriteThroughToTheAppearanceRecord() = runTest {
        val viewModel = SettingsViewModel(AppearanceRepository())
        viewModel.setMode(ThemeMode.dark)
        viewModel.setAccent(Accent.omarchyTokyoNight)
        viewModel.setSurface(SurfaceStyle.frosted)
        viewModel.setHomeStyle(HomeStyle.rack)
        viewModel.setContrast(1.5f)
        viewModel.setGlassOpacity(0.6f)
        viewModel.setTextScale(2f)
        val state = viewModel.state.value
        assertEquals(ThemeMode.dark, state.mode)
        assertEquals(Accent.omarchyTokyoNight, state.accent)
        assertEquals(SurfaceStyle.frosted, state.surface)
        assertEquals(HomeStyle.rack, state.homeStyle)
        assertEquals(1.5f, state.contrast)
        assertEquals(0.6f, state.glassOpacity)
        assertEquals(2f, state.effectiveTextScale)
    }
}
