package com.prady.proxmie.domain.notifications

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/**
 * System delivery is a separate opt-in from collection preferences: enabling
 * it never starts reads. This mirrors Flutter's `LocalDeliveryPreferences`,
 * including the connection ownership and the generation used by background
 * workers to reject a queued event after the user turns delivery off.
 */
data class AlertDeliveryPreferences(
    val connectionId: String? = null,
    val enabled: Boolean = false,
    val backgroundEnabled: Boolean = false,
    val backgroundIntervalMinutes: Int = DefaultIntervalMinutes,
    val backgroundGeneration: Int = 0,
) {
    fun encode(json: Json = Json): String = JsonObject(
        buildMap {
            put("schemaVersion", JsonPrimitive(AlertDeliveryPreferences.SchemaVersion))
            put("connectionId", connectionId?.let(::JsonPrimitive) ?: JsonNull)
            put("enabled", JsonPrimitive(enabled))
            put("backgroundEnabled", JsonPrimitive(backgroundEnabled))
            put("backgroundIntervalMinutes", JsonPrimitive(backgroundIntervalMinutes))
            put("backgroundGeneration", JsonPrimitive(backgroundGeneration))
        },
    ).toString()

    companion object {
        const val SchemaVersion = 2
        const val DefaultIntervalMinutes = 30
        val IntervalOptions = listOf(15, 30, 60)
        private val ConnectionIdPattern = Regex("^server-[a-f0-9]{32}$")

        /**
         * Schema 1 records (enabled only) still load with background off, as in
         * Flutter. A record whose enabled/background flags lack a connection is
         * rejected rather than silently widening delivery to another server.
         */
        fun decode(raw: String, json: Json = Json): AlertDeliveryPreferences {
            val root = json.parseToJsonElement(raw) as? JsonObject
                ?: throw IllegalArgumentException("Unsupported system alert preferences")
            val schema = root.int("schemaVersion")
            if (schema != 1 && schema != SchemaVersion) {
                throw IllegalArgumentException("Unsupported system alert preferences")
            }
            val connection = when (val value = root["connectionId"]) {
                null, JsonNull -> null
                is JsonPrimitive -> value.takeIf { it.isString }?.content
                else -> null
            }
            if (root["connectionId"] != null &&
                root["connectionId"] != JsonNull &&
                connection == null
            ) {
                throw IllegalArgumentException("Unsupported system alert preferences")
            }
            if (connection != null && !ConnectionIdPattern.matches(connection)) {
                throw IllegalArgumentException("Unsupported system alert preferences")
            }
            val enabled = root.boolean("enabled")
                ?: throw IllegalArgumentException("Unsupported system alert preferences")
            if (enabled && connection == null) {
                throw IllegalArgumentException("Unsupported system alert preferences")
            }
            val background = root.boolean("backgroundEnabled") ?: false
            val interval = root.int("backgroundIntervalMinutes") ?: DefaultIntervalMinutes
            val generation = root.int("backgroundGeneration") ?: 0
            if (interval !in IntervalOptions || generation < 0 || (background && connection == null)) {
                throw IllegalArgumentException("Unsupported background preferences")
            }
            return AlertDeliveryPreferences(
                connectionId = connection,
                enabled = enabled,
                backgroundEnabled = background,
                backgroundIntervalMinutes = interval,
                backgroundGeneration = generation,
            )
        }

        private fun JsonObject.int(key: String): Int? =
            (this[key] as? JsonPrimitive)?.intOrNull

        private fun JsonObject.boolean(key: String): Boolean? =
            (this[key] as? JsonPrimitive)?.booleanOrNull
    }
}
