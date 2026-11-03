package com.prady.proxmie.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import okio.Path.Companion.toPath

/** Full file path of the session preferences file — per-platform. */
expect fun sessionDataStorePath(): String

/**
 * Preferences DataStore-backed session. Exposes the auth token as a cold
 * [Flow] for Compose to collect. Created once via Koin (`single`).
 */
class UserSessionStore {
    private val dataStore: DataStore<Preferences> by lazy {
        androidx.datastore.preferences.core.PreferenceDataStoreFactory
            .createWithPath { sessionDataStorePath().toPath() }
    }

    private object Keys {
        val AUTH_TOKEN = stringPreferencesKey("user_token")
        val USER_TYPE = stringPreferencesKey("user_type")
    }

    val authToken: Flow<String?> =
        dataStore.data.map { it[Keys.AUTH_TOKEN] }

    val userType: Flow<String?> =
        dataStore.data.map { it[Keys.USER_TYPE] }

    suspend fun saveAuthToken(token: String) {
        dataStore.edit { it[Keys.AUTH_TOKEN] = token }
    }

    suspend fun saveUserType(type: String) {
        dataStore.edit { it[Keys.USER_TYPE] = type }
    }

    suspend fun clear() {
        dataStore.edit { it.clear() }
    }
}
