package com.prady.proxmie.data.notifications

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.domain.notifications.AlertDeliveryPreferences
import kotlinx.serialization.json.Json

/**
 * The separate system-alert record. It is deliberately not stored with the
 * collection preferences: turning delivery off must not rewrite or discard the
 * user's category, severity, quiet-hour or health choices.
 */
interface AlertDeliveryStore {
    suspend fun load(): AlertDeliveryPreferences
    suspend fun save(preferences: AlertDeliveryPreferences)
    suspend fun remove()
}

class SecureAlertDeliveryStore(
    private val storage: SecureStorage?,
    private val json: Json = Json,
) : AlertDeliveryStore {
    override suspend fun load(): AlertDeliveryPreferences {
        val raw = storage?.read(Key)?.takeIf { it.isNotBlank() } ?: return AlertDeliveryPreferences()
        return AlertDeliveryPreferences.decode(raw, json)
    }

    override suspend fun save(preferences: AlertDeliveryPreferences) {
        val store = storage ?: throw IllegalStateException("System alert storage is unavailable")
        val raw = preferences.encode(json)
        store.write(Key, raw)
        if (store.read(Key) != raw) {
            throw IllegalStateException("System alert preference was not verified")
        }
    }

    override suspend fun remove() {
        storage?.delete(Key)
    }

    companion object {
        const val Key = "proxmie.notification.delivery.v1"
    }
}
