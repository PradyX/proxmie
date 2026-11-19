package com.prady.proxmie.presentation.screens.nodes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.data.demo.DemoMode
import com.prady.proxmie.data.connections.toPlain
import com.prady.proxmie.data.monitoring.NodeStatusParser
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.monitoring.NodeStatusDetail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

data class NodeDetailUiState(
    val node: String = "",
    val detail: NodeStatusDetail? = null,
    val loading: Boolean = false,
    val failure: String? = null,
) {
    val showingLastKnown: Boolean get() = detail != null && failure != null
}

/**
 * One node's `/nodes/{node}/status` read, the same parser and safeguards as the
 * inventory path: a missing session never produces a fake reading, and a failed
 * refresh keeps the previous detail labelled as not current.
 */
class NodeDetailViewModel(
    private val live: LiveConnectionController,
    private val transport: ProxmoxTransport,
    private val parser: NodeStatusParser,
) : ViewModel() {
    private val _state = MutableStateFlow(NodeDetailUiState())
    val state: StateFlow<NodeDetailUiState> = _state.asStateFlow()

    private var generation = 0

    fun load(node: String, force: Boolean = false) {
        if (!force && _state.value.loading && _state.value.node == node) return
        val current = ++generation
        _state.update { it.copy(node = node, loading = true, failure = null) }
        viewModelScope.launch {
            try {
                val saved = live.state.value.saved
                val token = live.activeSession
                val certificate = live.activeCertificate
                if (saved == null || token == null || certificate == null) {
                    _state.update {
                        it.copy(
                            loading = false,
                            failure = "Reconnect to this server to read the node.",
                        )
                    }
                    return@launch
                }
                val detail = if (DemoMode.isDemo(saved)) {
                    DemoMode.nodeDetail(node)
                } else {
                    val raw = transport.nodeStatus(saved.primary, token, certificate, node)
                    val plain = if (raw is JsonElement) raw.toPlain() else raw
                    parser.nodeStatus(plain, node)
                }
                if (current != generation) return@launch
                _state.update { it.copy(detail = detail, loading = false) }
            } catch (failure: ConnectionFailure) {
                if (current != generation) return@launch
                _state.update {
                    it.copy(
                        loading = false,
                        failure = failure.message ?: "The node did not answer.",
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current != generation) return@launch
                _state.update {
                    it.copy(loading = false, failure = "The node did not return valid information.")
                }
            }
        }
    }
}
