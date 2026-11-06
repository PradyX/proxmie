package com.prady.proxmie.presentation.navigation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** An opaque system-notification link; preview links carry no identity. */
data class PendingNotification(
    val connectionId: String? = null,
    val alertId: String? = null,
)

/**
 * A notification tap can arrive before Splash has restored the saved
 * connection. Keep the request pending until the nav graph has decided its
 * entry point, then consume it exactly once. The link is never a route: the
 * inbox is the only destination a notification can request.
 */
class NotificationLaunch {
    private val _pending = MutableStateFlow<PendingNotification?>(null)
    val pending: StateFlow<PendingNotification?> = _pending.asStateFlow()

    fun requestOpen(connectionId: String? = null, alertId: String? = null) {
        _pending.value = PendingNotification(connectionId, alertId)
    }

    fun consume() {
        _pending.value = null
    }
}
