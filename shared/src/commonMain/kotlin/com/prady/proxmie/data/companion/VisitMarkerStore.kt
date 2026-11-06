package com.prady.proxmie.data.companion

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.companion.StoredVisitSnapshot
import com.prady.proxmie.domain.companion.VisitSnapshot
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * The last visit's evidence for one saved connection, 1:1 with Flutter's
 * `proxmie.visit.marker.v1.<connectionId>` document: schema version 1 and one
 * snapshot JSON value. A corrupt or newer document loads as no previous visit
 * and is left untouched; clearing removes only this connection's marker.
 */
class VisitMarkerStore(
    private val store: PreferenceStore?,
    private val json: Json = Json { encodeDefaults = true },
) {
    suspend fun load(connectionId: String): VisitSnapshot? {
        if (connectionId.isEmpty()) return null
        val raw = store?.read(key(connectionId)) ?: return null
        if (raw.isEmpty()) return null
        return try {
            val document = json.parseToJsonElement(raw) as? JsonObject ?: return null
            if ((document["schemaVersion"] as? JsonPrimitive)?.intOrNull != SchemaVersion) {
                return null
            }
            val values = document["values"] as? JsonArray ?: return null
            val encoded = (values.firstOrNull() as? JsonPrimitive)
                ?.takeIf { it.isString }?.content
                ?: return null
            if (encoded.length > MaxValueLength) return null
            val stored = json.decodeFromString<StoredVisitSnapshot>(encoded)
            VisitSnapshot.fromStored(stored)
        } catch (_: Exception) {
            null
        }
    }

    suspend fun save(connectionId: String, snapshot: VisitSnapshot) {
        val preferenceStore = store ?: return
        if (connectionId.isEmpty()) return
        val document = JsonObject(
            mapOf(
                "schemaVersion" to JsonPrimitive(SchemaVersion),
                "values" to JsonArray(
                    listOf(JsonPrimitive(json.encodeToString(snapshot.toStored()))),
                ),
            ),
        )
        preferenceStore.write(key(connectionId), document.toString())
    }

    suspend fun clear(connectionId: String) {
        if (connectionId.isEmpty()) return
        store?.remove(key(connectionId))
    }

    companion object {
        private const val SchemaVersion = 1
        private const val MaxValueLength = 4000
        const val KeyPrefix = "proxmie.visit.marker.v1."

        fun key(connectionId: String): String = "$KeyPrefix$connectionId"
    }
}
