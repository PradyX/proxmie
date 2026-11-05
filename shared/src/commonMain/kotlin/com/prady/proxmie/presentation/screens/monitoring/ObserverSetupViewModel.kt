package com.prady.proxmie.presentation.screens.monitoring

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.data.monitoring.ObserverClient
import com.prady.proxmie.data.monitoring.ObserverFailure
import com.prady.proxmie.data.monitoring.ObserverStore
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.monitoring.ObserverConfig
import com.prady.proxmie.domain.monitoring.ObserverStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ObserverSetupUiState(
    val saved: SavedConnection? = null,
    val config: ObserverConfig? = null,
    val configLoading: Boolean = false,
    val configReady: Boolean = false,
    val statusLoading: Boolean = false,
    val statusLoaded: Boolean = false,
    val status: ObserverStatus? = null,
    val failure: String? = null,
    val formError: String? = null,
    val problem: String? = null,
    val saveRevision: Int = 0,
)

/**
 * Owns one connection's self-hosted observer configuration and status read.
 * The token is persisted only in platform secure storage; it is never shown in
 * the UI or included in a failure message. A read or clear failure is reported
 * separately from the observer's own health, which remains a result.
 */
class ObserverSetupViewModel(
    private val store: ObserverStore,
    private val client: ObserverClient,
) : ViewModel() {
    private val _state = MutableStateFlow(ObserverSetupUiState())
    val state: StateFlow<ObserverSetupUiState> = _state.asStateFlow()

    private var connectionId: String? = null
    private var generation = 0
    private val configWrites = Mutex()

    fun bind(saved: SavedConnection?) {
        val nextId = saved?.id
        if (nextId == connectionId) {
            _state.update { it.copy(saved = saved) }
            return
        }
        connectionId = nextId
        generation++
        if (nextId == null) {
            _state.value = ObserverSetupUiState()
            return
        }
        _state.value = ObserverSetupUiState(saved = saved, configLoading = true)
        val requestedGeneration = generation
        viewModelScope.launch {
            var failed = false
            val config = try {
                store.load(nextId)
            } catch (_: Exception) {
                failed = true
                null
            }
            if (requestedGeneration != generation || connectionId != nextId) return@launch
            _state.update {
                it.copy(
                    config = config,
                    configLoading = false,
                    configReady = true,
                    problem = if (failed) {
                        "The observer configuration could not be read from secure storage."
                    } else {
                        null
                    },
                )
            }
        }
    }

    /**
     * Validates before changing anything. The token is cleared by the screen
     * only after [ObserverSetupUiState.saveRevision] advances, so a rejected
     * form keeps what the user typed.
     */
    fun save(url: String, token: String) {
        val id = connectionId ?: return
        val config = ObserverConfig.parse(url, token)
        if (config == null) {
            _state.update {
                it.copy(
                    formError = "Use an http:// or https:// address that includes a host, " +
                        "and a status token of at least 16 characters.",
                )
            }
            return
        }
        _state.update {
            it.copy(
                config = config,
                configReady = true,
                formError = null,
                problem = null,
                status = null,
                statusLoaded = false,
                statusLoading = false,
                failure = null,
                saveRevision = it.saveRevision + 1,
            )
        }
        viewModelScope.launch {
            var stored = true
            configWrites.withLock {
                // A remove may have won the race while this save was queued.
                if (connectionId != id || _state.value.config != config) return@launch
                try {
                    store.save(id, config)
                } catch (_: Exception) {
                    stored = false
                }
            }
            if (connectionId != id || _state.value.config != config) return@launch
            if (!stored) {
                _state.update {
                    it.copy(
                        problem = "The observer configuration is active for this session, " +
                            "but it could not be saved in secure storage.",
                    )
                }
            }
            refreshInternal(id, config)
        }
    }

    fun refresh() {
        val id = connectionId ?: return
        val config = _state.value.config
        if (config == null) {
            _state.update {
                it.copy(
                    statusLoading = false,
                    statusLoaded = true,
                    status = null,
                    failure = "No observer is configured on this device yet.",
                )
            }
            return
        }
        viewModelScope.launch { refreshInternal(id, config) }
    }

    fun clear() {
        val id = connectionId ?: return
        generation++
        _state.update {
            it.copy(
                config = null,
                configLoading = false,
                configReady = true,
                status = null,
                statusLoaded = false,
                statusLoading = false,
                failure = null,
                formError = null,
                problem = null,
            )
        }
        val requestedGeneration = generation
        viewModelScope.launch {
            try {
                configWrites.withLock { store.clear(id) }
            } catch (_: Exception) {
                if (requestedGeneration == generation && connectionId == id) {
                    _state.update {
                        it.copy(
                            problem = "The observer was removed for this session, but its " +
                                "saved configuration could not be cleared from secure storage.",
                        )
                    }
                }
            }
        }
    }

    private suspend fun refreshInternal(id: String, config: ObserverConfig) {
        val requestedGeneration = generation
        if (connectionId != id || requestedGeneration != generation) return
        _state.update {
            it.copy(
                statusLoading = true,
                statusLoaded = false,
                status = null,
                failure = null,
            )
        }
        var status: ObserverStatus? = null
        var failure: String? = null
        try {
            status = client.fetch(config)
        } catch (error: ObserverFailure) {
            failure = error.userMessage
        } catch (_: Exception) {
            failure = "Reading the observer failed for an unknown reason."
        }
        if (connectionId != id || requestedGeneration != generation ||
            _state.value.config != config
        ) {
            return
        }
        _state.update {
            it.copy(
                status = status,
                failure = failure,
                statusLoading = false,
                statusLoaded = true,
            )
        }
    }
}
