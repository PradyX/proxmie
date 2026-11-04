package com.prady.proxmie.presentation.screens.storage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.data.connections.toPlain
import com.prady.proxmie.data.storage.BackupJobParser
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.storage.BackupJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlin.time.Instant

data class BackupJobsUiState(
    val jobs: List<BackupJob>? = null,
    val skippedRows: Int = 0,
    val checkedAt: Instant? = null,
    val loading: Boolean = false,
    val failure: String? = null,
    val permissionDenied: Boolean = false,
    val blockedReason: String? = null,
    val detail: BackupJob? = null,
    val detailLoading: Boolean = false,
    val detailFailure: String? = null,
    val detailPermissionDenied: Boolean = false,
) {
    val stale: Boolean get() = jobs != null && failure != null
}

/**
 * The cluster's server-owned backup schedules, read-only. The list and one
 * job's detail are the only reads; add/remove/run-now/restore/prune stay
 * outside this port, so no mutation is offered here.
 */
class BackupJobsViewModel(
    private val live: LiveConnectionController,
    private val transport: ProxmoxTransport,
    private val parser: BackupJobParser,
    private val refreshSignal: BackupJobsRefresh,
) : ViewModel() {
    private val _state = MutableStateFlow(BackupJobsUiState())
    val state: StateFlow<BackupJobsUiState> = _state.asStateFlow()

    private var listGeneration = 0
    private var detailGeneration = 0

    init {
        viewModelScope.launch {
            // A mutation asks for a fresh server read. The list keeps its own
            // partial/stale language; nothing is patched locally.
            refreshSignal.revision.drop(1).collect { refreshAfterMutation() }
        }
    }

    fun refresh() {
        refreshAfterMutation(force = false)
    }

    /** A mutation must not lose its refresh just because a list read is in flight. */
    private fun refreshAfterMutation(force: Boolean = true) {
        if (_state.value.loading && !force) return
        val current = ++listGeneration
        _state.update {
            it.copy(
                loading = true,
                failure = null,
                permissionDenied = false,
            )
        }
        viewModelScope.launch {
            try {
                val context = context()
                if (context == null) {
                    _state.update {
                        it.copy(
                            loading = false,
                            blockedReason = "Reconnect this server to read its backup jobs.",
                        )
                    }
                    return@launch
                }
                val raw = transport.clusterBackupJobs(
                    context.first,
                    context.second,
                    context.third,
                )
                val plain = if (raw is JsonElement) raw.toPlain() else raw
                val report = parser.report(plain)
                if (current != listGeneration) return@launch
                _state.update {
                    it.copy(
                        jobs = report.jobs,
                        skippedRows = report.skippedRows,
                        checkedAt = nowInstant(),
                        loading = false,
                        blockedReason = null,
                    )
                }
            } catch (failure: ConnectionFailure) {
                if (current != listGeneration) return@launch
                _state.update {
                    it.copy(
                        loading = false,
                        failure = failure.message ?: "I couldn't read the backup jobs. Refresh to try again.",
                        permissionDenied = failure.problem == ConnectionProblem.permission,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current != listGeneration) return@launch
                _state.update {
                    it.copy(
                        loading = false,
                        failure = "I couldn't read the backup jobs. Refresh to try again.",
                    )
                }
            }
        }
    }

    fun loadJob(id: String) {
        val current = ++detailGeneration
        _state.update {
            it.copy(
                detailLoading = true,
                detailFailure = null,
                detailPermissionDenied = false,
            )
        }
        viewModelScope.launch {
            try {
                val context = context()
                if (context == null) {
                    _state.update {
                        it.copy(
                            detailLoading = false,
                            detailFailure = "Reconnect this server to read its backup jobs.",
                        )
                    }
                    return@launch
                }
                val raw = transport.clusterBackupJob(
                    context.first,
                    context.second,
                    context.third,
                    id,
                )
                val plain = if (raw is JsonElement) raw.toPlain() else raw
                val job = parser.parse(plain, id = id)
                if (current != detailGeneration) return@launch
                _state.update { it.copy(detail = job, detailLoading = false) }
            } catch (failure: ConnectionFailure) {
                if (current != detailGeneration) return@launch
                _state.update {
                    it.copy(
                        detailLoading = false,
                        detailFailure = failure.message
                            ?: "The backup job could not be read. Refresh this screen and try again.",
                        detailPermissionDenied = failure.problem == ConnectionProblem.permission,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current != detailGeneration) return@launch
                _state.update {
                    it.copy(
                        detailLoading = false,
                        detailFailure = "The backup job could not be read. Refresh this screen and try again.",
                    )
                }
            }
        }
    }

    private fun context(): Triple<com.prady.proxmie.domain.companion.ServerAddress, com.prady.proxmie.domain.connections.RequestAuthentication, com.prady.proxmie.domain.connections.CertificateDetails>? {
        val saved = live.state.value.saved ?: return null
        val token = live.activeSession ?: return null
        val certificate = live.activeCertificate ?: return null
        return Triple(saved.primary, token, certificate)
    }
}
