package com.prady.proxmie.presentation.screens.monitoring

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.Result
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.monitoring.HistorySource
import com.prady.proxmie.domain.monitoring.RrdHistory
import com.prady.proxmie.domain.monitoring.RrdTimeframe
import com.prady.proxmie.domain.operations.GuestTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Instant

/** What the history panel is charting: one node or one guest. */
sealed interface HistoryTarget {
    data class Node(val node: String) : HistoryTarget
    data class Guest(val target: GuestTarget, val guestName: String) : HistoryTarget

    val subject: String
        get() = when (this) {
            is Node -> "this node"
            is Guest -> guestName
        }
}

data class HistoryUiState(
    val target: HistoryTarget? = null,
    val timeframe: RrdTimeframe = RrdTimeframe.hour,
    val history: RrdHistory? = null,
    val loading: Boolean = false,
    /** A background re-read is in flight; the chart stays on screen. */
    val refreshing: Boolean = false,
    val failure: String? = null,
    /** The shown range came from the cache after a failed refresh. */
    val stale: Boolean = false,
    val readAt: Instant? = null,
) {
    val hasHistory: Boolean get() = history != null

    val emptyRange: Boolean
        get() = history != null && !history.hasData && !loading && failure == null
}

/**
 * One target's server RRD history. Every deliberate read — opening the panel,
 * changing range, retrying, and the on-screen refresher — goes to the server,
 * so a chart that stayed open cannot keep showing the range it opened with.
 * The cache outlives a failure, not a reader.
 */
class HistoryViewModel(
    private val live: LiveConnectionController,
    private val source: HistorySource,
) : ViewModel() {

    private val _state = MutableStateFlow(HistoryUiState())
    val state: StateFlow<HistoryUiState> = _state.asStateFlow()

    private var generation = 0
    private var job: Job? = null

    fun showNode(node: String) {
        if (node.isEmpty()) return
        val next = HistoryTarget.Node(node)
        if (_state.value.target == next) return
        bind(next)
    }

    fun showGuest(target: GuestTarget, guestName: String) {
        val next = HistoryTarget.Guest(target, guestName)
        if (_state.value.target == next) return
        bind(next)
    }

    fun selectTimeframe(timeframe: RrdTimeframe) {
        val current = _state.value
        if (current.target == null) return
        if (current.timeframe == timeframe && current.history != null) return
        _state.value = current.copy(timeframe = timeframe)
        load(force = true)
    }

    /** The panel's own refresh: reads the server and shows its progress. */
    fun refresh() {
        if (_state.value.target == null) return
        load(force = true)
    }

    /**
     * The refresher behind an open chart. Same forced read as [refresh], but
     * silent: the last range stays on screen instead of flickering away.
     */
    fun refreshQuietly() {
        if (_state.value.target == null) return
        load(force = true, quiet = true)
    }

    private fun bind(target: HistoryTarget) {
        generation++
        job?.cancel()
        _state.value = HistoryUiState(target = target, timeframe = _state.value.timeframe)
        load(force = true)
    }

    private fun load(force: Boolean = false, quiet: Boolean = false) {
        val current = _state.value
        val target = current.target ?: return
        val saved = live.state.value.saved
        val token = live.activeSession
        val certificate = live.activeCertificate
        if (saved == null || token == null || certificate == null) {
            _state.update {
                it.copy(
                    loading = false,
                    refreshing = false,
                    failure = "Reconnect to this server to read its history.",
                    stale = it.history != null,
                )
            }
            return
        }
        val run = ++generation
        _state.update {
            it.copy(
                loading = !quiet,
                refreshing = quiet,
                failure = if (quiet) it.failure else null,
            )
        }
        job = viewModelScope.launch {
            try {
                val result = when (target) {
                    is HistoryTarget.Node -> source.node(
                        connectionId = saved.id,
                        address = saved.primary,
                        token = token,
                        certificate = certificate,
                        node = target.node,
                        timeframe = current.timeframe,
                        force = force,
                    )

                    is HistoryTarget.Guest -> source.guest(
                        connectionId = saved.id,
                        address = saved.primary,
                        token = token,
                        certificate = certificate,
                        target = target.target,
                        timeframe = current.timeframe,
                        force = force,
                    )
                }
                if (run != generation) return@launch
                when (result) {
                    is Result.Success -> _state.update {
                        it.copy(
                            history = result.data.history,
                            loading = false,
                            refreshing = false,
                            failure = null,
                            stale = result.data.stale,
                            readAt = result.data.history.readAt,
                        )
                    }

                    is Result.Error -> _state.update {
                        it.copy(
                            loading = false,
                            refreshing = false,
                            failure = result.message.asRawString(),
                            // A failed refresh keeps the last chart visible, labelled.
                            stale = it.history != null,
                        )
                    }

                    is Result.Loading -> Unit
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (run != generation) return@launch
                _state.update {
                    it.copy(
                        loading = false,
                        refreshing = false,
                        failure = failure.message ?: "The server did not return usable history.",
                        stale = it.history != null,
                    )
                }
            }
        }
    }
}
