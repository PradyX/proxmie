package com.prady.proxmie.data.notifications

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.notifications.HealthPolicy
import com.prady.proxmie.domain.notifications.NotificationCategory
import com.prady.proxmie.domain.notifications.NotificationPreferences
import com.prady.proxmie.domain.notifications.NotificationSeverity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.time.Instant

/**
 * Alert preferences are owned by one saved connection and never shared across
 * servers. The document is schema-versioned and fully normalised on read:
 * an unknown category, threshold or retention value falls back to the safe
 * default instead of making the page unusable. A corrupt document starts from
 * the defaults and is not overwritten until the user changes something.
 */
class NotificationPreferencesStore(
    private val store: PreferenceStore?,
    private val json: Json = Json,
) {
    suspend fun load(connectionId: String): NotificationPreferences {
        if (connectionId.isEmpty()) return NotificationPreferences.Default
        val raw = store?.read(key(connectionId)) ?: return NotificationPreferences.Default
        if (raw.isEmpty()) return NotificationPreferences.Default
        return try {
            val root = json.parseToJsonElement(raw) as? JsonObject
                ?: return NotificationPreferences.Default
            if (root.int("schemaVersion") != SchemaVersion) return NotificationPreferences.Default
            val muted = (root["mutedCategories"] as? JsonArray)
                ?.mapNotNull { value ->
                    (value as? JsonPrimitive)?.takeIf { it.isString }?.content
                        ?.let { name -> NotificationCategory.entries.firstOrNull { it.name == name } }
                }
                ?.toSet()
                .orEmpty()
            val minimum = root.string("minimumSeverity")
                ?.let { name -> NotificationSeverity.entries.firstOrNull { it.name == name } }
                ?: NotificationPreferences.Default.minimumSeverity
            val health = root["health"] as? JsonObject
            NotificationPreferences(
                mutedCategories = muted,
                minimumSeverity = minimum,
                backupResults = root.boolean("backupResults") ?: false,
                snoozedUntil = root.instant("snoozedUntil"),
                maintenanceUntil = root.instant("maintenanceUntil"),
                quietHours = root.boolean("quietHours") ?: false,
                quietStartMinutes = root.int("quietStartMinutes")
                    ?: NotificationPreferences.DefaultQuietStart,
                quietEndMinutes = root.int("quietEndMinutes")
                    ?: NotificationPreferences.DefaultQuietEnd,
                criticalBypass = root.boolean("criticalBypass") ?: false,
                retentionDays = root.int("retentionDays")
                    ?: NotificationPreferences.DefaultRetentionDays,
                health = HealthPolicy(
                    storagePressure = health?.boolean("storagePressure") ?: false,
                    resourcePressure = health?.boolean("resourcePressure") ?: false,
                    storagePercent = health?.int("storagePercent")
                        ?: HealthPolicy.DefaultPercent,
                    cpuPercent = health?.int("cpuPercent") ?: HealthPolicy.DefaultPercent,
                    memoryPercent = health?.int("memoryPercent") ?: HealthPolicy.DefaultPercent,
                    samples = health?.int("samples") ?: HealthPolicy.DefaultSamples,
                    cooldownMinutes = health?.int("cooldownMinutes")
                        ?: HealthPolicy.DefaultCooldown,
                    stateGuests = health?.strings("stateGuests").orEmpty(),
                    protectedGuests = health?.strings("protectedGuests").orEmpty(),
                    backupAgeDays = health?.int("backupAgeDays")
                        ?: HealthPolicy.DefaultBackupAgeDays,
                ),
            ).normalised()
        } catch (_: Exception) {
            NotificationPreferences.Default
        }
    }

    /** Deletes one connection's notification preferences. */
    suspend fun remove(connectionId: String) {
        if (connectionId.isEmpty()) return
        store?.remove(key(connectionId))
    }

    suspend fun save(connectionId: String, preferences: NotificationPreferences) {
        val preferenceStore = store ?: return
        if (connectionId.isEmpty()) return
        val value = preferences.normalised()
        val health = JsonObject(
            buildMap {
                put("storagePressure", JsonPrimitive(value.health.storagePressure))
                put("resourcePressure", JsonPrimitive(value.health.resourcePressure))
                put("storagePercent", JsonPrimitive(value.health.storagePercent))
                put("cpuPercent", JsonPrimitive(value.health.cpuPercent))
                put("memoryPercent", JsonPrimitive(value.health.memoryPercent))
                put("samples", JsonPrimitive(value.health.samples))
                put("cooldownMinutes", JsonPrimitive(value.health.cooldownMinutes))
                put(
                    "stateGuests",
                    JsonArray(value.health.stateGuests.sorted().map { JsonPrimitive(it) }),
                )
                put(
                    "protectedGuests",
                    JsonArray(value.health.protectedGuests.sorted().map { JsonPrimitive(it) }),
                )
                put("backupAgeDays", JsonPrimitive(value.health.backupAgeDays))
            },
        )
        val document = JsonObject(
            buildMap {
                put("schemaVersion", JsonPrimitive(SchemaVersion))
                put(
                    "mutedCategories",
                    JsonArray(value.mutedCategories.map { JsonPrimitive(it.name) }),
                )
                put("minimumSeverity", JsonPrimitive(value.minimumSeverity.name))
                put("backupResults", JsonPrimitive(value.backupResults))
                value.snoozedUntil?.let { put("snoozedUntil", JsonPrimitive(it.toString())) }
                value.maintenanceUntil?.let {
                    put("maintenanceUntil", JsonPrimitive(it.toString()))
                }
                put("quietHours", JsonPrimitive(value.quietHours))
                put("quietStartMinutes", JsonPrimitive(value.quietStartMinutes))
                put("quietEndMinutes", JsonPrimitive(value.quietEndMinutes))
                put("criticalBypass", JsonPrimitive(value.criticalBypass))
                put("retentionDays", JsonPrimitive(value.retentionDays))
                put("health", health)
            },
        )
        preferenceStore.write(key(connectionId), document.toString())
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.boolean(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.strings(key: String): Set<String>? =
        (this[key] as? JsonArray)
            ?.mapNotNull { value -> (value as? JsonPrimitive)?.takeIf { it.isString }?.content }
            ?.toSet()

    private fun JsonObject.instant(key: String): Instant? =
        string(key)?.let { runCatching { Instant.parse(it) }.getOrNull() }

    companion object {
        const val SchemaVersion = 1
        const val KeyPrefix = "proxmie.notification.preferences.v1."

        fun key(connectionId: String): String = "$KeyPrefix$connectionId"
    }
}
