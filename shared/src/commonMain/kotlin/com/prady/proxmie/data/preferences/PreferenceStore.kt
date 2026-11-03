package com.prady.proxmie.data.preferences

import com.prady.proxmie.cache.AppDatabase

/**
 * Small string values that must survive restarts: appearance and history.
 * Backed by the shared SQLDelight database, so every platform persists
 * through the same queries. Pass null where a store makes no sense (tests)
 * and the owner stays in-memory only.
 */
interface PreferenceStore {
    suspend fun read(key: String): String?
    suspend fun write(key: String, value: String)
    suspend fun remove(key: String)
}

class SqlPreferenceStore(database: AppDatabase) : PreferenceStore {
    private val queries = database.cacheQueries

    override suspend fun read(key: String): String? =
        queries.getValue(key).executeAsOneOrNull()

    override suspend fun write(key: String, value: String) {
        queries.putValue(key, value)
    }

    override suspend fun remove(key: String) {
        queries.deleteValue(key)
    }
}
