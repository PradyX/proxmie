package com.prady.proxmie.presentation.navigation

/**
 * A parsed system-notification link. A preview carries no identity; an alert
 * link names the saved server that admitted it. The alert id is opaque and is
 * never used as a route: the inbox is the only destination a notification can
 * request.
 */
sealed interface NotificationLink {
    data object Preview : NotificationLink

    data class ForServer(
        val connectionId: String,
        val alertId: String?,
    ) : NotificationLink
}

/**
 * Parses the Android intent extras at the platform boundary.
 *
 * A link with no identity is the local preview. A link that names a server must
 * carry a valid saved-server id; a malformed or partial link is rejected and
 * consumed without becoming a preview. This keeps a stale or forged link from
 * opening the current server's inbox by accident.
 */
object NotificationLinks {
    private val ServerId = Regex("^server-[a-f0-9]{32}$")
    private val AlertId = Regex("^[A-Za-z0-9:_.@-]{1,200}$")

    fun parse(connectionId: String?, alertId: String?): NotificationLink? = when {
        connectionId == null && alertId == null -> NotificationLink.Preview
        connectionId != null && ServerId.matches(connectionId) ->
            NotificationLink.ForServer(
                connectionId = connectionId,
                alertId = alertId?.takeIf { AlertId.matches(it) },
            )
        else -> null
    }
}

/**
 * A preview opens the inbox for the current session; an alert link opens only
 * when its server is still the saved connection. A foreign or stale link is
 * consumed without a route and is never resolved against a newly selected
 * server.
 */
fun NotificationLink.opensInbox(savedConnectionId: String?): Boolean = when (this) {
    NotificationLink.Preview -> true
    is NotificationLink.ForServer -> connectionId == savedConnectionId
}
