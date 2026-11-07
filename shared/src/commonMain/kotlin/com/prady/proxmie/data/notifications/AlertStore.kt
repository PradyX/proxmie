package com.prady.proxmie.data.notifications

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.notifications.Alert
import com.prady.proxmie.domain.notifications.AlertCode
import com.prady.proxmie.domain.notifications.AlertState
import com.prady.proxmie.domain.notifications.AlertWatch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.time.Instant

/**
 * The admitted-alert ledger is per connection and survives restarts. Watch
 * state is persisted with it so confirmation streaks, cooldown times and the
 * one-alert-per-episode rule cannot reset every time the screen is reopened.
 * A corrupt document starts empty rather than blocking notifications.
 */
class AlertStore(
    private val store: PreferenceStore?,
    private val json: Json = Json,
) {
    suspend fun load(connectionId: String): AlertState {
        if (connectionId.isEmpty()) return AlertState()
        val raw = store?.read(key(connectionId)) ?: return AlertState()
        if (raw.isEmpty()) return AlertState()
        return try {
            val root = json.parseToJsonElement(raw) as? JsonObject ?: return AlertState()
            if (root.int("schemaVersion") != SchemaVersion) return AlertState()
            val alerts = (root["alerts"] as? JsonArray)
                ?.mapNotNull { value -> (value as? JsonObject)?.alert() }
                .orEmpty()
            val watches = (root["watches"] as? JsonArray)
                ?.mapNotNull { value -> (value as? JsonObject)?.watch() }
                .orEmpty()
                .associateBy { it.key }
            AlertState(watches = watches, alerts = alerts)
        } catch (_: Exception) {
            AlertState()
        }
    }

    /** Deletes one connection's ledger and watch state. */
    suspend fun remove(connectionId: String) {
        if (connectionId.isEmpty()) return
        store?.remove(key(connectionId))
    }

    suspend fun save(connectionId: String, state: AlertState) {
        val preferenceStore = store ?: return
        if (connectionId.isEmpty()) return
        val alerts = state.alerts.map { alert ->
            JsonObject(
                buildMap {
                    put("id", JsonPrimitive(alert.id))
                    put("key", JsonPrimitive(alert.key))
                    put("code", JsonPrimitive(alert.code.name))
                    put("subject", JsonPrimitive(alert.subject))
                    put("detail", JsonPrimitive(alert.detail))
                    put("at", JsonPrimitive(alert.at.toString()))
                    alert.resolvedAt?.let { put("resolvedAt", JsonPrimitive(it.toString())) }
                },
            )
        }
        val watches = state.watches.values
            .sortedBy { it.key }
            .map { watch ->
                JsonObject(
                    buildMap {
                        put("key", JsonPrimitive(watch.key))
                        watch.code?.let { put("code", JsonPrimitive(it.name)) }
                        put("active", JsonPrimitive(watch.active))
                        put("streak", JsonPrimitive(watch.streak))
                        watch.candidate?.let { put("candidate", JsonPrimitive(it.name)) }
                        put("checkpointed", JsonPrimitive(watch.checkpointed))
                        watch.lastObservedAt?.let {
                            put("lastObservedAt", JsonPrimitive(it.toString()))
                        }
                        watch.activeSince?.let { put("activeSince", JsonPrimitive(it.toString())) }
                        put("announced", JsonPrimitive(watch.announced))
                        watch.alertId?.let { put("alertId", JsonPrimitive(it)) }
                        watch.lastAlertAt?.let { put("lastAlertAt", JsonPrimitive(it.toString())) }
                    },
                )
            }
        val document = JsonObject(
            mapOf(
                "schemaVersion" to JsonPrimitive(SchemaVersion),
                "alerts" to JsonArray(alerts),
                "watches" to JsonArray(watches),
            ),
        )
        preferenceStore.write(key(connectionId), document.toString())
    }

    private fun JsonObject.alert(): Alert? {
        val id = string("id") ?: return null
        val key = string("key") ?: return null
        val code = string("code")?.let { name ->
            AlertCode.entries.firstOrNull { it.name == name }
        } ?: return null
        val at = string("at")?.let { runCatching { Instant.parse(it) }.getOrNull() }
            ?: return null
        return Alert(
            id = id,
            key = key,
            code = code,
            subject = string("subject").orEmpty(),
            detail = string("detail").orEmpty(),
            at = at,
            resolvedAt = string("resolvedAt")?.let {
                runCatching { Instant.parse(it) }.getOrNull()
            },
        )
    }

    private fun JsonObject.watch(): AlertWatch? {
        val key = string("key") ?: return null
        return AlertWatch(
            key = key,
            code = string("code")?.let { name ->
                AlertCode.entries.firstOrNull { it.name == name }
            },
            active = boolean("active") ?: false,
            streak = int("streak") ?: 0,
            candidate = string("candidate")?.let { name ->
                AlertCode.entries.firstOrNull { it.name == name }
            },
            checkpointed = boolean("checkpointed") ?: false,
            lastObservedAt = instant("lastObservedAt"),
            activeSince = instant("activeSince"),
            announced = boolean("announced") ?: false,
            alertId = string("alertId"),
            lastAlertAt = instant("lastAlertAt"),
        )
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.boolean(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.instant(key: String): Instant? =
        string(key)?.let { runCatching { Instant.parse(it) }.getOrNull() }

    companion object {
        const val SchemaVersion = 1
        const val KeyPrefix = "proxmie.alerts.v1."

        fun key(connectionId: String): String = "$KeyPrefix$connectionId"
    }
}
