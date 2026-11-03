package com.prady.proxmie.data.appearance

import com.prady.proxmie.domain.appearance.Accent
import com.prady.proxmie.domain.appearance.AppearancePreferences
import com.prady.proxmie.domain.appearance.SurfaceStyle
import com.prady.proxmie.domain.appearance.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Holds the appearance record for this run. Every write is normalised first,
 * so the theme can never be handed a record it cannot render. Persistence
 * across restarts is still open: the Flutter app keeps this record beside the
 * theme-mode setting, and this store is the seam that record will land in.
 */
class AppearanceRepository(initial: AppearancePreferences = AppearancePreferences.Default) {
    private val _state = MutableStateFlow(initial.normalised())
    val state: StateFlow<AppearancePreferences> = _state.asStateFlow()

    fun setMode(mode: ThemeMode) = _state.update { it.copy(mode = mode).normalised() }

    fun setAccent(accent: Accent) = _state.update { it.copy(accent = accent).normalised() }

    fun setSurface(surface: SurfaceStyle) = _state.update { it.copy(surface = surface).normalised() }

    fun setContrast(contrast: Float) = _state.update { it.copy(contrast = contrast).normalised() }

    fun setGlassOpacity(opacity: Float) =
        _state.update { it.copy(glassOpacity = opacity).normalised() }

    fun setTextScale(scale: Float) = _state.update { it.copy(textScale = scale).normalised() }

    fun replaceAll(preferences: AppearancePreferences) {
        _state.value = preferences.normalised()
    }
}
