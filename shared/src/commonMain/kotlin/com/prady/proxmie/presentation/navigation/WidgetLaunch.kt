package com.prady.proxmie.presentation.navigation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A widget tap can arrive before Splash has restored the saved connection.
 * Keep it pending until the nav graph has decided its entry point, then consume
 * it exactly once. A refresh tap also asks the shared shell to run one
 * foreground inventory read, matching Flutter's widget bridge.
 */
class WidgetLaunch {
    data class Request(val refresh: Boolean)

    private val _pending = MutableStateFlow<Request?>(null)
    val pending: StateFlow<Request?> = _pending.asStateFlow()

    fun request(refresh: Boolean) {
        _pending.value = Request(refresh)
    }

    fun consume() {
        _pending.value = null
    }
}
