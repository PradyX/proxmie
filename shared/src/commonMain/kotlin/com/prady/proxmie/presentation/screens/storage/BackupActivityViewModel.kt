package com.prady.proxmie.presentation.screens.storage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.data.connections.toPlain
import com.prady.proxmie.data.storage.BackupActivityParser
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.storage.BackupActivityReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlin.time.Instant

data class BackupActivityUiState(
    val report: BackupActivityReport? = null,
    val checkedAt: Instant? = null,
    val loading: Boolean = false,
    val failure: String? = null,
    val permissionDenied: Boolean = false,
    val blockedReason: String? = null,
) {
    /** A successful report kept after a failed refresh or lost session is last-known. */
    val stale: Boolean get() = report != null && (failure != null || blockedReason != null)
}

/**
 * Server-wide recent backup tasks, read only when the Backups screen is shown.
 * This is not a task-detail/log reader and it never mutates a schedule.
 */
class BackupActivityViewModel(
    private val live: LiveConnectionController,
    private val transport: ProxmoxTransport,
    private val parser: BackupActivityParser,
    private val refreshSignal: BackupJobsRefresh,
) : ViewModel() {
    private val _state = MutableStateFlow(BackupActivityUiState())
    val state: StateFlow<BackupActivityUiState> = _state.asStateFlow()

    private var generation = 0

    init {
        viewModelScope.launch {
            // A submitted backup or schedule change asks for a fresh server read.
            // The report is never patched locally.
            refreshSignal.revision.drop(1).collect { load() }
        }
    }

    fun refresh() = load()

    private fun load() {
        if (_state.value.loading) return
        val current = ++generation
        _state.update {
            it.copy(
                loading = true,
                failure = null,
                permissionDenied = false,
                blockedReason = null,
            )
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
                            blockedReason = "Reconnect this server to read recent backup activity.",
                        )
                    }
                    return@launch
                }
                val raw = transport.backupTasks(
                    saved.primary,
                    token,
                    certificate,
                )
                val plain = if (raw is JsonElement) raw.toPlain() else raw
                val report = parser.parse(plain)
                if (current != generation) return@launch
                _state.update {
                    it.copy(
                        report = report,
                        checkedAt = nowInstant(),
                        loading = false,
                    )
                }
            } catch (failure: ConnectionFailure) {
                if (current != generation) return@launch
                _state.update {
                    it.copy(
                        loading = false,
                        failure = failure.message
                            ?: "I couldn't read recent backup activity. Refresh to try again.",
                        permissionDenied = failure.problem == ConnectionProblem.permission,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current != generation) return@launch
                _state.update {
                    it.copy(
                        loading = false,
                        failure = "I couldn't read recent backup activity. Refresh to try again.",
                    )
                }
            }
        }
    }
}
