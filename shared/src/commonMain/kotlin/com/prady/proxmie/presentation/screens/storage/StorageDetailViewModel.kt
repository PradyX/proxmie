package com.prady.proxmie.presentation.screens.storage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.data.connections.toPlain
import com.prady.proxmie.data.monitoring.NodeStatusParser
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.monitoring.StorageContent
import com.prady.proxmie.domain.storage.StorageTarget
import com.prady.proxmie.domain.storage.backupVolumes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlin.time.Instant

data class StorageDetailUiState(
    val node: String = "",
    val storage: String = "",
    val content: StorageContent? = null,
    val checkedAt: Instant? = null,
    val loading: Boolean = false,
    val failure: String? = null,
) {
    /** A previous read kept after a failed refresh is last-known content. */
    val showingLastKnown: Boolean get() = content != null && failure != null

    val backupCount: Int get() = content?.backupVolumes()?.size ?: 0
}

/**
 * One mount's content, read only when its screen opens. The transport already
 * validates the mount segments and the parser counts unreadable rows, so a
 * partial answer is labelled rather than treated as complete.
 */
class StorageDetailViewModel(
    private val live: LiveConnectionController,
    private val transport: ProxmoxTransport,
    private val parser: NodeStatusParser,
) : ViewModel() {
    private val _state = MutableStateFlow(StorageDetailUiState())
    val state: StateFlow<StorageDetailUiState> = _state.asStateFlow()

    private var generation = 0

    fun load(node: String, storage: String, force: Boolean = false) {
        if (!force && _state.value.loading && _state.value.node == node && _state.value.storage == storage) {
            return
        }
        if (!StorageTarget.validSegment(node) || !StorageTarget.validSegment(storage)) {
            _state.update {
                it.copy(
                    node = node,
                    storage = storage,
                    loading = false,
                    failure = "This storage address is not usable. Return to All storage and open the mount again.",
                )
            }
            return
        }
        val current = ++generation
        _state.update {
            it.copy(node = node, storage = storage, loading = true, failure = null)
        }
        viewModelScope.launch {
            try {
                val saved = live.state.value.saved
                val token = live.activeSession
                val certificate = live.activeCertificate
                if (saved == null || token == null || certificate == null) {
                    _state.update {
                        it.copy(
                            loading = false,
                            failure = "Reconnect to this server to read the storage.",
                        )
                    }
                    return@launch
                }
                val raw = transport.storageContent(
                    address = saved.primary,
                    token = token,
                    certificate = certificate,
                    node = node,
                    storage = storage,
                )
                val plain = if (raw is JsonElement) raw.toPlain() else raw
                val content = parser.storageContent(plain, node, storage)
                if (current != generation) return@launch
                _state.update {
                    it.copy(
                        content = content,
                        checkedAt = nowInstant(),
                        loading = false,
                    )
                }
            } catch (failure: ConnectionFailure) {
                if (current != generation) return@launch
                _state.update {
                    it.copy(
                        loading = false,
                        failure = failure.message ?: "The storage did not answer.",
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current != generation) return@launch
                _state.update {
                    it.copy(
                        loading = false,
                        failure = "The storage did not return valid content.",
                    )
                }
            }
        }
    }

    fun refresh() {
        val state = _state.value
        if (state.node.isNotEmpty() && state.storage.isNotEmpty()) {
            load(state.node, state.storage, force = true)
        }
    }
}
