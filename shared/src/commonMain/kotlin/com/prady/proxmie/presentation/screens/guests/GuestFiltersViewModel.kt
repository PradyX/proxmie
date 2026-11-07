package com.prady.proxmie.presentation.screens.guests

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.data.companion.GuestFilterStore
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.inventory.GuestStateFilter
import com.prady.proxmie.domain.inventory.SavedGuestFilter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class GuestFiltersUiState(
    val connectionId: String? = null,
    val filters: List<SavedGuestFilter> = emptyList(),
    val ready: Boolean = false,
)

/**
 * Port of Flutter's `GuestFiltersController`: presets stay a shortlist (20),
 * nothing is reported until this connection's stored list has loaded, a save
 * made while the read is in flight wins, and a failed write leaves the
 * in-memory list intact (persistence retries on the next change).
 */
class GuestFiltersViewModel(
    private val store: GuestFilterStore,
) : ViewModel() {
    private val _state = MutableStateFlow(GuestFiltersUiState())
    val state: StateFlow<GuestFiltersUiState> = _state.asStateFlow()

    private var generation = 0
    private var commits = 0

    fun bind(connectionId: String?) {
        if (connectionId == _state.value.connectionId) return
        val load = ++generation
        if (connectionId == null) {
            _state.value = GuestFiltersUiState()
            return
        }
        val commitsBefore = commits
        _state.value = GuestFiltersUiState(connectionId = connectionId)
        viewModelScope.launch {
            val filters = try {
                store.load(connectionId)
            } catch (_: Exception) {
                emptyList()
            }
            if (load != generation || _state.value.connectionId != connectionId) return@launch
            if (commits != commitsBefore) {
                // A user action that committed while this read was in flight
                // wins; the older stored value must not clobber it.
                _state.update { it.copy(ready = true) }
                return@launch
            }
            _state.update { it.copy(filters = filters, ready = true) }
        }
    }

    fun add(name: String, kind: GuestKind?, state: GuestStateFilter) {
        val connectionId = _state.value.connectionId ?: return
        if (_state.value.filters.size >= MaxFilters) return
        val filter = SavedGuestFilter.parse(name, kind, state) ?: return
        commit(connectionId, _state.value.filters + filter)
    }

    fun remove(id: String) {
        val connectionId = _state.value.connectionId ?: return
        commit(connectionId, _state.value.filters.filterNot { it.id == id })
    }

    private fun commit(connectionId: String, filters: List<SavedGuestFilter>) {
        commits++
        _state.value = _state.value.copy(filters = filters, ready = true)
        viewModelScope.launch {
            try {
                store.save(connectionId, filters)
            } catch (_: Exception) {
                // The in-memory list stays; the next change tries again.
            }
        }
    }

    companion object {
        /** Presets stay a shortlist; the UI is a chip row, not a library. */
        const val MaxFilters = 20
    }
}
