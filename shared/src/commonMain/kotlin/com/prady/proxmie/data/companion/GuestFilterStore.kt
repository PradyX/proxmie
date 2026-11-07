package com.prady.proxmie.data.companion

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.inventory.SavedGuestFilter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * Saved guest filter presets for one saved connection, 1:1 with Flutter's
 * `proxmie.guest.filters.v1.<connectionId>` document: schema version 1 and a
 * `values` list of JSON strings. A corrupt or newer document loads empty and
 * is left untouched until the next explicit change, so raw data survives for
 * recovery. Invalid entries are skipped rather than failing the whole list.
 */
class GuestFilterStore(
    private val store: PreferenceStore?,
) {
    suspend fun load(connectionId: String): List<SavedGuestFilter> {
        if (connectionId.isEmpty()) return emptyList()
        val raw = store?.read(key(connectionId)) ?: return emptyList()
        if (raw.isEmpty()) return emptyList()
        return try {
            val document = Json.parseToJsonElement(raw) as? JsonObject ?: return emptyList()
            if ((document["schemaVersion"] as? JsonPrimitive)?.intOrNull != SchemaVersion) {
                return emptyList()
            }
            val values = document["values"] as? JsonArray ?: return emptyList()
            values.mapNotNull { element ->
                val text = (element as? JsonPrimitive)
                    ?.takeIf { it.isString }
                    ?.content
                    ?: return@mapNotNull null
                if (text.length > MaxValueLength) return@mapNotNull null
                SavedGuestFilter.fromJson(text)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun save(connectionId: String, filters: List<SavedGuestFilter>) {
        val preferenceStore = store ?: return
        if (connectionId.isEmpty()) return
        val document = buildJsonObject {
            put("schemaVersion", SchemaVersion)
            put(
                "values",
                buildJsonArray {
                    filters.take(MaxValues).forEach { filter ->
                        add(JsonPrimitive(filter.toJson()))
                    }
                },
            )
        }
        preferenceStore.write(key(connectionId), document.toString())
    }

    companion object {
        private const val SchemaVersion = 1
        private const val MaxValues = 200
        private const val MaxValueLength = 512
        const val KeyPrefix = "proxmie.guest.filters.v1."

        fun key(connectionId: String): String = "$KeyPrefix$connectionId"
    }
}
