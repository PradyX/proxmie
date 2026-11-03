package com.prady.proxmie.presentation.screens.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.data.history.OperationHistoryStore
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.operations.OperationPhase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HistoryUiState(
    val entries: List<HistoryEntry> = emptyList(),
    val phase: OperationPhase? = null,
) {
    val visible: List<HistoryEntry>
        get() = if (phase == null) entries else entries.filter { it.phase == phase }
}

/** The receipt timeline: every guarded mutation this app submitted, newest first. */
class HistoryViewModel(store: OperationHistoryStore) : ViewModel() {
    private val _state = MutableStateFlow(HistoryUiState())
    val state: StateFlow<HistoryUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            store.load()
            store.entries.collect { entries ->
                _state.update { it.copy(entries = entries) }
            }
        }
    }

    fun filter(phase: OperationPhase?) {
        _state.update { it.copy(phase = phase) }
    }
}
