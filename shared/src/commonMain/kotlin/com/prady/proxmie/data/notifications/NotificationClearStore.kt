package com.prady.proxmie.data.notifications

import com.prady.proxmie.data.preferences.PreferenceStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Instant

/**
 * What the user cleared on the Notifications surface: alert ids and receipt ids
 * they dismissed, plus the instant before which history was cleared.
 *
 * This is display state only. The alert ledger and the operation receipts stay
 * untouched, so clearing never deletes an audit record, and a condition that
 * fires again arrives as a new episode with a new id and is shown again.
 */
data class NotificationClearState(
    val dismissedAlertIds: Set<String> = emptySet(),
    val dismissedReceiptIds: Set<String> = emptySet(),
    val historyClearedAt: Instant? = null,
) {
    fun dismissesAlert(alertId: String): Boolean = alertId in dismissedAlertIds

    fun dismissesReceipt(receiptId: String): Boolean = receiptId in dismissedReceiptIds

    /** True when history at this instant was already cleared. */
    fun hidesHistory(at: Instant): Boolean {
        val cleared = historyClearedAt ?: return false
        return at <= cleared
    }
}

/** Stores the clear state per connection so a cleared list stays cleared. */
class NotificationClearStore(
    private val store: PreferenceStore?,
    private val json: Json = Json,
) {
    suspend fun load(connectionId: String): NotificationClearState {
        if (connectionId.isEmpty()) return NotificationClearState()
        val raw = store?.read(key(connectionId)) ?: return NotificationClearState()
        if (raw.isEmpty()) return NotificationClearState()
        return try {
            val root = json.parseToJsonElement(raw) as? JsonObject ?: return NotificationClearState()
            val version = (root["schemaVersion"] as? JsonPrimitive)?.content?.toIntOrNull()
            if (version != SchemaVersion) return NotificationClearState()
            NotificationClearState(
                dismissedAlertIds = (root["dismissedAlerts"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf(String::isNotEmpty) }
                    .orEmpty()
                    .toSet(),
                dismissedReceiptIds = (root["dismissedReceipts"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf(String::isNotEmpty) }
                    .orEmpty()
                    .toSet(),
                historyClearedAt = (root["historyClearedAt"] as? JsonPrimitive)
                    ?.content
                    ?.takeIf(String::isNotEmpty)
                    ?.let { value -> runCatching { Instant.parse(value) }.getOrNull() },
            )
        } catch (_: Exception) {
            NotificationClearState()
        }
    }

    suspend fun save(connectionId: String, state: NotificationClearState) {
        val preferenceStore = store ?: return
        if (connectionId.isEmpty()) return
        val document = JsonObject(
            buildMap {
                put("schemaVersion", JsonPrimitive(SchemaVersion))
                put(
                    "dismissedAlerts",
                    JsonArray(state.dismissedAlertIds.sorted().map { JsonPrimitive(it) }),
                )
                put(
                    "dismissedReceipts",
                    JsonArray(state.dismissedReceiptIds.sorted().map { JsonPrimitive(it) }),
                )
                state.historyClearedAt?.let { put("historyClearedAt", JsonPrimitive(it.toString())) }
            },
        )
        preferenceStore.write(key(connectionId), document.toString())
    }

    private fun key(connectionId: String): String = "notifications.cleared.$connectionId"

    private companion object {
        const val SchemaVersion = 1
    }
}
