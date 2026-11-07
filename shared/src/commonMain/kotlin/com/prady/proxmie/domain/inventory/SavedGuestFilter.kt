package com.prady.proxmie.domain.inventory

import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.domain.companion.GuestKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The status dimension of the guest list filter, shared by the live chips and
 * saved presets so both always speak the same vocabulary. Port of Flutter's
 * `GuestStateFilter` (`main:features/inventory/domain/saved_guest_filter.dart`).
 */
enum class GuestStateFilter(val label: String) {
    all("All"),
    running("Running"),
    stopped("Stopped"),
    templates("Templates"),
    unknown("Unknown"),
    ;

    companion object {
        fun byName(name: String): GuestStateFilter? = entries.firstOrNull { it.name == name }
    }
}

/**
 * A named preset of the guest list's type + status filters. The preset stores
 * exactly the two filter dimensions the list exposes — never search text,
 * which is transient and would claim to mean more than it does.
 */
data class SavedGuestFilter(
    val id: String,
    val name: String,
    /** null means every type. */
    val kind: GuestKind?,
    val state: GuestStateFilter,
) {
    fun toJson(): String = buildJsonObject {
        put("id", id)
        put("name", name)
        put("kind", kind?.name?.let(::JsonPrimitive) ?: JsonNull)
        put("state", state.name)
    }.toString()

    companion object {
        const val MaxNameLength = 40
        const val MaxIdLength = 40
        private val CONTROL = Regex("[\\x00-\\x1f\\x7f]")
        private var sequence = 0

        /**
         * Validates exactly what the user named. Unknown kinds or states are
         * rejected rather than silently widened to "all".
         */
        fun parse(
            name: String?,
            kind: GuestKind?,
            state: GuestStateFilter = GuestStateFilter.all,
        ): SavedGuestFilter? {
            val clean = name?.replace(CONTROL, " ")?.trim() ?: return null
            if (clean.isEmpty() || clean.length > MaxNameLength) return null
            return SavedGuestFilter(newId(), clean, kind, state)
        }

        /** Validates the stored names too, rejecting unknown values. */
        fun parse(
            name: String?,
            kindName: String?,
            stateName: String?,
        ): SavedGuestFilter? {
            val kind = if (kindName == null) {
                null
            } else {
                GuestKind.entries.firstOrNull { it.name == kindName } ?: return null
            }
            val state = if (stateName == null) {
                GuestStateFilter.all
            } else {
                GuestStateFilter.byName(stateName) ?: return null
            }
            return parse(name, kind, state)
        }

        /** Rebuilds from one stored JSON string, keeping the stored id. */
        fun fromJson(raw: String): SavedGuestFilter? {
            val root = try {
                Json.parseToJsonElement(raw) as? JsonObject ?: return null
            } catch (_: Exception) {
                return null
            }
            val id = (root["id"] as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.content
                ?: return null
            if (id.isEmpty() || id.length > MaxIdLength) return null
            val name = (root["name"] as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.content
                ?: return null

            val kindValue = root["kind"]
            val kind = when {
                kindValue == null || kindValue is JsonNull -> null
                kindValue is JsonPrimitive && kindValue.isString ->
                    GuestKind.entries.firstOrNull { it.name == kindValue.content } ?: return null
                else -> return null
            }
            val stateValue = root["state"]
            val state = when {
                stateValue == null || stateValue is JsonNull -> GuestStateFilter.all
                stateValue is JsonPrimitive && stateValue.isString ->
                    GuestStateFilter.byName(stateValue.content) ?: return null
                else -> return null
            }
            val parsed = parse(name, kind, state) ?: return null
            return parsed.copy(id = id)
        }

        private fun newId(): String {
            val stamp = nowInstant().toEpochMilliseconds().toString(36)
            return "$stamp-${sequence++}"
        }
    }
}
