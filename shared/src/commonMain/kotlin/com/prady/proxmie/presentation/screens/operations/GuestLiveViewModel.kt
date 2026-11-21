package com.prady.proxmie.presentation.screens.operations

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.Result
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.inventory.GuestLiveSource
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.ResourceMetrics
import com.prady.proxmie.domain.operations.GuestTarget
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

data class GuestLiveUiState(
    val targetKey: String? = null,
    val metrics: ResourceMetrics? = null,
    val status: GuestStatus? = null,
    val readAt: Instant? = null,
    /** At least one read of this target has landed since the page opened. */
    val live: Boolean = false,
    val failure: String? = null,
)

/**
 * Two-second polling for the open guest's detail page. One request about one
 * guest at a time, stopped when the page goes away. A failed read keeps the
 * last values visible and clears [GuestLiveUiState.live] so the page never
 * keeps calling stale numbers live.
 */
class GuestLiveViewModel(
    private val live: LiveConnectionController,
    private val source: GuestLiveSource,
) : ViewModel() {

    private val _state = MutableStateFlow(GuestLiveUiState())
    val state: StateFlow<GuestLiveUiState> = _state.asStateFlow()

    private var job: Job? = null

    fun start(target: GuestTarget) {
        if (job?.isActive == true && _state.value.targetKey == target.key) return
        stop()
        _state.value = GuestLiveUiState(targetKey = target.key)
        job = viewModelScope.launch {
            while (isActive) {
                read(target)
                delay(Interval)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        _state.value = _state.value.copy(live = false)
    }

    private suspend fun read(target: GuestTarget) {
        // Coming back from sleep resumes this loop with a ticket that lapsed
        // while the machine was away; renew it instead of publishing an
        // expiry the poll could clear on its own.
        live.renewIfExpired()
        val saved = live.state.value.saved
        val token = live.activeSession
        val certificate = live.activeCertificate
        if (saved == null || token == null || certificate == null) {
            _state.value = _state.value.copy(
                live = false,
                failure = "Reconnect to this server to see live values.",
            )
            return
        }
        when (
            val result = source.read(
                connectionId = saved.id,
                address = saved.primary,
                token = token,
                certificate = certificate,
                target = target,
            )
        ) {
            is Result.Success -> {
                _state.value = GuestLiveUiState(
                targetKey = target.key,
                metrics = result.data.metrics,
                status = result.data.status,
                readAt = result.data.readAt,
                live = true,
                failure = null,
            )
            }

            is Result.Error -> _state.value = _state.value.copy(
                live = false,
                failure = result.message.asRawString(),
            )

            is Result.Loading -> Unit
        }
    }

    companion object {
        /** The detail page's own cadence; nothing else in the app polls this often. */
        val Interval: Duration = 2.seconds
    }
}
