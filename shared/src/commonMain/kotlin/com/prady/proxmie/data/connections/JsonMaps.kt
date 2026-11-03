package com.prady.proxmie.data.connections

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/** Domain maps to JSON for storage. Numbers keep their Kotlin type. */
fun Map<String, Any?>.toJsonElement(): JsonElement = JsonObject(
    mapValues { (_, value) -> value.toJsonElement() },
)

fun Any?.toJsonElement(): JsonElement = when (this) {
    null -> JsonNull
    is String -> JsonPrimitive(this)
    is Boolean -> JsonPrimitive(this)
    is Int -> JsonPrimitive(this)
    is Long -> JsonPrimitive(this)
    is Double -> JsonPrimitive(this)
    is Float -> JsonPrimitive(this)
    is Map<*, *> -> JsonObject(
        entries.associate { (key, value) -> (key?.toString() ?: "") to value.toJsonElement() },
    )
    is List<*> -> JsonArray(map { it.toJsonElement() })
    else -> JsonPrimitive(toString())
}

/** JSON back to plain domain maps. Strings stay strings; numbers prefer Long. */
fun JsonElement.toPlain(): Any? = when (this) {
    is JsonNull -> null
    is JsonPrimitive -> when {
        isString -> content
        booleanOrNull != null -> booleanOrNull
        longOrNull != null -> longOrNull
        doubleOrNull != null -> doubleOrNull
        else -> content
    }
    is JsonObject -> mapValues { (_, value) -> value.toPlain() }
    is JsonArray -> map { it.toPlain() }
}
