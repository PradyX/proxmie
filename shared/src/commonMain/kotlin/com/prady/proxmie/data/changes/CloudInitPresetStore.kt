package com.prady.proxmie.data.changes

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.changes.CloudInitPreset
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Saved cloud-init presets, per connection. The store survives restarts
 * through the shared SQLDelight database; pass null where a store makes no
 * sense (tests) and the presets stay in memory only.
 *
 * Fail-closed like everything else on the change path: rows that no longer
 * validate are dropped on load, a corrupt document starts empty, saving more
 * than [maxPresets] is refused, and a preset never leaves its own connection.
 */
class CloudInitPresetStore(
    private val maxPresets: Int = 30,
    private val store: PreferenceStore? = null,
    private val json: Json = Json,
) {
    private val _presets = MutableStateFlow<List<CloudInitPreset>>(emptyList())
    val presets: StateFlow<List<CloudInitPreset>> = _presets.asStateFlow()

    /** Presets saved for one connection, oldest first. */
    fun forConnection(connectionId: String): List<CloudInitPreset> =
        _presets.value.filter { it.connectionId == connectionId }

    /** Reads the last saved presets. Invalid rows are dropped, never kept. */
    suspend fun load() {
        val raw = store?.read(Key) ?: return
        _presets.value = try {
            val rows = (json.parseToJsonElement(raw) as? JsonObject)
                ?.get("presets") as? JsonArray ?: return
            rows.mapNotNull { it as? JsonObject }.mapNotNull { row ->
                runCatching {
                    CloudInitPreset.fromMap(
                        row.entries.associate { (key, value) ->
                            key to ((value as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty())
                        },
                    )
                }.getOrNull()
            }.take(maxPresets)
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Saves a preset for its own connection, replacing the same id. */
    suspend fun save(preset: CloudInitPreset) {
        // Validates before anything is kept: an invalid preset never reaches the store.
        val checked = CloudInitPreset.fromMap(preset.toMap())
        _presets.update { current ->
            val kept = current.filterNot { it.id == checked.id }
            if (kept.size >= maxPresets && current.none { it.id == checked.id }) throw storageFailure
            (kept + checked).takeLast(maxPresets)
        }
        persist()
    }

    /** Forgets one preset by id. Unknown ids are a no-op. */
    suspend fun remove(id: String) {
        _presets.update { current -> current.filterNot { it.id == id } }
        persist()
    }

    /** Forgets every preset owned by one connection. */
    suspend fun removeConnection(connectionId: String) {
        if (connectionId.isEmpty()) return
        _presets.update { current ->
            current.filterNot { it.connectionId == connectionId }
        }
        try {
            persist()
        } catch (failure: ConnectionFailure) {
            throw failure
        } catch (_: Exception) {
            throw storageFailure
        }
    }

    private suspend fun persist() {
        val store = store ?: return
        val rows = _presets.value.map { preset ->
            JsonObject(preset.toMap().mapValues { (_, value) -> JsonPrimitive(value) })
        }
        val raw = JsonObject(mapOf("presets" to JsonArray(rows))).toString()
        // A document that does not decode back is never written.
        json.parseToJsonElement(raw).jsonObject
        store.write(Key, raw)
    }

    companion object {
        const val Key = "cloudinit.presets.v1"

        val storageFailure = ConnectionFailure(
            ConnectionProblem.storage,
            "Cloud-init presets could not be saved. Reconnect before changing them.",
        )
    }
}
