package com.prady.proxmie.data.notifications

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.domain.notifications.AlertBackgroundReport
import com.prady.proxmie.domain.notifications.AlertBackgroundReportOutcome
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlin.time.Instant

/**
 * The reference keeps one last-check record in the connection secure storage,
 * separate from delivery preferences. Saving first reads the existing record
 * so a corrupt or future schema is preserved for recovery instead of being
 * silently overwritten.
 */
interface AlertBackgroundReportStore {
    suspend fun load(): AlertBackgroundReport?
    suspend fun save(report: AlertBackgroundReport)
    suspend fun remove()
}

class SecureAlertBackgroundReportStore(
    private val storage: SecureStorage?,
    private val json: Json = Json,
) : AlertBackgroundReportStore {

    override suspend fun load(): AlertBackgroundReport? {
        val raw = storage?.read(Key)?.takeIf { it.isNotBlank() } ?: return null
        val root = json.parseToJsonElement(raw) as? JsonObject
            ?: throw IllegalArgumentException("Invalid background check")
        if (root.int("schemaVersion") != SchemaVersion) {
            throw IllegalArgumentException("Invalid background check")
        }
        val connectionId = root.string("connectionId")
            ?.takeIf { ConnectionIdPattern.matches(it) }
            ?: throw IllegalArgumentException("Invalid background check")
        val checkedAt = root.string("checkedAt")
            ?.let { runCatching { Instant.parse(it) }.getOrNull() }
            ?: throw IllegalArgumentException("Invalid background check")
        val outcome = root.string("outcome")
            ?.let(AlertBackgroundReportOutcome::fromWire)
            ?: throw IllegalArgumentException("Invalid background check")
        return AlertBackgroundReport(connectionId, checkedAt, outcome)
    }

    override suspend fun save(report: AlertBackgroundReport) {
        val store = storage ?: throw IllegalStateException("Background check storage is unavailable")
        if (!ConnectionIdPattern.matches(report.connectionId)) {
            throw IllegalArgumentException("Invalid background check")
        }
        // Preserve corrupt/future records, exactly like the Flutter store.
        load()
        val raw = JsonObject(
            mapOf(
                "schemaVersion" to JsonPrimitive(SchemaVersion),
                "connectionId" to JsonPrimitive(report.connectionId),
                "checkedAt" to JsonPrimitive(report.checkedAt.toString()),
                "outcome" to JsonPrimitive(report.outcome.wire),
            ),
        ).toString()
        store.write(Key, raw)
        if (store.read(Key) != raw) {
            throw IllegalStateException("Unverified background check")
        }
    }

    override suspend fun remove() {
        storage?.delete(Key)
    }

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    companion object {
        const val Key = "proxmie.notification.background_check.v1"
        const val SchemaVersion = 1
        val ConnectionIdPattern = Regex("^server-[a-f0-9]{32}$")
    }
}
