package com.prady.proxmie.presentation.screens.scripts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.changes.CloudInitPresetStore
import com.prady.proxmie.data.changes.GuestChangesRepository
import com.prady.proxmie.data.changes.TaskFollowParser
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.console.ConsoleRepository
import com.prady.proxmie.data.console.ConsoleSocketFactory
import com.prady.proxmie.data.history.OperationHistoryStore
import com.prady.proxmie.data.scripts.CommunityScriptInstallRunner
import com.prady.proxmie.data.scripts.CommunityScriptsRepository
import com.prady.proxmie.data.scripts.ConsoleInstallShellOpener
import com.prady.proxmie.data.scripts.InstallRunner
import com.prady.proxmie.data.scripts.PersistentRun
import com.prady.proxmie.data.scripts.UpstreamRun
import com.prady.proxmie.data.scripts.UpstreamRunEvidence
import com.prady.proxmie.data.scripts.UpstreamRunStore
import com.prady.proxmie.domain.changes.CloudInitPreset
import com.prady.proxmie.domain.changes.GuestChange
import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.changes.GuestSnapshots
import com.prady.proxmie.domain.changes.NodeDiscoveryResult
import com.prady.proxmie.domain.changes.PreparedClone
import com.prady.proxmie.domain.changes.PreparedGuestChange
import com.prady.proxmie.domain.changes.TaskPollFailure
import com.prady.proxmie.domain.changes.TrackedTask
import com.prady.proxmie.domain.changes.TrackedTaskKind
import com.prady.proxmie.domain.changes.TrackedTaskState
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.console.ConsoleSession
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.history.HistorySection
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.scripts.CommunityScriptCatalog
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.scripts.InstallPlan
import com.prady.proxmie.domain.scripts.UpstreamTerminalPhase
import com.prady.proxmie.domain.scripts.active
import kotlinx.coroutines.Job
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
    val catalogCacheWarning: String? = null,
    val catalogRetryAt: Instant? = null,
    val query: String = "",
    val plan: InstallPlan? = null,
    /** The node chosen on the standalone catalog install page. */
    val installNode: String? = null,
    val presets: List<CloudInitPreset> = emptyList(),
    val suggestedCloneId: Long? = null,
    val clonePresetSupported: Boolean = false,
    val cloneConfiguration: PreparedClone? = null,
    val cloneConfigAttempted: Boolean = false,
    val nodeShell: ConsoleSession? = null,
    val shellBusy: Boolean = false,
    val installPhase: UpstreamTerminalPhase = UpstreamTerminalPhase.idle,
    val installOutput: String = "",
    val installMessage: String? = null,
    val installExitCode: Int? = null,
    val installRunId: String? = null,
    val pendingRun: UpstreamRun? = null,
    val runReady: Boolean = false,
    val runFailure: String? = null,
    val savedResultMessage: String? = null,
    val checkingResult: Boolean = false,
    val reconnecting: Boolean = false,
    val pendingChange: PreparedGuestChange? = null,
    val pendingClone: PreparedClone? = null,
    val cloneFailure: String? = null,
    val cloneInspecting: Boolean = false,
    val pendingDelete: String? = null,
    val submitting: Boolean = false,
    val receipt: GuestChange? = null,
    val deletePhase: OperationPhase? = null,
    val trackedTask: TrackedTask? = null,
    val provisionDiscovery: ProvisionDiscoveryUiState = ProvisionDiscoveryUiState(),
    val failure: String? = null,
) {
    val installRunning: Boolean get() = installPhase.active

    val busy: Boolean
        get() = snapshotsLoading || catalogLoading || submitting ||
            cloneInspecting || shellBusy || installRunning || checkingResult

    val filteredScripts = (catalog?.scripts ?: emptyList()).filter { script ->
        query.isBlank() ||
            script.name.contains(query, ignoreCase = true) ||
            script.slug.contains(query, ignoreCase = true) ||
            script.description.contains(query, ignoreCase = true)
    }
}

/**
 * The create wizard's bounded, read-only discovery: the server's next id, the
 * selected node's media and active links. Empty or failed reads are explicit;
 * the form is never filled with invented defaults.
 */
data class ProvisionDiscoveryUiState(
    val node: String? = null,
    val loading: Boolean = false,
    val result: NodeDiscoveryResult? = null,
    val failure: String? = null,
    val blockedReason: String? = null,
) {
    val discovery get() = result?.discovery
    val nextId get() = result?.nextId
    val ready get() = blockedReason == null && result != null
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
    private val sockets: ConsoleSocketFactory,
    private val runs: UpstreamRunStore,
    private val installer: InstallRunner = CommunityScriptInstallRunner(),
    private val now: () -> Instant = ::nowInstant,
) : ViewModel() {
    private val _state = MutableStateFlow(ScriptsUiState())
    val state: StateFlow<ScriptsUiState> = _state.asStateFlow()

    private var visible = true
    private var pollJob: Job? = null
    private var pollGeneration = 0
    private var installJob: Job? = null

    /**
     * The live install shell while an attempt is attached. The installer is
     * interactive (whiptail menus, size prompts), so the terminal page writes
     * through this instead of only watching output.
     */
    private var installInput: (suspend (String) -> Boolean)? = null
    private var discoveryJob: Job? = null
    private var discoveryGeneration = 0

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

    /**
     * Reads the create wizard's real option set for one node. A new read
     * supersedes an older one; the form keeps a prior result for the same node
     * while it refreshes. Failure leaves the fields unset and the rest of the
     * form usable.
     */
    fun discoverNode(node: String, mounts: List<StorageMount>) {
        if (node.isBlank()) return
        discoveryJob?.cancel()
        discoveryJob = null
        val generation = ++discoveryGeneration
        val found = context()
        if (found == null) {
            _state.update {
                it.copy(
                    provisionDiscovery = ProvisionDiscoveryUiState(
                        node = node,
                        blockedReason = "Reconnect to this server before reading its creation options.",
                    ),
                )
            }
            return
        }
        _state.update {
            val previous = it.provisionDiscovery
            it.copy(
                provisionDiscovery = ProvisionDiscoveryUiState(
                    node = node,
                    loading = true,
                    result = previous.result.takeIf { previous.node == node },
                ),
            )
        }
        discoveryJob = viewModelScope.launch {
            try {
                val result = changes.discoverNode(
                    found.address,
                    found.token,
                    found.certificate,
                    node,
                    mounts,
                )
                if (generation != discoveryGeneration) return@launch
                _state.update {
                    it.copy(
                        provisionDiscovery = ProvisionDiscoveryUiState(
                            node = node,
                            result = result,
                        ),
                    )
                }
            } catch (failure: ConnectionFailure) {
                if (generation != discoveryGeneration) return@launch
                _state.update {
                    it.copy(
                        provisionDiscovery = ProvisionDiscoveryUiState(
                            node = node,
                            failure = failure.message,
                        ),
                    )
                }
            } catch (failure: kotlinx.coroutines.CancellationException) {
                throw failure
            } catch (_: Exception) {
                if (generation != discoveryGeneration) return@launch
                _state.update {
                    it.copy(
                        provisionDiscovery = ProvisionDiscoveryUiState(
                            node = node,
                            failure = "I couldn’t read this node’s creation options. Refresh to try again.",
                        ),
                    )
                }
            }
        }
    }

    /** Closing the create dialog cancels its discovery and forgets the result. */
    fun dismissProvisionDiscovery() {
        discoveryGeneration++
        discoveryJob?.cancel()
        discoveryJob = null
        _state.update { it.copy(provisionDiscovery = ProvisionDiscoveryUiState()) }
    }

    fun attach(target: GuestTarget, guestName: String, serverName: String) {
        if (_state.value.target == target) return
        pollJob?.cancel()
        pollJob = null
        pollGeneration++
        discoveryJob?.cancel()
        discoveryJob = null
        discoveryGeneration++
        loadPresets()
        _state.update {
            it.copy(
                target = target, guestName = guestName, serverName = serverName,
                snapshots = null, pendingChange = null, pendingClone = null,
                cloneFailure = null, cloneInspecting = false,
                pendingDelete = null, receipt = null, deletePhase = null,
                trackedTask = null, failure = null, clonePresetSupported = false,
                suggestedCloneId = null, cloneConfiguration = null,
                cloneConfigAttempted = false, installPhase = UpstreamTerminalPhase.idle,
                installOutput = "", installMessage = null, installExitCode = null,
                installRunId = null, installNode = null, pendingRun = null, runFailure = null,
                savedResultMessage = null, checkingResult = false, reconnecting = false,
                provisionDiscovery = ProvisionDiscoveryUiState(),
            )
        }
        loadPendingRun()
        loadCloneSupport()
        loadCloneSuggestion()
        loadSnapshots()
        refreshCatalog()
    }

    /** Mirrors Flutter's `canPreset`: only a VM template with one cloud-init drive. */
    private fun loadCloneSupport() {
        val target = _state.value.target ?: return
        val found = context() ?: return
        viewModelScope.launch {
            val supported = try {
                changes.cloneCloudInitSupported(
                    found.address, found.token, found.certificate, target,
                )
            } catch (_: ConnectionFailure) {
                false
            }
            _state.update { if (it.target == target) it.copy(clonePresetSupported = supported) else it }
        }
    }

    /** Flutter fills the clone form with the server's suggested free id. */
    private fun loadCloneSuggestion() {
        val target = _state.value.target ?: return
        val found = context() ?: return
        viewModelScope.launch {
            try {
                val id = changes.suggestCloneId(
                    found.address, found.token, found.certificate,
                )
                _state.update {
                    if (it.target == target) it.copy(suggestedCloneId = id) else it
                }
            } catch (failure: ConnectionFailure) {
                _state.update {
                    if (it.target == target) {
                        it.copy(failure = it.failure ?: failure.message)
                    } else {
                        it
                    }
                }
            }
        }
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
                    val read = scripts.refresh()
                    it.copy(
                        catalogLoading = false,
                        catalog = read.catalog ?: it.catalog,
                        failure = read.failure,
                        catalogCacheWarning = read.cacheWarning,
                        catalogRetryAt = read.retryAt,
                    )
                } catch (failure: ConnectionFailure) {
                    it.copy(catalogLoading = false, failure = failure.message)
                }
            }
        }
    }

    fun search(query: String) {
        _state.update { it.copy(query = query) }
    }

    /**
     * Reads the public catalog and resolves [slug] for the standalone install
     * page. This path never attaches a guest: the selected node is the target,
     * exactly as in Flutter's upstream install route.
     */
    fun prepareCatalogInstall(slug: String) {
        if (_state.value.plan?.script?.slug == slug && _state.value.target == null) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    catalogLoading = true,
                    plan = null,
                    installNode = null,
                    runReady = false,
                    pendingRun = null,
                    installPhase = UpstreamTerminalPhase.idle,
                    installOutput = "",
                    installMessage = null,
                    installExitCode = null,
                    installRunId = null,
                    savedResultMessage = null,
                    reconnecting = false,
                    failure = null,
                )
            }
            try {
                val read = scripts.load()
                val catalog = read.catalog ?: _state.value.catalog
                if (catalog == null) {
                    _state.update {
                        it.copy(
                            catalogLoading = false,
                            failure = read.failure ?: "The catalog has not been read yet.",
                        )
                    }
                    return@launch
                }
                val plan = scripts.installPlan(catalog, slug)
                _state.update {
                    it.copy(
                        catalog = catalog,
                        catalogLoading = false,
                        plan = plan,
                        failure = read.failure,
                    )
                }
            } catch (failure: ConnectionFailure) {
                _state.update {
                    it.copy(
                        catalogLoading = false,
                        plan = null,
                        failure = failure.message ?: "This script is not installable from the catalog.",
                    )
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update {
                    it.copy(
                        catalogLoading = false,
                        plan = null,
                        failure = "The catalog could not be read.",
                    )
                }
            }
        }
    }

    /** Picks the node an upstream install will run on and reads its saved attempts. */
    fun selectInstallNode(node: String) {
        if (_state.value.target != null) return
        if (_state.value.installNode == node && _state.value.runReady) return
        _state.update {
            it.copy(
                installNode = node,
                runReady = false,
                pendingRun = null,
                runFailure = null,
            )
        }
        viewModelScope.launch { refreshRunState() }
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
                it.copy(
                    plan = scripts.installPlan(catalog, slug), nodeShell = null,
                    installPhase = UpstreamTerminalPhase.idle, installOutput = "",
                    installMessage = null, installExitCode = null, installRunId = null,
                    savedResultMessage = null, reconnecting = false, failure = null,
                )
            } catch (failure: ConnectionFailure) {
                it.copy(plan = null, failure = failure.message)
            }
        }
    }

    fun dismissPlan() {
        installJob?.cancel()
        installJob = null
        _state.update {
            it.copy(
                plan = null, nodeShell = null,
                installPhase = UpstreamTerminalPhase.idle, installOutput = "",
                installMessage = null, installExitCode = null, installRunId = null,
                savedResultMessage = null, reconnecting = false, checkingResult = false,
            )
        }
    }

    /** Reads this connection's saved attempts; nothing is opened or sent. */
    private fun loadPendingRun() {
        viewModelScope.launch { refreshRunState() }
    }

    private suspend fun refreshRunState() {
        val saved = live.state.value.saved ?: return
        val node = _state.value.target?.node ?: _state.value.installNode ?: return
        val records = try {
            runs.load()
        } catch (failure: ConnectionFailure) {
            _state.update {
                it.copy(
                    runReady = false,
                    runFailure = failure.message ?: runStorageFailure,
                )
            }
            return
        }
        val pending = records
            .filter { !it.reviewed && it.connectionId == saved.id && it.node == node }
            .maxByOrNull { it.at }
        _state.update { it.copy(runReady = true, runFailure = null, pendingRun = pending) }
    }

    private fun observeRun(id: String, evidence: UpstreamRunEvidence, exitCode: Int? = null) {
        viewModelScope.launch {
            try {
                runs.observe(id, evidence, exitCode)
            } catch (_: ConnectionFailure) {
                _state.update {
                    it.copy(
                        runReady = false,
                        runFailure = "The latest script status could not be saved. " +
                            "Check the result; the earlier attempt remains recorded.",
                    )
                }
            }
        }
    }

    /**
     * Reserves the durable attempt after the shell is ready, then sends the
     * installer once inside its own tmux PTY. A reservation failure sends no
     * installer command; a drop leaves the record unreviewed and never replays.
     */
    fun startInstall(node: String) {
        val plan = _state.value.plan ?: return
        val found = requireContext() ?: return
        if (_state.value.installRunning || _state.value.checkingResult) return
        if (!_state.value.runReady) {
            _state.update {
                it.copy(
                    failure = _state.value.runFailure
                        ?: "Checking saved script attempts. Try again in a moment.",
                )
            }
            return
        }
        if (_state.value.pendingRun != null) {
            _state.update {
                it.copy(
                    failure = "Review the earlier script attempt on this node before " +
                        "starting another.",
                )
            }
            return
        }
        installJob?.cancel()
        _state.update {
            it.copy(
                installNode = node,
                installPhase = UpstreamTerminalPhase.checking, installOutput = "",
                installMessage = null, installExitCode = null, installRunId = null,
                savedResultMessage = null, failure = null,
            )
        }
        val opener = ConsoleInstallShellOpener(
            console = console,
            sockets = sockets,
            address = found.address,
            token = found.token,
            certificate = found.certificate,
            verification = found.verification,
            connectionId = found.saved.id,
        )
        installJob = viewModelScope.launch {
            var reserved: UpstreamRun? = null
            val outcome = installer.runPersistent(
                open = { opener.open(node) },
                command = plan.command,
                reserve = {
                    val run = runs.reserve(
                        connectionId = found.saved.id,
                        node = node,
                        slug = plan.script.slug,
                        source = plan.sourceUrl,
                        fingerprint = found.certificate.fingerprint,
                        at = now().toString(),
                    )
                    reserved = run
                    _state.update {
                        if (it.plan == plan) {
                            it.copy(installRunId = run.id, pendingRun = run)
                        } else {
                            it
                        }
                    }
                    PersistentRun(run.id, run.resultDigest)
                },
                onPhase = { phase ->
                    _state.update { if (it.plan == plan) it.copy(installPhase = phase) else it }
                    val run = reserved
                    if (run != null) {
                        when (phase) {
                            UpstreamTerminalPhase.submitted ->
                                observeRun(run.id, UpstreamRunEvidence.submissionAttempted)
                            UpstreamTerminalPhase.running ->
                                observeRun(run.id, UpstreamRunEvidence.started)
                            else -> Unit
                        }
                    }
                },
                onOutput = { text ->
                    _state.update {
                        if (it.plan == plan) {
                            it.copy(installOutput = appendInstallOutput(it.installOutput, text))
                        } else {
                            it
                        }
                    }
                },
                onAttach = { send -> installInput = send },
            )
            installInput = null
            reserved?.let { run ->
                if (outcome.phase == UpstreamTerminalPhase.exited && outcome.exitCode != null) {
                    try {
                        runs.observe(run.id, UpstreamRunEvidence.exited, outcome.exitCode)
                    } catch (_: ConnectionFailure) {
                        _state.update {
                            it.copy(
                                runReady = false,
                                runFailure = "The final script status could not be saved. " +
                                    "Check the result; the attempt remains recorded.",
                            )
                        }
                    }
                }
            }
            _state.update {
                if (it.plan == plan) {
                    it.copy(
                        installPhase = outcome.phase,
                        installExitCode = outcome.exitCode,
                        installMessage = outcome.message,
                    )
                } else {
                    it
                }
            }
            if (reserved != null) refreshRunState()
        }
    }

    /**
     * Types into the running installer exactly as the node shell would. It is
     * the same write path the runner uses for its own markers, so it is only
     * offered while a shell is attached.
     */
    fun sendInstallInput(text: String) {
        if (text.isEmpty()) return
        val send = installInput ?: return
        viewModelScope.launch { runCatching { send(text) } }
    }

    /**
     * Reattaches to the saved tmux session. This path never creates a session
     * and never sends an installer command.
     */
    fun reattachRun() {
        val run = _state.value.pendingRun ?: return
        val found = requireContext() ?: return
        if (_state.value.reconnecting || _state.value.installRunning) return
        if (run.sessionName == null) return
        installJob?.cancel()
        val opener = ConsoleInstallShellOpener(
            console = console,
            sockets = sockets,
            address = found.address,
            token = found.token,
            certificate = found.certificate,
            verification = found.verification,
            connectionId = found.saved.id,
        )
        _state.update {
            it.copy(
                reconnecting = true, installRunId = run.id,
                installPhase = UpstreamTerminalPhase.checking, installOutput = "",
                installMessage = null, installExitCode = run.exitCode,
                savedResultMessage = null, failure = null,
            )
        }
        installJob = viewModelScope.launch {
            // The pane may have finished while the app was away; an attached
            // terminal does not replay its old EXIT marker. Read the private
            // receipt while this session is visible, like the reference's
            // visible-session observer.
            val receiptWatch = launch {
                while (true) {
                    delay(10_000)
                    val saved = installer.checkSavedResult(
                        open = { opener.open(run.node) },
                        runId = run.id,
                        digest = run.resultDigest,
                    )
                    if (saved.found && saved.exitCode != null) {
                        try {
                            runs.observe(run.id, UpstreamRunEvidence.exited, saved.exitCode)
                        } catch (_: ConnectionFailure) {
                            // Keep the observed outcome in the UI even when the
                            // journal could not be updated.
                        }
                        refreshRunState()
                        _state.update {
                            it.copy(
                                installPhase = UpstreamTerminalPhase.exited,
                                installExitCode = saved.exitCode,
                                installMessage = saved.message,
                                savedResultMessage = saved.message,
                                reconnecting = false,
                                checkingResult = false,
                            )
                        }
                        installJob?.cancel()
                        return@launch
                    }
                }
            }
            val outcome = installer.reattach(
                open = { opener.open(run.node) },
                runId = run.id,
                digest = run.resultDigest,
                onPhase = { phase ->
                    _state.update { it.copy(installPhase = phase) }
                    if (phase == UpstreamTerminalPhase.running) {
                        observeRun(run.id, UpstreamRunEvidence.started)
                    }
                },
                onOutput = { text ->
                    _state.update {
                        it.copy(installOutput = appendInstallOutput(it.installOutput, text))
                    }
                },
                onAttach = { send -> installInput = send },
            )
            installInput = null
            receiptWatch.cancel()
            if (outcome.phase == UpstreamTerminalPhase.exited && outcome.exitCode != null) {
                try {
                    runs.observe(run.id, UpstreamRunEvidence.exited, outcome.exitCode)
                } catch (_: ConnectionFailure) {
                    // The observed outcome still reaches the UI; the journal
                    // keeps its previous evidence rather than guessing.
                }
            }
            _state.update {
                it.copy(
                    reconnecting = false,
                    installPhase = outcome.phase,
                    installExitCode = outcome.exitCode,
                    installMessage = outcome.message,
                )
            }
            refreshRunState()
        }
    }

    /** Read-only receipt lookup; it never opens the installer's PTY. */
    fun checkSavedResult() {
        val run = _state.value.pendingRun ?: return
        val found = requireContext() ?: return
        if (_state.value.checkingResult || _state.value.installRunning) return
        if (run.resultVersion != 1) return
        _state.update {
            it.copy(checkingResult = true, savedResultMessage = null, failure = null)
        }
        val opener = ConsoleInstallShellOpener(
            console = console,
            sockets = sockets,
            address = found.address,
            token = found.token,
            certificate = found.certificate,
            verification = found.verification,
            connectionId = found.saved.id,
        )
        viewModelScope.launch {
            val outcome = installer.checkSavedResult(
                open = { opener.open(run.node) },
                runId = run.id,
                digest = run.resultDigest,
            )
            if (outcome.found) {
                try {
                    if (outcome.exitCode != null) {
                        runs.observe(run.id, UpstreamRunEvidence.exited, outcome.exitCode)
                    } else if (run.evidence != UpstreamRunEvidence.exited) {
                        runs.observe(run.id, UpstreamRunEvidence.started)
                    }
                } catch (_: ConnectionFailure) {
                    // The message below still reports what the receipt said.
                }
            }
            _state.update {
                it.copy(
                    checkingResult = false,
                    savedResultMessage = outcome.message,
                    installMessage = if (outcome.found && outcome.exitCode != null) {
                        outcome.message
                    } else {
                        it.installMessage
                    },
                    installExitCode = outcome.exitCode ?: it.installExitCode,
                    installPhase = if (outcome.found && outcome.exitCode != null) {
                        UpstreamTerminalPhase.exited
                    } else {
                        it.installPhase
                    },
                )
            }
            refreshRunState()
        }
    }

    /** Marks the attempt reviewed; it never claims the install succeeded. */
    fun acknowledgeRun() {
        val run = _state.value.pendingRun ?: return
        if (_state.value.installRunning) return
        viewModelScope.launch {
            try {
                runs.acknowledge(run.id)
            } catch (_: ConnectionFailure) {
                _state.update {
                    it.copy(
                        failure = "The review could not be saved. The attempt remains recorded.",
                    )
                }
                return@launch
            }
            _state.update {
                it.copy(
                    pendingRun = null, savedResultMessage = null,
                    plan = if (it.target == null) it.plan else null,
                    installPhase = UpstreamTerminalPhase.idle,
                    installOutput = "", installMessage = null, installExitCode = null,
                    installRunId = null, reconnecting = false,
                )
            }
        }
    }

    /** Cancels this attempt only; a running server-side install is not undone. */
    fun cancelInstall() {
        if (!_state.value.installRunning) return
        installJob?.cancel()
        installJob = null
        _state.update {
            it.copy(
                installPhase = UpstreamTerminalPhase.interrupted,
                reconnecting = false,
                installMessage = "Install canceled in the app. Any submitted installation " +
                    "may still be running; nothing was resent.",
            )
        }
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
        _state.update {
            it.copy(
                pendingChange = null, pendingClone = null,
                cloneFailure = null, cloneInspecting = false, pendingDelete = null,
            )
        }
    }

    /**
     * A clone was validated but the user backed out before its POST. This is a
     * local refusal, not a server outcome; it still belongs in Activity.
     */
    fun cancelPendingClone() {
        val prepared = _state.value.pendingClone ?: return
        if (_state.value.submitting) return
        val guestName = _state.value.guestName.ifBlank {
            prepared.description.ifBlank { "VM/LXC ${prepared.source.id}" }
        }
        _state.update {
            it.copy(
                pendingClone = null,
                cloneFailure = null,
                cloneInspecting = false,
            )
        }
        history.record(
            HistoryEntry.cancelledClone(
                id = "local-cancel-${prepared.source.id}@${prepared.createdAt.toEpochMilliseconds()}",
                at = now(),
                serverName = prepared.serverName,
                guestName = guestName,
            ),
        )
        viewModelScope.launch { history.persist() }
    }

    /** Clears the dialog-local clone inspection error before a fresh review. */
    fun clearCloneFailure() {
        _state.update { it.copy(cloneFailure = null) }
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
                    HistoryEntry.fromChange(
                        failure.change,
                        at = failure.change.submittedAt,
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
            startPolling { follow(submitted, found) }
        }
    }

    private suspend fun follow(change: GuestChange, found: Context) {
        var current = change
        repeat(MAX_POLLS) {
            if (!visible) return
            delay(POLL_INTERVAL_MILLIS)
            if (!visible) return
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
                history.record(HistoryEntry.fromChange(ended, at = now(), message = ended.message))
                history.persist()
                _state.update { it.copy(receipt = ended, failure = failure.message) }
                return
            }
            current = current.copy(phase = phase)
            _state.update { it.copy(receipt = current) }
            if (phase != OperationPhase.running && phase != OperationPhase.accepted) {
                history.record(HistoryEntry.fromChange(current, at = now(), message = null))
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
        pollJob?.cancel()
        pollJob = null
        pollGeneration++
        _state.update {
            it.copy(
                receipt = null, deletePhase = null,
                trackedTask = null, failure = null,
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
            startPolling { followDeletion(target, taskId, found, name) }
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
            if (!visible) return
            delay(POLL_INTERVAL_MILLIS)
            if (!visible) return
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
                        summary = "Delete snapshot $name",
                        section = HistorySection.changes,
                        phase = ended,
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
                        summary = "Delete snapshot $name",
                        section = HistorySection.changes,
                        phase = phase,
                    ),
                )
                history.persist()
                loadSnapshots()
                return
            }
        }
        _state.update { it.copy(deletePhase = phase) }
    }

    fun requestClone(body: Map<String, Any?>, presetId: String? = null) {
        val target = _state.value.target ?: return
        val found = requireContext() ?: return
        if (_state.value.submitting || _state.value.cloneInspecting) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    cloneInspecting = true, cloneFailure = null, failure = null,
                    cloneConfiguration = null, cloneConfigAttempted = false,
                )
            }
            _state.update {
                try {
                    val preset = presetId?.let { id ->
                        _state.value.presets.firstOrNull { it.id == id }
                            ?: throw ConnectionFailure(
                                com.prady.proxmie.domain.connections.ConnectionProblem.response,
                                "Pick a saved preset again before cloning this guest.",
                            )
                    }
                    val prepared = changes.prepareClone(
                        found.address, found.token, found.certificate, found.verification,
                        target, _state.value.serverName, body, preset,
                    )
                    it.copy(cloneInspecting = false, pendingClone = prepared)
                } catch (failure: ConnectionFailure) {
                    it.copy(cloneInspecting = false, cloneFailure = failure.message)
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
            val taskType = if (prepared.source.apiKind == "qemu") "qmclone" else "vzclone"
            val task = try {
                val raw = changes.clone(found.address, found.token, found.certificate, prepared)
                val taskId = TaskFollowParser.receipt(
                    raw, prepared.source.node, taskType, prepared.source.id,
                )
                TrackedTask(
                    taskId = taskId,
                    node = prepared.source.node,
                    guestId = prepared.source.id,
                    taskType = taskType,
                    kind = TrackedTaskKind.clone,
                    serverName = prepared.serverName,
                    guestName = prepared.description.ifBlank {
                        "VM/LXC ${prepared.source.id}"
                    },
                )
            } catch (failure: ConnectionFailure) {
                _state.update {
                    it.copy(
                        pendingClone = null, submitting = false,
                        failure = failure.message,
                    )
                }
                return@launch
            }
            history.record(
                HistoryEntry.custom(
                    id = task.taskId, at = now(), serverName = task.serverName,
                    guestName = task.guestName, summary = task.kind.label,
                    section = HistorySection.copies,
                    phase = OperationPhase.accepted,
                ),
            )
            history.persist()
            _state.update {
                it.copy(
                    submitting = false, trackedTask = task,
                    cloneConfiguration = prepared.takeIf { clone -> clone.cloudInit.isNotEmpty() },
                    cloneConfigAttempted = false,
                )
            }
            startTaskFollow(task, found)
        }
    }

    fun requestProvision(node: String, kind: GuestKind, body: Map<String, Any?>, presetId: String? = null) {
        val found = requireContext() ?: return
        if (_state.value.submitting) return
        viewModelScope.launch {
            _state.update { it.copy(submitting = true, failure = null) }
            val task = try {
                val vmid = (body["vmid"] as? Number)?.toLong()
                    ?: (body["vmid"] as? String)?.toLongOrNull()
                    ?: throw TaskFollowParser.invalid
                val preset = presetId?.let { id ->
                    _state.value.presets.firstOrNull { it.id == id }
                        ?: throw ConnectionFailure(
                            com.prady.proxmie.domain.connections.ConnectionProblem.response,
                            "Pick a saved preset again before creating this guest.",
                        )
                }
                val raw = if (preset != null) {
                    changes.createWithPreset(
                        found.address, found.token, found.certificate, node, kind, body,
                        preset, found.saved.id,
                    )
                } else {
                    changes.create(found.address, found.token, found.certificate, node, kind, body)
                }
                val taskType = if (kind == GuestKind.vm) "qmcreate" else "vzcreate"
                val taskId = TaskFollowParser.receipt(raw, node, taskType, vmid)
                TrackedTask(
                    taskId = taskId,
                    node = node,
                    guestId = vmid,
                    taskType = taskType,
                    kind = if (kind == GuestKind.vm) {
                        TrackedTaskKind.createVm
                    } else {
                        TrackedTaskKind.createLxc
                    },
                    serverName = found.saved.name,
                    guestName = body["name"]?.toString()
                        ?: body["hostname"]?.toString().orEmpty(),
                )
            } catch (failure: ConnectionFailure) {
                _state.update { it.copy(submitting = false, failure = failure.message) }
                return@launch
            }
            history.record(
                HistoryEntry.custom(
                    id = task.taskId, at = now(), serverName = task.serverName,
                    guestName = task.guestName, summary = task.kind.label,
                    section = HistorySection.creation,
                    phase = OperationPhase.accepted,
                ),
            )
            history.persist()
            _state.update { it.copy(submitting = false, trackedTask = task) }
            startTaskFollow(task, found)
        }
    }

    /** Only the visible Scripts screen polls; leaving it cancels every loop. */
    fun setVisible(value: Boolean) {
        if (visible == value) return
        visible = value
        if (!value) {
            pollGeneration++
            pollJob?.cancel()
            pollJob = null
            return
        }
        val task = _state.value.trackedTask
        if (task != null && task.state.active) checkTrackedTask()
    }

    /** Explicit retry after a status read failed or the bounded wait ended. */
    fun checkTrackedTask() {
        val task = _state.value.trackedTask ?: return
        if (!task.state.active && !task.canCheck) return
        val found = requireContext() ?: return
        pollJob?.cancel()
        val generation = ++pollGeneration
        val current = task.copy(
            state = TrackedTaskState.accepted, failure = null, message = null,
        )
        _state.update { it.copy(trackedTask = current) }
        pollJob = viewModelScope.launch { followTask(current, found, generation) }
    }

    private fun startPolling(block: suspend () -> Unit) {
        pollJob?.cancel()
        pollJob = viewModelScope.launch { block() }
    }

    private fun startTaskFollow(task: TrackedTask, found: Context) {
        pollJob?.cancel()
        val generation = ++pollGeneration
        pollJob = viewModelScope.launch { followTask(task, found, generation) }
    }

    private suspend fun followTask(task: TrackedTask, found: Context, generation: Int) {
        var current = task
        repeat(MAX_POLLS) { attempt ->
            if (!visible || generation != pollGeneration) return
            if (attempt > 0) delay(POLL_INTERVAL_MILLIS)
            if (!visible || generation != pollGeneration) return
            current = try {
                val state = changes.trackTask(
                    found.address, found.token, found.certificate,
                    task.node, task.taskId, task.taskType, task.guestId,
                )
                current.copy(
                    state = state,
                    failure = null,
                    message = taskMessage(task, state),
                )
            } catch (failure: ConnectionFailure) {
                val ended = current.copy(
                    state = TrackedTaskState.uncertain,
                    failure = mapTaskFailure(failure),
                    message = "Task status could not be confirmed: ${failure.message}",
                )
                _state.update { it.copy(trackedTask = ended) }
                recordTracked(ended)
                return
            }
            _state.update { it.copy(trackedTask = current) }
            if (current.state.terminal) {
                if (current.state == TrackedTaskState.succeeded && task.kind == TrackedTaskKind.clone) {
                    val plan = _state.value.cloneConfiguration
                    if (plan != null) {
                        val attempted = _state.value.cloneConfigAttempted
                        _state.update { it.copy(cloneConfigAttempted = true) }
                        var problem: ConnectionFailure? = null
                        val configured = try {
                            if (attempted) {
                                changes.verifyCloneConfiguration(
                                    found.address, found.token, found.certificate, plan,
                                )
                            } else {
                                changes.applyCloneConfiguration(
                                    found.address, found.token, found.certificate, plan,
                                )
                            }
                        } catch (failure: ConnectionFailure) {
                            problem = failure
                            false
                        }
                        if (!configured) {
                            val ended = current.copy(
                                state = TrackedTaskState.uncertain,
                                failure = problem?.let(::mapTaskFailure)
                                    ?: TaskPollFailure.unreadable,
                                message = problem?.let {
                                    "The clone task finished, but its cloud-init settings could not " +
                                        "be applied: ${it.message} Check Proxmox before relying on it; " +
                                        "Proxmie will not resend the configuration."
                                } ?: "The clone task finished, but its cloud-init settings did not " +
                                    "read back. Check Proxmox before relying on it; Proxmie will not " +
                                    "resend the configuration.",
                            )
                            _state.update { it.copy(trackedTask = ended) }
                            recordTracked(ended)
                            return
                        }
                        current = current.copy(
                            message = "Clone completed; the cloud-init preset was applied and verified.",
                        )
                        _state.update {
                            it.copy(cloneConfiguration = null, cloneConfigAttempted = false)
                        }
                    }
                }
                _state.update { it.copy(trackedTask = current) }
                recordTracked(current)
                return
            }
        }
        val ended = current.copy(
            state = TrackedTaskState.uncertain,
            message = "This task is still running after $MAX_POLLS checks. " +
                "Press Check status to read it again; it will not be resent.",
        )
        _state.update { it.copy(trackedTask = ended) }
        recordTracked(ended)
    }

    private fun mapTaskFailure(failure: ConnectionFailure): TaskPollFailure =
        when (failure.problem) {
            com.prady.proxmie.domain.connections.ConnectionProblem.permission,
            com.prady.proxmie.domain.connections.ConnectionProblem.authentication,
            -> TaskPollFailure.notAuthorized

            com.prady.proxmie.domain.connections.ConnectionProblem.unreachable ->
                TaskPollFailure.offline

            com.prady.proxmie.domain.connections.ConnectionProblem.cancelled ->
                TaskPollFailure.reconnect

            else -> TaskPollFailure.unreadable
        }

    private suspend fun recordTracked(task: TrackedTask) {
        val phase = when (task.state) {
            TrackedTaskState.succeeded -> OperationPhase.succeeded
            TrackedTaskState.failed -> OperationPhase.failed
            TrackedTaskState.unreported,
            TrackedTaskState.uncertain,
            -> OperationPhase.uncertain

            TrackedTaskState.accepted,
            TrackedTaskState.running,
            -> OperationPhase.accepted
        }
        history.record(
            HistoryEntry.custom(
                id = task.taskId, at = now(), serverName = task.serverName,
                guestName = task.guestName, summary = task.kind.label,
                section = if (task.kind == TrackedTaskKind.clone) {
                    HistorySection.copies
                } else {
                    HistorySection.creation
                },
                phase = phase, message = task.message,
            ),
        )
        history.persist()
    }

    private fun taskMessage(task: TrackedTask, state: TrackedTaskState): String? =
        when (state) {
            TrackedTaskState.succeeded -> if (task.kind == TrackedTaskKind.clone) {
                "The clone task completed. Confirm the new guest reads back before relying on it."
            } else {
                "The server task completed. Confirm the new guest reads back before relying on it."
            }

            TrackedTaskState.failed ->
                "The server reported this task failed. Check Proxmox; a partial guest may exist."

            TrackedTaskState.unreported ->
                "The server stopped this task without reporting an outcome. " +
                    "Check Proxmox; Proxmie will not resend it."

            TrackedTaskState.accepted,
            TrackedTaskState.running,
            TrackedTaskState.uncertain,
            -> null
        }

    companion object {
        private const val runStorageFailure =
            "Script attempts could not be verified in secure storage. " +
                "Existing data was preserved."
        private const val MAX_POLLS = 30
        private const val POLL_INTERVAL_MILLIS = 3_000L
        private const val INSTALL_OUTPUT_LIMIT = 65_536

        private fun appendInstallOutput(current: String, text: String): String {
            val next = current + text
            return if (next.length <= INSTALL_OUTPUT_LIMIT) next else next.takeLast(INSTALL_OUTPUT_LIMIT)
        }
    }
}
