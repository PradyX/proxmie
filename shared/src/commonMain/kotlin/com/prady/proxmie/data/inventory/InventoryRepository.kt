package com.prady.proxmie.data.inventory

import com.prady.proxmie.core.common.Result
import com.prady.proxmie.core.common.UiText
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.core.database.ApiCache
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.data.connections.toPlain
import com.prady.proxmie.data.demo.DemoMode
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.inventory.LiveInventory
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Inventory plus its provenance, so the UI can label last-known data. */
data class InventorySnapshot(
    val inventory: LiveInventory,
    val stale: Boolean,
    val cachedAtMillis: Long,
)

/** The read contract the shell refresh uses, kept small so it can be faked. */
interface InventorySource {
    suspend fun load(
        connectionId: String,
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        ttl: Duration,
    ): Result<InventorySnapshot>
}

/**
 * The Proxmox read path for nodes, guests and storage. Every load goes
 * through [ApiCache]: a fresh cache answers instantly, a stale one is
 * refreshed, and a failed refresh falls back to the last known inventory
 * marked [InventorySnapshot.stale] rather than showing an empty cluster.
 */
class InventoryRepository(
    private val transport: ProxmoxTransport,
    private val parser: ResourceParser,
    private val cache: ApiCache,
    private val clock: () -> Instant = ::nowInstant,
) : InventorySource {
    override suspend fun load(
        connectionId: String,
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        ttl: Duration,
    ): Result<InventorySnapshot> {
        if (DemoMode.isDemoConnection(connectionId)) {
            val now = clock()
            return Result.Success(
                InventorySnapshot(
                    inventory = DemoMode.inventory(connectionId, address.url, now),
                    stale = false,
                    cachedAtMillis = now.toEpochMilliseconds(),
                ),
            )
        }
        val result = cache.getOrFetchTracked(
            key = cacheKey(connectionId),
            serializer = JsonElement.serializer(),
            ttl = ttl,
        ) {
            transport.resourcesJson(address, token, certificate)
        }
        return when (result) {
            is Result.Success -> {
                val element = result.data.value
                if (element is JsonNull) {
                    // A server that answers with no inventory is a failure, not an
                    // empty cluster: showing "0 guests" would be a lie about it.
                    Result.Error(EMPTY_INVENTORY)
                } else {
                    try {
                        Result.Success(
                            InventorySnapshot(
                                inventory = parser.parse(
                                    element.toPlain(),
                                    connectionId = connectionId,
                                    sourceUrl = address.url,
                                    checkedAt = clock(),
                                ),
                                stale = result.data.stale,
                                cachedAtMillis = result.data.cachedAt,
                            ),
                        )
                    } catch (e: Exception) {
                        Result.Error(BAD_INVENTORY, e)
                    }
                }
            }
            is Result.Error -> result
            is Result.Loading -> result
        }
    }

    /** Drops the cached inventory so the next load reaches the server. */
    suspend fun invalidate(connectionId: String) {
        cache.invalidate(cacheKey(connectionId))
    }

    companion object {
        /** Short enough that a monitoring screen is never visibly wrong. */
        val LiveTtl: Duration = 30.seconds

        private val EMPTY_INVENTORY = UiText.Dynamic(
            "The server returned no inventory. Check the server and reverse proxy.",
        )
        private val BAD_INVENTORY = UiText.Dynamic(
            "The server did not return a valid resource inventory. Check the server and reverse proxy.",
        )

        fun cacheKey(connectionId: String): String = "inventory/$connectionId"
    }
}
