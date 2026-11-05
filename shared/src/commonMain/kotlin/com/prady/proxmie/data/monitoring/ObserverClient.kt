package com.prady.proxmie.data.monitoring

import com.prady.proxmie.domain.monitoring.ObserverConfig
import com.prady.proxmie.domain.monitoring.ObserverStatus
import kotlinx.serialization.json.JsonElement

enum class ObserverFailureKind {
    unreachable,
    unauthorized,
    notFound,
    http,
    malformed,
}

/**
 * A read failure with a kind the UI can phrase honestly. Never carries the
 * token, and never guesses at a cause beyond what the answer showed.
 */
class ObserverFailure(
    val kind: ObserverFailureKind,
    val detail: String,
) : Exception(detail) {
    val userMessage: String
        get() = when (kind) {
            ObserverFailureKind.unreachable ->
                "Could not reach the observer. Check the address and that the observer is running."
            ObserverFailureKind.unauthorized ->
                "The observer refused the status token. Check that it matches the token in the observer's own configuration."
            ObserverFailureKind.notFound ->
                "Something answered, but not the observer's status endpoint."
            ObserverFailureKind.http -> "The observer answered with an error."
            ObserverFailureKind.malformed ->
                "The answer did not look like an observer status report."
        }

    override fun toString(): String = "ObserverFailure(${kind.name}): $detail"
}

/** One read of the observer's `/status`. Injectable so tests never touch the network. */
fun interface ObserverTransport {
    suspend fun readStatus(url: String, token: String): JsonElement
}

class ObserverClient(private val transport: ObserverTransport) {
    /** Reads and validates one status report. A structurally broken reply is a failure, not an empty success. */
    suspend fun fetch(config: ObserverConfig): ObserverStatus {
        val payload = transport.readStatus(config.statusUrl, config.token)
        return ObserverStatus.fromJson(payload)
            ?: throw ObserverFailure(
                ObserverFailureKind.malformed,
                "unexpected status shape",
            )
    }
}
