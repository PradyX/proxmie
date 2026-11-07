package com.prady.proxmie.presentation.screens.operations

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.operations.GuestOperationsRepository
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.operations.GuestAction
import com.prady.proxmie.domain.operations.GuestOperation
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.operations.PreparedGuestAction
import com.prady.proxmie.domain.operations.consequence
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class GuestActionsUiState(
    /** Verified target waiting for the user to confirm. */
    val prepared: PreparedGuestAction? = null,
    val preparing: Boolean = false,
    val submitting: Boolean = false,
    val operation: GuestOperation? = null,
    val failure: String? = null,
    /** The guest and action currently being checked, before the dialog. */
    val pendingTarget: com.prady.proxmie.domain.operations.GuestTarget? = null,
    val pendingAction: GuestAction? = null,
) {
    val busy: Boolean get() = preparing || submitting

    /** The receipt is shown until the user dismisses a settled operation. */
    val blocks: Boolean get() = operation?.blocksTarget == true

    /** The spinner belongs only to the row whose action is being sent. */
    fun inFlightFor(guestKey: String): Boolean =
        (preparing && pendingTarget?.key == guestKey) ||
            (operation?.target?.key == guestKey && (submitting || operation.blocksTarget))
}

/**
 * Start / graceful shutdown / restart, driven by the operations repository:
 * check permission and state, ask for confirmation, POST once, then follow
 * the task receipt so the user sees how the action actually ended.
 */
class GuestActionsViewModel(
    private val live: LiveConnectionController,
    private val operations: GuestOperationsRepository,
    private val history: com.prady.proxmie.data.history.OperationHistoryStore,
) : ViewModel() {

    private val _uiState = MutableStateFlow(GuestActionsUiState())
    val uiState: StateFlow<GuestActionsUiState> = _uiState.asStateFlow()

    fun requestAction(guest: LiveGuest, action: GuestAction, fresh: Boolean = true) {
        if (_uiState.value.busy || _uiState.value.blocks) return
        if (!fresh) {
            _uiState.update { it.copy(failure = "Refresh the VM or LXC first.") }
            return
        }
        val saved = live.state.value.saved ?: return
        val token = live.activeSession
        val certificate = live.activeCertificate
        val verification = live.state.value.verification
        if (token == null || certificate == null || verification == null) {
            _uiState.update {
                it.copy(failure = "Reconnect to this server before changing its guests.")
            }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    preparing = true,
                    failure = null,
                    pendingTarget = com.prady.proxmie.domain.operations.GuestTarget.fromGuest(guest),
                    pendingAction = action,
                )
            }
            try {
                val prepared = operations.prepare(
                    address = saved.primary,
                    token = token,
                    certificate = certificate,
                    verification = verification,
                    guest = guest,
                    action = action,
                    serverName = saved.name,
                )
                _uiState.update {
                    it.copy(
                        preparing = false,
                        prepared = prepared,
                        pendingTarget = null,
                        pendingAction = null,
                    )
                }
            } catch (failure: ConnectionFailure) {
                _uiState.update {
                    it.copy(
                        preparing = false,
                        failure = failure.message,
                        pendingTarget = null,
                        pendingAction = null,
                    )
                }
            }
        }
    }

    fun dismissPreparation() {
        _uiState.update {
            it.copy(prepared = null, pendingTarget = null, pendingAction = null)
        }
    }

    /** The user accepted the confirmation: submit exactly once, then follow it. */
    fun confirm() {
        val prepared = _uiState.value.prepared ?: return
        if (_uiState.value.submitting) return
        val saved = live.state.value.saved ?: return
        val token = live.activeSession ?: return
        val certificate = live.activeCertificate ?: return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    prepared = null,
                    submitting = true,
                    failure = null,
                    operation = GuestOperation(
                        id = prepared.target.key,
                        target = prepared.target,
                        guestName = prepared.guestName,
                        serverName = prepared.serverName,
                        action = prepared.action,
                        phase = OperationPhase.submitting,
                        submittedAt = prepared.createdAt,
                        fingerprint = prepared.verification.certificate.fingerprint,
                        routes = listOf(prepared.verification.activeUrl),
                    ),
                )
            }
            val submitted = try {
                operations.submit(saved.primary, token, certificate, prepared)
            } catch (failure: GuestOperationsRepository.SubmissionFailure) {
                // Keep the receipt: the action may already have been applied.
                history.record(
                    com.prady.proxmie.domain.history.HistoryEntry.power(
                        id = failure.operation.id,
                        at = failure.operation.submittedAt,
                        serverName = prepared.serverName,
                        guestName = prepared.guestName,
                        action = prepared.action,
                        phase = failure.operation.phase,
                        message = failure.failure.message,
                    ),
                )
                history.persist()
                _uiState.update {
                    it.copy(
                        submitting = false,
                        operation = failure.operation,
                        failure = failure.failure.message,
                    )
                }
                return@launch
            } catch (failure: ConnectionFailure) {
                _uiState.update {
                    it.copy(
                        submitting = false,
                        operation = null,
                        failure = failure.message,
                    )
                }
                return@launch
            }
            _uiState.update { it.copy(submitting = false, operation = submitted) }
            follow(submitted, saved.primary, token, certificate)
        }
    }

    private suspend fun follow(
        operation: GuestOperation,
        address: com.prady.proxmie.domain.companion.ServerAddress,
        token: com.prady.proxmie.domain.connections.RequestAuthentication,
        certificate: com.prady.proxmie.domain.connections.CertificateDetails,
    ) {
        var current = operation
        repeat(MAX_POLLS) {
            delay(POLL_INTERVAL_MILLIS)
            val phase = try {
                operations.track(address, token, certificate, current)
            } catch (failure: ConnectionFailure) {
                val uncertain = failure.problem == ConnectionProblem.unreachable ||
                    failure.problem == ConnectionProblem.response
                val ended = current.copy(
                    phase = if (uncertain) OperationPhase.uncertain else OperationPhase.failed,
                    message = failure.message,
                )
                history.record(
                    com.prady.proxmie.domain.history.HistoryEntry.power(
                        id = ended.id,
                        at = ended.submittedAt,
                        serverName = ended.serverName,
                        guestName = ended.guestName,
                        action = ended.action,
                        phase = ended.phase,
                        message = ended.message,
                    ),
                )
                history.persist()
                _uiState.update {
                    it.copy(operation = ended, failure = failure.message)
                }
                return
            }
            current = current.copy(phase = phase, checkedAt = nowInstant())
            _uiState.update { it.copy(operation = current) }
            if (phase != OperationPhase.running && phase != OperationPhase.accepted) {
                history.record(
                    com.prady.proxmie.domain.history.HistoryEntry.power(
                        id = current.id,
                        at = current.submittedAt,
                        serverName = current.serverName,
                        guestName = current.guestName,
                        action = current.action,
                        phase = phase,
                    ),
                )
                history.persist()
                return
            }
        }
        // Still running after the last poll: say so instead of guessing an end.
        _uiState.update {
            it.copy(
                operation = current.copy(
                    message = "This is still running on the server. Check Proxmox for the final result.",
                ),
            )
        }
    }

    fun dismissReceipt() {
        _uiState.update { it.copy(operation = null, failure = null) }
    }

    companion object {
        private const val MAX_POLLS = 30
        private const val POLL_INTERVAL_MILLIS = 2_000L
    }
}

/** Confirmation copy for the dialog, sourced from the action itself. */
val GuestAction.confirmation: String get() = consequence