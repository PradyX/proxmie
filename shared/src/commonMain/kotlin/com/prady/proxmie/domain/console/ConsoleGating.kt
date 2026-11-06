package com.prady.proxmie.domain.console

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.label
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest

/**
 * Which console a guest actually offers, matching Flutter's Guest Detail: an
 * LXC has a terminal, a VM has only its graphical display. The app never
 * invents the other mode.
 */
fun consoleModeFor(guest: LiveGuest): ConsoleMode =
    if (guest.kind == GuestKind.container) ConsoleMode.terminal else ConsoleMode.graphical

/** `VM.Console` grants apply to VMs and containers alike, at these paths. */
fun hasConsoleGrant(
    verification: ConnectionVerification?,
    guestId: Long,
): Boolean {
    val permissions = verification?.permissions ?: return false
    return listOf("/vms/$guestId", "/vms", "/").any { path ->
        permissions[path]?.contains("VM.Console") == true
    }
}

/**
 * Why Open is unavailable, or null when the console may be opened. The order
 * mirrors Flutter's console controller: the guest's own state is reported
 * before connection details, so a stopped guest reads as stopped and not as a
 * network problem.
 */
fun consoleBlockedReason(
    guest: LiveGuest?,
    fresh: Boolean,
    ownedConnectionId: String?,
    connected: Boolean,
    verification: ConnectionVerification?,
    mode: ConsoleMode,
): String? {
    if (guest == null) {
        return "This VM or LXC is absent from the selected server's inventory, so its console cannot be opened."
    }
    if (guest.template) return "Templates have no console session."
    if (guest.status != GuestStatus.running) {
        return "This ${guest.kind.label} is not running. Start it first; Proxmie never " +
            "starts a guest from the console."
    }
    if (mode == ConsoleMode.graphical) {
        return "This VM's graphical display needs the RFB renderer, which this build " +
            "does not include yet. Use Proxmox's own web console for this VM."
    }
    if (!fresh) return "Refresh the inventory before opening a console."
    if (ownedConnectionId == null || guest.connectionId != ownedConnectionId) {
        return "Select the server that owns this guest."
    }
    if (!connected || verification == null) return "Reconnect this server to open a console."
    if (!hasConsoleGrant(verification, guest.id)) {
        return "This sign-in has no VM.Console grant for this VM or LXC. A console is " +
            "interactive control, so it needs that grant on this path."
    }
    return null
}
