package com.prady.proxmie.core.database

import com.prady.proxmie.cache.AppDatabase

/**
 * Generic API cache row: one entry per cache key holding the raw JSON payload.
 * Used by [ApiCache]; per-feature typed tables are preferred for lists that
 * need querying, this table covers everything else with zero extra tables.
 */
data class CacheEntry(
    val key: String,
    val payload: String,
    val cachedAt: Long,
)

/** Thin wrapper over the generated queries — keeps SQL out of [ApiCache]. */
class CacheStore(database: AppDatabase) {
    private val queries = database.cacheQueries

    fun get(key: String): CacheEntry? =
        queries.getByKey(key).executeAsOneOrNull()?.let {
            CacheEntry(it.cache_key, it.payload, it.cached_at)
        }

    fun upsert(entry: CacheEntry) {
        queries.upsert(entry.key, entry.payload, entry.cachedAt)
    }

    fun delete(key: String) {
        queries.deleteByKey(key)
    }

    fun clear() {
        queries.clearAll()
    }
}
