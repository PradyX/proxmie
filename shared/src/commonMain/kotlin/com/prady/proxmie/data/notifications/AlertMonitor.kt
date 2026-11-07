package com.prady.proxmie.data.notifications

import com.prady.proxmie.core.common.DispatcherProvider
import com.prady.proxmie.core.common.Result
import com.prady.proxmie.core.common.localMinuteOfDay
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.companion.BackupEvidenceSource
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.history.OperationHistoryStore
import com.prady.proxmie.data.inventory.InventoryRepository
import com.prady.proxmie.data.inventory.InventorySource
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.LiveConnectionState
import com.prady.proxmie.domain.companion.BackupEvidence
import com.prady.proxmie.domain.companion.BackupEvidenceReason
import com.prady.proxmie.domain.companion.toBackupEvidenceReason
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.notifications.Alert
import com.prady.proxmie.domain.notifications.AlertCode
import com.prady.proxmie.domain.notifications.AlertEvaluator
import com.prady.proxmie.domain.notifications.AlertNotificationDelivery
import com.prady.proxmie.domain.notifications.AlertObservation
import com.prady.proxmie.domain.notifications.AlertState
import com.prady.proxmie.domain.notifications.NotificationPreferences
import com.prady.proxmie.domain.notifications.backupObservations
import com.prady.proxmie.domain.notifications.toNotification
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.storage.StorageStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

data class AlertMonitorState(
    val saved: SavedConnection? = null,
    val alerts: List<Alert> = emptyList(),
    val receipts: List<HistoryEntry> = emptyList(),
    val loading: Boolean = false,
    val evaluatedAt: Instant? = null,
    val problem: String? = null,
    /** Whether the latest monitor tick had a fresh inventory answer. */
    val inventoryFresh: Boolean? = null,
    /** Last backup evidence read for this connection; feeds the backup widget. */
    val backup: BackupEvidence? = null,
)

/** The read side used by the Notifications surface; the monitor owns evaluation. */
interface AlertStream {
    val state: StateFlow<AlertMonitorState>
    fun setVisible(visible: Boolean)
    fun reloadPreferences()
}

/**
 * The single app-wide alert observer.
 *
 * It owns the same [AlertEvaluator] and the same [AlertStore] ledger the
 * foreground Notifications screen renders. Inventory comes from the shared
 * [InventorySource] read coordinator (and therefore the same offline cache and
 * app-wide last-read state) and is only polled while a real session is
 * connected. Newly admitted alerts are persisted
 * before they are handed to the platform delivery seam, so opening
 * Notifications afterwards reads exactly what was announced.
 *
 * This is in-process observation: starting happens at the app root and stopping
 * happens when that root leaves. It does not claim work manager, reboot or
 * force-stop survival.
 */
class AlertMonitor(
    private val live: LiveConnectionController,
    private val inventory: InventorySource,
    private val preferencesStore: NotificationPreferencesStore,
    private val alertStore: AlertStore,
    private val historyStore: OperationHistoryStore,
    private val backupSource: BackupEvidenceSource? = null,
    private val delivery: AlertNotificationDelivery,
    private val evaluator: AlertEvaluator = AlertEvaluator(),
    private val dispatchers: DispatcherProvider,
    private val now: () -> Instant = ::nowInstant,
    private val minuteOfDay: (Instant) -> Int = ::localMinuteOfDay,
    private val pollInterval: Duration = 1.minutes,
    private val inventoryTtl: Duration = InventoryRepository.LiveTtl,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatchers.default),
) : AlertStream {

    private val _state = MutableStateFlow(AlertMonitorState())
    override val state: StateFlow<AlertMonitorState> = _state.asStateFlow()

    private var job: Job? = null
    private var activeId: String? = null
    private var preferences = NotificationPreferences.Default
    private var alertState = AlertState()
    private var generation = 0
    private var ready = false
    private var visible = false
    private var lastConnection = LiveConnectionState()
    private var lastSnapshot: LiveInventory? = null
    private var lastResolveMissing = false
    private var lastInventoryFailure: ConnectionFailure? = null
    private var backupEvidence: BackupEvidence? = null
    private var backupInventory: Instant? = null
    private var backupLoading = false
    private val evaluateMutex = Mutex()

    val isRunning: Boolean get() = job?.isActive == true

    /** One explicit poll, used by deterministic coordination tests. */
    internal suspend fun observeOnce() {
        pollOnce(live.state.value)
    }

    fun start() {
        if (job?.isActive == true) return
        activeId = null
        ready = false
        lastConnection = LiveConnectionState()
        lastSnapshot = null
        lastResolveMissing = false
        lastInventoryFailure = null
        backupEvidence = null
        backupInventory = null
        backupLoading = false
        job = scope.launch {
            launch {
                historyStore.entries.collect { entries ->
                    _state.update { it.copy(receipts = entries) }
                    evaluate(lastConnection, lastSnapshot, lastResolveMissing)
                }
            }
            live.state.collectLatest { connection ->
                lastConnection = connection
                val saved = connection.saved
                if (saved == null) {
                    clear()
                    return@collectLatest
                }
                if (saved.id != activeId) {
                    loadConnection(saved)
                }
                if (connection.connected) {
                    while (isActive) {
                        pollOnce(connection)
                        delay(pollInterval)
                    }
                } else {
                    lastSnapshot = null
                    lastResolveMissing = false
                    lastInventoryFailure = null
                    evaluate(connection, snapshot = null, resolveMissing = false)
                    _state.update { it.copy(inventoryFresh = false) }
                }
            }
        }
    }

    fun stop() {
        generation++
        job?.cancel()
        job = null
        activeId = null
        ready = false
        lastSnapshot = null
        lastResolveMissing = false
        lastInventoryFailure = null
        backupEvidence = null
        backupInventory = null
        backupLoading = false
    }

    override fun setVisible(visible: Boolean) {
        this.visible = visible
    }

    override fun reloadPreferences() {
        val id = activeId ?: return
        if (!ready) return
        scope.launch {
            val loaded = try {
                preferencesStore.load(id)
            } catch (_: Exception) {
                _state.update {
                    it.copy(problem = "The alert preferences could not be read on this device.")
                }
                return@launch
            }
            if (activeId != id) return@launch
            preferences = loaded
            evaluate(lastConnection, lastSnapshot, lastResolveMissing)
        }
    }

    private suspend fun loadConnection(saved: SavedConnection) {
        activeId = saved.id
        ready = false
        generation++
        val activeGeneration = generation
        preferences = NotificationPreferences.Default
        alertState = AlertState()
        lastSnapshot = null
        lastResolveMissing = false
        lastInventoryFailure = null
        backupEvidence = null
        backupInventory = null
        backupLoading = false
        _state.value = AlertMonitorState(saved = saved, loading = true, inventoryFresh = null)
        val loadedPreferences = try {
            preferencesStore.load(saved.id)
        } catch (_: Exception) {
            if (activeGeneration == generation && activeId == saved.id) {
                _state.update {
                    it.copy(
                        loading = false,
                        problem = "The alert preferences could not be read on this device.",
                    )
                }
            }
            return
        }
        val loadedAlerts = try {
            alertStore.load(saved.id)
        } catch (_: Exception) {
            if (activeGeneration == generation && activeId == saved.id) {
                _state.update {
                    it.copy(
                        loading = false,
                        problem = "The alert history could not be read from this device.",
                    )
                }
            }
            return
        }
        historyStore.load()
        if (activeGeneration != generation || activeId != saved.id) return
        preferences = loadedPreferences
        alertState = loadedAlerts
        ready = true
        _state.update {
            it.copy(
                saved = saved,
                alerts = loadedAlerts.alerts,
                loading = false,
                receipts = historyStore.entries.value,
                problem = null,
            )
        }
        evaluate(live.state.value, snapshot = null, resolveMissing = false)
    }

    private suspend fun pollOnce(connection: LiveConnectionState) {
        val saved = connection.saved ?: return
        if (saved.id != activeId) return
        val token = live.activeSession
        val certificate = live.activeCertificate
        if (token == null || certificate == null) {
            lastSnapshot = null
            lastResolveMissing = false
            backupLoading = false
            evaluate(connection, snapshot = null, resolveMissing = false)
            _state.update { it.copy(inventoryFresh = false) }
            return
        }
        val result = try {
            inventory.load(
                connectionId = saved.id,
                address = saved.primary,
                token = token,
                certificate = certificate,
                ttl = inventoryTtl,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (activeId != saved.id) return
        when (result) {
            is Result.Success -> {
                val snapshot = result.data.inventory
                val fresh = !result.data.stale
                if (result.data.stale) {
                    lastSnapshot = null
                    lastResolveMissing = false
                    lastInventoryFailure = null
                } else {
                    lastSnapshot = snapshot
                    lastResolveMissing = true
                    lastInventoryFailure = null
                    readBackup(saved, snapshot)
                }
                evaluate(connection, lastSnapshot, lastResolveMissing)
                _state.update { it.copy(inventoryFresh = fresh) }
            }

            is Result.Error -> {
                lastSnapshot = null
                lastResolveMissing = false
                backupLoading = false
                lastInventoryFailure = ConnectionFailure(
                    ConnectionProblem.response,
                    result.message.asRawString(),
                )
                evaluate(connection, snapshot = null, resolveMissing = false)
                _state.update { it.copy(inventoryFresh = false) }
            }

            is Result.Loading -> Unit
            null -> {
                lastSnapshot = null
                lastResolveMissing = false
                backupLoading = false
                lastInventoryFailure = ConnectionFailure(
                    ConnectionProblem.response,
                    "The cluster read could not be completed.",
                )
                evaluate(connection, snapshot = null, resolveMissing = false)
                _state.update { it.copy(inventoryFresh = false) }
            }
        }
    }

    /**
     * Reads the existing cluster task cache on a fresh inventory tick. A
     * failed read keeps the last evidence as stale so coverage stays visible
     * as unknown; a different connection's answer is ignored.
     */
    private suspend fun readBackup(saved: SavedConnection, snapshot: LiveInventory) {
        val source = backupSource ?: return
        if (backupLoading || backupInventory == snapshot.checkedAt) return
        backupInventory = snapshot.checkedAt
        backupLoading = true
        var failure: ConnectionFailure? = null
        var unreadable = false
        val evidence = try {
            source.read(saved.id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: ConnectionFailure) {
            failure = error
            null
        } catch (_: Exception) {
            unreadable = true
            null
        }
        if (activeId != saved.id) {
            backupLoading = false
            return
        }
        backupLoading = false
        val reason = failure?.problem?.toBackupEvidenceReason()
            ?: if (unreadable) BackupEvidenceReason.unknown else null
        backupEvidence = when {
            evidence != null && evidence.connectionId == saved.id -> evidence
            evidence != null -> backupEvidence
            reason != null -> backupEvidence?.copy(fresh = false, reason = reason)
                ?: BackupEvidence(
                    connectionId = saved.id,
                    checkedAt = nowInstant(),
                    tasks = emptyList(),
                    coverage = emptyList(),
                    fresh = false,
                    reason = reason,
                )
            else -> backupEvidence?.copy(fresh = false)
        }
        _state.update { it.copy(backup = backupEvidence) }
    }

    private suspend fun evaluate(
        connection: LiveConnectionState,
        snapshot: LiveInventory?,
        resolveMissing: Boolean,
    ) {
        val id = activeId ?: return
        if (!ready) return
        if (connection.saved?.id != id) return
        evaluateMutex.withLock {
            if (activeId != id) return
            val saved = connection.saved
            val at = now()
            val observations = observations(saved, connection, snapshot, at)
            val result = evaluator.evaluate(
                preferences = preferences,
                observations = observations,
                previous = alertState,
                now = at,
                minuteOfDay = minuteOfDay(at),
                resolveMissing = resolveMissing,
            )
            val oldIds = alertState.alerts.mapTo(mutableSetOf()) { it.id }
            val newlyAdmitted = result.state.alerts.filter { it.id !in oldIds }
            val changed = result.state != alertState
            alertState = result.state
            _state.update {
                it.copy(
                    saved = saved,
                    alerts = result.state.alerts,
                    loading = false,
                    evaluatedAt = at,
                    problem = null,
                )
            }
            var persisted = true
            if (changed) {
                persisted = try {
                    alertStore.save(id, result.state)
                    true
                } catch (_: Exception) {
                    _state.update {
                        it.copy(problem = "The alert history could not be saved on this device.")
                    }
                    false
                }
            }
            if (persisted && !visible && delivery.supported) {
                newlyAdmitted.forEach { alert ->
                    try {
                        delivery.post(alert.toNotification(id))
                    } catch (_: Exception) {
                        _state.update {
                            it.copy(problem = "A system notification could not be posted.")
                        }
                    }
                }
            }
        }
    }

    private suspend fun clear() {
        generation++
        activeId = null
        ready = false
        preferences = NotificationPreferences.Default
        alertState = AlertState()
        lastSnapshot = null
        lastResolveMissing = false
        lastInventoryFailure = null
        backupEvidence = null
        backupInventory = null
        backupLoading = false
        _state.value = AlertMonitorState()
    }

    private fun observations(
        connection: SavedConnection,
        liveState: LiveConnectionState,
        snapshot: LiveInventory?,
        at: Instant,
    ): List<AlertObservation> {
        val result = mutableListOf<AlertObservation>()
        val failure = liveState.failure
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

        result += AlertObservation.Condition(
            key = "inventory:${connection.id}",
            code = AlertCode.InventoryUnavailable,
            subject = connection.name,
            detail = lastInventoryFailure?.message ?: "The last cluster read is available.",
            observedAt = at,
            active = lastInventoryFailure != null && failure == null,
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

        if (snapshot != null) {
            backupEvidence?.let { evidence ->
                result += backupObservations(connection.id, evidence)
            }
        }

        val cutoff = at - preferences.retentionDays.days
        historyStore.entries.value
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

    private fun rounded(value: Double): Int = value.roundToInt()

    private companion object {
        const val BackupSummary = "Back up now"
    }
}
