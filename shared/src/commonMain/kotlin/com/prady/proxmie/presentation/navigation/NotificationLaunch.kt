package com.prady.proxmie.presentation.navigation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A notification tap can arrive before Splash has restored the saved
 * connection. Keep the parsed link pending until the nav graph has decided its
 * entry point, then consume it exactly once. The link is never a route: the
 * inbox is the only destination a notification can request.
 */
class NotificationLaunch {
    private val _pending = MutableStateFlow<NotificationLink?>(null)
    val pending: StateFlow<NotificationLink?> = _pending.asStateFlow()

    fun requestOpen(link: NotificationLink) {
        _pending.value = link
    }

    fun consume() {
        _pending.value = null
    }
}
