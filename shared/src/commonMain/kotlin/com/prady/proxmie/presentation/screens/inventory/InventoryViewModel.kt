package com.prady.proxmie.presentation.screens.inventory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.Result
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.inventory.InventorySnapshot
import com.prady.proxmie.data.inventory.InventorySource
import com.prady.proxmie.data.inventory.ResourceRefreshEvents
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.inventory.LiveInventory
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * How often the cluster is re-read, and how long a read may be called live.
 * `freshFor` outlives `interval` so one slow or skipped poll cannot make the
 * screen claim the data is stale when it is seconds old.
 */
data class RefreshPolicy(
    val interval: Duration = 1.minutes,
    val freshFor: Duration = 3.minutes,
    val maxBackoff: Duration = 5.minutes,
)

data class InventoryUiState(
    val snapshot: LiveInventory? = null,
    val loading: Boolean = false,
    val fresh: Boolean = false,
    val monitoring: Boolean = false,
    val failure: ConnectionFailure? = null,
    val lastKnownAt: Long? = null,
) {
    /** True when what is shown came from the cache after a failed refresh. */
    val showingLastKnown: Boolean get() = snapshot != null && !fresh

    /** What the freshness line should say, without claiming more than we know. */
    val freshnessLabel: String
        get() = when {
            snapshot == null -> "Not read yet"
            fresh -> "Live"
            else -> "Last known"
        }
}

/**
 * One inventory read shared by monitoring and the rack, 1:1 with Flutter's
 * `LiveInventoryController`: a lease-based monitor, exponential backoff, and
 * freshness that expires on its own clock.
 *
 * [pollOnce] is the read itself; [runPoll] is the scheduling shell around it.
 * Keeping them apart means a caller can await exactly one read without
 * starting a polling loop.
 */
class InventoryViewModel(
    private val live: LiveConnectionController,
    private val inventory: InventorySource,
    private val refreshEvents: ResourceRefreshEvents = ResourceRefreshEvents(),
    private val policy: RefreshPolicy = RefreshPolicy(),
) : ViewModel() {

    private val _uiState = MutableStateFlow(InventoryUiState())
    val uiState: StateFlow<InventoryUiState> = _uiState.asStateFlow()

    private var pollJob: Job? = null
    private var expiryJob: Job? = null
    private var refreshJob: Job? = null
    private var running = false
    private var queued = false
    private var failures = 0
    private var generation = 0

    /** Called when a screen that shows the cluster appears. */
    fun startMonitoring() {
        if (_uiState.value.monitoring) return
        _uiState.update { it.copy(monitoring = true) }
        generation++
        refreshJob = viewModelScope.launch {
            refreshEvents.events.collect { snapshot ->
                if (_uiState.value.monitoring) applySnapshot(snapshot)
            }
        }
        scheduleExpiry()
        requestSoon()
    }

    /** Called when the last screen showing the cluster leaves. */
    fun stopMonitoring() {
        if (!_uiState.value.monitoring) return
        generation++
        cancelTimers()
        refreshJob?.cancel()
        refreshJob = null
        queued = false
        _uiState.update { it.copy(monitoring = false, loading = false) }
    }

    private fun cancelTimers() {
        pollJob?.cancel()
        pollJob = null
        expiryJob?.cancel()
        expiryJob = null
    }

    private fun requestSoon() {
        if (running) {
            queued = true
            return
        }
        viewModelScope.launch { runPoll() }
    }

    /**
     * Freshness expires at its original deadline, even while polling is
     * paused: resuming a screen never extends how recent the data claims to be.
     */
    private fun scheduleExpiry() {
        expiryJob?.cancel()
        expiryJob = null
        val state = _uiState.value
        // Only a monitoring screen needs the expiry tick; leaving one pending for
        // a screen that has gone away would keep work alive nobody can see.
        if (!state.monitoring || !state.fresh) return
        val checkedAt = state.snapshot?.checkedAt ?: return
        val remaining = policy.freshFor - (nowInstant() - checkedAt)
        if (remaining <= Duration.ZERO) {
            _uiState.update { it.copy(fresh = false) }
            return
        }
        expiryJob = viewModelScope.launch {
            delay(remaining.inWholeMilliseconds)
            _uiState.update { it.copy(fresh = false) }
        }
    }

    private fun scheduleNext() {
        pollJob?.cancel()
        pollJob = null
        val state = _uiState.value
        if (!state.monitoring) return
        // A permission refusal will not change by asking again sooner.
        if (state.failure?.problem == ConnectionProblem.permission) return
        val backoff = policy.interval.inWholeMilliseconds * (1L shl min(failures, 3))
        val wait = min(policy.maxBackoff.inWholeMilliseconds, backoff)
        pollJob = viewModelScope.launch {
            delay(wait)
            runPoll()
        }
    }

    /**
     * Applies a read completed by the shell without asking the server again.
     * This is the same result the coordinator already published, so a stale
     * fallback is shown as last known rather than triggering a second retry.
     */
    private fun applySnapshot(snapshot: InventorySnapshot) {
        // The shell may have completed a read while the user switched profiles.
        // Never show one server's inventory under another server's session.
        if (snapshot.inventory.connectionId != live.state.value.saved?.id) return
        failures = 0
        _uiState.update {
            it.copy(
                snapshot = snapshot.inventory,
                loading = false,
                fresh = !snapshot.stale,
                failure = null,
                lastKnownAt = snapshot.cachedAtMillis,
            )
        }
        scheduleExpiry()
    }

    /** One read: the cluster, through the cache, into the UI state. */
    suspend fun pollOnce() {
        if (running) return
        // The poll is what notices a ticket that lapsed while the app slept or
        // sat idle. Renewing it here keeps an unattended screen from parking on
        // a sign-in failure until someone taps Reconnect.
        live.renewIfExpired()
        val connection = live.state.value
        val saved = connection.saved
        val token = live.activeSession
        val certificate = live.activeCertificate
        if (saved == null || token == null || certificate == null) {
            _uiState.update {
                it.copy(
                    loading = false,
                    fresh = false,
                    failure = connection.failure ?: ConnectionFailure(
                        ConnectionProblem.unreachable,
                        "Reconnect to refresh your resources.",
                    ),
                )
            }
            return
        }
        running = true
        _uiState.update { it.copy(loading = true) }
        try {
            val result = inventory.load(
                connectionId = saved.id,
                address = saved.primary,
                token = token,
                certificate = certificate,
                ttl = policy.interval,
            )
            when (result) {
                is Result.Success -> {
                    val snapshot = result.data
                    failures = 0
                    _uiState.update {
                        it.copy(
                            snapshot = snapshot.inventory,
                            loading = false,
                            // A cached value after a failed refresh is last known
                            // data, never a live reading.
                            fresh = !snapshot.stale,
                            failure = null,
                            lastKnownAt = snapshot.cachedAtMillis,
                        )
                    }
                    scheduleExpiry()
                }

                is Result.Error -> {
                    failures++
                    expiryJob?.cancel()
                    expiryJob = null
                    _uiState.update {
                        it.copy(
                            loading = false,
                            fresh = false,
                            failure = ConnectionFailure(
                                ConnectionProblem.response,
                                result.message.asRawString(),
                            ),
                        )
                    }
                }

                is Result.Loading -> Unit
            }
        } finally {
            running = false
        }
    }

    /** The polling shell: one read, then queue or schedule the next. */
    private suspend fun runPoll() {
        if (!_uiState.value.monitoring) return
        pollJob?.cancel()
        pollJob = null
        val activeGeneration = generation
        pollOnce()
        if (activeGeneration != generation || !_uiState.value.monitoring) return
        if (queued) {
            queued = false
            requestSoon()
        } else {
            scheduleNext()
        }
    }

    /** Manual refresh: reads again without ever extending freshness by itself. */
    fun refreshNow() {
        if (running) {
            queued = true
            return
        }
        viewModelScope.launch { runPoll() }
    }
}
