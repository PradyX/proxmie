package com.prady.proxmie.presentation.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.data.appearance.AppearanceRepository
import com.prady.proxmie.domain.appearance.Accent
import com.prady.proxmie.domain.appearance.AppearancePreferences
import com.prady.proxmie.domain.appearance.HomeStyle
import com.prady.proxmie.domain.appearance.SurfaceStyle
import com.prady.proxmie.domain.appearance.ThemeMode
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Settings owns one thing: the appearance record, normalised on every write. */
class SettingsViewModel(private val appearance: AppearanceRepository) : ViewModel() {
    val state: StateFlow<AppearancePreferences> = appearance.state

    init {
        viewModelScope.launch { appearance.load() }
    }

    private fun save() {
        viewModelScope.launch { appearance.persist() }
    }

    fun setMode(mode: ThemeMode) {
        appearance.setMode(mode)
        save()
    }

    fun setAccent(accent: Accent) {
        appearance.setAccent(accent)
        save()
    }

    fun setSurface(surface: SurfaceStyle) {
        appearance.setSurface(surface)
        save()
    }

    fun setHomeStyle(style: HomeStyle) {
        appearance.setHomeStyle(style)
        save()
    }

    fun setContrast(contrast: Float) {
        appearance.setContrast(contrast)
        save()
    }

    fun setGlassOpacity(opacity: Float) {
        appearance.setGlassOpacity(opacity)
        save()
    }

    fun setTextScale(scale: Float) {
        appearance.setTextScale(scale)
        save()
    }
}
