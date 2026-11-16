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
import com.prady.proxmie.domain.inventory.ResourceMetrics
import com.prady.proxmie.domain.notifications.Alert
import com.prady.proxmie.domain.notifications.AlertCode
import com.prady.proxmie.domain.notifications.AlertEvaluator
import com.prady.proxmie.domain.notifications.AlertNotificationDelivery
import com.prady.proxmie.domain.notifications.AlertObservation
import com.prady.proxmie.domain.notifications.AlertState
import com.prady.proxmie.domain.notifications.NotificationPreferences
import com.prady.proxmie.domain.notifications.backupAgeObservations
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

    /** Hides one alert until that condition fires again as a new episode. */
    suspend fun dismissAlert(alertId: String) {}

    /** Hides one operation receipt from the list. */
    suspend fun dismissReceipt(receiptId: String) {}

    /** Hides every current alert and everything in history so far. */
    suspend fun clearAll() {}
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
    private val clearStore: NotificationClearStore = NotificationClearStore(null),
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
    private var cleared = NotificationClearState()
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
                    _state.update { it.copy(receipts = visibleReceipts(entries)) }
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

    override suspend fun dismissAlert(alertId: String) {
        val id = activeId ?: return
        if (alertId.isEmpty() || cleared.dismissesAlert(alertId)) return
        cleared = cleared.copy(dismissedAlertIds = cleared.dismissedAlertIds + alertId)
        publishCleared(id)
    }

    override suspend fun dismissReceipt(receiptId: String) {
        val id = activeId ?: return
        if (receiptId.isEmpty() || cleared.dismissesReceipt(receiptId)) return
        cleared = cleared.copy(dismissedReceiptIds = cleared.dismissedReceiptIds + receiptId)
        publishCleared(id)
    }

    override suspend fun clearAll() {
        val id = activeId ?: return
        val at = now()
        cleared = cleared.copy(
            dismissedAlertIds = cleared.dismissedAlertIds +
                alertState.alerts.filter { it.active }.map { it.id },
            dismissedReceiptIds = cleared.dismissedReceiptIds +
                historyStore.entries.value.map { it.id },
            historyClearedAt = at,
        )
        publishCleared(id)
    }

    private suspend fun publishCleared(connectionId: String) {
        try {
            clearStore.save(connectionId, cleared)
        } catch (_: Exception) {
            _state.update {
                it.copy(problem = "The cleared notifications could not be saved on this device.")
            }
        }
        if (activeId != connectionId) return
        _state.update {
            it.copy(
                alerts = visibleAlerts(alertState.alerts),
                receipts = visibleReceipts(historyStore.entries.value),
            )
        }
    }

    private fun visibleAlerts(alerts: List<Alert>): List<Alert> = alerts.filterNot { alert ->
        cleared.dismissesAlert(alert.id) ||
            (!alert.active && cleared.hidesHistory(alert.resolvedAt ?: alert.at))
    }

    private fun visibleReceipts(entries: List<HistoryEntry>): List<HistoryEntry> = entries.filterNot {
        cleared.dismissesReceipt(it.id) || cleared.hidesHistory(it.at)
    }

    private suspend fun loadConnection(saved: SavedConnection) {
        activeId = saved.id
        ready = false
        generation++
        val activeGeneration = generation
        preferences = NotificationPreferences.Default
        alertState = AlertState()
        cleared = NotificationClearState()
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
        val loadedClear = try {
            clearStore.load(saved.id)
        } catch (_: Exception) {
            NotificationClearState()
        }
        if (activeGeneration != generation || activeId != saved.id) return
        preferences = loadedPreferences
        alertState = loadedAlerts
        cleared = loadedClear
        ready = true
        _state.update {
            it.copy(
                saved = saved,
                alerts = visibleAlerts(loadedAlerts.alerts),
                loading = false,
                receipts = visibleReceipts(historyStore.entries.value),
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
                    alerts = visibleAlerts(result.state.alerts),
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
        cleared = NotificationClearState()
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
            val samples = preferences.health.samples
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
            }

            snapshot.storages.forEach { mount ->
                val subject = "${mount.target.storage} on ${mount.target.node}"
                val source =
                    "storage:${connection.id}:${mount.target.node}:${mount.target.storage}"
                result += AlertObservation.Health(
                    key = "$source:availability",
                    code = when (mount.status) {
                        StorageStatus.available -> AlertCode.StorageAvailable
                        StorageStatus.unavailable -> AlertCode.StorageUnavailable
                        StorageStatus.unknown -> AlertCode.StorageUnknown
                    },
                    subject = subject,
                    detail = when (mount.status) {
                        StorageStatus.available -> "$subject reported available."
                        StorageStatus.unavailable -> "$subject reported unavailable."
                        else -> "$subject did not report a usable state."
                    },
                    observedAt = snapshot.checkedAt,
                    initialCode = AlertCode.StorageAvailable,
                    initialEvent = true,
                    confirmations = samples,
                )
                if (preferences.health.storagePressure) {
                    val fraction = mount.fraction
                        ?.takeIf {
                            mount.status == StorageStatus.available &&
                                it.isFinite() &&
                                it >= 0.0
                        }
                    result += metricObservation(
                        key = "$source:pressure",
                        pressure = AlertCode.StoragePressure,
                        normal = AlertCode.StorageNormal,
                        fraction = fraction,
                        subject = subject,
                        threshold = preferences.health.storagePercent,
                        samples = samples,
                        observedAt = snapshot.checkedAt,
                    )
                }
            }

            if (preferences.health.resourcePressure) {
                snapshot.nodes.forEach { node ->
                    // Flutter reads an empty metric set for a node that is not
                    // online, so its pressure sources become unknown instead of
                    // silently disappearing.
                    val metrics = if (node.status == NodeStatus.online) {
                        node.metrics
                    } else {
                        ResourceMetrics()
                    }
                    result += metricObservation(
                        key = "cpu:node:${connection.id}:${node.name}",
                        pressure = AlertCode.CpuPressure,
                        normal = AlertCode.CpuNormal,
                        fraction = metrics.cpu,
                        subject = "${node.name} CPU",
                        threshold = preferences.health.cpuPercent,
                        samples = samples,
                        observedAt = snapshot.checkedAt,
                    )
                    result += metricObservation(
                        key = "memory:node:${connection.id}:${node.name}",
                        pressure = AlertCode.MemoryPressure,
                        normal = AlertCode.MemoryNormal,
                        fraction = metrics.memoryFraction,
                        subject = "${node.name} memory",
                        threshold = preferences.health.memoryPercent,
                        samples = samples,
                        observedAt = snapshot.checkedAt,
                    )
                }
                snapshot.guests.filter { !it.template }.forEach { guest ->
                    val metrics = if (guest.status == GuestStatus.running) {
                        guest.metrics
                    } else {
                        ResourceMetrics()
                    }
                    result += metricObservation(
                        key = "cpu:guest:${connection.id}:${guest.routeId}",
                        pressure = AlertCode.CpuPressure,
                        normal = AlertCode.CpuNormal,
                        fraction = metrics.cpu,
                        subject = guest.name,
                        threshold = preferences.health.cpuPercent,
                        samples = samples,
                        observedAt = snapshot.checkedAt,
                    )
                    result += metricObservation(
                        key = "memory:guest:${connection.id}:${guest.routeId}",
                        pressure = AlertCode.MemoryPressure,
                        normal = AlertCode.MemoryNormal,
                        fraction = metrics.memoryFraction,
                        subject = guest.name,
                        threshold = preferences.health.memoryPercent,
                        samples = samples,
                        observedAt = snapshot.checkedAt,
                    )
                }
            }

            snapshot.guests.filter { !it.template }.forEach { guest ->
                if (guest.routeId in preferences.health.stateGuests) {
                    result += AlertObservation.Health(
                        key = "guest:${connection.id}:${guest.routeId}",
                        code = when (guest.status) {
                            GuestStatus.running -> AlertCode.GuestRunning
                            GuestStatus.stopped -> AlertCode.GuestStopped
                            GuestStatus.unknown -> AlertCode.GuestUnknown
                        },
                        subject = guest.name,
                        detail = "${guest.name} was observed ${guest.status.name} on " +
                            "${guest.node}. No cause is inferred.",
                        observedAt = snapshot.checkedAt,
                        confirmations = samples,
                    )
                }
            }

            // A source that had a checkpoint but is no longer visible gets a
            // silent unknown tombstone: the prior alert resolves and no new
            // event claims a recovery nobody observed.
            val visible = result.mapTo(mutableSetOf()) { it.key }
            alertState.watches.values
                .filter { it.checkpointed && it.key !in visible }
                .forEach { watch ->
                    val unknown = tombstoneCode(watch.key, connection.id) ?: return@forEach
                    result += AlertObservation.Health(
                        key = watch.key,
                        code = unknown,
                        subject = connection.name,
                        detail = "An earlier health source is no longer visible. " +
                            "Its last state is unknown.",
                        observedAt = snapshot.checkedAt,
                        silent = true,
                    )
                }
        }

        if (snapshot != null) {
            backupEvidence?.let { evidence ->
                result += backupObservations(connection.id, evidence)
                result += backupAgeObservations(
                    connectionId = connection.id,
                    inventory = snapshot,
                    preferences = preferences,
                    evidence = evidence,
                    now = at,
                )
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

    /**
     * One pressure source. A valid reading becomes a threshold observation the
     * evaluator turns into pressure or normal; a missing or invalid reading is
     * an explicit unknown that can never report recovery.
     */
    private fun metricObservation(
        key: String,
        pressure: AlertCode,
        normal: AlertCode,
        fraction: Double?,
        subject: String,
        threshold: Int,
        samples: Int,
        observedAt: Instant,
    ): AlertObservation {
        val valid = fraction?.takeIf { it.isFinite() && it >= 0.0 }
        return if (valid == null) {
            AlertObservation.Health(
                key = key,
                code = AlertCode.MetricUnknown,
                subject = subject,
                detail = "$subject is unavailable or invalid. A missing metric " +
                    "cannot report recovery.",
                observedAt = observedAt,
                initialCode = normal,
                initialEvent = true,
                confirmations = samples,
            )
        } else {
            AlertObservation.Threshold(
                key = key,
                code = pressure,
                subject = subject,
                detail = "$subject is at ${rounded(valid * 100.0)}% " +
                    "(alert at $threshold%). Missing or stale metrics cannot " +
                    "report recovery.",
                observedAt = observedAt,
                valuePercent = valid * 100.0,
                thresholdPercent = threshold,
                normalCode = normal,
            )
        }
    }

    private fun tombstoneCode(key: String, connectionId: String): AlertCode? = when {
        key.startsWith("guest:$connectionId:") -> AlertCode.GuestUnknown
        key.startsWith("storage:$connectionId:") && key.endsWith(":availability") ->
            AlertCode.StorageUnknown
        key.startsWith("storage:$connectionId:") -> AlertCode.MetricUnknown
        key.startsWith("cpu:") || key.startsWith("memory:") -> AlertCode.MetricUnknown
        else -> null
    }

    private fun rounded(value: Double): Int = value.roundToInt()

    private companion object {
        const val BackupSummary = "Back up now"
    }
}
