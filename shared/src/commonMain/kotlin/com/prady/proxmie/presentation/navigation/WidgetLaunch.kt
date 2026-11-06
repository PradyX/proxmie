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
    data class Request(val refresh: Boolean, val guest: String? = null)

    private val _pending = MutableStateFlow<Request?>(null)
    val pending: StateFlow<Request?> = _pending.asStateFlow()

    fun request(refresh: Boolean, guest: String? = null) {
        _pending.value = Request(refresh, guest?.takeIf { GuestKey.matches(it) })
    }

    fun consume() {
        _pending.value = null
    }

    private companion object {
        /** The native side may only name an app-owned route, never an arbitrary link. */
        val GuestKey = Regex("^(vm|container)-\\d+$")
    }
}
