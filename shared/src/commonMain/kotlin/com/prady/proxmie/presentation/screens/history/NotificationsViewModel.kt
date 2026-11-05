package com.prady.proxmie.presentation.screens.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.localMinuteOfDay
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.history.OperationHistoryStore
import com.prady.proxmie.data.notifications.AlertStore
import com.prady.proxmie.data.notifications.NotificationPreferencesStore
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.LiveConnectionState
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.notifications.Alert
import com.prady.proxmie.domain.notifications.AlertCode
import com.prady.proxmie.domain.notifications.AlertEvaluator
import com.prady.proxmie.domain.notifications.AlertObservation
import com.prady.proxmie.domain.notifications.AlertState
import com.prady.proxmie.domain.notifications.NotificationPreferences
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.storage.StorageStatus
import com.prady.proxmie.presentation.screens.inventory.InventoryUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.days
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
 * Produces the alert list the Notifications screen actually renders. It reads
 * the same saved preferences and the same inventory state as their respective
 * screens, evaluates them with [AlertEvaluator], and persists the admitted
 * ledger and watch state. Observation is foreground-only: this view model runs
 * while Notifications is visible, and says so in the UI.
 */
class NotificationsViewModel(
    private val preferencesStore: NotificationPreferencesStore,
    private val alertStore: AlertStore,
    private val historyStore: OperationHistoryStore,
    private val evaluator: AlertEvaluator = AlertEvaluator(),
    private val now: () -> Instant = ::nowInstant,
    private val minuteOfDay: (Instant) -> Int = ::localMinuteOfDay,
) : ViewModel() {
    private val _state = MutableStateFlow(NotificationsUiState())
    val state: StateFlow<NotificationsUiState> = _state.asStateFlow()

    private var connectionId: String? = null
    private var saved: SavedConnection? = null
    private var preferences = NotificationPreferences.Default
    private var alertState = AlertState()
    private var inventoryState = InventoryUiState()
    private var connectionState = LiveConnectionState()
    private var generation = 0
    private var ready = false
    private val saves = Mutex()

    init {
        viewModelScope.launch {
            historyStore.entries.collect { entries ->
                _state.update { it.copy(receipts = entries) }
                evaluate()
            }
        }
    }

    fun bind(connection: SavedConnection?) {
        if (connection?.id != connectionId) {
            connectionId = connection?.id
            saved = connection
            generation++
            ready = false
            preferences = NotificationPreferences.Default
            alertState = AlertState()
            if (connection == null) {
                _state.value = NotificationsUiState()
                return
            }
            _state.value = NotificationsUiState(saved = connection, loading = true)
            val activeGeneration = generation
            val id = connection.id
            viewModelScope.launch {
                val loadedPreferences = preferencesStore.load(id)
                val loadedAlerts = alertStore.load(id)
                historyStore.load()
                if (activeGeneration != generation || connectionId != id) return@launch
                preferences = loadedPreferences
                alertState = loadedAlerts
                ready = true
                _state.update {
                    it.copy(
                        saved = connection,
                        alerts = loadedAlerts.alerts,
                        loading = false,
                        problem = null,
                        receipts = historyStore.entries.value,
                    )
                }
                evaluate()
            }
        } else {
            saved = connection
            _state.update { it.copy(saved = connection) }
        }
    }

    /** Called by the screen when returning from alert preferences. */
    fun reloadPreferences() {
        val id = connectionId ?: return
        if (!ready) return
        val activeGeneration = generation
        viewModelScope.launch {
            val loaded = preferencesStore.load(id)
            if (activeGeneration == generation && connectionId == id && ready) {
                preferences = loaded
                evaluate()
            }
        }
    }

    fun observeConnection(connection: LiveConnectionState) {
        connectionState = connection
        evaluate()
    }

    fun observeInventory(inventory: InventoryUiState) {
        inventoryState = inventory
        evaluate()
    }

    fun filter(phase: OperationPhase?) {
        _state.update { it.copy(phase = phase) }
    }

    private fun evaluate() {
        if (!ready) return
        val id = connectionId ?: return
        val connection = saved ?: return
        val at = now()
        val snapshot = inventoryState.snapshot
        val fresh = inventoryState.fresh &&
            snapshot != null &&
            snapshot.connectionId == id
        val observations = observations(
            connection = connection,
            snapshot = if (fresh) snapshot else null,
            at = at,
        )
        val result = evaluator.evaluate(
            preferences = preferences,
            observations = observations,
            previous = alertState,
            now = at,
            minuteOfDay = minuteOfDay(at),
            resolveMissing = fresh,
        )
        val changed = result.state != alertState
        alertState = result.state
        _state.update {
            it.copy(
                alerts = result.state.alerts,
                evaluatedAt = at,
                problem = null,
            )
        }
        if (changed) persist(id, result.state)
    }

    private fun observations(
        connection: SavedConnection,
        snapshot: LiveInventory?,
        at: Instant,
    ): List<AlertObservation> {
        val result = mutableListOf<AlertObservation>()
        val failure = connectionState.failure
        val connectionCode = when (failure?.problem) {
            ConnectionProblem.certificate,
            ConnectionProblem.certificateChanged,
            -> AlertCode.CertificateReview
            ConnectionProblem.authentication -> AlertCode.ConnectionSignIn
            else -> AlertCode.ConnectionIssue
        }
        result += AlertObservation.Condition(
            key = "connection:${connection.id}",
            code = connectionCode,
            subject = connection.name,
            detail = failure?.message ?: "The server connection is healthy.",
            observedAt = at,
            active = failure != null,
        )

        val inventoryFailure = inventoryState.failure
        result += AlertObservation.Condition(
            key = "inventory:${connection.id}",
            code = AlertCode.InventoryUnavailable,
            subject = connection.name,
            detail = inventoryFailure?.message
                ?: "The last cluster read is available.",
            observedAt = at,
            active = inventoryFailure != null && failure == null,
        )

        if (snapshot != null) {
            snapshot.nodes.forEach { node ->
                if (node.status == NodeStatus.offline) {
                    result += AlertObservation.Condition(
                        key = "node:${connection.id}:${node.name}",
                        code = AlertCode.NodeOffline,
                        subject = node.name,
                        detail = "Node ${node.name} is offline.",
                        observedAt = snapshot.checkedAt,
                    )
                }
                if (preferences.health.resourcePressure && node.status == NodeStatus.online) {
                    node.metrics.cpu?.let { fraction ->
                        result += threshold(
                            key = "cpu:node:${connection.id}:${node.name}",
                            code = AlertCode.CpuPressure,
                            subject = "${node.name} CPU",
                            value = fraction * 100.0,
                            threshold = preferences.health.cpuPercent,
                            observedAt = snapshot.checkedAt,
                            detail = { value, limit ->
                                "Node ${node.name} CPU is at ${rounded(value)}% (alert at $limit%)."
                            },
                        )
                    }
                    node.metrics.memoryFraction?.let { fraction ->
                        result += threshold(
                            key = "memory:node:${connection.id}:${node.name}",
                            code = AlertCode.MemoryPressure,
                            subject = "${node.name} memory",
                            value = fraction * 100.0,
                            threshold = preferences.health.memoryPercent,
                            observedAt = snapshot.checkedAt,
                            detail = { value, limit ->
                                "Node ${node.name} memory is at ${rounded(value)}% (alert at $limit%)."
                            },
                        )
                    }
                }
            }

            if (preferences.health.storagePressure) {
                snapshot.storages.forEach { mount ->
                    if (mount.status != StorageStatus.available) return@forEach
                    val fraction = mount.fraction ?: return@forEach
                    result += threshold(
                        key = "storage:${connection.id}:${mount.target.node}:${mount.target.storage}",
                        code = AlertCode.StoragePressure,
                        subject = "${mount.target.storage} on ${mount.target.node}",
                        value = fraction * 100.0,
                        threshold = preferences.health.storagePercent,
                        observedAt = snapshot.checkedAt,
                        detail = { value, limit ->
                            "${mount.target.storage} is ${rounded(value)}% full (alert at $limit%)."
                        },
                    )
                }
            }

            if (preferences.health.resourcePressure) {
                snapshot.guests
                    .filter { it.status == GuestStatus.running }
                    .forEach { guest ->
                        guest.metrics.cpu?.let { fraction ->
                            result += threshold(
                                key = "cpu:guest:${connection.id}:${guest.routeId}",
                                code = AlertCode.CpuPressure,
                                subject = guest.name,
                                value = fraction * 100.0,
                                threshold = preferences.health.cpuPercent,
                                observedAt = snapshot.checkedAt,
                                detail = { value, limit ->
                                    "${guest.name} CPU is at ${rounded(value)}% (alert at $limit%)."
                                },
                            )
                        }
                        guest.metrics.memoryFraction?.let { fraction ->
                            result += threshold(
                                key = "memory:guest:${connection.id}:${guest.routeId}",
                                code = AlertCode.MemoryPressure,
                                subject = guest.name,
                                value = fraction * 100.0,
                                threshold = preferences.health.memoryPercent,
                                observedAt = snapshot.checkedAt,
                                detail = { value, limit ->
                                    "${guest.name} memory is at ${rounded(value)}% (alert at $limit%)."
                                },
                            )
                        }
                    }
            }
        }

        val cutoff = at - preferences.retentionDays.days
        _state.value.receipts
            .filter { it.at >= cutoff }
            .forEach { entry ->
                occurrence(entry)?.let { result += it }
            }
        return result
    }

    private fun occurrence(entry: HistoryEntry): AlertObservation.Occurrence? {
        val backup = entry.summary == BackupSummary
        val code = when (entry.phase) {
            OperationPhase.failed,
            OperationPhase.rejected,
            -> if (backup) AlertCode.BackupFailed else AlertCode.PowerActionFailed
            OperationPhase.uncertain -> if (backup) {
                AlertCode.BackupUncertain
            } else {
                AlertCode.PowerActionUncertain
            }
            OperationPhase.succeeded -> if (backup) AlertCode.BackupSucceeded else null
            else -> null
        } ?: return null
        val category = if (backup) "backup" else "power"
        return AlertObservation.Occurrence(
            key = "$category:${entry.id}",
            code = code,
            subject = "${entry.guestName} on ${entry.serverName}",
            detail = "${entry.summary} · ${entry.phase.name}",
            observedAt = entry.at,
        )
    }

    private fun threshold(
        key: String,
        code: AlertCode,
        subject: String,
        value: Double,
        threshold: Int,
        observedAt: Instant,
        detail: (Double, Int) -> String,
    ): AlertObservation.Threshold = AlertObservation.Threshold(
        key = key,
        code = code,
        subject = subject,
        detail = detail(value, threshold),
        observedAt = observedAt,
        valuePercent = value,
        thresholdPercent = threshold,
    )

    private fun persist(id: String, state: AlertState) {
        viewModelScope.launch {
            saves.withLock {
                try {
                    alertStore.save(id, state)
                } catch (_: Exception) {
                    _state.update {
                        it.copy(problem = "The alert history could not be saved on this device.")
                    }
                }
            }
        }
    }

    private fun rounded(value: Double): Int = value.roundToInt()

    private companion object {
        const val BackupSummary = "Back up now"
    }
}
