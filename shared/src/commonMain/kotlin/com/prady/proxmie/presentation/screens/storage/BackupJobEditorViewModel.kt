package com.prady.proxmie.presentation.screens.storage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.data.connections.toPlain
import com.prady.proxmie.data.storage.BackupJobParser
import com.prady.proxmie.data.storage.BackupRunParser
import com.prady.proxmie.data.storage.BackupRunReceipt
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.storage.BackupJob
import com.prady.proxmie.domain.storage.BackupJobContract
import com.prady.proxmie.domain.storage.BackupJobDraft
import com.prady.proxmie.domain.storage.BackupJobProblem
import com.prady.proxmie.domain.storage.backupReadBackMismatch
import com.prady.proxmie.domain.storage.planBackupRun
import com.prady.proxmie.domain.storage.runNowFields
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlin.random.Random

data class BackupJobEditorUiState(
    val id: String? = null,
    val original: BackupJob? = null,
    val draft: BackupJobDraft? = null,
    val loading: Boolean = false,
    val saving: Boolean = false,
    val deleting: Boolean = false,
    val running: Boolean = false,
    val failure: String? = null,
    val permissionDenied: Boolean = false,
    val message: String? = null,
    val readBack: Boolean = false,
    val deleted: Boolean = false,
    val held: Boolean = false,
    val changed: Map<String, Any?> = emptyMap(),
    val problems: List<BackupJobProblem> = emptyList(),
) {
    val creating: Boolean get() = draft != null && original == null
    val canSave: Boolean
        get() = draft != null &&
            problems.isEmpty() &&
            !saving && !deleting && !running && !held &&
            (creating || changed.isNotEmpty())
    val canDelete: Boolean get() = original != null && !saving && !deleting && !running
    val canRun: Boolean get() = original != null && !saving && !deleting && !running
}

/**
 * One job at a time: exact read, a reviewed draft, one changed-fields write,
 * then an authoritative readback. Create/delete/run-now use the documented
 * cluster and node endpoints and never turn a write response into success.
 */
class BackupJobEditorViewModel(
    private val live: LiveConnectionController,
    private val transport: ProxmoxTransport,
    private val parser: BackupJobParser,
    private val refreshSignal: BackupJobsRefresh,
) : ViewModel() {
    private val _state = MutableStateFlow(BackupJobEditorUiState())
    val state: StateFlow<BackupJobEditorUiState> = _state.asStateFlow()

    private var generation = 0

    fun startNew(defaultStorage: String = "") {
        if (_state.value.draft != null) return
        val draft = BackupJobDraft.new(
            id = BackupJobContract.generatedJobId(Random.nextLong()),
            storage = defaultStorage,
        )
        _state.value = BackupJobEditorUiState(draft = draft, problems = draft.problems())
    }

    fun setDefaultStorage(storage: String) {
        val current = _state.value
        val draft = current.draft ?: return
        if (current.original != null || draft.storage.isNotBlank()) return
        if (!com.prady.proxmie.domain.storage.StorageTarget.validSegment(storage)) return
        apply { it.copy(storage = storage) }
    }

    fun load(id: String) {
        val current = ++generation
        _state.update {
            it.copy(
                id = id,
                loading = true,
                failure = null,
                permissionDenied = false,
                deleted = false,
                held = false,
            )
        }
        viewModelScope.launch {
            try {
                if (!BackupJobContract.validJobId(id)) {
                    _state.update {
                        it.copy(
                            loading = false,
                            failure = "This backup job address is not valid. Return to Backups and open it again.",
                        )
                    }
                    return@launch
                }
                val context = context()
                if (context == null) {
                    _state.update {
                        it.copy(
                            loading = false,
                            failure = "Reconnect this server to read the backup job.",
                        )
                    }
                    return@launch
                }
                val raw = transport.clusterBackupJob(context.address, context.token, context.certificate, id)
                val job = parser.parse(raw.plain(), id = id)
                if (current != generation) return@launch
                val draft = BackupJobDraft.from(job)
                _state.update {
                    it.copy(
                        original = job,
                        draft = draft,
                        loading = false,
                        problems = draft.problems(),
                        changed = emptyMap(),
                    )
                }
            } catch (failure: ConnectionFailure) {
                if (current != generation) return@launch
                _state.update {
                    it.copy(
                        loading = false,
                        failure = failure.message ?: "The backup job could not be read.",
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
                        failure = "The backup job could not be read. Refresh and try again.",
                    )
                }
            }
        }
    }

    fun update(transform: (BackupJobDraft) -> BackupJobDraft) {
        if (_state.value.saving || _state.value.deleting || _state.value.running) return
        apply(transform)
    }

    private fun apply(transform: (BackupJobDraft) -> BackupJobDraft) {
        val current = _state.value
        val draft = current.draft ?: return
        val next = transform(draft)
        val changed = current.original?.let { next.changedFields(it) } ?: emptyMap()
        _state.value = current.copy(
            draft = next,
            changed = changed,
            problems = next.problems(),
            message = current.message,
        )
    }

    fun save() {
        val initial = _state.value
        val draft = initial.draft ?: return
        val original = initial.original
        if (initial.saving || initial.deleting || initial.running || initial.held) return
        if (draft.problems().isNotEmpty()) {
            _state.update { it.copy(problems = draft.problems(), failure = "Fix the marked fields before saving.") }
            return
        }
        val body = if (original == null) draft.createFields() else draft.changedFields(original)
        if (original != null && body.isEmpty()) return
        val creating = original == null
        val savedId = draft.id
        _state.update {
            it.copy(
                saving = true,
                failure = null,
                permissionDenied = false,
                message = null,
                readBack = false,
                problems = draft.problems(),
            )
        }
        viewModelScope.launch {
            try {
                val context = context()
                if (context == null) {
                    _state.update {
                        it.copy(
                            saving = false,
                            failure = "Reconnect this server before saving. Nothing was sent.",
                        )
                    }
                    return@launch
                }
                if (creating) {
                    transport.createClusterBackupJob(
                        context.address, context.token, context.certificate, body,
                    )
                } else {
                    transport.updateClusterBackupJob(
                        context.address, context.token, context.certificate, savedId, body,
                    )
                }
                // The write happened; refresh the list from the server, never from
                // the body we just sent.
                refreshSignal.notifyChanged()
                val confirmed = transport.clusterBackupJob(
                    context.address, context.token, context.certificate, savedId,
                )
                val after = parser.parse(confirmed.plain(), id = savedId)
                val mismatch = backupReadBackMismatch(body, after)
                val cleanDraft = BackupJobDraft.from(after)
                _state.update {
                    it.copy(
                        original = after,
                        draft = cleanDraft,
                        changed = emptyMap(),
                        problems = cleanDraft.problems(),
                        saving = false,
                        readBack = mismatch == null,
                        held = mismatch != null,
                        message = if (mismatch == null) {
                            if (creating) {
                                "Created and read back from the server. This confirms the schedule, not that a backup has run."
                            } else {
                                "Saved and read back from the server. This confirms the configuration, not that a backup has run."
                            }
                        } else {
                            "The server accepted the save, but the readback does not match: $mismatch. Check this job in Proxmox; Proxmie will not resend it."
                        },
                    )
                }
            } catch (failure: ConnectionFailure) {
                refreshSignal.notifyChanged()
                _state.update {
                    it.copy(
                        saving = false,
                        failure = failure.message ?: "The save did not finish.",
                        permissionDenied = failure.problem == ConnectionProblem.permission,
                        held = true,
                        message = "This save could not be confirmed. The job may already have changed on the server. Proxmie will not resend it: reopen the job and compare before saving again.",
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                refreshSignal.notifyChanged()
                _state.update {
                    it.copy(
                        saving = false,
                        failure = "The save did not finish cleanly.",
                        held = true,
                        message = "This save could not be confirmed. Reopen the job and compare with Proxmox before saving again.",
                    )
                }
            }
        }
    }

    fun delete() {
        val initial = _state.value
        val job = initial.original ?: return
        if (initial.deleting || initial.saving || initial.running) return
        _state.update {
            it.copy(
                deleting = true,
                failure = null,
                permissionDenied = false,
                message = null,
                readBack = false,
            )
        }
        viewModelScope.launch {
            try {
                val context = context()
                if (context == null) {
                    _state.update {
                        it.copy(
                            deleting = false,
                            failure = "Reconnect this server before deleting. Nothing was sent.",
                        )
                    }
                    return@launch
                }
                transport.deleteClusterBackupJob(
                    context.address, context.token, context.certificate, job.id,
                )
                refreshSignal.notifyChanged()
                val raw = transport.clusterBackupJobs(
                    context.address, context.token, context.certificate,
                )
                val report = parser.report(raw.plain())
                if (report.jobs.any { it.id == job.id } || report.partial) {
                    _state.update {
                        it.copy(
                            deleting = false,
                            failure = if (report.partial) {
                                "The server accepted the delete, but the readback was partial. The job's absence is not confirmed."
                            } else {
                                "The server accepted the delete, but the job is still listed. It was not reported as removed."
                            },
                        )
                    }
                    return@launch
                }
                _state.update {
                    it.copy(
                        deleting = false,
                        original = null,
                        draft = null,
                        changed = emptyMap(),
                        problems = emptyList(),
                        deleted = true,
                        readBack = true,
                        message = "Deleted and read back from the server: the job is absent. Existing backup archives were not deleted.",
                    )
                }
            } catch (failure: ConnectionFailure) {
                refreshSignal.notifyChanged()
                _state.update {
                    it.copy(
                        deleting = false,
                        failure = failure.message ?: "The delete did not finish.",
                        permissionDenied = failure.problem == ConnectionProblem.permission,
                        message = "The delete could not be confirmed. Check the job in Proxmox before trying again.",
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                refreshSignal.notifyChanged()
                _state.update {
                    it.copy(
                        deleting = false,
                        failure = "The delete did not finish cleanly.",
                        message = "The delete could not be confirmed. Check Proxmox before trying again.",
                    )
                }
            }
        }
    }

    fun runNow(onlineNodes: List<String>) {
        val initial = _state.value
        val job = initial.original ?: return
        if (initial.running || initial.saving || initial.deleting) return
        val plan = planBackupRun(job, onlineNodes)
        if (plan.problem != null) {
            _state.update { it.copy(failure = plan.problem, message = null) }
            return
        }
        val body = job.runNowFields()
        _state.update {
            it.copy(
                running = true,
                failure = null,
                permissionDenied = false,
                message = null,
                readBack = false,
            )
        }
        viewModelScope.launch {
            val accepted = mutableListOf<String>()
            val errors = mutableListOf<String>()
            try {
                val context = context()
                if (context == null) {
                    _state.update {
                        it.copy(
                            running = false,
                            failure = "Reconnect this server before running the job. Nothing was sent.",
                        )
                    }
                    return@launch
                }
                for (node in plan.targets) {
                    try {
                        val raw = transport.runNodeBackup(
                            context.address, context.token, context.certificate, node, body,
                        )
                        when (val receipt = BackupRunParser.parse(raw)) {
                            is BackupRunReceipt.Accepted ->
                                accepted += "$node · task ${receipt.taskId.substringAfterLast(':').ifBlank { receipt.taskId }}"
                            BackupRunReceipt.NoLocalGuests ->
                                accepted += "$node · no matching local guests"
                        }
                    } catch (failure: ConnectionFailure) {
                        errors += "$node · ${failure.message ?: "not accepted"}"
                    } catch (_: Exception) {
                        errors += "$node · no usable receipt"
                    }
                }
                _state.update {
                    it.copy(
                        running = false,
                        failure = if (errors.isEmpty()) null else {
                            "The run was not accepted on: ${errors.joinToString("; ")}"
                        },
                        message = if (accepted.isEmpty()) null else {
                            "Run accepted on ${accepted.joinToString("; ")}. This confirms submission, not completion; watch the node's tasks in Proxmox."
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ConnectionFailure) {
                _state.update {
                    it.copy(
                        running = false,
                        failure = failure.message ?: "The run did not start.",
                        permissionDenied = failure.problem == ConnectionProblem.permission,
                    )
                }
            } catch (_: Exception) {
                _state.update {
                    it.copy(running = false, failure = "The run did not start cleanly.")
                }
            }
        }
    }

    private data class Context(
        val address: ServerAddress,
        val token: RequestAuthentication,
        val certificate: CertificateDetails,
    )

    private fun context(): Context? {
        val saved = live.state.value.saved ?: return null
        val token = live.activeSession ?: return null
        val certificate = live.activeCertificate ?: return null
        return Context(saved.primary, token, certificate)
    }

    private fun Any?.plain(): Any? = if (this is JsonElement) toPlain() else this
}
