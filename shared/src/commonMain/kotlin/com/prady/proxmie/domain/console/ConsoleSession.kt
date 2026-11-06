package com.prady.proxmie.domain.console

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.operations.GuestTarget
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The two console kinds Proxmox offers. A container has no graphical console. */
enum class ConsoleMode { terminal, graphical }

val ConsoleMode.label: String
    get() = if (this == ConsoleMode.terminal) "Terminal" else "Graphical console"

val ConsoleMode.blurb: String
    get() = if (this == ConsoleMode.terminal) {
        "An interactive terminal inside this LXC."
    } else {
        "The VM's own display, including BIOS and installers."
    }

/**
 * One issued console session. The ticket is a bearer credential for exactly one
 * socket: it stays inside this object, is never logged, never persisted, never
 * rendered, and the class deliberately hides it from `toString`.
 */
class ConsoleSession(
    val target: GuestTarget,
    val mode: ConsoleMode,
    val port: Int,
    val user: String?,
    val ticket: String,
    val password: String?,
    val issuedAt: Instant,
    val nodeShell: Boolean = false,
) {
    /** How long Proxmox keeps this ticket usable. */
    val expiresAt: Instant get() = issuedAt + TICKET_LIFETIME

    fun usableAt(now: Instant): Boolean = now < expiresAt

    override fun toString(): String =
        "ConsoleSession(target=${target.node}/${target.id}, mode=$mode, port=$port, " +
            "user=$user, nodeShell=$nodeShell)"

    companion object {
        val TICKET_LIFETIME = 120.seconds
    }
}

internal val invalidConsole = ConnectionFailure(
    ConnectionProblem.response,
    "The server did not return a complete console session. Reopen the console; " +
        "nothing was kept from this attempt.",
)

/** Total output one session may render before it is closed honestly. */
const val ConsoleOutputCeiling: Int = 16 * 1024 * 1024

internal val unsupportedConsole = ConnectionFailure(
    ConnectionProblem.unsupported,
    "This server did not allow a console for this sign-in. Proxmox documentation " +
        "warns that API tokens may not be accepted for consoles; a supported " +
        "password sign-in inside Proxmie may be required.",
)

/** Ticket-shaped text: printable, bounded, and never a control sequence. */
private fun consoleText(value: Any?, max: Int): String? {
    if (value !is String || value.isEmpty() || value.length > max) return null
    if (Regex("""[\x00-\x1f\x7f]""").containsMatchIn(value)) return null
    return value
}

/**
 * Validates the `termproxy` / `vncproxy` answer before anything connects,
 * matching Flutter's `ConsoleProxyParser`: a bounded printable ticket, a port in
 * range, an optional identity (required for a terminal) and the RFB password a
 * VM display needs (required for a graphical session).
 */
fun parseConsoleSession(
    value: Any?,
    target: GuestTarget,
    mode: ConsoleMode,
    issuedAt: Instant,
    nodeShell: Boolean = false,
): ConsoleSession {
    val map = value as? Map<*, *> ?: throw invalidConsole
    val ticket = consoleText(map["ticket"], max = 8192) ?: throw invalidConsole
    val port = when (val raw = map["port"]) {
        is Number -> raw.toInt().takeIf { raw.toDouble() == raw.toLong().toDouble() }
        is String -> raw.toIntOrNull()
        else -> null
    }?.takeIf { it in 1..65535 } ?: throw invalidConsole
    val user = consoleText(map["user"], max = 256)
    val password = consoleText(map["password"], max = 1024)
    if (mode == ConsoleMode.terminal && user == null) throw invalidConsole
    if (mode == ConsoleMode.graphical && password == null) throw unsupportedConsole
    return ConsoleSession(
        target = target,
        mode = mode,
        port = port,
        user = user,
        ticket = ticket,
        password = password,
        issuedAt = issuedAt,
        nodeShell = nodeShell,
    )
}
