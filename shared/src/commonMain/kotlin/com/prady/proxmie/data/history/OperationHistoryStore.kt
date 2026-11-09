package com.prady.proxmie.data.history

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.history.ChangeCheckVerdict
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.history.HistorySection
import com.prady.proxmie.domain.operations.OperationPhase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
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

    /** Updates a receipt without changing its place in the timeline. */
    fun update(entry: HistoryEntry) {
        _entries.update { current ->
            val index = current.indexOfFirst { it.id == entry.id }
            if (index < 0) {
                current
            } else {
                current.toMutableList().also { it[index] = entry }
            }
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
                    // Older rows wrote null messages as ""; both mean no message.
                    message = row.string("message")?.takeIf { it.isNotEmpty() },
                    guestId = (row["guestId"] as? JsonPrimitive)?.content?.toLongOrNull(),
                    taskId = row.string("taskId"),
                    targetNode = row.string("targetNode"),
                    guestKind = row.string("guestKind")?.let { value ->
                        enumValues<GuestKind>().firstOrNull { it.name == value }
                    },
                    connectionId = row.string("connectionId"),
                    changeKind = row.string("changeKind")?.let { value ->
                        enumValues<GuestChangeKind>().firstOrNull { it.name == value }
                    },
                    expected = (row["expected"] as? JsonObject)
                        ?.entries?.associate { it.key to it.value.toAny() }.orEmpty(),
                    checkVerdict = row.string("checkVerdict")?.let { value ->
                        enumValues<ChangeCheckVerdict>().firstOrNull { it.name == value }
                    },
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
                buildMap<String, JsonElement> {
                    put("id", JsonPrimitive(entry.id))
                    put("at", JsonPrimitive(entry.at.toString()))
                    put("serverName", JsonPrimitive(entry.serverName))
                    put("guestName", JsonPrimitive(entry.guestName))
                    put("summary", JsonPrimitive(entry.summary))
                    put("section", JsonPrimitive(entry.section.name))
                    put("phase", JsonPrimitive(entry.phase.name))
                    entry.message?.let { put("message", JsonPrimitive(it)) }
                    entry.guestId?.let { put("guestId", JsonPrimitive(it)) }
                    entry.taskId?.let { put("taskId", JsonPrimitive(it)) }
                    entry.targetNode?.let { put("targetNode", JsonPrimitive(it)) }
                    entry.guestKind?.let { put("guestKind", JsonPrimitive(it.name)) }
                    entry.connectionId?.let { put("connectionId", JsonPrimitive(it)) }
                    entry.changeKind?.let { put("changeKind", JsonPrimitive(it.name)) }
                    if (entry.expected.isNotEmpty()) {
                        put("expected", expectedJson(entry.expected))
                    }
                    entry.checkVerdict?.let { put("checkVerdict", JsonPrimitive(it.name)) }
                },
            )
        }
        store.write(Key, JsonObject(mapOf("entries" to JsonArray(rows))).toString())
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun expectedJson(values: Map<String, Any?>): JsonObject =
        JsonObject(values.mapValues { (_, value) -> anyJson(value) })

    private fun anyJson(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is String -> JsonPrimitive(value)
        is Map<*, *> -> JsonObject(
            value.entries.associate { (key, nested) -> key.toString() to anyJson(nested) },
        )
        is List<*> -> JsonArray(value.map { anyJson(it) })
        else -> JsonPrimitive(value.toString())
    }

    private fun JsonElement.toAny(): Any? = when (this) {
        is JsonNull -> null
        is JsonObject -> entries.associate { it.key to it.value.toAny() }
        is JsonArray -> map { it.toAny() }
        is JsonPrimitive -> if (isString) content else content.toLongOrNull()
            ?: content.toDoubleOrNull()
            ?: content.toBooleanStrictOrNull()
            ?: content
    }

    companion object {
        const val Key = "history.v1"
    }
}
