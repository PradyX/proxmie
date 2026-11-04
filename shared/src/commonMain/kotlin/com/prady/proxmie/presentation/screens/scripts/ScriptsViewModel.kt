package com.prady.proxmie.presentation.screens.scripts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.changes.CloudInitPresetStore
import com.prady.proxmie.data.changes.GuestChangesRepository
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.console.ConsoleRepository
import com.prady.proxmie.data.history.OperationHistoryStore
import com.prady.proxmie.data.scripts.CommunityScriptsRepository
import com.prady.proxmie.domain.changes.CloudInitPreset
import com.prady.proxmie.domain.changes.GuestChange
import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.changes.GuestSnapshots
import com.prady.proxmie.domain.changes.PreparedClone
import com.prady.proxmie.domain.changes.PreparedGuestChange
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.console.ConsoleSession
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.scripts.CommunityScriptCatalog
import com.prady.proxmie.domain.scripts.InstallPlan
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Instant

data class ScriptsUiState(
    val target: GuestTarget? = null,
    val guestName: String = "",
    val serverName: String = "",
    val snapshots: GuestSnapshots? = null,
    val snapshotsLoading: Boolean = false,
    val catalog: CommunityScriptCatalog? = null,
    val catalogLoading: Boolean = false,
    val query: String = "",
    val plan: InstallPlan? = null,
    val presets: List<CloudInitPreset> = emptyList(),
    val nodeShell: ConsoleSession? = null,
    val shellBusy: Boolean = false,
    val pendingChange: PreparedGuestChange? = null,
    val pendingClone: PreparedClone? = null,
    val pendingDelete: String? = null,
    val submitting: Boolean = false,
    val receipt: GuestChange? = null,
    val deletePhase: OperationPhase? = null,
    val cloneTask: String? = null,
    val provisionTask: String? = null,
    val failure: String? = null,
) {
    val busy: Boolean get() = snapshotsLoading || catalogLoading || submitting || shellBusy

    val filteredScripts = (catalog?.scripts ?: emptyList()).filter { script ->
        query.isBlank() ||
            script.name.contains(query, ignoreCase = true) ||
            script.slug.contains(query, ignoreCase = true) ||
            script.description.contains(query, ignoreCase = true)
    }
}

/**
 * Snapshots, backups, clone, provisioning and Community Scripts installers for
 * one guest, plus the catalog itself.
 *
 * Every write follows the same discipline as a power action: prepare against a
 * live read, ask for confirmation, submit once, then follow the task receipt.
 * An install is staged as a validated command plus a node-shell ticket — the
 * command is shown, never run blindly, because running it needs the console
 * transport that issues the shell.
 */
class ScriptsViewModel(
    private val live: LiveConnectionController,
    private val changes: GuestChangesRepository,
    private val scripts: CommunityScriptsRepository,
    private val console: ConsoleRepository,
    private val history: OperationHistoryStore,
    private val presetsStore: CloudInitPresetStore,
    private val now: () -> Instant = ::nowInstant,
) : ViewModel() {
    private val _state = MutableStateFlow(ScriptsUiState())
    val state: StateFlow<ScriptsUiState> = _state.asStateFlow()

    private data class Context(
        val address: com.prady.proxmie.domain.companion.ServerAddress,
        val token: com.prady.proxmie.domain.connections.RequestAuthentication,
        val certificate: com.prady.proxmie.domain.connections.CertificateDetails,
        val verification: com.prady.proxmie.domain.connections.ConnectionVerification,
        val saved: com.prady.proxmie.domain.connections.SavedConnection,
    )

    private fun context(): Context? {
        val saved = live.state.value.saved ?: return null
        val token = live.activeSession ?: return null
        val certificate = live.activeCertificate ?: return null
        val verification = live.state.value.verification ?: return null
        return Context(saved.primary, token, certificate, verification, saved)
    }

    private fun requireContext(): Context? {
        val found = context()
        if (found == null) {
            _state.update { it.copy(failure = "Reconnect to this server before changing its guests.") }
        }
        return found
    }

    fun attach(target: GuestTarget, guestName: String, serverName: String) {
        if (_state.value.target == target) return
        loadPresets()
        _state.update {
            it.copy(
                target = target, guestName = guestName, serverName = serverName,
                snapshots = null, pendingChange = null, pendingClone = null,
                pendingDelete = null, receipt = null, deletePhase = null,
                cloneTask = null, provisionTask = null, failure = null,
            )
        }
        loadSnapshots()
        refreshCatalog()
    }

    fun loadSnapshots() {
        val target = _state.value.target ?: return
        val found = requireContext() ?: return
        if (_state.value.snapshotsLoading) return
        viewModelScope.launch {
            _state.update { it.copy(snapshotsLoading = true, failure = null) }
            _state.update {
                try {
                    val snapshots = changes.snapshots(found.address, found.token, found.certificate, target)
                    it.copy(snapshotsLoading = false, snapshots = snapshots)
                } catch (failure: ConnectionFailure) {
                    it.copy(snapshotsLoading = false, failure = failure.message)
                }
            }
        }
    }

    fun refreshCatalog() {
        if (_state.value.catalogLoading) return
        viewModelScope.launch {
            _state.update { it.copy(catalogLoading = true, failure = null) }
            _state.update {
                try {
                    it.copy(catalogLoading = false, catalog = scripts.refresh())
                } catch (failure: ConnectionFailure) {
                    it.copy(catalogLoading = false, failure = failure.message)
                }
            }
        }
    }

    fun search(query: String) {
        _state.update { it.copy(query = query) }
    }

    /** Lists this connection's saved cloud-init presets. Local only, no request. */
    fun loadPresets() {
        val saved = live.state.value.saved ?: return
        viewModelScope.launch {
            try {
                presetsStore.load()
                _state.update { it.copy(presets = presetsStore.forConnection(saved.id)) }
            } catch (failure: ConnectionFailure) {
                _state.update { it.copy(failure = failure.message) }
            }
        }
    }

    /** Saves a preset for the active connection; invalid fields are reported. */
    fun savePreset(
        name: String,
        user: String,
        sshKeys: String,
        ipv4: String,
        gateway: String,
        nameserver: String,
        searchDomain: String,
    ) {
        val saved = live.state.value.saved
        if (saved == null) {
            _state.update { it.copy(failure = "Reconnect to this server before saving a preset.") }
            return
        }
        viewModelScope.launch {
            _state.update {
                try {
                    val preset = CloudInitPreset(
                        id = CloudInitPreset.newPresetId(),
                        connectionId = saved.id,
                        name = name,
                        user = user,
                        sshKeys = sshKeys,
                        ipv4 = ipv4.ifBlank { "dhcp" },
                        gateway = gateway,
                        nameserver = nameserver,
                        searchDomain = searchDomain,
                    )
                    presetsStore.save(preset)
                    it.copy(presets = presetsStore.forConnection(saved.id), failure = null)
                } catch (failure: ConnectionFailure) {
                    it.copy(failure = failure.message)
                }
            }
        }
    }

    /** Forgets one preset. Unknown ids are a no-op. */
    fun deletePreset(id: String) {
        val saved = live.state.value.saved ?: return
        viewModelScope.launch {
            presetsStore.remove(id)
            _state.update { it.copy(presets = presetsStore.forConnection(saved.id)) }
        }
    }

    fun selectScript(slug: String) {
        val catalog = _state.value.catalog
        if (catalog == null) {
            _state.update { it.copy(failure = "Refresh the catalog before picking a script.") }
            return
        }
        _state.update {
            try {
                it.copy(plan = scripts.installPlan(catalog, slug), nodeShell = null, failure = null)
            } catch (failure: ConnectionFailure) {
                it.copy(plan = null, failure = failure.message)
            }
        }
    }

    fun dismissPlan() {
        _state.update { it.copy(plan = null, nodeShell = null) }
    }

    /** Issues a node-shell ticket the staged install command can run inside. */
    fun prepareNodeShell(node: String) {
        val found = requireContext() ?: return
        val saved = live.state.value.saved ?: return
        if (_state.value.shellBusy) return
        viewModelScope.launch {
            _state.update { it.copy(shellBusy = true, failure = null) }
            _state.update {
                try {
                    val session = console.openNodeShell(
                        found.address, found.token, found.certificate, node, saved.id,
                    )
                    it.copy(shellBusy = false, nodeShell = session)
                } catch (failure: ConnectionFailure) {
                    it.copy(shellBusy = false, failure = failure.message)
                }
            }
        }
    }

    /** Validates [body] against the live guest; the screen confirms before submit. */
    fun requestChange(kind: GuestChangeKind, body: Map<String, Any?>) {
        val target = _state.value.target ?: return
        val found = requireContext() ?: return
        if (_state.value.submitting) return
        viewModelScope.launch {
            _state.update { it.copy(submitting = true, failure = null) }
            _state.update {
                try {
                    val prepared = changes.prepare(
                        found.address, found.token, found.certificate, found.verification,
                        target, _state.value.guestName, _state.value.serverName, kind, body,
                    )
                    it.copy(submitting = false, pendingChange = prepared)
                } catch (failure: ConnectionFailure) {
                    it.copy(submitting = false, failure = failure.message)
                }
            }
        }
    }

    fun dismissPending() {
        _state.update { it.copy(pendingChange = null, pendingClone = null, pendingDelete = null) }
    }

    /** The user confirmed: submit exactly once, then follow the receipt. */
    fun confirmChange() {
        val prepared = _state.value.pendingChange ?: return
        val found = requireContext() ?: return
        if (_state.value.submitting) return
        viewModelScope.launch {
            _state.update { it.copy(pendingChange = null, submitting = true, failure = null) }
            val submitted = try {
                changes.submit(found.address, found.token, found.certificate, prepared)
            } catch (failure: GuestChangesRepository.SubmissionFailure) {
                history.record(
                    HistoryEntry.change(
                        id = failure.change.id, at = failure.change.submittedAt,
                        serverName = prepared.serverName, guestName = prepared.guestName,
                        kind = prepared.kind, phase = failure.change.phase,
                        message = failure.failure.message,
                    ),
                )
                history.persist()
                _state.update {
                    it.copy(submitting = false, receipt = failure.change, failure = failure.failure.message)
                }
                return@launch
            } catch (failure: ConnectionFailure) {
                _state.update { it.copy(submitting = false, failure = failure.message) }
                return@launch
            }
            _state.update { it.copy(submitting = false, receipt = submitted) }
            follow(submitted, found)
        }
    }

    private suspend fun follow(change: GuestChange, found: Context) {
        var current = change
        repeat(MAX_POLLS) {
            delay(POLL_INTERVAL_MILLIS)
            val phase = try {
                changes.track(found.address, found.token, found.certificate, current)
            } catch (failure: ConnectionFailure) {
                val uncertain = failure.problem ==
                    com.prady.proxmie.domain.connections.ConnectionProblem.unreachable ||
                    failure.problem == com.prady.proxmie.domain.connections.ConnectionProblem.response
                val ended = current.copy(
                    phase = if (uncertain) OperationPhase.uncertain else OperationPhase.failed,
                    message = failure.message,
                )
                history.record(
                    HistoryEntry.change(
                        id = ended.id, at = now(), serverName = change.serverName,
                        guestName = change.guestName, kind = change.kind,
                        phase = ended.phase, message = ended.message,
                    ),
                )
                history.persist()
                _state.update { it.copy(receipt = ended, failure = failure.message) }
                return
            }
            current = current.copy(phase = phase)
            _state.update { it.copy(receipt = current) }
            if (phase != OperationPhase.running && phase != OperationPhase.accepted) {
                history.record(
                    HistoryEntry.change(
                        id = current.id, at = now(), serverName = change.serverName,
                        guestName = change.guestName, kind = change.kind,
                        phase = phase,
                    ),
                )
                history.persist()
                if (change.kind == GuestChangeKind.snapshot ||
                    change.kind == GuestChangeKind.rollback
                ) {
                    loadSnapshots()
                }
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

    fun dismissReceipt() {
        _state.update {
            it.copy(
                receipt = null, deletePhase = null,
                cloneTask = null, provisionTask = null, failure = null,
            )
        }
    }

    /** Validates the name locally; the screen confirms before anything is sent. */
    fun requestDeleteSnapshot(name: String) {
        if (_state.value.submitting) return
        if (!com.prady.proxmie.domain.changes.validSnapshotName(name)) {
            _state.update { it.copy(failure = "This snapshot cannot be deleted: pick it from the list again.") }
            return
        }
        _state.update { it.copy(pendingDelete = name, failure = null) }
    }

    /** The user confirmed: send one DELETE, then follow its receipt. */
    fun confirmDeleteSnapshot() {
        val name = _state.value.pendingDelete ?: return
        val target = _state.value.target ?: return
        val found = requireContext() ?: return
        if (_state.value.submitting) return
        viewModelScope.launch {
            _state.update { it.copy(pendingDelete = null, submitting = true, failure = null) }
            val taskId = try {
                changes.deleteSnapshot(found.address, found.token, found.certificate, target, name)
            } catch (failure: ConnectionFailure) {
                _state.update { it.copy(submitting = false, failure = failure.message) }
                return@launch
            }
            _state.update {
                it.copy(submitting = false, deletePhase = OperationPhase.accepted)
            }
            followDeletion(target, taskId, found, name)
        }
    }

    private suspend fun followDeletion(
        target: GuestTarget,
        taskId: String,
        found: Context,
        name: String,
    ) {
        var phase = OperationPhase.accepted
        repeat(MAX_POLLS) {
            delay(POLL_INTERVAL_MILLIS)
            phase = try {
                changes.trackDeletion(found.address, found.token, found.certificate, target, taskId)
            } catch (failure: ConnectionFailure) {
                val uncertain = failure.problem ==
                    com.prady.proxmie.domain.connections.ConnectionProblem.unreachable ||
                    failure.problem == com.prady.proxmie.domain.connections.ConnectionProblem.response
                val ended = if (uncertain) OperationPhase.uncertain else OperationPhase.failed
                history.record(
                    HistoryEntry.custom(
                        id = "$taskId@${now().toEpochMilliseconds()}",
                        at = now(), serverName = _state.value.serverName,
                        guestName = _state.value.guestName,
                        summary = "Delete snapshot $name", phase = ended,
                        message = failure.message,
                    ),
                )
                history.persist()
                _state.update { it.copy(deletePhase = ended, failure = failure.message) }
                return
            }
            _state.update { it.copy(deletePhase = phase) }
            if (phase != OperationPhase.running && phase != OperationPhase.accepted) {
                history.record(
                    HistoryEntry.custom(
                        id = "$taskId@${now().toEpochMilliseconds()}",
                        at = now(), serverName = _state.value.serverName,
                        guestName = _state.value.guestName,
                        summary = "Delete snapshot $name", phase = phase,
                    ),
                )
                history.persist()
                loadSnapshots()
                return
            }
        }
        _state.update { it.copy(deletePhase = phase) }
    }

    fun requestClone(body: Map<String, Any?>) {
        val target = _state.value.target ?: return
        val found = requireContext() ?: return
        if (_state.value.submitting) return
        viewModelScope.launch {
            _state.update { it.copy(submitting = true, failure = null) }
            _state.update {
                try {
                    val prepared = changes.prepareClone(
                        found.address, found.token, found.certificate, found.verification,
                        target, _state.value.serverName, body,
                    )
                    it.copy(submitting = false, pendingClone = prepared)
                } catch (failure: ConnectionFailure) {
                    it.copy(submitting = false, failure = failure.message)
                }
            }
        }
    }

    fun confirmClone() {
        val prepared = _state.value.pendingClone ?: return
        val found = requireContext() ?: return
        if (_state.value.submitting) return
        viewModelScope.launch {
            _state.update { it.copy(pendingClone = null, submitting = true, failure = null) }
            _state.update {
                try {
                    val taskId = changes.clone(found.address, found.token, found.certificate, prepared)
                    history.record(
                        HistoryEntry.custom(
                            id = "$taskId@${now().toEpochMilliseconds()}",
                            at = now(), serverName = prepared.serverName,
                            guestName = _state.value.guestName,
                            summary = "Clone guest", phase = OperationPhase.accepted,
                        ),
                    )
                    history.persist()
                    it.copy(submitting = false, cloneTask = taskId)
                } catch (failure: ConnectionFailure) {
                    it.copy(submitting = false, failure = failure.message)
                }
            }
        }
    }

    fun requestProvision(node: String, kind: GuestKind, body: Map<String, Any?>, presetId: String? = null) {
        val found = requireContext() ?: return
        if (_state.value.submitting) return
        viewModelScope.launch {
            _state.update { it.copy(submitting = true, failure = null) }
            _state.update {
                try {
                    val preset = presetId?.let { id ->
                        _state.value.presets.firstOrNull { it.id == id }
                            ?: throw ConnectionFailure(
                                com.prady.proxmie.domain.connections.ConnectionProblem.response,
                                "Pick a saved preset again before creating this guest.",
                            )
                    }
                    val taskId = if (preset != null) {
                        changes.createWithPreset(
                            found.address, found.token, found.certificate, node, kind, body,
                            preset, found.saved.id,
                        )
                    } else {
                        changes.create(found.address, found.token, found.certificate, node, kind, body)
                    }
                    history.record(
                        HistoryEntry.custom(
                            id = "$taskId@${now().toEpochMilliseconds()}",
                            at = now(), serverName = found.saved.name,
                            guestName = body["name"]?.toString()
                                ?: body["hostname"]?.toString().orEmpty(),
                            summary = "Provision ${if (kind == GuestKind.vm) "VM" else "LXC"}",
                            phase = OperationPhase.accepted,
                        ),
                    )
                    history.persist()
                    it.copy(submitting = false, provisionTask = taskId)
                } catch (failure: ConnectionFailure) {
                    it.copy(submitting = false, failure = failure.message)
                }
            }
        }
    }

    companion object {
        private const val MAX_POLLS = 30
        private const val POLL_INTERVAL_MILLIS = 2_000L
    }
}
