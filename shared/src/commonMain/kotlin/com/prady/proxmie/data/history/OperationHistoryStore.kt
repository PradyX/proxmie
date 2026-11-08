package com.prady.proxmie.data.history

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.history.HistorySection
import com.prady.proxmie.domain.operations.OperationPhase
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
import kotlin.time.Instant

/**
 * The timeline of receipts behind the History screen. Newest first, capped so
 * a long-lived session cannot grow it without bound. With a store, the ledger
 * survives restarts — the Flutter app keeps it in secure storage; here it is
 * the same SQLDelight database as the cache, and a corrupt ledger is dropped
 * in favour of an empty timeline rather than blocking history.
 */
class OperationHistoryStore(
    private val maxEntries: Int = 200,
    private val store: PreferenceStore? = null,
    private val json: Json = Json,
) {
    private val _entries = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val entries: StateFlow<List<HistoryEntry>> = _entries.asStateFlow()

    fun record(entry: HistoryEntry) {
        _entries.update { current ->
            (listOf(entry) + current.filterNot { it.id == entry.id }).take(maxEntries)
        }
    }

    fun clear() {
        _entries.value = emptyList()
    }

    /** Reads the last saved ledger. A corrupt ledger starts empty. */
    suspend fun load() {
        val raw = store?.read(Key) ?: return
        _entries.value = try {
            val rows = (json.parseToJsonElement(raw) as? JsonObject)
                ?.get("entries") as? JsonArray ?: return
            rows.mapNotNull { it as? JsonObject }.mapNotNull { row ->
                val id = row.string("id") ?: return@mapNotNull null
                val at = row.string("at")?.let { runCatching { Instant.parse(it) }.getOrNull() }
                    ?: return@mapNotNull null
                val phase = row.string("phase")
                    ?.let { runCatching { OperationPhase.valueOf(it) }.getOrNull() }
                    ?: return@mapNotNull null
                val summary = row.string("summary").orEmpty()
                HistoryEntry(
                    id = id,
                    at = at,
                    serverName = row.string("serverName").orEmpty(),
                    guestName = row.string("guestName").orEmpty(),
                    summary = summary,
                    section = HistorySection.fromStored(row.string("section"))
                        ?: HistorySection.fromLegacySummary(summary),
                    phase = phase,
                    message = row.string("message"),
                )
            }.take(maxEntries)
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Writes the current ledger. A missing store is a no-op. */
    suspend fun persist() {
        val store = store ?: return
        val rows = _entries.value.map { entry ->
            JsonObject(
                mapOf(
                    "id" to JsonPrimitive(entry.id),
                    "at" to JsonPrimitive(entry.at.toString()),
                    "serverName" to JsonPrimitive(entry.serverName),
                    "guestName" to JsonPrimitive(entry.guestName),
                    "summary" to JsonPrimitive(entry.summary),
                    "section" to JsonPrimitive(entry.section.name),
                    "phase" to JsonPrimitive(entry.phase.name),
                    "message" to (entry.message?.let { JsonPrimitive(it) } ?: JsonPrimitive("")),
                ),
            )
        }
        store.write(Key, JsonObject(mapOf("entries" to JsonArray(rows))).toString())
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    companion object {
        const val Key = "history.v1"
    }
}
