package com.prady.proxmie.presentation.navigation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A notification tap can arrive before Splash has restored the saved
 * connection. Keep the request pending until the nav graph has decided its
 * entry point, then consume it exactly once.
 */
class NotificationLaunch {
    private val _pending = MutableStateFlow(false)
    val pending: StateFlow<Boolean> = _pending.asStateFlow()

    fun requestOpen() {
        _pending.value = true
    }

    fun consume() {
        _pending.value = false
    }
}
