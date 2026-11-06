package com.prady.proxmie.data.inventory

import com.prady.proxmie.core.common.Result
import com.prady.proxmie.core.common.UiText
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.inventory.ResourceRefreshState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * The one app-wide inventory read path. Every poll and the shell's refresh go
 * through here so the connection menu sees the last read, stale fallback and
 * failure regardless of which caller performed the read.
 *
 * Reads for the same active connection are coalesced: a caller that arrives
 * while another read is in flight waits for that result instead of issuing a
 * second request. Non-forced reads reuse a recent successful result in memory,
 * while a forced read (TTL zero) always reaches the repository. The repository
 * itself is called with a zero TTL for the coalesced operation, so even a force
 * that joins an ordinary poll is guaranteed to represent a server attempt.
 */
class InventoryReadCoordinator(
    private val source: InventorySource,
    private val clock: () -> Long = { nowInstant().toEpochMilliseconds() },
) : InventorySource {
    private val _state = MutableStateFlow(ResourceRefreshState())
    val state: StateFlow<ResourceRefreshState> = _state.asStateFlow()

    /** The last successful read, cleared on failure; the widget bridge reads it. */
    private val _latest = MutableStateFlow<InventorySnapshot?>(null)
    val latest: StateFlow<InventorySnapshot?> = _latest.asStateFlow()

    private val gate = Mutex()
    private val inFlight = mutableMapOf<String, CompletableDeferred<Result<InventorySnapshot>>>()
    private var latestKey: String? = null
    private var latestSnapshot: InventorySnapshot? = null

    /** Marks the menu's own refresh busy; screen polls do not own this flag. */
    fun beginShellRefresh(): Boolean {
        if (_state.value.running) return false
        _state.update { it.copy(running = true, failure = null) }
        return true
    }

    /** Reports a failure that happened before an inventory read could start. */
    fun failShellRefresh(message: String) {
        _state.update {
            it.copy(
                running = false,
                stale = it.lastReadAt != null,
                failure = message,
            )
        }
    }

    fun endShellRefresh() {
        _state.update { it.copy(running = false) }
    }

    override suspend fun load(
        connectionId: String,
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        ttl: Duration,
    ): Result<InventorySnapshot> {
        val key = key(connectionId, address)
        val force = ttl <= Duration.ZERO
        val slot = gate.withLock {
            inFlight[key]?.let { return@withLock Slot(waiter = it) }
            if (!force) {
                val snapshot = latestSnapshot
                if (latestKey == key && snapshot != null && isFresh(snapshot, ttl)) {
                    return@withLock Slot(cached = snapshot)
                }
            }
            val leader = CompletableDeferred<Result<InventorySnapshot>>()
            inFlight[key] = leader
            Slot(leader = leader)
        }

        slot.cached?.let { return Result.Success(it) }
        slot.waiter?.let { return it.await() }
        val leader = slot.leader ?: error("An inventory read must have a leader or a waiter")
        var result: Result<InventorySnapshot> = Result.Error(
            UiText.Dynamic("The inventory read did not finish."),
        )
        try {
            result = try {
                source.load(
                    connectionId = connectionId,
                    address = address,
                    token = token,
                    certificate = certificate,
                    ttl = Duration.ZERO,
                )
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                Result.Error(
                    UiText.Dynamic(
                        failure.message ?: "The inventory read did not finish.",
                    ),
                )
            }
            // Keep the latest-result fields and the shared state observable
            // consistent for any reader waiting on the gate.
            gate.withLock { record(key, result) }
            return result
        } finally {
            gate.withLock {
                if (inFlight[key] === leader) inFlight.remove(key)
            }
            // A waiting poll or shell refresh must never hang if the leader was
            // cancelled; a normal result has already replaced this placeholder.
            leader.complete(result)
        }
    }

    private fun record(key: String, result: Result<InventorySnapshot>) {
        when (result) {
            is Result.Success -> {
                val snapshot = result.data
                latestKey = key
                latestSnapshot = snapshot
                _latest.value = snapshot
                _state.update {
                    it.copy(
                        lastReadAt = Instant.fromEpochMilliseconds(snapshot.cachedAtMillis),
                        stale = snapshot.stale,
                        failure = null,
                    )
                }
            }

            is Result.Error -> {
                // Do not serve the old in-memory value as fresh after a failure;
                // the next poll should retry and the menu shows the failure.
                latestKey = null
                latestSnapshot = null
                _latest.value = null
                _state.update {
                    it.copy(
                        stale = it.lastReadAt != null,
                        failure = result.message.asRawString(),
                    )
                }
            }

            is Result.Loading -> Unit
        }
    }

    private fun isFresh(snapshot: InventorySnapshot, ttl: Duration): Boolean {
        if (snapshot.stale || ttl <= Duration.ZERO) return false
        val age = clock() - snapshot.cachedAtMillis
        return age >= 0 && age < ttl.inWholeMilliseconds
    }

    private fun key(connectionId: String, address: ServerAddress): String =
        "$connectionId|${address.url}"

    private data class Slot(
        val cached: InventorySnapshot? = null,
        val waiter: CompletableDeferred<Result<InventorySnapshot>>? = null,
        val leader: CompletableDeferred<Result<InventorySnapshot>>? = null,
    )
}
