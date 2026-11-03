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
    ): Result<T> = withContext(dispatchers.io) {
        val cached = store.get(key)
        val now = Clock.System.now().toEpochMilliseconds()
        if (cached != null && now - cached.cachedAt < ttl.inWholeMilliseconds) {
            return@withContext Result.Success(json.decodeFromString(serializer, cached.payload))
        }
        when (val fresh = safeCall { fetch() }) {
            is Result.Success -> {
                store.upsert(CacheEntry(key, json.encodeToString(serializer, fresh.data), now))
                fresh
            }
            is Result.Error -> {
                if (cached != null) Result.Success(json.decodeFromString(serializer, cached.payload))
                else fresh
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
