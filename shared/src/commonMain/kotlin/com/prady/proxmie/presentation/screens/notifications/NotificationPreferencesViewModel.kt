package com.prady.proxmie.presentation.screens.notifications

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.data.notifications.AlertStream
import com.prady.proxmie.data.notifications.NotificationPreferencesStore
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.notifications.NotificationPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class NotificationPreferencesUiState(
    val saved: SavedConnection? = null,
    val preferences: NotificationPreferences = NotificationPreferences.Default,
    val loading: Boolean = false,
    val ready: Boolean = false,
    val problem: String? = null,
)

/**
 * Loads the active server's alert record and writes every change straight back
 * to the local preference store. Saves are serialised so a fast sequence of
 * taps cannot leave an older record last. A read or write failure disables the
 * controls rather than letting the page show defaults that were never stored.
 */
class NotificationPreferencesViewModel(
    private val store: NotificationPreferencesStore,
    private val alerts: AlertStream,
) : ViewModel() {
    private val _state = MutableStateFlow(NotificationPreferencesUiState())
    val state: StateFlow<NotificationPreferencesUiState> = _state.asStateFlow()

    private var connectionId: String? = null
    private var loadGeneration = 0
    private val saves = Mutex()

    fun bind(saved: SavedConnection?) {
        val nextId = saved?.id
        if (nextId == connectionId) {
            _state.update { it.copy(saved = saved) }
            return
        }
        connectionId = nextId
        loadGeneration++
        if (nextId == null) {
            _state.value = NotificationPreferencesUiState()
            return
        }
        _state.value = NotificationPreferencesUiState(saved = saved, loading = true)
        val generation = loadGeneration
        viewModelScope.launch {
            val loaded = try {
                store.load(nextId)
            } catch (_: Exception) {
                if (generation == loadGeneration && connectionId == nextId) {
                    _state.update {
                        it.copy(
                            loading = false,
                            ready = false,
                            problem = "The preferences could not be read from this device.",
                        )
                    }
                }
                return@launch
            }
            if (generation == loadGeneration && connectionId == nextId) {
                _state.update {
                    it.copy(preferences = loaded, loading = false, ready = true, problem = null)
                }
            }
        }
    }

    /** Every control writes through here, so normalisation cannot be skipped. */
    fun update(preferences: NotificationPreferences) {
        if (!_state.value.ready) return
        val next = preferences.normalised()
        _state.update { it.copy(preferences = next, problem = null) }
        val id = connectionId ?: return
        viewModelScope.launch {
            try {
                saves.withLock { store.save(id, next) }
                // The monitor is app-wide; apply the saved record immediately
                // instead of waiting for the screen to be reopened.
                alerts.reloadPreferences()
            } catch (_: Exception) {
                if (connectionId == id) {
                    _state.update {
                        it.copy(problem = "The preference could not be saved on this device.")
                    }
                }
            }
        }
    }
}
