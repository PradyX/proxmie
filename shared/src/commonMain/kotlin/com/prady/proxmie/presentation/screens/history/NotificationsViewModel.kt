package com.prady.proxmie.presentation.screens.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.data.notifications.AlertMonitorState
import com.prady.proxmie.data.notifications.AlertStream
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.notifications.Alert
import com.prady.proxmie.domain.operations.OperationPhase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlin.time.Instant

data class NotificationsUiState(
    val saved: SavedConnection? = null,
    val alerts: List<Alert> = emptyList(),
    val receipts: List<HistoryEntry> = emptyList(),
    val phase: OperationPhase? = null,
    val loading: Boolean = false,
    val evaluatedAt: Instant? = null,
    val problem: String? = null,
) {
    val activeAlerts: List<Alert> get() = alerts.filter { it.active }
    val resolvedAlerts: List<Alert> get() = alerts.filterNot { it.active }
    val visibleReceipts: List<HistoryEntry>
        get() = if (phase == null) receipts else receipts.filter { it.phase == phase }
}

/**
 * Presents the app-wide [AlertStream] on the Notifications surface. It no
 * longer owns an evaluator or a polling loop: the shared monitor has already
 * evaluated every alert, persisted it, and posted OS delivery when appropriate.
 */
class NotificationsViewModel(
    private val alerts: AlertStream,
) : ViewModel() {
    private val phase = MutableStateFlow<OperationPhase?>(null)

    val state: StateFlow<NotificationsUiState> = combine(alerts.state, phase) { monitor, selected ->
        monitor.toUiState(selected)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = alerts.state.value.toUiState(null),
    )

    fun filter(phase: OperationPhase?) {
        this.phase.update { phase }
    }

    fun setVisible(visible: Boolean) {
        alerts.setVisible(visible)
    }

    /** Called when opening Notifications or returning from alert preferences. */
    fun reloadPreferences() {
        alerts.reloadPreferences()
    }
}

private fun AlertMonitorState.toUiState(phase: OperationPhase?) = NotificationsUiState(
    saved = saved,
    alerts = alerts,
    receipts = receipts,
    phase = phase,
    loading = loading,
    evaluatedAt = evaluatedAt,
    problem = problem,
)
