package com.prady.proxmie.presentation.screens.splash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.domain.usecase.ObserveSessionUseCase
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Emits true once a stored session is found (min splash delay for branding).
 */
class SplashViewModel(
    observeSession: ObserveSessionUseCase,
) : ViewModel() {

    val hasSession = observeSession()
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    suspend fun minDelay() {
        delay(800)
    }
}
