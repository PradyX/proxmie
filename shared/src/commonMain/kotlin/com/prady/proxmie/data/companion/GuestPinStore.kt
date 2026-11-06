package com.prady.proxmie.data.companion

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.companion.GuestPinKey
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** A saved pin set for one connection, published after a successful write. */
data class PinChange(val connectionId: String, val pins: Set<String>)

/**
 * Pinned guests for one saved connection, 1:1 with Flutter's
 * `proxmie.guest.pins.v1.<connectionId>` document: schema version 1, a
 * `values` list of `server-…/route` keys. A corrupt or newer document loads
 * empty and is left untouched until the next explicit change; a pin from
 * another connection cannot be read here because the connection id is part of
 * both the key and the document key.
 */
class GuestPinStore(
    private val store: PreferenceStore?,
    private val json: Json = Json,
) {
    private val _updates = MutableSharedFlow<PinChange>(extraBufferCapacity = 16)

    /** Home and Guest Detail share one store, so a saved pin reaches both. */
    val updates: SharedFlow<PinChange> = _updates.asSharedFlow()

    suspend fun load(connectionId: String): Set<String> {
        if (connectionId.isEmpty()) return emptySet()
        val raw = store?.read(key(connectionId)) ?: return emptySet()
        if (raw.isEmpty()) return emptySet()
        return try {
            val document = json.parseToJsonElement(raw) as? JsonObject ?: return emptySet()
            if ((document["schemaVersion"] as? JsonPrimitive)?.intOrNull != SchemaVersion) {
                return emptySet()
            }
            val values = document["values"] as? JsonArray ?: return emptySet()
            values.mapNotNull { value ->
                val text = (value as? JsonPrimitive)
                    ?.takeIf { it.isString }?.content
                    ?: return@mapNotNull null
                if (text.length > MaxKeyLength) return@mapNotNull null
                val pin = GuestPinKey.parse(text) ?: return@mapNotNull null
                pin.key.takeIf { pin.connectionId == connectionId }
            }.toSet()
        } catch (_: Exception) {
            emptySet()
        }
    }

    suspend fun save(connectionId: String, pins: Set<String>) {
        val preferenceStore = store ?: return
        if (connectionId.isEmpty()) return
        val values = pins
            .mapNotNull { GuestPinKey.parse(it) }
            .filter { it.connectionId == connectionId }
            .take(MaxPins)
        val document = JsonObject(
            mapOf(
                "schemaVersion" to JsonPrimitive(SchemaVersion),
                "values" to JsonArray(values.map { JsonPrimitive(it.key) }),
            ),
        )
        preferenceStore.write(key(connectionId), document.toString())
        _updates.emit(PinChange(connectionId, values.map { it.key }.toSet()))
    }

    companion object {
        private const val SchemaVersion = 1
        private const val MaxPins = 200
        private const val MaxKeyLength = 512
        const val KeyPrefix = "proxmie.guest.pins.v1."

        fun key(connectionId: String): String = "$KeyPrefix$connectionId"
    }
}
