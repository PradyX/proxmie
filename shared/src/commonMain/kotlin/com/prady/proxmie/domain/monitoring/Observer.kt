package com.prady.proxmie.domain.monitoring

import io.ktor.http.Url
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.time.Instant

private val CONTROL_CHARACTERS = Regex("""[\u0000-\u001f\u007f]""")

/**
 * Configuration for reading a self-hosted observer's status. The token is
 * stored in platform secure storage and is only ever sent to the observer's
 * own URL, 1:1 with Flutter's `ObserverConfig`.
 */
data class ObserverConfig private constructor(
    val url: String,
    val token: String,
) {
    /** The observer always answers on `/status`, whether the bare host or the full endpoint was pasted. */
    val statusUrl: String
        get() {
            val parsed = Url(url)
            val path = parsed.encodedPath
            val statusPath = when {
                path.endsWith("/status") -> path
                path.endsWith("/") -> "${path}status"
                path.isEmpty() -> "/status"
                else -> "$path/status"
            }
            val authority = buildString {
                append(parsed.protocol.name)
                append("://")
                append(parsed.host)
                if (parsed.port != parsed.protocol.defaultPort) {
                    append(':')
                    append(parsed.port)
                }
            }
            val query = parsed.encodedQuery.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()
            return "$authority$statusPath$query"
        }

    val host: String get() = Url(url).host

    fun toValues(): Map<String, String> = mapOf("url" to url, "token" to token)

    companion object {
        /**
         * Accepts an http(s) URL with a real host (raw LAN addresses included)
         * and a token of at least 16 characters — the observer refuses shorter
         * ones. User-info in the address is rejected so a token cannot be sent
         * to a URL carrying another credential.
         */
        fun parse(url: String, token: String): ObserverConfig? {
            val trimmedUrl = url.trim()
            if (trimmedUrl.length > 300 || trimmedUrl.any { it.isWhitespace() } ||
                CONTROL_CHARACTERS.containsMatchIn(trimmedUrl)
            ) {
                return null
            }
            val scheme = trimmedUrl.substringBefore("://", missingDelimiterValue = "")
                .lowercase()
            if (scheme != "http" && scheme != "https") return null
            val parsed = runCatching { Url(trimmedUrl) }.getOrNull() ?: return null
            if (parsed.host.isEmpty() || !parsed.host.contains('.')) return null
            val authority = trimmedUrl.substringAfter("://")
                .substringBefore('/')
                .substringBefore('?')
                .substringBefore('#')
            if ('@' in authority) return null
            val cleanToken = token.trim()
            if (cleanToken.length < 16 || cleanToken.length > 200 ||
                CONTROL_CHARACTERS.containsMatchIn(cleanToken)
            ) {
                return null
            }
            return ObserverConfig(trimmedUrl, cleanToken)
        }

        fun fromValues(url: String?, token: String?): ObserverConfig? {
            if (url == null || token == null) return null
            return parse(url, token)
        }
    }
}

/** A node the observer could not read. Kept as an explicit coverage gap. */
data class ObserverNodeProblem(
    val node: String,
    val error: String,
) {
    companion object {
        fun fromJson(value: JsonElement?): ObserverNodeProblem? {
            val row = value as? JsonObject ?: return null
            val node = row.string("node") ?: return null
            if (node.isEmpty() || node.length > 80) return null
            val error = row.string("error") ?: return null
            return ObserverNodeProblem(node, error.take(200))
        }
    }
}

data class ObserverEvent(
    val message: String,
    val at: Instant?,
) {
    companion object {
        fun fromJson(value: JsonElement?): ObserverEvent? {
            val row = value as? JsonObject ?: return null
            val message = row.string("message") ?: return null
            if (message.isEmpty() || message.length > 300) return null
            return ObserverEvent(message, row.instant("at"))
        }
    }
}

/**
 * One parsed `/status` reply. Structure-level problems reject the whole reply;
 * an unreadable optional field is reported as unknown, never invented.
 */
data class ObserverStatus(
    val healthy: Boolean,
    val lastPollAt: Instant?,
    val lastSuccessAt: Instant?,
    val lastError: String?,
    val consecutiveFailures: Int,
    val nodes: List<String>,
    val uncoveredNodes: List<ObserverNodeProblem>,
    val pendingDeliveries: Int,
    val recentEvents: List<ObserverEvent>,
    val version: String?,
) {
    val coversEveryNode: Boolean get() = uncoveredNodes.isEmpty()

    companion object {
        fun fromJson(value: JsonElement?): ObserverStatus? {
            val row = value as? JsonObject ?: return null
            val healthy = row.boolean("healthy") ?: return null

            val rawNodes = row["nodes"] as? JsonArray ?: return null
            val nodes = rawNodes.map { element ->
                val node = element.string() ?: return null
                if (node.isEmpty() || node.length > 80) return null
                node
            }

            val rawUncovered = row["uncovered_nodes"] as? JsonArray ?: return null
            val uncovered = rawUncovered.map { element ->
                ObserverNodeProblem.fromJson(element) ?: return null
            }

            val rawEvents = row["recent_events"] as? JsonArray ?: return null
            val events = rawEvents.mapNotNull(ObserverEvent::fromJson)

            return ObserverStatus(
                healthy = healthy,
                lastPollAt = row.instant("last_poll_at"),
                lastSuccessAt = row.instant("last_success_at"),
                lastError = row.string("last_error")?.takeIf { it.isNotEmpty() }?.take(500),
                consecutiveFailures = row.nonNegativeInt("consecutive_failures"),
                nodes = nodes,
                uncoveredNodes = uncovered,
                pendingDeliveries = row.nonNegativeInt("pending_deliveries"),
                recentEvents = events,
                version = row.string("version"),
            )
        }
    }
}

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.boolean(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.booleanOrNull

private fun JsonObject.nonNegativeInt(key: String): Int =
    (this[key] as? JsonPrimitive)?.intOrNull?.takeIf { it >= 0 } ?: 0

private fun JsonObject.instant(key: String): Instant? =
    string(key)?.let { runCatching { Instant.parse(it) }.getOrNull() }

private fun JsonElement.string(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.content
