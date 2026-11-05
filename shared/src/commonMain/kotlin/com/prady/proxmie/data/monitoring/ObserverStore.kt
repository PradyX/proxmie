package com.prady.proxmie.data.monitoring

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.domain.monitoring.ObserverConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * One observer configuration per saved connection, stored in platform secure
 * storage because the document includes the status token. The wire shape is
 * the same schema-1 string-list document Flutter uses, so a corrupt or newer
 * record loads as "none configured" and is left untouched.
 */
class ObserverStore(
    private val storage: SecureStorage,
    private val json: Json = Json,
) {
    suspend fun load(connectionId: String): ObserverConfig? {
        if (connectionId.isBlank()) return null
        val raw = storage.read(key(connectionId)) ?: return null
        if (raw.isEmpty()) return null
        return try {
            val document = json.parseToJsonElement(raw) as? JsonObject ?: return null
            val schema = (document["schemaVersion"] as? JsonPrimitive)?.intOrNull
            if (schema != SchemaVersion) return null
            val values = document["values"] as? JsonArray ?: return null
            val encoded = (values.firstOrNull() as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.content
                ?: return null
            if (encoded.length > MAX_VALUE_LENGTH) return null
            val row = json.parseToJsonElement(encoded) as? JsonObject ?: return null
            ObserverConfig.fromValues(
                url = (row["url"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
                token = (row["token"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
            )
        } catch (_: Exception) {
            null
        }
    }

    suspend fun save(connectionId: String, config: ObserverConfig) {
        if (connectionId.isBlank()) return
        val encoded = buildJsonObject {
            put("url", config.url)
            put("token", config.token)
        }.toString()
        require(encoded.length <= MAX_VALUE_LENGTH) { "observer configuration is too large" }
        val document = buildJsonObject {
            put("schemaVersion", SchemaVersion)
            putJsonArray("values") { add(JsonPrimitive(encoded)) }
        }.toString()
        val storageKey = key(connectionId)
        storage.write(storageKey, document)
        if (storage.read(storageKey) != document) {
            throw IllegalStateException("observer configuration was not persisted")
        }
    }

    suspend fun clear(connectionId: String) {
        if (connectionId.isBlank()) return
        val storageKey = key(connectionId)
        // Some keychain backends reject deletion of an absent item.
        if (storage.read(storageKey) == null) return
        storage.delete(storageKey)
        if (storage.read(storageKey) != null) {
            throw IllegalStateException("observer configuration was not removed")
        }
    }

    companion object {
        const val SchemaVersion = 1
        const val KeyPrefix = "proxmie.observer.config.v1."
        private const val MAX_VALUE_LENGTH = 1024

        fun key(connectionId: String): String = "$KeyPrefix$connectionId"
    }
}
