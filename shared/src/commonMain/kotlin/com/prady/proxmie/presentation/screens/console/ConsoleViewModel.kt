package com.prady.proxmie.presentation.screens.console

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.data.console.ConsoleRepository
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.console.ConsoleMode
import com.prady.proxmie.domain.console.ConsoleSession
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.operations.GuestTarget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the console screen can be showing at any moment. */
data class ConsoleUiState(
    val mode: ConsoleMode = ConsoleMode.terminal,
    val opening: Boolean = false,
    val session: ConsoleSession? = null,
    val failure: String? = null,
) {
    val ready: Boolean get() = session != null
}

/**
 * Requests one console ticket and keeps it until the user closes it. The ticket
 * never leaves this view model: the screen only ever sees the session's port and
 * user, which is what a socket needs to be dialled by the platform renderer.
 */
class ConsoleViewModel(
    private val console: ConsoleRepository,
    private val live: LiveConnectionController,
) : ViewModel() {
    private val _state = MutableStateFlow(ConsoleUiState())
    val state: StateFlow<ConsoleUiState> = _state.asStateFlow()

    fun chooseMode(mode: ConsoleMode) {
        if (_state.value.opening) return
        _state.value = _state.value.copy(mode = mode, failure = null)
    }

    fun open(target: GuestTarget) {
        val saved = live.state.value.saved
        val token = live.activeSession
        val certificate = live.activeCertificate
        if (saved == null || token == null || certificate == null) {
            _state.value = _state.value.copy(
                failure = "Connect to a server before opening a console.",
            )
            return
        }
        if (_state.value.opening) return
        val mode = _state.value.mode
        _state.value = _state.value.copy(opening = true, failure = null, session = null)
        viewModelScope.launch {
            _state.value = try {
                val session = console.openGuest(
                    saved.primary, token, certificate, target, mode,
                )
                _state.value.copy(opening = false, session = session)
            } catch (failure: ConnectionFailure) {
                _state.value.copy(opening = false, failure = failure.message)
            }
        }
    }

    fun close() {
        _state.value = _state.value.copy(session = null, failure = null)
    }
}
