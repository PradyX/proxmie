package com.prady.proxmie.data.services

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.services.ServiceLink
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * Saved service links, per connection, 1:1 with Flutter's `StringListPref`:
 * key `proxmie.service.links.v1.<connectionId>`, schema version 1, at most 200
 * values on write, and each stored value is one JSON object.
 *
 * A corrupt or newer document loads as empty and is left untouched; the next
 * explicit user change writes a new document. No link can be read across
 * connections because the connection id is part of the key.
 */
class ServiceLinkStore(
    private val store: PreferenceStore?,
    private val json: Json = Json,
) {
    suspend fun load(connectionId: String): List<ServiceLink> {
        val raw = store?.read(key(connectionId)) ?: return emptyList()
        if (raw.isEmpty()) return emptyList()
        return try {
            val document = json.parseToJsonElement(raw) as? JsonObject ?: return emptyList()
            val schema = (document["schemaVersion"] as? JsonPrimitive)?.intOrNull
            if (schema != 1) return emptyList()
            val values = document["values"] as? JsonArray ?: return emptyList()
            values.mapNotNull { value ->
                val encoded = (value as? JsonPrimitive)?.takeIf { it.isString }?.content
                    ?: return@mapNotNull null
                if (encoded.length > 512) return@mapNotNull null
                val row = json.parseToJsonElement(encoded) as? JsonObject
                    ?: return@mapNotNull null
                val map = row.entries.associate { (name, element) ->
                    name to ((element as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty())
                }
                ServiceLink.fromMap(map)
            }.take(MAX_LINKS)
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun save(connectionId: String, links: List<ServiceLink>) {
        val preferenceStore = store ?: return
        if (connectionId.isEmpty()) return
        val values = links.take(MAX_LINKS).map { link ->
            JsonPrimitive(
                JsonObject(
                    mapOf(
                        "id" to JsonPrimitive(link.id),
                        "label" to JsonPrimitive(link.label),
                        "url" to JsonPrimitive(link.url),
                    ),
                ).toString(),
            )
        }
        val document = JsonObject(
            mapOf(
                "schemaVersion" to JsonPrimitive(1),
                "values" to JsonArray(values),
            ),
        ).toString()
        preferenceStore.write(key(connectionId), document)
    }

    companion object {
        private const val MAX_LINKS = 200
        const val KeyPrefix = "proxmie.service.links.v1."

        fun key(connectionId: String): String = "$KeyPrefix$connectionId"
    }
}
