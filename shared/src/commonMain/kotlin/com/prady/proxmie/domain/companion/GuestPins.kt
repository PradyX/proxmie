package com.prady.proxmie.domain.companion

import com.prady.proxmie.domain.inventory.LiveGuest

/**
 * A pin is a connection-scoped guest identity, 1:1 with Flutter's
 * `pinKey`/`parsePinKey`: `server-<32 characters>/<route id>`. The connection
 * is part of the key so a removed connection cannot leak a pin into another
 * server's Home.
 */
data class GuestPinKey(
    val connectionId: String,
    val routeId: String,
) {
    val key: String get() = "$connectionId/$routeId"

    companion object {
        private const val Prefix = "server-"
        const val MaxRouteLength = 64

        fun parse(value: String): GuestPinKey? {
            val parts = value.split('/')
            if (parts.size != 2) return null
            val connection = parts[0]
            val route = parts[1]
            if (!connection.startsWith(Prefix)) return null
            if (connection.length != Prefix.length + 32) return null
            if (route.isEmpty() || route.length > MaxRouteLength) return null
            return GuestPinKey(connection, route)
        }
    }
}

/** Pins resolved against the current inventory, stale ones kept visible. */
data class ResolvedPins(
    val guests: List<LiveGuest> = emptyList(),
    val stale: List<GuestPinKey> = emptyList(),
) {
    val running: Int get() = guests.count { it.status == com.prady.proxmie.domain.inventory.GuestStatus.running }
}

/**
 * Matches only this connection's pins against the guests the current
 * inventory actually reported. A pin whose guest is gone stays in [stale] so
 * Home can say it is not visible and offer Unpin, never silently drop it.
 */
fun resolvePins(
    pins: Set<String>,
    connectionId: String?,
    guests: List<LiveGuest>,
): ResolvedPins {
    if (connectionId == null) return ResolvedPins()
    val resolved = mutableListOf<LiveGuest>()
    val stale = mutableListOf<GuestPinKey>()
    for (value in pins) {
        val parsed = GuestPinKey.parse(value) ?: continue
        if (parsed.connectionId != connectionId) continue
        val match = guests.firstOrNull { it.routeId == parsed.routeId }
        if (match == null) stale += parsed else resolved += match
    }
    return ResolvedPins(
        guests = resolved.sortedBy { it.id },
        stale = stale.sortedBy { it.routeId },
    )
}
