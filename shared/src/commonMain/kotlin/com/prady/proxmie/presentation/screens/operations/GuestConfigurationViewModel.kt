package com.prady.proxmie.presentation.screens.operations

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.changes.GuestChangesRepository
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.history.OperationHistoryStore
import com.prady.proxmie.domain.changes.GuestChange
import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.changes.GuestConfiguration
import com.prady.proxmie.domain.changes.PreparedGuestChange
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.history.ChangeCheckCopy
import com.prady.proxmie.domain.history.ChangeCheckVerdict
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.history.readbackVerdict
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Instant

data class GuestConfigurationUiState(
    val target: GuestTarget? = null,
    val guestName: String = "",
    val serverName: String = "",
    val configuration: GuestConfiguration? = null,
    val loading: Boolean = false,
    val submitting: Boolean = false,
    val pending: PreparedGuestChange? = null,
    val receipt: GuestChange? = null,
    val failure: String? = null,
    val historyChecking: String? = null,
    val historyFailure: String? = null,
) {
    val busy: Boolean get() = loading || submitting || historyChecking != null
}

/**
 * One guest's configuration editor. Reads the live config, prepares a change
 * against that exact digest, asks the screen to confirm it, sends it once, and
 * follows a task receipt when Proxmox returns one. A synchronous config write
 * has no UPID, so it completes from the accepted PUT rather than polling.
 */
class GuestConfigurationViewModel(
    private val live: LiveConnectionController,
    private val changes: GuestChangesRepository,
    private val history: OperationHistoryStore,
    private val now: () -> Instant = ::nowInstant,
) : ViewModel() {
    private val _state = MutableStateFlow(GuestConfigurationUiState())
    val state: StateFlow<GuestConfigurationUiState> = _state.asStateFlow()

    private var loadGeneration = 0
    private var loadJob: Job? = null
    private var pollJob: Job? = null

    private data class Context(
        val address: com.prady.proxmie.domain.companion.ServerAddress,
        val token: com.prady.proxmie.domain.connections.RequestAuthentication,
        val certificate: com.prady.proxmie.domain.connections.CertificateDetails,
        val verification: ConnectionVerification,
        val saved: com.prady.proxmie.domain.connections.SavedConnection,
    )

    private fun context(): Context? {
        val saved = live.state.value.saved ?: return null
        val token = live.activeSession ?: return null
        val certificate = live.activeCertificate ?: return null
        val verification = live.state.value.verification ?: return null
        return Context(saved.primary, token, certificate, verification, saved)
    }

    fun attach(target: GuestTarget, guestName: String) {
        if (_state.value.target == target) return
        loadGeneration++
        loadJob?.cancel()
        pollJob?.cancel()
        _state.value = GuestConfigurationUiState(
            target = target,
            guestName = guestName,
            serverName = live.state.value.saved?.name ?: "Server",
            loading = true,
        )
        load()
    }

    fun load() {
        val target = _state.value.target ?: return
        val found = context()
        if (found == null) {
            _state.update {
                it.copy(loading = false, failure = "Reconnect to this server before reading its guests.")
            }
            return
        }
        val generation = ++loadGeneration
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, failure = null) }
            try {
                val configuration = changes.configuration(
                    found.address, found.token, found.certificate, target,
                )
                if (generation != loadGeneration) return@launch
                _state.update { it.copy(loading = false, configuration = configuration) }
            } catch (failure: ConnectionFailure) {
                if (generation != loadGeneration) return@launch
                _state.update { it.copy(loading = false, failure = failure.message) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (generation != loadGeneration) return@launch
                _state.update {
                    it.copy(
                        loading = false,
                        failure = "The guest configuration could not be read. Refresh and try again.",
                    )
                }
            }
        }
    }

    /** Validates and prepares an edit; the screen asks for confirmation next. */
    fun requestEdit(desired: Map<String, Any?>) {
        val configuration = _state.value.configuration ?: return
        val body = try {
            configuration.edits(desired)
        } catch (failure: ConnectionFailure) {
            _state.update { it.copy(failure = failure.message) }
            return
        }
        if (body.isEmpty()) {
            _state.update { it.copy(failure = "No changed values to save.") }
            return
        }
        try {
            configuration.authorize(GuestChangeKind.edit, body)
        } catch (failure: ConnectionFailure) {
            _state.update { it.copy(failure = failure.message) }
            return
        }
        prepare(GuestChangeKind.edit, body)
    }

    /** Validates and prepares a total disk size; the screen confirms it. */
    fun requestGrow(disk: String, size: String) {
        val configuration = _state.value.configuration ?: return
        configuration.growthProblem(disk, size)?.let { problem ->
            _state.update { it.copy(failure = problem) }
            return
        }
        prepare(
            GuestChangeKind.grow,
            mapOf("disk" to disk, "size" to size),
        )
    }

    private fun prepare(kind: GuestChangeKind, body: Map<String, Any?>) {
        val target = _state.value.target ?: return
        val found = context()
        if (found == null) {
            _state.update { it.copy(failure = "Reconnect to this server before changing its guests.") }
            return
        }
        if (_state.value.busy) return
        _state.update { it.copy(submitting = true, failure = null) }
        viewModelScope.launch {
            try {
                val prepared = changes.prepare(
                    address = found.address,
                    token = found.token,
                    certificate = found.certificate,
                    verification = found.verification,
                    target = target,
                    guestName = _state.value.guestName,
                    serverName = _state.value.serverName,
                    kind = kind,
                    body = body,
                )
                _state.update { it.copy(submitting = false, pending = prepared) }
            } catch (failure: ConnectionFailure) {
                _state.update { it.copy(submitting = false, failure = failure.message) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update {
                    it.copy(
                        submitting = false,
                        failure = "The change was not prepared. Refresh the guest and try again.",
                    )
                }
            }
        }
    }

    fun dismissPending() {
        _state.update { it.copy(pending = null) }
    }

    /** The user confirmed: submit once, then follow a receipt if one exists. */
    fun confirm() {
        val prepared = _state.value.pending ?: return
        val found = context()
        if (found == null) {
            _state.update { it.copy(pending = null, failure = "Reconnect before sending this change.") }
            return
        }
        if (_state.value.submitting) return
        _state.update { it.copy(pending = null, submitting = true, failure = null) }
        viewModelScope.launch {
            val submitted = try {
                changes.submit(found.address, found.token, found.certificate, prepared)
            } catch (failure: GuestChangesRepository.SubmissionFailure) {
                record(failure.change)
                _state.update {
                    it.copy(
                        submitting = false,
                        receipt = failure.change,
                        failure = failure.failure.message,
                    )
                }
                return@launch
            } catch (failure: ConnectionFailure) {
                _state.update { it.copy(submitting = false, failure = failure.message) }
                return@launch
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update {
                    it.copy(
                        submitting = false,
                        failure = "The change was not confirmed. Check the guest in Proxmox before retrying.",
                    )
                }
                return@launch
            }
            record(submitted)
            _state.update { it.copy(submitting = false, receipt = submitted) }
            if (submitted.tracking) {
                startFollowing(submitted, found)
            } else if (submitted.phase == OperationPhase.succeeded) {
                load()
            }
        }
    }

    private fun startFollowing(change: GuestChange, found: Context) {
        pollJob?.cancel()
        pollJob = viewModelScope.launch { follow(change, found) }
    }

    private suspend fun follow(change: GuestChange, found: Context) {
        var current = change
        repeat(MAX_POLLS) {
            delay(POLL_INTERVAL_MILLIS)
            val phase = try {
                changes.track(found.address, found.token, found.certificate, current)
            } catch (failure: ConnectionFailure) {
                val ended = current.copy(
                    phase = if (failure.mayHaveLanded) {
                        OperationPhase.uncertain
                    } else {
                        OperationPhase.failed
                    },
                    message = failure.message,
                )
                record(ended)
                _state.update { it.copy(receipt = ended, failure = failure.message) }
                return
            }
            current = current.copy(phase = phase)
            _state.update { it.copy(receipt = current) }
            if (!current.tracking) {
                record(current)
                if (phase == OperationPhase.succeeded) load()
                return
            }
        }
        _state.update {
            it.copy(
                receipt = current.copy(
                    message = "This is still running on the server. Check Proxmox for the final result.",
                ),
            )
        }
    }

    /**
     * Re-reads a persisted change task, then reads the guest back and compares
     * the reviewed body. A successful task alone is never reported as applied.
     * The persisted connection, node and guest kind are used for both reads.
     */
    fun checkHistory(entryId: String) {
        val entry = history.entries.value.firstOrNull { it.id == entryId } ?: return
        if (_state.value.busy || !entry.canCheck) return
        val target = entry.target ?: return
        val kind = entry.changeKind ?: return
        val taskId = entry.taskId ?: return
        val found = context()
        if (found == null || found.saved.id != entry.connectionId) {
            viewModelScope.launch {
                completeCheck(
                    entry = entry,
                    phase = OperationPhase.uncertain,
                    message = ChangeCheckCopy.connectionMismatch,
                    verdict = ChangeCheckVerdict.unconfirmed,
                    failure = "Reconnect the saved connection before checking this change.",
                )
            }
            return
        }
        _state.update { it.copy(historyChecking = entryId, historyFailure = null) }
        viewModelScope.launch {
            val phase = try {
                changes.track(
                    found.address,
                    found.token,
                    found.certificate,
                    GuestChange(
                        id = entry.id,
                        target = target,
                        guestName = entry.guestName,
                        serverName = entry.serverName,
                        kind = kind,
                        phase = entry.phase,
                        submittedAt = entry.at,
                        fingerprint = "",
                        routes = emptyList(),
                        expected = entry.expected,
                        taskId = taskId,
                        message = entry.message,
                    ),
                )
            } catch (failure: ConnectionFailure) {
                completeCheck(
                    entry = entry,
                    phase = OperationPhase.uncertain,
                    message = "The outcome could not be confirmed. Reconnect and check again; " +
                        "the action will not be resent.",
                    verdict = ChangeCheckVerdict.unconfirmed,
                    failure = failure.message,
                )
                return@launch
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                completeCheck(
                    entry = entry,
                    phase = OperationPhase.uncertain,
                    message = "The outcome could not be confirmed. Reconnect and check again; " +
                        "the action will not be resent.",
                    verdict = ChangeCheckVerdict.unconfirmed,
                    failure = "The task outcome could not be read. Check it again.",
                )
                return@launch
            }
            if (phase != OperationPhase.succeeded) {
                completeCheck(
                    entry = entry,
                    phase = phase,
                    message = when (phase) {
                        OperationPhase.failed ->
                            "The server task failed. Inspect Proxmox for details."
                        OperationPhase.uncertain ->
                            "The outcome could not be confirmed. Reconnect and check again; " +
                                "the action will not be resent."
                        else -> entry.message
                    },
                    verdict = if (phase == OperationPhase.uncertain) {
                        ChangeCheckVerdict.unconfirmed
                    } else {
                        null
                    },
                )
                return@launch
            }

            var readSucceeded = false
            val verdict = try {
                if (entry.expected.isEmpty()) {
                    ChangeCheckVerdict.unconfirmed
                } else {
                    val configuration = changes.configuration(
                        found.address,
                        found.token,
                        found.certificate,
                        target,
                    )
                    readSucceeded = true
                    readbackVerdict(kind, entry.expected, configuration)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ConnectionFailure) {
                if (failure === GuestConfiguration.targetMismatch) {
                    ChangeCheckVerdict.mismatch
                } else {
                    ChangeCheckVerdict.unconfirmed
                }
            } catch (_: Exception) {
                ChangeCheckVerdict.unconfirmed
            }

            val message = when {
                verdict == ChangeCheckVerdict.applied -> ChangeCheckCopy.applied
                verdict == ChangeCheckVerdict.mismatch -> ChangeCheckCopy.mismatch
                entry.expected.isEmpty() -> ChangeCheckCopy.noExpected
                !readSucceeded -> ChangeCheckCopy.unreadable
                else -> ChangeCheckCopy.unverifiable
            }
            completeCheck(
                entry = entry,
                phase = if (verdict == ChangeCheckVerdict.applied) {
                    OperationPhase.succeeded
                } else {
                    OperationPhase.uncertain
                },
                message = message,
                verdict = verdict,
            )
        }
    }

    private suspend fun completeCheck(
        entry: HistoryEntry,
        phase: OperationPhase,
        message: String?,
        verdict: ChangeCheckVerdict?,
        failure: String? = null,
    ) {
        val checked = entry.copy(phase = phase, message = message, checkVerdict = verdict)
        history.update(checked)
        history.persist()
        _state.update { state ->
            state.copy(
                historyChecking = null,
                historyFailure = failure,
                receipt = state.receipt?.let { current ->
                    if (current.id == entry.id) {
                        current.copy(phase = phase, message = message)
                    } else {
                        current
                    }
                },
            )
        }
    }

    /** Flutter's local acknowledgment: reviewed by the user, not verified. */
    fun resolveHistory(entryId: String) {
        val entry = history.entries.value.firstOrNull { it.id == entryId } ?: return
        if (_state.value.busy || entry.phase != OperationPhase.uncertain) return
        if (context() == null) {
            _state.update {
                it.copy(historyFailure = "Reconnect to this server before reviewing this change.")
            }
            return
        }
        val resolved = entry.copy(
            phase = OperationPhase.resolved,
            message = "Reviewed in Proxmox by you; success was not verified.",
        )
        history.update(resolved)
        _state.update { state ->
            state.copy(
                historyFailure = null,
                receipt = state.receipt?.let { current ->
                    if (current.id == entry.id) {
                        current.copy(phase = OperationPhase.resolved, message = resolved.message)
                    } else {
                        current
                    }
                },
            )
        }
        viewModelScope.launch { history.persist() }
    }

    fun dismissReceipt() {
        pollJob?.cancel()
        _state.update { it.copy(receipt = null, failure = null) }
    }

    private suspend fun record(change: GuestChange) {
        history.record(HistoryEntry.fromChange(change, at = now()))
        history.persist()
    }

    private val ConnectionFailure.mayHaveLanded: Boolean
        get() = problem == ConnectionProblem.unreachable || problem == ConnectionProblem.response

    private companion object {
        const val MAX_POLLS = 40
        const val POLL_INTERVAL_MILLIS = 1_500L
    }
}
