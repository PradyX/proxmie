package com.prady.proxmie.presentation.screens.brief

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.data.companion.GuestPinStore
import com.prady.proxmie.domain.companion.GuestPinKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class GuestPinsUiState(
    val connectionId: String? = null,
    val pins: Set<String> = emptySet(),
    val loading: Boolean = false,
    val ready: Boolean = false,
    val problem: String? = null,
)

/**
 * Pin state for one guest detail screen. Pins are shared with Home through
 * the same [GuestPinStore]; this small owner only needs the connection, so
 * the detail page can toggle a pin without binding the whole Home brief.
 */
class GuestPinsViewModel(
    private val store: GuestPinStore,
) : ViewModel() {
    private val _state = MutableStateFlow(GuestPinsUiState())
    val state: StateFlow<GuestPinsUiState> = _state.asStateFlow()

    private val writes = Mutex()
    private var generation = 0

    init {
        viewModelScope.launch {
            store.updates.collect { change ->
                if (change.connectionId == _state.value.connectionId) {
                    _state.update { it.copy(pins = change.pins) }
                }
            }
        }
    }

    fun bind(connectionId: String?) {
        if (connectionId == _state.value.connectionId) return
        val load = ++generation
        if (connectionId == null) {
            _state.value = GuestPinsUiState()
            return
        }
        _state.value = GuestPinsUiState(connectionId = connectionId, loading = true)
        viewModelScope.launch {
            val pins = try {
                store.load(connectionId)
            } catch (_: Exception) {
                null
            }
            if (load != generation || _state.value.connectionId != connectionId) return@launch
            _state.value = GuestPinsUiState(
                connectionId = connectionId,
                pins = pins.orEmpty(),
                loading = false,
                ready = pins != null,
                problem = if (pins == null) "I couldn't read this connection's pins." else null,
            )
        }
    }

    fun toggle(connectionId: String, routeId: String) {
        val key = GuestPinKey(connectionId, routeId).key
        if (GuestPinKey.parse(key) == null) return
        generation++
        val next = if (key in _state.value.pins) {
            _state.value.pins - key
        } else {
            _state.value.pins + key
        }
        _state.update { it.copy(connectionId = connectionId, pins = next, problem = null) }
        viewModelScope.launch {
            writes.withLock {
                try {
                    store.save(connectionId, next)
                } catch (_: Exception) {
                    _state.update { state ->
                        if (state.connectionId == connectionId) {
                            state.copy(
                                problem = "This pin is only in memory; I couldn't " +
                                    "save it to this device.",
                            )
                        } else {
                            state
                        }
                    }
                }
            }
        }
    }
}
