package com.prady.proxmie.data.notifications

import com.prady.proxmie.core.common.DispatcherProvider
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.notifications.AlertBackgroundReport
import com.prady.proxmie.domain.notifications.AlertBackgroundScheduler
import com.prady.proxmie.domain.notifications.AlertDeliveryPreferences
import com.prady.proxmie.domain.notifications.AlertNotificationDelivery
import com.prady.proxmie.domain.notifications.AlertPlatformCapabilities
import com.prady.proxmie.domain.connections.LiveConnectionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class AlertDeliveryState(
    val preferences: AlertDeliveryPreferences = AlertDeliveryPreferences(),
    val capabilities: AlertPlatformCapabilities = AlertPlatformCapabilities(
        systemAlerts = false,
        periodicWorker = false,
        whileRunningMonitor = false,
    ),
    val ready: Boolean = false,
    val supported: Boolean = false,
    val permission: Boolean = false,
    val busy: Boolean = false,
    val backgroundScheduled: Boolean = false,
    /** Last check record for the current saved server, if one was ever persisted. */
    val lastCheck: AlertBackgroundReport? = null,
    /** The persisted check status could not be read; Refresh status can retry. */
    val checkStatusError: Boolean = false,
    val problem: String? = null,
)

/** Hides a report that belongs to a different saved server. */
fun AlertDeliveryState.lastCheckFor(connectionId: String?): AlertBackgroundReport? =
    lastCheck?.takeIf { connectionId != null && it.connectionId == connectionId }

/**
 * Restores and edits the system-delivery record, requests permission when the
 * user turns delivery on, and keeps the platform schedule in step. It is
 * app-wide so the preference page, Android worker and monitor observe one
 * state; the monitor itself only posts through the persisted gate.
 */
class AlertDeliveryController(
    private val store: AlertDeliveryStore,
    private val native: AlertNotificationDelivery,
    private val live: LiveConnectionController,
    private val scheduler: AlertBackgroundScheduler,
    private val reports: AlertBackgroundReportStore,
    private val capabilities: AlertPlatformCapabilities,
    private val dispatchers: DispatcherProvider,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatchers.default),
) {
    private val _state = MutableStateFlow(
        AlertDeliveryState(
            capabilities = capabilities,
            supported = native.supported,
        ),
    )
    val state: StateFlow<AlertDeliveryState> = _state.asStateFlow()

    private var observer: Job? = null
    private var seenConnection: String? = null
    private var seenConnected = false
    private var restored = false
    private val writes = Mutex()
    private val restoreLock = Mutex()

    fun start() {
        if (observer?.isActive == true) return
        observer = scope.launch {
            live.state.collectLatest { connection -> onConnection(connection) }
        }
        scope.launch { restore() }
    }

    fun stop() {
        observer?.cancel()
        observer = null
    }

    suspend fun restore() {
        if (restored) return
        restoreLock.withLock {
            if (restored) return
            _state.value = _state.value.copy(busy = true)
            val preferences = try {
                store.load()
            } catch (_: Exception) {
                _state.value = _state.value.copy(
                    busy = false,
                    ready = false,
                    problem = "System alert settings could not be read. Saved records are preserved; delivery stays off.",
                )
                return
            }
            val permission = readPermission()
            _state.value = _state.value.copy(
                preferences = preferences,
                ready = true,
                permission = permission,
                busy = false,
                backgroundScheduled = if (capabilities.periodicWorker) {
                    false
                } else {
                    preferences.backgroundEnabled
                },
                problem = null,
            )
            restored = true
            val saved = live.state.value.saved
            if (saved != null) adopt(saved)
            repairSchedule()
            refreshCheckStatus()
        }
    }

    suspend fun retryRestore() {
        if (_state.value.busy || _state.value.ready) return
        restored = false
        restore()
    }

    suspend fun setEnabled(enabled: Boolean) {
        if (!_state.value.ready || !native.supported) return
        writes.withLock {
            val saved = live.state.value.saved
            if (enabled && (saved == null || !saved.autoConnect)) return
            val before = _state.value.preferences
            val next = before.copy(
                connectionId = saved?.id ?: before.connectionId,
                enabled = enabled,
                backgroundGeneration = before.backgroundGeneration,
            )
            _state.value = _state.value.copy(preferences = next, busy = true, problem = null)
            try {
                store.save(next)
                if (!enabled) native.cancelAll()
                val permission = if (enabled) requestPermission() else _state.value.permission
                _state.value = _state.value.copy(
                    permission = permission,
                    busy = false,
                    backgroundScheduled = if (capabilities.periodicWorker) {
                        _state.value.backgroundScheduled
                    } else {
                        next.backgroundEnabled
                    },
                )
            } catch (_: Exception) {
                val off = AlertDeliveryPreferences(connectionId = next.connectionId)
                runCatching { store.save(off) }
                runCatching { native.cancelAll() }
                _state.value = _state.value.copy(
                    preferences = off,
                    busy = false,
                    backgroundScheduled = false,
                    problem = "The setting could not be verified. Delivery is off in this session; retry saving Off before quitting.",
                )
            }
        }
    }

    suspend fun setBackgroundEnabled(enabled: Boolean) {
        if (!_state.value.ready || !capabilities.backgroundReads) return
        writes.withLock {
            val saved = live.state.value.saved
            if (enabled && (saved == null || !saved.autoConnect)) return
            val before = _state.value.preferences
            val next = before.copy(
                connectionId = saved?.id ?: before.connectionId,
                enabled = if (enabled) true else before.enabled,
                backgroundEnabled = enabled,
                backgroundGeneration = before.backgroundGeneration + 1,
            )
            _state.value = _state.value.copy(preferences = next, busy = true, problem = null)
            try {
                store.save(next)
                val permission = if (enabled) requestPermission() else _state.value.permission
                if (capabilities.periodicWorker) {
                    if (enabled) scheduler.schedule(next.backgroundIntervalMinutes) else scheduler.cancel()
                }
                _state.value = _state.value.copy(
                    permission = permission,
                    busy = false,
                    backgroundScheduled = if (!capabilities.periodicWorker) {
                        enabled
                    } else {
                        enabled && scheduler.supported
                    },
                    problem = if (enabled && capabilities.periodicWorker && !scheduler.supported) {
                        "Android could not schedule background checks. Try enabling monitoring again."
                    } else {
                        null
                    },
                )
            } catch (_: Exception) {
                runCatching { scheduler.cancel() }
                _state.value = _state.value.copy(
                    busy = false,
                    backgroundScheduled = false,
                    problem = "Failed to save background monitoring preference.",
                )
            }
        }
    }

    suspend fun setBackgroundInterval(minutes: Int) {
        if (!_state.value.ready ||
            !capabilities.backgroundReads ||
            !_state.value.preferences.backgroundEnabled ||
            minutes !in AlertDeliveryPreferences.IntervalOptions
        ) {
            return
        }
        writes.withLock {
            val before = _state.value.preferences
            val next = before.copy(
                backgroundIntervalMinutes = minutes,
                backgroundGeneration = before.backgroundGeneration + 1,
            )
            _state.value = _state.value.copy(preferences = next, busy = true, problem = null)
            try {
                store.save(next)
                if (capabilities.periodicWorker) scheduler.schedule(minutes)
                _state.value = _state.value.copy(
                    busy = false,
                    backgroundScheduled = if (capabilities.periodicWorker) {
                        scheduler.supported
                    } else {
                        next.backgroundEnabled
                    },
                )
            } catch (_: Exception) {
                _state.value = _state.value.copy(
                    busy = false,
                    backgroundScheduled = false,
                    problem = "Failed to save interval preference.",
                )
            }
        }
    }

    suspend fun preview() {
        if (!_state.value.ready || !native.supported || _state.value.busy) return
        try {
            val permission = requestPermission()
            _state.value = _state.value.copy(permission = permission)
            if (permission) native.preview()
        } catch (_: Exception) {
            _state.value = _state.value.copy(
                problem = "The local preview could not be delivered. Check system notification settings.",
            )
        }
    }

    suspend fun refreshPermission() {
        if (!native.supported || !_state.value.ready) return
        try {
            _state.value = _state.value.copy(permission = readPermission(), problem = null)
        } catch (_: Exception) {
            _state.value = _state.value.copy(
                problem = "System notification access is unavailable. The inbox still works.",
            )
        }
    }

    suspend fun openSettings() {
        if (!native.supported) return
        runCatching { native.openSettings() }
    }

    /**
     * Re-reads the persisted last-check record. The reference's Refresh check
     * status only invalidates its store provider; it never starts a check.
     */
    suspend fun refreshCheckStatus() {
        if (!_state.value.ready) return
        try {
            val report = reports.load()
            _state.value = _state.value.copy(
                lastCheck = report?.takeIf { it.connectionId == live.state.value.saved?.id },
                checkStatusError = false,
            )
        } catch (_: Exception) {
            _state.value = _state.value.copy(
                lastCheck = null,
                checkStatusError = true,
            )
        }
    }

    suspend fun checkNow() {
        val current = _state.value
        if (!current.ready || current.busy || !current.preferences.backgroundEnabled) return
        _state.value = current.copy(busy = true, problem = null)
        try {
            scheduler.checkNow()
            refreshCheckStatus()
            _state.value = _state.value.copy(
                busy = false,
                problem = if (scheduler.supported) null else {
                    "Android could not schedule a background check. Try again."
                },
            )
        } catch (_: Exception) {
            _state.value = _state.value.copy(
                busy = false,
                problem = "Android could not schedule a background check. Try again.",
            )
        }
    }

    private suspend fun onConnection(connection: LiveConnectionState) {
        val wasConnected = seenConnected
        seenConnected = connection.connected
        val saved = connection.saved
        if (saved == null) {
            if (seenConnection != null && !connection.busy) turnOffForConnection()
            seenConnected = false
            _state.value = _state.value.copy(lastCheck = null, checkStatusError = false)
            return
        }
        val changed = seenConnection != null && seenConnection != saved.id
        seenConnection = saved.id
        if (!restored) return
        if (changed) {
            turnOffForConnection()
            _state.value = _state.value.copy(lastCheck = null, checkStatusError = false)
        }
        if (!connection.connected) {
            if (wasConnected) {
                // The report is historical, but it belongs to a live saved
                // server: hide it on disconnect and reload it after reconnect.
                _state.value = _state.value.copy(lastCheck = null, checkStatusError = false)
            }
            adopt(saved)
            return
        }
        adopt(saved)
        if (!wasConnected) refreshCheckStatus()
    }

    private suspend fun adopt(saved: com.prady.proxmie.domain.connections.SavedConnection) {
        if (!restored) return
        val preferences = _state.value.preferences
        val owned = preferences.connectionId == saved.id
        if ((!saved.autoConnect || !owned) && (preferences.enabled || preferences.backgroundEnabled)) {
            turnOffForConnection()
            return
        }
        repairSchedule()
    }

    private suspend fun repairSchedule() {
        val preferences = _state.value.preferences
        if (!capabilities.periodicWorker) {
            _state.value = _state.value.copy(
                backgroundScheduled = preferences.backgroundEnabled,
            )
            return
        }
        if (!preferences.backgroundEnabled) {
            runCatching { scheduler.cancel() }
            _state.value = _state.value.copy(backgroundScheduled = false)
            return
        }
        val saved = live.state.value.saved
        if (saved == null ||
            saved.id != preferences.connectionId ||
            !saved.autoConnect
        ) {
            runCatching { scheduler.cancel() }
            _state.value = _state.value.copy(backgroundScheduled = false)
            return
        }
        try {
            scheduler.schedule(preferences.backgroundIntervalMinutes)
            _state.value = _state.value.copy(
                backgroundScheduled = scheduler.supported,
                problem = if (scheduler.supported) null else {
                    "Android could not schedule background checks. Try enabling monitoring again."
                },
            )
        } catch (_: Exception) {
            _state.value = _state.value.copy(
                backgroundScheduled = false,
                problem = "Android could not schedule background checks. Try enabling monitoring again.",
            )
        }
    }

    private suspend fun turnOffForConnection() {
        val before = _state.value.preferences
        val off = AlertDeliveryPreferences(connectionId = seenConnection)
        runCatching { store.save(off) }
        runCatching { native.cancelAll() }
        runCatching { scheduler.cancel() }
        _state.value = _state.value.copy(
            preferences = off,
            busy = false,
            backgroundScheduled = false,
            problem = if (before.enabled || before.backgroundEnabled) {
                "System alerts are off because this server is no longer the active saved connection."
            } else {
                _state.value.problem
            },
        )
    }

    private suspend fun readPermission(): Boolean =
        try {
            native.supported && native.permission()
        } catch (_: Exception) {
            false
        }

    private suspend fun requestPermission(): Boolean =
        try {
            native.supported && native.requestPermission()
        } catch (_: Exception) {
            false
        }
}
