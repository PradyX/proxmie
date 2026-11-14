package com.prady.proxmie.presentation.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.data.appearance.AppearanceRepository
import com.prady.proxmie.data.connections.ConnectionRemover
import com.prady.proxmie.domain.appearance.Accent
import com.prady.proxmie.domain.appearance.AppearancePreferences
import com.prady.proxmie.domain.appearance.HomeStyle
import com.prady.proxmie.domain.appearance.SurfaceStyle
import com.prady.proxmie.domain.appearance.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ConnectionRemovalState(
    val removing: Boolean = false,
    val error: String? = null,
    val removed: Boolean = false,
)

/** Settings owns the appearance record and the one saved connection's removal. */
class SettingsViewModel(
    private val appearance: AppearanceRepository,
    private val remover: ConnectionRemover,
) : ViewModel() {
    val state: StateFlow<AppearancePreferences> = appearance.state
    private val _removal = MutableStateFlow(ConnectionRemovalState())
    val removal: StateFlow<ConnectionRemovalState> = _removal.asStateFlow()

    init {
        viewModelScope.launch {
            appearance.load()
        }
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

    /** Consumes the one-shot success so returning to Settings does not navigate again. */
    fun consumeRemovalResult() {
        if (_removal.value.removed) _removal.value = ConnectionRemovalState()
    }

    /** Removes the saved profile only after its local records are gone. */
    fun removeConnection() {
        if (_removal.value.removing || _removal.value.removed) return
        _removal.value = ConnectionRemovalState(removing = true)
        viewModelScope.launch {
            val failure = remover.remove()
            _removal.value = if (failure == null) {
                ConnectionRemovalState(removed = true)
            } else {
                ConnectionRemovalState(error = failure.message)
            }
        }
    }
}
