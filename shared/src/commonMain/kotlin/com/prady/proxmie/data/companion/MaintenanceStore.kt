package com.prady.proxmie.data.companion

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.companion.MaintenanceWindow
import com.prady.proxmie.domain.companion.StoredMaintenanceWindow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * Maintenance windows for one saved connection, 1:1 with Flutter's
 * `proxmie.maintenance.v1.<connectionId>` document: schema version 1, a
 * `values` list where each entry is one window's JSON. A corrupt or newer
 * document loads as empty and is left untouched until the next explicit user
 * change; windows can never be read across connections.
 *
 * Deliberate difference: Flutter's `StringListPref` drops any stored value
 * longer than 512 characters, which can silently lose a valid window with a
 * note and ten steps. This store accepts values up to [MaxValueLength] so a
 * window that was accepted by the editor is never discarded on reload.
 */
class MaintenanceStore(
    private val store: PreferenceStore?,
    private val json: Json = Json,
) {
    suspend fun load(connectionId: String): List<MaintenanceWindow> {
        if (connectionId.isEmpty()) return emptyList()
        val raw = store?.read(key(connectionId)) ?: return emptyList()
        if (raw.isEmpty()) return emptyList()
        return try {
            val document = json.parseToJsonElement(raw) as? JsonObject ?: return emptyList()
            if ((document["schemaVersion"] as? JsonPrimitive)?.intOrNull != SchemaVersion) {
                return emptyList()
            }
            val values = document["values"] as? JsonArray ?: return emptyList()
            values.mapNotNull { value ->
                val encoded = (value as? JsonPrimitive)?.takeIf { it.isString }?.content
                    ?: return@mapNotNull null
                if (encoded.length > MaxValueLength) return@mapNotNull null
                val stored = json.decodeFromString<StoredMaintenanceWindow>(encoded)
                MaintenanceWindow.fromStored(stored)
            }.take(MaintenanceWindow.MaxWindows)
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun save(connectionId: String, windows: List<MaintenanceWindow>) {
        val preferenceStore = store ?: return
        if (connectionId.isEmpty()) return
        val values = windows.take(MaintenanceWindow.MaxWindows).map { window ->
            JsonPrimitive(json.encodeToString(window.toStored()))
        }
        val document = JsonObject(
            mapOf(
                "schemaVersion" to JsonPrimitive(SchemaVersion),
                "values" to JsonArray(values),
            ),
        )
        preferenceStore.write(key(connectionId), document.toString())
    }

    companion object {
        private const val SchemaVersion = 1
        private const val MaxValueLength = 4000
        const val KeyPrefix = "proxmie.maintenance.v1."

        fun key(connectionId: String): String = "$KeyPrefix$connectionId"
    }
}
