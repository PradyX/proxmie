package com.prady.proxmie.presentation.navigation

/**
 * One widget tap, parsed before it reaches the nav graph. The native side may
 * supply only the connection binding it persisted for that widget instance and
 * an opaque guest key; the destination is always derived from the current saved
 * server. A foreign or malformed binding must never turn into a guessed guest.
 */
data class WidgetLink(
    val connectionId: String,
    val guest: String? = null,
) {
    fun destination(savedConnectionId: String?): WidgetRoute {
        if (!ConnectionId.matches(connectionId) ||
            savedConnectionId == null ||
            connectionId != savedConnectionId
        ) {
            return WidgetRoute.Connections
        }
        val guestKey = guest ?: return WidgetRoute.Home
        if (!GuestKey.matches(guestKey)) return WidgetRoute.Connections
        return WidgetRoute.Guest(guestKey)
    }

    private companion object {
        val ConnectionId = Regex("^server-[a-f0-9]{32}$")
        val GuestKey = Regex("^(vm|container)-\\d+$")
    }
}

/** The app-owned destination of one widget tap. */
sealed interface WidgetRoute {
    data object Connections : WidgetRoute
    data object Home : WidgetRoute
    data class Guest(val guestKey: String) : WidgetRoute
}
