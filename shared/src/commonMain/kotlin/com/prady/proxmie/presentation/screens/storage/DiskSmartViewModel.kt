package com.prady.proxmie.presentation.screens.storage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.data.connections.toPlain
import com.prady.proxmie.data.storage.DiskParser
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.storage.NodeDisk
import com.prady.proxmie.domain.storage.SmartReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

data class DiskSmartUiState(
    val node: String = "",
    val disks: List<NodeDisk>? = null,
    val disksLoading: Boolean = false,
    val disksFailure: String? = null,
    val selected: String? = null,
    val report: SmartReport? = null,
    val reportLoading: Boolean = false,
    val reportFailure: String? = null,
)

/**
 * SMART is a property of one physical disk, not a storage mount. The disk list
 * is read when the screen opens; one device's report is read only when the user
 * picks that device. Nothing here polls the drive.
 */
class DiskSmartViewModel(
    private val live: LiveConnectionController,
    private val transport: ProxmoxTransport,
    private val parser: DiskParser,
) : ViewModel() {
    private val _state = MutableStateFlow(DiskSmartUiState())
    val state: StateFlow<DiskSmartUiState> = _state.asStateFlow()

    private var disksGeneration = 0

    fun loadDisks(node: String, force: Boolean = false) {
        if (!force && _state.value.disksLoading && _state.value.node == node) return
        val current = ++disksGeneration
        _state.update {
            it.copy(
                node = node,
                disksLoading = true,
                disksFailure = null,
                selected = null,
                report = null,
                reportFailure = null,
            )
        }
        viewModelScope.launch {
            try {
                val context = context() ?: return@launch
                val raw = transport.nodeDisks(
                    address = context.first,
                    token = context.second,
                    certificate = context.third,
                    node = node,
                )
                val plain = if (raw is JsonElement) raw.toPlain() else raw
                val disks = parser.disks(plain)
                if (current != disksGeneration) return@launch
                _state.update { it.copy(disks = disks, disksLoading = false) }
            } catch (failure: ConnectionFailure) {
                if (current != disksGeneration) return@launch
                _state.update {
                    it.copy(
                        disksLoading = false,
                        disksFailure = failure.message ?: "The node's disks could not be read.",
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current != disksGeneration) return@launch
                _state.update {
                    it.copy(
                        disksLoading = false,
                        disksFailure = "The node did not return valid disk information.",
                    )
                }
            }
        }
    }

    /** Choosing a chip is the deliberate read of that drive. */
    fun select(device: String) {
        val node = _state.value.node
        if (node.isEmpty()) return
        _state.update {
            it.copy(
                selected = device,
                report = null,
                reportFailure = null,
                reportLoading = true,
            )
        }
        readSmart(node, device)
    }

    fun retry() {
        val state = _state.value
        val device = state.selected ?: return
        _state.update { it.copy(reportLoading = true, reportFailure = null) }
        readSmart(state.node, device)
    }

    private fun readSmart(node: String, device: String) {
        viewModelScope.launch {
            try {
                val context = context() ?: return@launch
                val raw = transport.diskSmart(
                    address = context.first,
                    token = context.second,
                    certificate = context.third,
                    node = node,
                    device = device,
                )
                val plain = if (raw is JsonElement) raw.toPlain() else raw
                val report = parser.smart(plain, device, nowInstant())
                _state.update {
                    // A slow answer for a device the user already left never
                    // replaces the newer selection.
                    if (it.selected != device) it
                    else it.copy(report = report, reportLoading = false)
                }
            } catch (failure: ConnectionFailure) {
                _state.update { state ->
                    if (state.selected != device) state
                    else state.copy(
                        reportLoading = false,
                        reportFailure = failure.message ?: "SMART could not be read for this disk.",
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update { state ->
                    if (state.selected != device) state
                    else state.copy(
                        reportLoading = false,
                        reportFailure = "I couldn't read SMART for this disk. Try again from this screen.",
                    )
                }
            }
        }
    }

    private fun context(): Triple<com.prady.proxmie.domain.companion.ServerAddress, com.prady.proxmie.domain.connections.RequestAuthentication, com.prady.proxmie.domain.connections.CertificateDetails>? {
        val saved = live.state.value.saved
        val token = live.activeSession
        val certificate = live.activeCertificate
        if (saved == null || token == null || certificate == null) {
            _state.update {
                it.copy(
                    disksLoading = false,
                    reportLoading = false,
                    disksFailure = "Reconnect to this server to read its disks.",
                )
            }
            return null
        }
        return Triple(saved.primary, token, certificate)
    }
}
