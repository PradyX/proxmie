package com.prady.proxmie.presentation.screens.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.data.notifications.AlertMonitorState
import com.prady.proxmie.data.notifications.AlertStream
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.notifications.Alert
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.Instant

data class NotificationsUiState(
    val saved: SavedConnection? = null,
    val alerts: List<Alert> = emptyList(),
    val receipts: List<HistoryEntry> = emptyList(),
    val loading: Boolean = false,
    val evaluatedAt: Instant? = null,
    val problem: String? = null,
) {
    val activeAlerts: List<Alert> get() = alerts.filter { it.active }
    val resolvedAlerts: List<Alert> get() = alerts.filterNot { it.active }
}

/**
 * Presents the app-wide [AlertStream] on the Notifications surface. The monitor
 * has already applied whatever the user cleared, so this list is what the bell
 * counts as well; clearing here is display state, never a deleted audit record.
 */
class NotificationsViewModel(
    private val alerts: AlertStream,
) : ViewModel() {
    val state: StateFlow<NotificationsUiState> = alerts.state
        .map { monitor -> monitor.toUiState() }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = alerts.state.value.toUiState(),
        )

    fun setVisible(visible: Boolean) {
        alerts.setVisible(visible)
    }

    /** Called when opening Notifications or returning from alert preferences. */
    fun reloadPreferences() {
        alerts.reloadPreferences()
    }

    fun dismissAlert(alertId: String) {
        viewModelScope.launch { alerts.dismissAlert(alertId) }
    }

    fun dismissReceipt(receiptId: String) {
        viewModelScope.launch { alerts.dismissReceipt(receiptId) }
    }

    fun clearAll() {
        viewModelScope.launch { alerts.clearAll() }
    }
}

private fun AlertMonitorState.toUiState() = NotificationsUiState(
    saved = saved,
    alerts = alerts,
    receipts = receipts,
    loading = loading,
    evaluatedAt = evaluatedAt,
    problem = problem,
)
