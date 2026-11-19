package com.prady.proxmie.core.database

import com.prady.proxmie.core.common.DispatcherProvider
import com.prady.proxmie.core.common.Result
import com.prady.proxmie.core.network.safeCall
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/**
 * Default offline layer for every GET-style endpoint: stale-while-revalidate.
 *
 * - Fresh cache (younger than [ttl]) → returned immediately, no network call.
 * - Stale/missing cache → network; on success the cache is refreshed.
 * - Network failure with a stale cache → stale data returned instead of an error.
 * - Network failure with no cache → [Result.Error].
 *
 * Usage from a repository (DTOs must be `@Serializable`):
 * ```kotlin
 * override suspend fun getBanners(): Result<List<BannerDto>> =
 *     apiCache.getOrFetch(key = "banners") { api.getBanners() }
 * ```
 * Keys are namespaced per endpoint (e.g. `"user-profile"`, `"banners"`).
 * Auth/session data stays in DataStore, never here.
 */
class ApiCache(
    private val store: CacheStore,
    private val json: Json,
    private val dispatchers: DispatcherProvider,
    /** Injectable so tests can age the cache without sleeping. */
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {

    suspend inline fun <reified T> getOrFetch(
        key: String,
        ttl: Duration = DefaultTtl,
        crossinline fetch: suspend () -> T,
    ): Result<T> = getOrFetch(key, serializer(), ttl) { fetch() }

    suspend fun <T> getOrFetch(
        key: String,
        serializer: KSerializer<T>,
        ttl: Duration = DefaultTtl,
        fetch: suspend () -> T,
    ): Result<T> = getOrFetchTracked(key, serializer, ttl, fetch = fetch).mapData { it.value }

    /**
     * Same rules as [getOrFetch], but reports whether the value came from an
     * expired cache after a failed refresh. Callers that show "last known"
     * data need that flag: stale data must never read as live.
     *
     * [force] reads through a fresh cache entry: a screen the user is watching
     * must be able to ask the server again. A failed forced read still falls
     * back to the cached value, marked stale.
     */
    suspend fun <T> getOrFetchTracked(
        key: String,
        serializer: KSerializer<T>,
        ttl: Duration = DefaultTtl,
        force: Boolean = false,
        fetch: suspend () -> T,
    ): Result<Tracked<T>> = withContext(dispatchers.io) {
        val cached = store.get(key)
        val now = clock()
        if (!force && cached != null && now - cached.cachedAt < ttl.inWholeMilliseconds) {
            return@withContext Result.Success(
                Tracked(json.decodeFromString(serializer, cached.payload), stale = false, cachedAt = cached.cachedAt),
            )
        }
        when (val fresh = safeCall { fetch() }) {
            is Result.Success -> {
                store.upsert(CacheEntry(key, json.encodeToString(serializer, fresh.data), now))
                Result.Success(Tracked(fresh.data, stale = false, cachedAt = now))
            }
            is Result.Error -> {
                if (cached != null) {
                    Result.Success(
                        Tracked(json.decodeFromString(serializer, cached.payload), stale = true, cachedAt = cached.cachedAt),
                    )
                } else {
                    fresh
                }
            }
            is Result.Loading -> fresh
        }
    }

    suspend fun invalidate(vararg keys: String) = withContext(dispatchers.io) {
        keys.forEach { store.delete(it) }
    }

    suspend fun clearAll() = withContext(dispatchers.io) {
        store.clear()
    }

    companion object {
        val DefaultTtl: Duration = 1.hours
    }
}

/** A cache value with its provenance: [stale] means the refresh failed. */
data class Tracked<T>(
    val value: T,
    val stale: Boolean,
    val cachedAt: Long,
)

private inline fun <T, R> Result<T>.mapData(transform: (T) -> R): Result<R> = when (this) {
    is Result.Success -> Result.Success(transform(data))
    is Result.Error -> this
    is Result.Loading -> this
}
