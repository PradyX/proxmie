package com.prady.proxmie.domain.console

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.operations.GuestTarget
import kotlin.time.Instant

/** The two console kinds Proxmox offers. A container has no graphical console. */
enum class ConsoleMode { terminal, graphical }

val ConsoleMode.label: String
    get() = if (this == ConsoleMode.terminal) "Terminal" else "Graphical console"

/**
 * One issued console session. The ticket is a bearer credential for exactly one
 * socket: it is never logged, never persisted and never shown to the user.
 */
data class ConsoleSession(
    val target: GuestTarget,
    val mode: ConsoleMode,
    val port: Int,
    val user: String,
    val issuedAt: Instant,
    val nodeShell: Boolean = false,
) {
    /** How long Proxmox keeps this ticket usable. */
    val expiresAt: Instant get() = issuedAt + TICKET_LIFETIME

    fun usableAt(now: Instant): Boolean = now < expiresAt

    companion object {
        val TICKET_LIFETIME = kotlin.time.Duration.parse("120s")
    }
}

internal val invalidConsole = ConnectionFailure(
    ConnectionProblem.response,
    "The server did not return a usable console ticket. Reconnect and try again.",
)

/**
 * Validates the `termproxy` / `vncproxy` answer before anything connects: a port
 * in range, a named user and a ticket-shaped secret. The ticket itself is not
 * kept on the session object.
 */
fun parseConsoleSession(
    value: Any?,
    target: GuestTarget,
    mode: ConsoleMode,
    issuedAt: Instant,
    nodeShell: Boolean = false,
): ConsoleSession {
    val map = value as? Map<*, *> ?: throw invalidConsole
    val ticket = map["ticket"] as? String ?: throw invalidConsole
    if (ticket.isEmpty() || ticket.length > 1024) throw invalidConsole
    if (Regex("""[\x00-\x20\x7f]""").containsMatchIn(ticket)) throw invalidConsole
    val port = (map["port"] as? Number)?.toInt() ?: throw invalidConsole
    if (port !in 1..65535) throw invalidConsole
    val user = map["user"] as? String ?: throw invalidConsole
    if (user.isEmpty() || user.length > 128) throw invalidConsole
    return ConsoleSession(
        target = target,
        mode = mode,
        port = port,
        user = user,
        issuedAt = issuedAt,
        nodeShell = nodeShell,
    )
}
