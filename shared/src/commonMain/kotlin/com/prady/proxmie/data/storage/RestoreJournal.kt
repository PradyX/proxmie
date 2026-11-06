package com.prady.proxmie.data.storage

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.storage.RestoreKind
import com.prady.proxmie.domain.storage.RestoreRecord
import com.prady.proxmie.domain.storage.StorageTarget
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.time.Instant

/**
 * Local journal for restores. It is written before the request leaves the
 * device, so a lost response becomes a record to reconcile, never a reason to
 * send the same restore twice. A corrupt journal disables restores instead of
 * silently discarding a reservation.
 */
class RestoreJournal(
    private val store: PreferenceStore,
    private val json: Json = Json,
    private val maxEntries: Int = 50,
) {
    suspend fun load(): List<RestoreRecord> {
        val raw = try {
            store.read(Key)
        } catch (_: Exception) {
            throw failure()
        } ?: return emptyList()
        return decode(raw)
    }

    /** Deletes only the records owned by [connectionId], keeping older profiles'. */
    suspend fun forgetConnection(connectionId: String) {
        if (connectionId.isEmpty()) return
        try {
            val current = load()
            val kept = current.filterNot { it.connectionId == connectionId }
            if (kept.size != current.size) save(kept)
        } catch (failure: ConnectionFailure) {
            throw failure
        } catch (_: Exception) {
            throw failure()
        }
    }

    suspend fun save(records: List<RestoreRecord>) {
        val raw = encode(records)
        decode(raw)
        try {
            store.write(Key, raw)
            if (store.read(Key) != raw) throw failure()
        } catch (failure: ConnectionFailure) {
            throw failure
        } catch (_: Exception) {
            throw failure()
        }
    }

    fun encode(records: List<RestoreRecord>): String {
        val rows = records.take(maxEntries).map { record ->
            JsonObject(
                buildMap {
                    put("id", JsonPrimitive(record.id))
                    put("connectionId", JsonPrimitive(record.connectionId))
                    put("serverName", JsonPrimitive(record.serverName))
                    put("node", JsonPrimitive(record.node))
                    put("kind", JsonPrimitive(record.kind.name))
                    put("volume", JsonPrimitive(record.volume))
                    put("vmid", JsonPrimitive(record.vmid))
                    put("storage", JsonPrimitive(record.storage))
                    put("overwrite", JsonPrimitive(record.overwrite))
                    put("phase", JsonPrimitive(record.phase.name))
                    put("submittedAt", JsonPrimitive(record.submittedAt.toString()))
                    put("taskId", record.taskId?.let(::JsonPrimitive) ?: JsonPrimitive(""))
                    put("fingerprint", JsonPrimitive(record.fingerprint))
                    put("routes", JsonArray(record.routes.map(::JsonPrimitive)))
                    put("checkedAt", JsonPrimitive(record.checkedAt?.toString() ?: ""))
                    put("message", JsonPrimitive(record.message ?: ""))
                },
            )
        }
        return JsonObject(
            mapOf(
                "schemaVersion" to JsonPrimitive(1),
                "restores" to JsonArray(rows),
            ),
        ).toString()
    }

    fun decode(raw: String): List<RestoreRecord> {
        try {
            val root = json.parseToJsonElement(raw) as? JsonObject ?: throw failure()
            val schema = (root["schemaVersion"] as? JsonPrimitive)?.longOrNull
            if (schema != 1L) throw failure()
            val rows = root["restores"] as? JsonArray ?: throw failure()
            if (rows.size > maxEntries) throw failure()
            val seen = mutableSetOf<String>()
            return rows.map { element ->
                val row = element as? JsonObject ?: throw failure()
                val record = RestoreRecord(
                    id = row.requiredString("id"),
                    connectionId = row.requiredString("connectionId"),
                    serverName = row.requiredString("serverName"),
                    node = row.requiredString("node"),
                    kind = RestoreKind.valueOf(row.requiredString("kind")),
                    volume = row.requiredString("volume"),
                    vmid = row.requiredLong("vmid"),
                    storage = row.requiredString("storage"),
                    overwrite = row.requiredBoolean("overwrite"),
                    phase = OperationPhase.valueOf(row.requiredString("phase")),
                    submittedAt = Instant.parse(row.requiredString("submittedAt")),
                    taskId = row.optionalString("taskId"),
                    fingerprint = row.requiredString("fingerprint"),
                    routes = row.stringArray("routes"),
                    checkedAt = row.optionalString("checkedAt")?.let(Instant::parse),
                    message = row.optionalString("message"),
                )
                validate(record, seen)
                if (record.phase == OperationPhase.submitting) {
                    record.copyWith(phase = OperationPhase.uncertain)
                } else {
                    record
                }
            }
        } catch (failure: ConnectionFailure) {
            throw failure
        } catch (_: Exception) {
            throw failure()
        }
    }

    private fun validate(record: RestoreRecord, seen: MutableSet<String>) {
        if (!ID.matches(record.id) ||
            !CONNECTION_ID.matches(record.connectionId) ||
            !FINGERPRINT.matches(record.fingerprint) ||
            !seen.add(record.id) ||
            !StorageTarget.validSegment(record.node) ||
            !StorageTarget.validSegment(record.storage) ||
            !safe(record.serverName, 256) ||
            !safe(record.volume, 512) ||
            record.vmid < 100 ||
            record.vmid > 999_999_999L ||
            record.routes.isEmpty() ||
            record.routes.size > 2 ||
            !record.routes.all(::httpsRoute) ||
            (record.tracking && record.taskId == null) ||
            (record.message != null && !safe(record.message, 1024))
        ) {
            throw failure()
        }
        record.taskId?.let { RestoreParser.taskId(it, record.node, record.kind, record.vmid) }
    }

    private fun httpsRoute(value: String): Boolean = try {
        val parsed = com.prady.proxmie.domain.companion.ServerAddress.parse(value)
        parsed.scheme == "https"
    } catch (_: Exception) {
        false
    }

    private fun safe(value: String, maximum: Int): Boolean =
        value.isNotEmpty() && value.length <= maximum && !CONTROL.containsMatchIn(value)

    private fun failure() = ConnectionFailure(
        ConnectionProblem.storage,
        "The restore journal could not be verified. Existing records were preserved. Restores are " +
            "disabled until it can be read and saved.",
    )

    private fun JsonObject.requiredString(key: String): String =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw failure()

    private fun JsonObject.optionalString(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() }

    private fun JsonObject.requiredLong(key: String): Long =
        (this[key] as? JsonPrimitive)?.longOrNull ?: throw failure()

    private fun JsonObject.requiredBoolean(key: String): Boolean =
        (this[key] as? JsonPrimitive)?.booleanOrNull ?: throw failure()

    private fun JsonObject.stringArray(key: String): List<String> =
        (this[key] as? JsonArray)?.map {
            (it as? JsonPrimitive)?.takeIf { primitive -> primitive.isString }?.content
                ?: throw failure()
        } ?: throw failure()

    companion object {
        const val Key = "restore.journal.v1"
        private val ID = Regex("""^restore-[a-f0-9]{32}$""")
        private val CONNECTION_ID = Regex("""^server-[a-f0-9]{32}$""")
        private val FINGERPRINT = Regex("""^[a-f0-9]{64}$""")
        private val CONTROL = Regex("""[\x00-\x1f\x7f]""")
    }
}
