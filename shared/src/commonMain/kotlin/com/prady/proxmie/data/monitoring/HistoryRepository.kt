package com.prady.proxmie.data.monitoring

import com.prady.proxmie.core.common.Result
import com.prady.proxmie.core.common.UiText
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.core.database.ApiCache
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.data.connections.toPlain
import com.prady.proxmie.data.demo.DemoMode
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.monitoring.RrdHistory
import com.prady.proxmie.domain.monitoring.RrdTimeframe
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.storage.StorageTarget
import kotlinx.serialization.json.JsonElement
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** History plus its provenance, so a chart can label a cached range. */
data class HistorySnapshot(
    val history: RrdHistory,
    val stale: Boolean,
    val cachedAtMillis: Long,
)

/** The read contract the history panel uses, kept small so it can be faked. */
interface HistorySource {
    suspend fun node(
        connectionId: String,
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        timeframe: RrdTimeframe,
        /** Read the server even when the cache is still young. */
        force: Boolean = false,
    ): Result<HistorySnapshot>

    suspend fun guest(
        connectionId: String,
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        timeframe: RrdTimeframe,
        /** Read the server even when the cache is still young. */
        force: Boolean = false,
    ): Result<HistorySnapshot>
}

/**
 * Proxmox's server-side RRD history behind [ApiCache], one cache entry per
 * target and range. A failed refresh returns the last read marked stale rather
 * than an empty chart, and the demo profile is generated locally so no host is
 * ever contacted for it.
 */
class HistoryRepository(
    private val transport: ProxmoxTransport,
    private val parser: RrdParser,
    private val cache: ApiCache,
    private val clock: () -> Instant = ::nowInstant,
) : HistorySource {

    override suspend fun node(
        connectionId: String,
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        timeframe: RrdTimeframe,
        force: Boolean,
    ): Result<HistorySnapshot> {
        if (!StorageTarget.validSegment(node)) {
            return Result.Error(UiText.Dynamic("Select a valid node."))
        }
        return load(connectionId, node, null, timeframe, force) {
            transport.rrdData(address, token, certificate, node, null, timeframe)
        }
    }

    override suspend fun guest(
        connectionId: String,
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        timeframe: RrdTimeframe,
        force: Boolean,
    ): Result<HistorySnapshot> {
        if (!target.valid) {
            return Result.Error(UiText.Dynamic("Select a valid guest."))
        }
        return load(connectionId, target.node, target.id, timeframe, force) {
            transport.rrdData(address, token, certificate, target.node, target, timeframe)
        }
    }

    private suspend fun load(
        connectionId: String,
        node: String,
        guestId: Long?,
        timeframe: RrdTimeframe,
        force: Boolean,
        fetch: suspend () -> JsonElement,
    ): Result<HistorySnapshot> {
        val now = clock()
        if (DemoMode.isDemoConnection(connectionId)) {
            return Result.Success(
                HistorySnapshot(
                    history = DemoMode.rrdHistory(node, guestId, timeframe, now),
                    stale = false,
                    cachedAtMillis = now.toEpochMilliseconds(),
                ),
            )
        }
        val result = cache.getOrFetchTracked(
            key = cacheKey(connectionId, node, guestId, timeframe),
            serializer = JsonElement.serializer(),
            ttl = CacheTtl,
            force = force,
        ) { fetch() }
        return when (result) {
            is Result.Success -> {
                try {
                    Result.Success(
                        HistorySnapshot(
                            history = parser.history(
                                value = result.data.value.toPlain(),
                                node = node,
                                guestId = guestId,
                                timeframe = timeframe,
                                // A fallback range is dated from when the server
                                // answered, not from when this read failed.
                                readAt = if (result.data.stale) {
                                    Instant.fromEpochMilliseconds(result.data.cachedAt)
                                } else {
                                    clock()
                                },
                            ),
                            stale = result.data.stale,
                            cachedAtMillis = result.data.cachedAt,
                        ),
                    )
                } catch (failure: ConnectionFailure) {
                    Result.Error(
                        UiText.Dynamic(
                            failure.message ?: "The server did not return usable history.",
                        ),
                        failure,
                    )
                } catch (_: Exception) {
                    Result.Error(UiText.Dynamic(UNREADABLE))
                }
            }

            is Result.Error -> result
            is Result.Loading -> result
        }
    }

    companion object {
        /** One range is small and the server updates its RRD every few minutes. */
        val CacheTtl: Duration = 2.minutes

        private const val UNREADABLE =
            "The server did not return usable history. Check the server and reverse proxy."

        fun cacheKey(
            connectionId: String,
            node: String,
            guestId: Long?,
            timeframe: RrdTimeframe,
        ): String = if (guestId == null) {
            "rrd/$connectionId/$node/node/${timeframe.api}"
        } else {
            "rrd/$connectionId/$node/$guestId/${timeframe.api}"
        }
    }
}
