package com.prady.proxmie.domain.console

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.operations.GuestTarget
import kotlin.time.Instant

/**
 * The endpoint Proxmox names for one VM's SPICE display. `spiceproxy` answers
 * with the fields of a `.vv` file: host, port, host-subject and a per-ticket
 * password. Only those are kept; the password is a bearer credential for one
 * connection, so it never leaves this object and is absent from [toString].
 */
class SpiceTicket(
    val target: GuestTarget,
    val host: String,
    val port: Int,
    /** A `tls-port` answer means the socket is TLS and the subject must match. */
    val tls: Boolean,
    val hostSubject: String?,
    val password: String,
    val issuedAt: Instant,
) {
    /** `host:port`, never with the password in it. */
    val endpoint: String get() = "$host:$port"

    /** Proxmox keeps a console proxy ticket usable for two minutes. */
    val expiresAt: Instant get() = issuedAt + ConsoleSession.TICKET_LIFETIME

    fun usableAt(now: Instant): Boolean = now < expiresAt

    override fun toString(): String =
        "SpiceTicket(node=${target.node}, id=${target.id}, endpoint=$endpoint, tls=$tls)"
}

internal val invalidSpice = ConnectionFailure(
    ConnectionProblem.response,
    "The server did not return a complete SPICE endpoint for this VM. Reopen the " +
        "console; nothing was kept from this attempt.",
)

/** SPICE is a VM display; a container has a terminal console instead. */
internal val spiceNeedsVm = ConnectionFailure(
    ConnectionProblem.unsupported,
    "SPICE is a VM's own display; an LXC container has a terminal console instead.",
)

/**
 * Validates the `spiceproxy` answer before anything dials. The `.vv` fields
 * arrive as strings: a port outside the socket range, a missing password or a
 * control sequence in the host is a refusal, never a guess.
 */
fun parseSpiceTicket(
    value: Any?,
    target: GuestTarget,
    issuedAt: Instant,
): SpiceTicket {
    if (target.kind != GuestKind.vm) throw spiceNeedsVm
    val map = value as? Map<*, *> ?: throw invalidSpice
    val host = spiceText(map["host"], max = 255) ?: throw invalidSpice
    // A port the server did name must be usable; only an absent `tls-port`
    // lets the plain `port` be used. Silence is not the same as a bad number.
    val tlsPort = if (map.containsKey("tls-port")) {
        spicePort(map["tls-port"]) ?: throw invalidSpice
    } else {
        null
    }
    val port = tlsPort ?: spicePort(map["port"]) ?: throw invalidSpice
    val password = spiceText(map["password"], max = 1024) ?: throw invalidSpice
    return SpiceTicket(
        target = target,
        host = host,
        port = port,
        tls = tlsPort != null,
        hostSubject = spiceText(map["host-subject"], max = 512),
        password = password,
        issuedAt = issuedAt,
    )
}

private fun spicePort(value: Any?): Int? = when (value) {
    is Number -> value.toInt().takeIf { value.toDouble() == value.toInt().toDouble() }
    is String -> value.toIntOrNull()
    else -> null
}?.takeIf { it in 1..65535 }

private fun spiceText(value: Any?, max: Int): String? {
    if (value !is String || value.isEmpty() || value.length > max) return null
    if (Regex("""[\x00-\x1f\x7f]""").containsMatchIn(value)) return null
    return value
}
