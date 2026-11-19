package com.prady.proxmie.data.console

import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.console.ConsoleMode
import com.prady.proxmie.domain.console.ConsoleSession
import com.prady.proxmie.domain.console.SpiceTicket
import com.prady.proxmie.domain.console.parseConsoleSession
import com.prady.proxmie.domain.console.parseSpiceTicket
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.operations.GuestTarget
import kotlin.time.Instant

/**
 * Issues console and node-shell tickets. Timed by an injectable clock so ticket
 * expiry is testable without sleeping.
 */
class ConsoleRepository(
    private val transport: ProxmoxTransport,
    private val now: () -> Instant = ::nowInstant,
) {
    suspend fun openGuest(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        mode: ConsoleMode,
    ): ConsoleSession {
        // A container has no graphical console; asking for one would only fail at
        // the socket, so it is refused here with the reason.
        if (mode == ConsoleMode.graphical && target.apiKind == "lxc") {
            throw com.prady.proxmie.domain.connections.ConnectionFailure(
                com.prady.proxmie.domain.connections.ConnectionProblem.unsupported,
                "An LXC container has a terminal console, not a graphical one.",
            )
        }
        val raw = transport.consoleTicket(address, token, certificate, target, mode)
        return parseConsoleSession(raw, target, mode, now())
    }

    /**
     * One VM's SPICE endpoint. A container is refused before the request, and
     * the password stays inside the returned ticket.
     */
    suspend fun spiceTicket(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        proxyOrigin: String,
    ): SpiceTicket {
        val raw = transport.spiceProxy(address, token, certificate, target, proxyOrigin)
        return parseSpiceTicket(raw, target, now())
    }

    /** A node shell, which a Community Scripts install runs inside. */
    suspend fun openNodeShell(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        connectionId: String,
    ): ConsoleSession {
        val raw = transport.nodeShellTicket(address, token, certificate, node)
        return parseConsoleSession(
            raw,
            GuestTarget(connectionId, node, com.prady.proxmie.domain.companion.GuestKind.container, 0),
            ConsoleMode.terminal,
            now(),
            nodeShell = true,
        )
    }
}
