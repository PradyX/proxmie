package com.prady.proxmie.presentation.screens.splash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.data.connections.LiveConnectionController
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Starts the one live connection at launch. Flutter's root routes a saved
 * profile to Home as soon as restoration settles, even when the probe fails;
 * Home then owns the offline/unreachable state and the retry control. Setup
 * is only for a first run with no saved profile.
 */
class SplashViewModel(
    private val live: LiveConnectionController,
) : ViewModel() {

    private val _hasSession = MutableStateFlow<Boolean?>(null)
    val hasSession: StateFlow<Boolean?> = _hasSession.asStateFlow()

    init {
        viewModelScope.launch {
            live.restore()
            _hasSession.value = live.state.value.saved != null
        }
    }

    suspend fun minDelay() {
        delay(800)
    }
}
