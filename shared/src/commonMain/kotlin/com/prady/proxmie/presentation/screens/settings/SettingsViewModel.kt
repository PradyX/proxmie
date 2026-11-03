package com.prady.proxmie.presentation.screens.settings

import androidx.lifecycle.ViewModel
import com.prady.proxmie.data.appearance.AppearanceRepository
import com.prady.proxmie.domain.appearance.Accent
import com.prady.proxmie.domain.appearance.AppearancePreferences
import com.prady.proxmie.domain.appearance.SurfaceStyle
import com.prady.proxmie.domain.appearance.ThemeMode
import kotlinx.coroutines.flow.StateFlow

/** Settings owns one thing: the appearance record, normalised on every write. */
class SettingsViewModel(private val appearance: AppearanceRepository) : ViewModel() {
    val state: StateFlow<AppearancePreferences> = appearance.state

    fun setMode(mode: ThemeMode) = appearance.setMode(mode)
    fun setAccent(accent: Accent) = appearance.setAccent(accent)
    fun setSurface(surface: SurfaceStyle) = appearance.setSurface(surface)
    fun setContrast(contrast: Float) = appearance.setContrast(contrast)
    fun setGlassOpacity(opacity: Float) = appearance.setGlassOpacity(opacity)
    fun setTextScale(scale: Float) = appearance.setTextScale(scale)
}
