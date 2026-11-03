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
 * Starts the one live connection at launch: a saved profile that
 * auto-connects only reports a session once the server has actually
 * answered, so a stale profile opens setup instead of a broken home screen.
 */
class SplashViewModel(
    private val live: LiveConnectionController,
) : ViewModel() {

    private val _hasSession = MutableStateFlow<Boolean?>(null)
    val hasSession: StateFlow<Boolean?> = _hasSession.asStateFlow()

    init {
        viewModelScope.launch {
            _hasSession.value = live.restore()
        }
    }

    suspend fun minDelay() {
        delay(800)
    }
}
