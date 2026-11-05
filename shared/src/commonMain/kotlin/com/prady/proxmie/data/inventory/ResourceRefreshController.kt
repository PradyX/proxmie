package com.prady.proxmie.data.inventory

import com.prady.proxmie.core.common.Result
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.inventory.ResourceRefreshState
import com.prady.proxmie.domain.inventory.needsResourceAccessRecheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * Fan-out for reads that should reach whichever inventory screen is visible.
 * The KMM port has per-screen view models instead of Flutter's single app-wide
 * inventory provider, so the shell's refresh has to announce the new data.
 */
class ResourceRefreshEvents {
    private val _events = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val events: SharedFlow<Unit> = _events.asSharedFlow()

    suspend fun emit() {
        _events.emit(Unit)
    }
}

/**
 * Flutter's connection-menu refresh, kept as one controller rather than a
 * second copy of the reconnect and inventory-read paths. A connected session
 * with the required audit permissions is read directly; a disconnected or
 * access-limited session is rechecked first, then read through the active
 * route with the cache bypassed.
 */
class ResourceRefreshController(
    private val live: LiveConnectionController,
    private val inventory: InventorySource,
    private val events: ResourceRefreshEvents,
) {
    private val _state = MutableStateFlow(ResourceRefreshState())
    val state: StateFlow<ResourceRefreshState> = _state.asStateFlow()

    suspend fun refresh(): Boolean {
        if (_state.value.running) return false
        _state.update { it.copy(running = true, failure = null) }
        try {
            val before = live.state.value
            val saved = before.saved ?: return fail(
                "No saved server is available to refresh.",
            )

            if (!before.connected || needsResourceAccessRecheck(before)) {
                val recheck = live.recheckSaved()
                if (recheck == null || !recheck.success) {
                    return fail(
                        recheck?.failure ?: "The saved server could not be reached.",
                    )
                }
            }

            val connected = live.state.value
            val activeSaved = connected.saved ?: saved
            val verification = connected.verification
            val token = live.activeSession
            val certificate = live.activeCertificate
            if (verification == null || token == null || certificate == null) {
                return fail(
                    connected.failure?.message ?: "Reconnect to refresh your resources.",
                )
            }
            val address = runCatching { ServerAddress.parse(verification.activeUrl) }
                .getOrElse { activeSaved.primary }
            val result = inventory.load(
                connectionId = activeSaved.id,
                address = address,
                token = token,
                certificate = certificate,
                ttl = Duration.ZERO,
            )
            return when (result) {
                is Result.Success -> {
                    val snapshot = result.data
                    _state.update {
                        it.copy(
                            running = false,
                            lastReadAt = Instant.fromEpochMilliseconds(snapshot.cachedAtMillis),
                            stale = snapshot.stale,
                            failure = null,
                        )
                    }
                    events.emit()
                    true
                }

                is Result.Error -> fail(result.message.asRawString())
                is Result.Loading -> fail("The inventory read did not finish.")
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            return fail(failure.message ?: "The resource refresh did not finish.")
        } finally {
            _state.update { it.copy(running = false) }
        }
    }

    private fun fail(message: String): Boolean {
        _state.update { it.copy(running = false, failure = message) }
        return false
    }
}
