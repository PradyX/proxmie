package com.prady.proxmie.presentation.screens.scripts

import androidx.compose.foundation.layout.Arrangement
import com.prady.proxmie.domain.changes.CreateGuestDraft
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.scripts.CatalogIconRepository
import com.prady.proxmie.data.scripts.UpstreamRun
import com.prady.proxmie.data.scripts.UpstreamRunEvidence
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.changes.CloudInitPreset
import com.prady.proxmie.domain.changes.defaultCloneName
import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.changes.GuestSnapshots
import com.prady.proxmie.domain.changes.ProvisionPickerChoices
import com.prady.proxmie.domain.changes.TrackedTask
import com.prady.proxmie.domain.changes.deduceProvisionChoices
import com.prady.proxmie.domain.changes.provisionStorageMounts
import com.prady.proxmie.domain.changes.TrackedTaskState
import com.prady.proxmie.domain.changes.validCloneName
import com.prady.proxmie.domain.changes.validSnapshotName
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.scripts.InstallPlan
import com.prady.proxmie.domain.scripts.UpstreamTerminalPhase
import com.prady.proxmie.domain.scripts.active
import com.prady.proxmie.domain.scripts.label
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.storage.StorageStatus
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.components.PushedPage
import com.prady.proxmie.presentation.components.ScriptIconBadge
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/**
 * Scripts for one guest: snapshots, backup, clone, provisioning and the
 * Community Scripts catalog. Every write is confirmed before it is sent and
 * followed by its receipt; an install is staged as a validated command plus a
 * node-shell ticket, and the command is shown rather than run blindly.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScriptsScreen(
    guestKey: String,
    onBack: () -> Unit,
    inventoryViewModel: InventoryViewModel = koinViewModel(),
    viewModel: ScriptsViewModel = koinViewModel(),
    icons: CatalogIconRepository = koinInject(),
    live: LiveConnectionController = koinInject(),
) {
    val inventory by inventoryViewModel.uiState.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val connection by live.state.collectAsStateWithLifecycle()
    val guest = inventory.snapshot?.guests?.firstOrNull { it.key == guestKey }
    val nodes = inventory.snapshot?.nodes
        ?.filter { it.status == NodeStatus.online }
        ?.map { it.name }
        .orEmpty()

    LaunchedEffect(guest?.key, connection.saved?.name) {
        if (guest != null) {
            viewModel.attach(
                GuestTarget.fromGuest(guest),
                guest.name,
                connection.saved?.name ?: "Server",
            )
        }
    }
    DisposableEffect(viewModel) {
        viewModel.setVisible(true)
        onDispose { viewModel.setVisible(false) }
    }
    DisposableEffect(inventoryViewModel) {
        inventoryViewModel.startMonitoring()
        onDispose { inventoryViewModel.stopMonitoring() }
    }

    PushedPage(
        title = guest?.name?.let { "$it scripts" } ?: "Scripts",
        onBack = onBack,
    ) { padding ->
        if (guest == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(
                    if (inventory.snapshot == null || inventory.loading) "Reading this guest…"
                    else "This guest is no longer in the cluster. Go back and refresh.",
                )
            }
            return@PushedPage
        }
        ScriptsContent(
            guest = guest,
            state = state,
            nodes = nodes,
            storages = inventory.snapshot?.storages.orEmpty(),
            onReloadSnapshots = viewModel::loadSnapshots,
            onRefreshCatalog = viewModel::refreshCatalog,
            onSearch = viewModel::search,
            onSelectScript = viewModel::selectScript,
            onDismissPlan = viewModel::dismissPlan,
            onInstall = { viewModel.startInstall(guest.node) },
            onCancelInstall = viewModel::cancelInstall,
            onRequestChange = viewModel::requestChange,
            onConfirmChange = viewModel::confirmChange,
            onRequestDelete = viewModel::requestDeleteSnapshot,
            onConfirmDelete = viewModel::confirmDeleteSnapshot,
            onRequestClone = viewModel::requestClone,
            onClearCloneFailure = viewModel::clearCloneFailure,
            onConfirmClone = viewModel::confirmClone,
            onCancelClone = viewModel::cancelPendingClone,
            onRequestProvision = viewModel::requestProvision,
            onCheckTask = viewModel::checkTrackedTask,
            presets = state.presets,
            onSavePreset = viewModel::savePreset,
            onDeletePreset = viewModel::deletePreset,
            onDismissPending = viewModel::dismissPending,
            onDismissReceipt = viewModel::dismissReceipt,
            onReconnectRun = viewModel::reattachRun,
            onCheckSavedResult = viewModel::checkSavedResult,
            onAcknowledgeRun = viewModel::acknowledgeRun,
            onDiscoverNode = viewModel::discoverNode,
            onDismissProvisionDiscovery = viewModel::dismissProvisionDiscovery,
            icons = icons,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
fun ScriptsContent(
    guest: LiveGuest,
    state: ScriptsUiState,
    nodes: List<String> = emptyList(),
    storages: List<StorageMount> = emptyList(),
    onReloadSnapshots: () -> Unit,
    onRefreshCatalog: () -> Unit,
    onSearch: (String) -> Unit,
    onSelectScript: (String) -> Unit,
    onDismissPlan: () -> Unit,
    onInstall: () -> Unit,
    onCancelInstall: () -> Unit,
    onRequestChange: (GuestChangeKind, Map<String, Any?>) -> Unit,
    onConfirmChange: () -> Unit,
    onRequestDelete: (String) -> Unit,
    onConfirmDelete: () -> Unit,
    onRequestClone: (Map<String, Any?>, String?) -> Unit,
    onClearCloneFailure: () -> Unit = {},
    onConfirmClone: () -> Unit,
    onCancelClone: () -> Unit,
    onRequestProvision: (String, GuestKind, Map<String, Any?>, String?) -> Unit,
    onCheckTask: () -> Unit,
    presets: List<CloudInitPreset>,
    onSavePreset: (String, String, String, String, String, String, String) -> Unit,
    onDeletePreset: (String) -> Unit,
    onDismissPending: () -> Unit,
    onDismissReceipt: () -> Unit,
    onReconnectRun: () -> Unit = {},
    onCheckSavedResult: () -> Unit = {},
    onAcknowledgeRun: () -> Unit = {},
    onDiscoverNode: (String, List<StorageMount>) -> Unit = { _, _ -> },
    onDismissProvisionDiscovery: () -> Unit = {},
    icons: CatalogIconRepository? = null,
    modifier: Modifier = Modifier,
) {
    var snapshotDialog by remember { mutableStateOf(false) }
    var cloneDialog by remember { mutableStateOf(false) }
    var provisionDialog by remember { mutableStateOf(false) }
    var presetDialog by remember { mutableStateOf(false) }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SnapshotCard(
            snapshots = state.snapshots,
            loading = state.snapshotsLoading,
            onReload = onReloadSnapshots,
            onTake = { snapshotDialog = true },
            onRollback = { name ->
                onRequestChange(
                    GuestChangeKind.rollback,
                    mapOf("snapname" to name),
                )
            },
            onDelete = onRequestDelete,
        )

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Backup", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Backs up now, keeping the previous backup. The storage name " +
                        "below must already exist on ${guest.node}.",
                    style = MaterialTheme.typography.bodySmall,
                )
                BackupRow(onBackup = onRequestChange)
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Clone", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Copies this guest to a new id. Nothing is sent until you confirm.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(
                    onClick = {
                        onClearCloneFailure()
                        cloneDialog = true
                    },
                ) { Text("Clone guest") }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Cloud-init presets", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Reusable cloud-init identities for new guests on this server. " +
                        "Only public keys are stored — never passwords or private keys.",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (presets.isEmpty()) {
                    Text("No presets saved for this server.", style = MaterialTheme.typography.bodySmall)
                } else {
                    presets.forEach { preset ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(preset.name, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${preset.user} · ${preset.ipv4}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            TextButton(onClick = { onDeletePreset(preset.id) }) { Text("Delete") }
                        }
                    }
                }
                OutlinedButton(onClick = { presetDialog = true }) { Text("New preset") }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Provision", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Creates a new VM or LXC on an online node. The node, id, name, " +
                        "media, storage, bridge and boot disk are required.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = { provisionDialog = true }) { Text("New guest") }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Community Scripts", style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = onRefreshCatalog) { Text("Refresh") }
                }
                OutlinedTextField(
                    value = state.query,
                    onValueChange = onSearch,
                    label = { Text("Search the catalog") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (state.catalogLoading) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else if (state.catalog == null) {
                    Text(
                        "No catalog yet. Refresh to fetch the public list.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else if (state.filteredScripts.isEmpty()) {
                    Text("No scripts match.", style = MaterialTheme.typography.bodySmall)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        state.filteredScripts.take(50).forEach { script ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ScriptIconBadge(script = script, icons = icons, size = 40.dp)
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(script.name, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        script.description.take(120),
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2,
                                    )
                                }
                                TextButton(onClick = { onSelectScript(script.slug) }) { Text("Review") }
                            }
                        }
                    }
                }
                state.catalogCacheWarning?.let { warning ->
                    Text(
                        "Local cache: $warning",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                state.catalogRetryAt?.let { retry ->
                    Text(
                        "Refresh available after ${retry.toString().substringAfter('T').take(8)} UTC.",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }

        (state.failure ?: state.runFailure)?.let { message ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("This did not complete", style = MaterialTheme.typography.titleSmall)
                    Text(message, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        state.pendingRun?.let { run ->
            DurableRunCard(
                run = run,
                phase = if (state.installRunId == run.id) state.installPhase else null,
                output = if (state.installRunId == run.id) state.installOutput else "",
                message = state.savedResultMessage
                    ?: if (state.installRunId == run.id) state.installMessage else null,
                busy = state.reconnecting || state.checkingResult || state.installRunning,
                onReconnect = onReconnectRun,
                onCheckResult = onCheckSavedResult,
                onAcknowledge = onAcknowledgeRun,
            )
        }

        state.receipt?.let { receipt ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "${receipt.kind.name} · ${receipt.phase.name}",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    receipt.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (receipt.phase !in setOf(OperationPhase.running, OperationPhase.accepted)) {
                        TextButton(onClick = onDismissReceipt) { Text("Dismiss") }
                    }
                }
            }
        }
        state.trackedTask?.let { task ->
            TrackedTaskCard(
                task = task,
                onCheck = onCheckTask,
                onDismiss = onDismissReceipt,
            )
        }
    }

    if (snapshotDialog) {
        SnapshotDialog(
            onDismiss = { snapshotDialog = false },
            onConfirm = { name, description ->
                snapshotDialog = false
                onRequestChange(
                    GuestChangeKind.snapshot,
                    buildMap {
                        put("snapname", name)
                        if (description.isNotBlank()) put("description", description)
                    },
                )
            },
        )
    }
    if (state.pendingClone != null && cloneDialog) {
        LaunchedEffect(state.pendingClone) { cloneDialog = false }
    }
    if (cloneDialog) {
        CloneDialog(
            guest = guest,
            nodes = nodes,
            storages = storages,
            snapshots = state.snapshots,
            suggestedId = state.suggestedCloneId,
            presets = presets,
            presetSupported = state.clonePresetSupported,
            preparing = state.cloneInspecting,
            failure = state.cloneFailure,
            onDismiss = { cloneDialog = false },
            onConfirm = { body, presetId -> onRequestClone(body, presetId) },
        )
    }
    if (presetDialog) {
        PresetDialog(
            onDismiss = { presetDialog = false },
            onConfirm = { name, user, sshKeys, ipv4, gateway, nameserver, searchDomain ->
                presetDialog = false
                onSavePreset(name, user, sshKeys, ipv4, gateway, nameserver, searchDomain)
            },
        )
    }
    if (provisionDialog) {
        ProvisionDialog(
            initialNode = guest.node,
            nodes = nodes,
            initialKind = guest.kind,
            storages = storages,
            discoveryState = state.provisionDiscovery,
            presets = presets,
            onDiscover = onDiscoverNode,
            onDismiss = {
                provisionDialog = false
                onDismissProvisionDiscovery()
            },
            onConfirm = { selectedNode, kind, body, presetId ->
                provisionDialog = false
                onRequestProvision(selectedNode, kind, body, presetId)
            },
        )
    }
    state.pendingChange?.let { pending ->
        AlertDialog(
            onDismissRequest = onDismissPending,
            title = { Text("Apply ${pending.kind.name}?") },
            text = {
                Text(
                    "This writes to ${pending.guestName} on ${pending.target.node}. " +
                        "The change was checked against the configuration just read.",
                )
            },
            confirmButton = { Button(onClick = onConfirmChange) { Text("Apply now") } },
            dismissButton = { TextButton(onClick = onDismissPending) { Text("Cancel") } },
        )
    }
    state.pendingClone?.let { pending ->
        AlertDialog(
            onDismissRequest = onCancelClone,
            title = { Text("Clone this guest?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val full = when (val value = pending.body["full"]) {
                        0, "0", false -> false
                        else -> true
                    }
                    Text("The clone request was validated. Confirm to send it once.")
                    Text("Source: ${pending.source.kind.name} ${pending.source.id} · ${pending.source.node}")
                    pending.destination?.let { destination ->
                        Text(
                            "New guest: ${pending.destinationName ?: "—"} · " +
                                "${destination.id} · ${destination.node}",
                        )
                    }
                    Text(if (full) "Full copy" else "Linked clone")
                    pending.body["storage"]?.let { Text("Storage: $it") }
                    Text("Snapshot: ${pending.body["snapname"] ?: "Current state"}")
                    pending.body["format"]?.let {
                        Text("Format: $it. Proxmox may convert the copied disks.")
                    }
                    if (pending.cloudInit.isNotEmpty()) {
                        Text("Cloud-init preset: ${pending.presetName ?: "Selected"}")
                        Text(
                            "User: ${pending.cloudInit["ciuser"]} · " +
                                "Network: ${pending.cloudInit["ipconfig0"]}",
                        )
                        Text(
                            "Inherited cloud-init password and DNS values that the preset does " +
                                "not set will be removed.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = { Button(onClick = onConfirmClone) { Text("Clone now") } },
            dismissButton = { TextButton(onClick = onCancelClone) { Text("Cancel") } },
        )
    }
    state.pendingDelete?.let { name ->
        AlertDialog(
            onDismissRequest = onDismissPending,
            title = { Text("Delete snapshot $name?") },
            text = {
                Text(
                    "This permanently deletes the snapshot. The guest keeps running; " +
                        "only the snapshot is removed.",
                )
            },
            confirmButton = { Button(onClick = onConfirmDelete) { Text("Delete now") } },
            dismissButton = { TextButton(onClick = onDismissPending) { Text("Cancel") } },
        )
    }
    state.deletePhase?.let { phase ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Delete snapshot · ${phase.name}", style = MaterialTheme.typography.titleSmall)
                if (phase == OperationPhase.running || phase == OperationPhase.accepted) {
                    Text(
                        "The server is deleting it.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    TextButton(onClick = onDismissReceipt) { Text("Dismiss") }
                }
            }
        }
    }
    state.plan?.let { plan ->
        InstallDialog(
            plan = plan,
            phase = state.installPhase,
            output = state.installOutput,
            message = state.installMessage,
            exitCode = state.installExitCode,
            onInstall = onInstall,
            onCancelInstall = onCancelInstall,
            onDismiss = onDismissPlan,
            canAcknowledge = state.pendingRun != null,
            onAcknowledgeRun = onAcknowledgeRun,
            canInstall = state.pendingRun == null && state.runReady,
            icons = icons,
        )
    }
}

@Composable
private fun DurableRunCard(
    run: UpstreamRun,
    phase: UpstreamTerminalPhase?,
    output: String,
    message: String?,
    busy: Boolean,
    onReconnect: () -> Unit,
    onCheckResult: () -> Unit,
    onAcknowledge: () -> Unit,
) {
    val title = when {
        run.evidence == UpstreamRunEvidence.exited ->
            if (run.exitCode == 0) "Script finished — check the result" else "Installer reported an error"
        phase == UpstreamTerminalPhase.running -> "Installer is running"
        phase == UpstreamTerminalPhase.submitted ||
            phase == UpstreamTerminalPhase.unconfirmed -> "Starting installer"
        phase == UpstreamTerminalPhase.checking && busy -> "Reconnecting installer"
        phase == UpstreamTerminalPhase.exited ->
            if (run.exitCode == 0) "Script finished — check the result" else "Installer reported an error"
        phase == UpstreamTerminalPhase.interrupted -> "Installer connection lost"
        run.evidence == UpstreamRunEvidence.started -> "Installer connection lost"
        else -> "Previous install outcome unknown"
    }
    val description = when {
        run.evidence == UpstreamRunEvidence.exited ->
            "${run.slug} · node ${run.node}. The script exited with code ${run.exitCode}. " +
                "Reconnect to see its final output, then inspect the target before " +
                "marking the attempt reviewed."
        run.evidence == UpstreamRunEvidence.started ->
            "${run.slug} · node ${run.node}. The original shell confirmed the script " +
                "started, but its final result was not observed. Reconnect to its saved " +
                "session or check the saved result. Nothing will be resent."
        else ->
            "${run.slug} · node ${run.node}. Proxmie cannot confirm whether this attempt " +
                "finished. Check the saved result and the target before running it again."
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(message ?: description, style = MaterialTheme.typography.bodySmall)
            run.exitCode?.let { code ->
                Text("Saved exit code $code. Nothing was retried.", style = MaterialTheme.typography.bodySmall)
            }
            if (output.isNotEmpty()) {
                SelectionContainer {
                    Text(
                        output.takeLast(8_000),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
            if (run.sessionName != null && !busy &&
                (phase == null ||
                    phase == UpstreamTerminalPhase.interrupted ||
                    phase == UpstreamTerminalPhase.exited)
            ) {
                OutlinedButton(onClick = onReconnect) { Text("Reconnect installer") }
            }
            if (run.resultVersion == 1 && run.evidence != UpstreamRunEvidence.exited && !busy) {
                TextButton(onClick = onCheckResult) { Text("Check saved result") }
            }
            if (!busy) {
                TextButton(onClick = onAcknowledge) { Text("I checked the result") }
            }
        }
    }
}

@Composable
private fun TrackedTaskCard(
    task: TrackedTask,
    onCheck: () -> Unit,
    onDismiss: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "${task.kind.label} · ${task.state.label}",
                style = MaterialTheme.typography.titleSmall,
            )
            if (task.state.active) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    "The server is working on this task. This screen checks again only while it is open.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            task.failure?.let {
                Text(
                    it.label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            task.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (task.canCheck) {
                TextButton(onClick = onCheck) { Text("Check status") }
            }
            if (task.state.terminal) {
                TextButton(onClick = onDismiss) { Text("Dismiss") }
            }
        }
    }
}

@Composable
private fun SnapshotCard(
    snapshots: GuestSnapshots?,
    loading: Boolean,
    onReload: () -> Unit,
    onTake: () -> Unit,
    onRollback: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Snapshots", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onReload) { Text("Reload") }
            }
            if (loading) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (snapshots == null) {
                Text("Not read yet.", style = MaterialTheme.typography.bodySmall)
            } else if (snapshots.entries.isEmpty()) {
                Text("No snapshots.", style = MaterialTheme.typography.bodySmall)
            } else {
                snapshots.entries.forEach { snapshot ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(snapshot.name, style = MaterialTheme.typography.titleSmall)
                            if (snapshot.description.isNotBlank()) {
                                Text(
                                    snapshot.description.take(100),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { onRollback(snapshot.name) }) {
                                    Text("Roll back")
                                }
                                TextButton(onClick = { onDelete(snapshot.name) }) {
                                    Text("Delete")
                                }
                            }
                        }
                    }
                }
            }
            if (snapshots?.canCreate != false) {
                OutlinedButton(onClick = onTake) { Text("Take snapshot") }
            } else {
                Text(
                    "This guest cannot take snapshots.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun BackupRow(onBackup: (GuestChangeKind, Map<String, Any?>) -> Unit) {
    var storage by remember { mutableStateOf("") }
    OutlinedTextField(
        value = storage,
        onValueChange = { storage = it },
        label = { Text("Storage (e.g. local)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedButton(
        onClick = {
            onBackup(
                GuestChangeKind.backup,
                mapOf(
                    "storage" to storage.trim(),
                    "mode" to "snapshot",
                    "compress" to "zstd",
                    "remove" to 0,
                ),
            )
        },
        enabled = storage.isNotBlank(),
    ) { Text("Back up now") }
}

@Composable
private fun SnapshotDialog(onDismiss: () -> Unit, onConfirm: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    val valid = validSnapshotName(name.trim())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Take snapshot") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("Name") }, singleLine = true,
                )
                OutlinedTextField(
                    value = description, onValueChange = { description = it },
                    label = { Text("Description (optional)") },
                )
                if (name.isNotBlank() && !valid) {
                    Text(
                        "Names start with a letter, up to 40 characters; " +
                            "“current” and “vzdump” are reserved.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(name.trim(), description.trim()) }, enabled = valid) {
                Text("Review")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
internal fun CloneDialog(
    guest: LiveGuest,
    nodes: List<String>,
    storages: List<StorageMount>,
    snapshots: GuestSnapshots?,
    suggestedId: Long?,
    presets: List<CloudInitPreset>,
    presetSupported: Boolean,
    preparing: Boolean,
    failure: String?,
    onDismiss: () -> Unit,
    onConfirm: (Map<String, Any?>, String?) -> Unit,
) {
    val nodeChoices = if (nodes.isEmpty()) listOf(guest.node) else nodes.distinct()
    var targetNode by remember {
        mutableStateOf(if (guest.node in nodeChoices) guest.node else nodeChoices.first())
    }
    var full by remember { mutableStateOf(true) }
    var storage by remember { mutableStateOf<String?>(null) }
    var snapshot by remember { mutableStateOf<String?>(null) }
    var format by remember { mutableStateOf<String?>(null) }
    var newId by remember(suggestedId) {
        mutableStateOf(suggestedId?.toString().orEmpty())
    }
    var name by remember { mutableStateOf(defaultCloneName(guest.name)) }
    var presetId by remember { mutableStateOf<String?>(null) }
    val requiredContent = if (guest.kind == GuestKind.vm) "images" else "rootdir"
    val storageChoices = storages
        .filter {
            it.target.node == targetNode &&
                it.status == StorageStatus.available &&
                it.content.contains(requiredContent)
        }
        .sortedBy { it.target.storage }
    val snapshotChoices = snapshots?.entries?.filter { it.ready }.orEmpty()
    val idValue = newId.trim().toLongOrNull()
    val nameValue = name.trim()
    val canReview = idValue != null &&
        idValue in 100..999_999_999L &&
        idValue != guest.id &&
        validCloneName(nameValue) &&
        targetNode in nodeChoices &&
        (!full || (storage != null && storageChoices.any { it.target.storage == storage })) &&
        (snapshot == null || snapshotChoices.any { it.name == snapshot }) &&
        (format == null ||
            (full && guest.kind == GuestKind.vm && format in setOf("raw", "qcow2", "vmdk")))
    AlertDialog(
        onDismissRequest = { if (!preparing) onDismiss() },
        title = { Text("Clone guest") },
        text = {
            Column(
                Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = newId, onValueChange = { newId = it },
                    label = { Text("New id") }, singleLine = true,
                    enabled = !preparing,
                )
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("Name") }, singleLine = true,
                    enabled = !preparing,
                )
                CloneChoice(
                    label = "Target node",
                    value = targetNode,
                    options = nodeChoices.map { it to it },
                    enabled = !preparing,
                    onSelect = { selected ->
                        targetNode = selected
                        storage = null
                    },
                )
                CloneChoice(
                    label = "Mode",
                    value = if (full) "Full copy" else "Linked clone",
                    options = buildList {
                        add("full" to "Full copy")
                        if (guest.template) add("linked" to "Linked clone")
                    },
                    enabled = !preparing,
                    onSelect = { selected ->
                        full = selected == "full"
                        if (!full) {
                            storage = null
                            format = null
                        }
                    },
                )
                if (full) {
                    if (storageChoices.isEmpty()) {
                        Text(
                            "No available $requiredContent storage on $targetNode.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        CloneChoice(
                            label = "Storage",
                            value = storage ?: "Select storage",
                            options = storageChoices.map { mount ->
                                mount.target.storage to
                                    "${mount.target.storage} · ${gibLabel(mount.free)}"
                            },
                            enabled = !preparing,
                            onSelect = { storage = it },
                        )
                    }
                } else {
                    Text(
                        "A linked clone shares its disks with the template. Storage and " +
                            "format do not apply.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                CloneChoice(
                    label = "Snapshot",
                    value = snapshot ?: "Current state",
                    options = buildList {
                        add("" to "Current state")
                        snapshotChoices.forEach { add(it.name to it.name) }
                    },
                    enabled = !preparing,
                    onSelect = { selected ->
                        snapshot = selected.ifEmpty { null }
                        presetId = null
                    },
                )
                if (full && guest.kind == GuestKind.vm) {
                    CloneChoice(
                        label = "Disk format",
                        value = format ?: "Automatic",
                        options = buildList {
                            add("" to "Automatic")
                            listOf("raw", "qcow2", "vmdk").forEach { add(it to it) }
                        },
                        enabled = !preparing,
                        onSelect = { selected -> format = selected.ifEmpty { null } },
                    )
                    if (format != null) {
                        Text(
                            "Proxmox may convert the copied disks to this format.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                if (presetSupported) {
                    Text("Cloud-init preset", style = MaterialTheme.typography.labelLarge)
                    if (presets.isEmpty()) {
                        Text(
                            "No presets saved for this server.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        if (presetId == null) Button(onClick = {}, enabled = !preparing) { Text("None") }
                        else OutlinedButton(onClick = { presetId = null }, enabled = !preparing) { Text("None") }
                        presets.forEach { preset ->
                            val label = "${preset.name} (${preset.user})"
                            if (presetId == preset.id) {
                                Button(onClick = {}, enabled = !preparing) { Text(label) }
                            } else {
                                OutlinedButton(
                                    onClick = { presetId = preset.id },
                                    enabled = !preparing,
                                ) { Text(label) }
                            }
                        }
                    }
                }
                failure?.let { message ->
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val id = idValue ?: return@Button
                    onConfirm(
                        buildMap {
                            put("newid", id)
                            put(if (guest.kind == GuestKind.vm) "name" else "hostname", nameValue)
                            put("full", if (full) 1 else 0)
                            if (targetNode != guest.node) put("target", targetNode)
                            if (full) put("storage", storage)
                            if (snapshot != null) put("snapname", snapshot)
                            if (full && guest.kind == GuestKind.vm && format != null) {
                                put("format", format)
                            }
                        },
                        presetId,
                    )
                },
                enabled = canReview && !preparing,
            ) { Text(if (preparing) "Reviewing…" else "Review") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !preparing) { Text("Cancel") }
        },
    )
}

@Composable
private fun CloneChoice(
    label: String,
    value: String,
    options: List<Pair<String, String>>,
    enabled: Boolean = true,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Box(Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { expanded = true },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    value,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text("▾")
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                options.forEach { (key, text) ->
                    DropdownMenuItem(
                        text = { Text(text) },
                        onClick = {
                            expanded = false
                            onSelect(key)
                        },
                    )
                }
            }
        }
    }
}

private fun gibLabel(bytes: Long?): String {
    val tenths = ((bytes ?: 0L) * 10) / 1_073_741_824L
    return "${tenths / 10}.${tenths % 10} GiB"
}

@Composable
private fun PresetDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, String, String, String, String, String, String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var sshKeys by remember { mutableStateOf("") }
    var ipv4 by remember { mutableStateOf("dhcp") }
    var gateway by remember { mutableStateOf("") }
    var nameserver by remember { mutableStateOf("") }
    var searchDomain by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New cloud-init preset") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("Name") }, singleLine = true,
                )
                OutlinedTextField(
                    value = user, onValueChange = { user = it },
                    label = { Text("User") }, singleLine = true,
                )
                OutlinedTextField(
                    value = sshKeys, onValueChange = { sshKeys = it },
                    label = { Text("Public SSH keys") }, minLines = 2,
                )
                OutlinedTextField(
                    value = ipv4, onValueChange = { ipv4 = it },
                    label = { Text("IPv4 (dhcp or address/prefix)") }, singleLine = true,
                )
                OutlinedTextField(
                    value = gateway, onValueChange = { gateway = it },
                    label = { Text("Gateway (optional)") }, singleLine = true,
                )
                OutlinedTextField(
                    value = nameserver, onValueChange = { nameserver = it },
                    label = { Text("DNS servers (optional)") }, singleLine = true,
                )
                OutlinedTextField(
                    value = searchDomain, onValueChange = { searchDomain = it },
                    label = { Text("Search domain (optional)") }, singleLine = true,
                )
                Text(
                    "Keys stay public-only: a pasted private key is refused, never stored.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(name, user, sshKeys, ipv4.trim(), gateway.trim(), nameserver.trim(), searchDomain.trim())
                },
                enabled = name.isNotBlank() && user.isNotBlank() && sshKeys.isNotBlank(),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
internal fun ProvisionDialog(
    initialNode: String,
    nodes: List<String>,
    initialKind: GuestKind,
    storages: List<StorageMount>,
    discoveryState: ProvisionDiscoveryUiState,
    presets: List<CloudInitPreset>,
    onDiscover: (String, List<StorageMount>) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (String, GuestKind, Map<String, Any?>, String?) -> Unit,
    inlineForm: Boolean = false,
) {
    var selectedKind by remember(initialKind) { mutableStateOf(initialKind) }
    var selectedNode by remember(initialNode) { mutableStateOf(initialNode) }
    var choices by remember { mutableStateOf(ProvisionPickerChoices()) }
    var name by remember { mutableStateOf("new-guest") }
    var disk by remember { mutableStateOf("8") }
    var cores by remember { mutableStateOf("1") }
    var memory by remember { mutableStateOf("1024") }
    var swap by remember { mutableStateOf("512") }
    var dhcp by remember { mutableStateOf(true) }
    var cidr by remember { mutableStateOf("") }
    var gateway by remember { mutableStateOf("") }
    var nameserver by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var sshKeys by remember { mutableStateOf("") }
    var presetId by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    val found = discoveryState.result?.takeIf { discoveryState.node == selectedNode }
    val mediaOptions = when (selectedKind) {
        GuestKind.container -> found?.discovery?.templates.orEmpty().map { it.volid }
        GuestKind.vm -> found?.discovery?.isos.orEmpty().map { it.volid }
    }
    val rootStorageOptions = provisionStorageMounts(
        selectedKind,
        storages.filter { it.target.node == selectedNode },
    ).map { it.target.storage }
    val bridgeOptions = found?.discovery?.bridges.orEmpty()

    LaunchedEffect(selectedNode, storages) { onDiscover(selectedNode, storages) }
    LaunchedEffect(found, mediaOptions, rootStorageOptions, bridgeOptions) {
        choices = deduceProvisionChoices(
            current = choices,
            suggestedId = found?.nextId?.suggested,
            mediaOptions = mediaOptions,
            storageOptions = rootStorageOptions,
            bridgeOptions = bridgeOptions,
        )
    }

    fun draft(): CreateGuestDraft? {
        val id = choices.vmid.trim().toLongOrNull()
        if (id == null) {
            error = "Enter a numeric VM/LXC ID between 100 and 999999999."
            return null
        }
        val media = choices.media?.trim().orEmpty()
        if (media.isEmpty()) {
            error = if (selectedKind == GuestKind.container) {
                "Choose a Linux template visible on this node."
            } else {
                "Choose an installer ISO visible on this node."
            }
            return null
        }
        val storage = choices.storage?.trim().orEmpty()
        if (storage.isEmpty()) {
            error = "Choose a storage mount for the new guest's disk."
            return null
        }
        val bridge = choices.bridge?.trim().orEmpty()
        if (bridge.isEmpty()) {
            error = "Choose an active bridge or vnet visible on this node."
            return null
        }
        val reviewed = CreateGuestDraft(
            kind = selectedKind,
            vmid = id,
            name = name,
            media = media,
            storage = storage,
            diskGiB = disk.trim().toIntOrNull() ?: 0,
            cores = cores.trim().toIntOrNull() ?: 0,
            memoryMiB = memory.trim().toIntOrNull() ?: 0,
            swapMiB = swap.trim().toIntOrNull() ?: 0,
            bridge = bridge,
            dhcp = dhcp,
            cidr = cidr.trim(),
            gateway = gateway.trim(),
            nameserver = nameserver.trim(),
            password = password,
            sshKeys = sshKeys,
        )
        return try {
            reviewed.payload()
            error = null
            reviewed
        } catch (failure: com.prady.proxmie.domain.connections.ConnectionFailure) {
            error = failure.message
            null
        }
    }

    val fields: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (selectedKind == GuestKind.container) {
                        Button(onClick = {}) { Text("LXC container") }
                    } else {
                        OutlinedButton(onClick = {
                            selectedKind = GuestKind.container
                            choices = choices.copy(media = null, storage = null)
                        }) { Text("LXC container") }
                    }
                    if (selectedKind == GuestKind.vm) {
                        Button(onClick = {}) { Text("Virtual machine") }
                    } else {
                        OutlinedButton(onClick = {
                            selectedKind = GuestKind.vm
                            choices = choices.copy(media = null, storage = null)
                            memory = "2048"
                        }) { Text("Virtual machine") }
                    }
                }
                ProvisionPicker(
                    label = "Node",
                    value = selectedNode,
                    options = nodes.distinct(),
                    emptyHint = "No online node is visible. An offline node cannot accept a new guest.",
                    onSelect = { value ->
                        if (value != selectedNode) {
                            selectedNode = value
                            choices = choices.copy(media = null, storage = null, bridge = null)
                        }
                    },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    OutlinedTextField(
                        value = choices.vmid,
                        onValueChange = { choices = choices.copy(vmid = it) },
                        label = { Text("ID (100+)") },
                        singleLine = true,
                        supportingText = {
                            val suggested = found?.nextId?.suggested
                            Text(
                                when {
                                    discoveryState.loading -> "Reading a suggested ID…"
                                    suggested != null -> "Suggested $suggested. Not a reservation."
                                    else -> "Enter the ID Proxmox should use."
                                },
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = name, onValueChange = { name = it },
                        label = { Text(if (selectedKind == GuestKind.vm) "Name" else "Hostname") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                ProvisionPicker(
                    label = if (selectedKind == GuestKind.vm) "Installer ISO" else "Template",
                    value = choices.media,
                    options = mediaOptions,
                    emptyHint = when {
                        discoveryState.loading -> "Reading this node’s media…"
                        selectedKind == GuestKind.vm ->
                            "No ISO is visible on this node. Proxmie does not upload media yet."
                        else ->
                            "No Linux template (vztmpl) is visible on this node. Proxmie does not download templates yet."
                    },
                    allowCustom = true,
                    onSelect = { choices = choices.copy(media = it) },
                )
                ProvisionPicker(
                    label = if (selectedKind == GuestKind.vm) "Disk storage" else "Root disk storage",
                    value = choices.storage,
                    options = rootStorageOptions,
                    emptyHint = "No storage with the ${if (selectedKind == GuestKind.vm) "images" else "rootdir"} " +
                        "content type is available on this node.",
                    allowCustom = true,
                    onSelect = { choices = choices.copy(storage = it) },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = disk, onValueChange = { disk = it },
                        label = { Text("Disk GiB") }, singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = cores, onValueChange = { cores = it },
                        label = { Text("Cores") }, singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = memory, onValueChange = { memory = it },
                        label = { Text("Memory MiB") }, singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    if (selectedKind == GuestKind.container) {
                        OutlinedTextField(
                            value = swap, onValueChange = { swap = it },
                            label = { Text("Swap MiB") }, singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                ProvisionPicker(
                    label = "Network bridge",
                    value = choices.bridge,
                    options = bridgeOptions,
                    emptyHint = "No active bridge or vnet is visible on this node. Proxmie never assumes vmbr0.",
                    allowCustom = true,
                    onSelect = { choices = choices.copy(bridge = it) },
                )
                if (selectedKind == GuestKind.container) {
                    OutlinedButton(onClick = { dhcp = !dhcp }) {
                        Text(
                            if (dhcp) "Address · DHCP (tap for static)"
                            else "Address · static (tap for DHCP)",
                        )
                    }
                    if (!dhcp) {
                        OutlinedTextField(
                            value = cidr, onValueChange = { cidr = it },
                            label = { Text("Static address (CIDR)") }, singleLine = true,
                        )
                        OutlinedTextField(
                            value = gateway, onValueChange = { gateway = it },
                            label = { Text("Gateway") }, singleLine = true,
                        )
                    }
                    OutlinedTextField(
                        value = nameserver, onValueChange = { nameserver = it },
                        label = { Text("DNS server (optional)") }, singleLine = true,
                    )
                    OutlinedTextField(
                        value = password, onValueChange = { password = it },
                        label = { Text("Root password for the guest") }, singleLine = true,
                    )
                    OutlinedTextField(
                        value = sshKeys, onValueChange = { sshKeys = it },
                        label = { Text("Public SSH keys (optional)") }, minLines = 2,
                    )
                }
                if (presets.isNotEmpty()) {
                    Text("Cloud-init preset", style = MaterialTheme.typography.labelLarge)
                    if (presetId == null) Button(onClick = {}) { Text("None") }
                    else OutlinedButton(onClick = { presetId = null }) { Text("None") }
                    presets.forEach { preset ->
                        val label = "${preset.name} (${preset.user})"
                        if (presetId == preset.id) Button(onClick = {}) { Text(label) }
                        else OutlinedButton(onClick = { presetId = preset.id }) { Text(label) }
                    }
                }
                when {
                    discoveryState.node == selectedNode && discoveryState.loading -> {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(Modifier.padding(4.dp))
                            Text("Reading this node’s creation options…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    discoveryState.node == selectedNode && discoveryState.failure != null -> {
                        Text(
                            discoveryState.failure,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = { onDiscover(selectedNode, storages) }) {
                            Text("Try discovery again")
                        }
                    }
                    found?.discovery?.partial == true -> {
                        Text(
                            "Some storage reads were denied. Templates or ISOs from those mounts are missing.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                error?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(
                    "Proxmie always creates an unprivileged container that stays stopped and " +
                        "does not start at boot. Privileged containers, host mounts, extra disks " +
                        "and automatic start are not part of this wizard.",
                    style = MaterialTheme.typography.bodySmall,
                )
        }
    }
    if (inlineForm) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Card(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        "What should Proxmie create?",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    fields(Modifier.fillMaxWidth())
                }
            }
            Button(
                onClick = {
                    draft()?.let { onConfirm(selectedNode, selectedKind, it.payload(), presetId) }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Create this guest") }
        }
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("New guest on $selectedNode") },
            text = {
                fields(
                    Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        draft()?.let { onConfirm(selectedNode, selectedKind, it.payload(), presetId) }
                    },
                ) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ProvisionPicker(
    label: String,
    value: String?,
    options: List<String>,
    emptyHint: String,
    allowCustom: Boolean = false,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Box {
            if (allowCustom) {
                OutlinedTextField(
                    value = value.orEmpty(),
                    onValueChange = onSelect,
                    singleLine = true,
                    placeholder = { Text("Nothing detected — enter it here") },
                    trailingIcon = if (options.isEmpty()) null else {
                        {
                            TextButton(onClick = { expanded = true }) { Text("Choose") }
                        }
                    },
                    supportingText = if (options.isEmpty()) {
                        { Text(emptyHint) }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                OutlinedButton(
                    onClick = { expanded = true },
                    enabled = options.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        value ?: if (options.isEmpty()) "Nothing to choose" else "Choose…",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        onClick = {
                            expanded = false
                            onSelect(option)
                        },
                    )
                }
            }
        }
        if (!allowCustom && options.isEmpty()) {
            Text(emptyHint, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun InstallDialog(
    plan: InstallPlan,
    phase: UpstreamTerminalPhase,
    output: String,
    message: String?,
    exitCode: Int?,
    onInstall: () -> Unit,
    onCancelInstall: () -> Unit,
    onDismiss: () -> Unit,
    canAcknowledge: Boolean = false,
    onAcknowledgeRun: () -> Unit = {},
    canInstall: Boolean = true,
    icons: CatalogIconRepository? = null,
) {
    AlertDialog(
        onDismissRequest = { if (!phase.active) onDismiss() },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ScriptIconBadge(script = plan.script, icons = icons, size = 56.dp)
                Spacer(Modifier.width(12.dp))
                Text(plan.script.name)
            }
        },
        text = {
            Column(
                Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(plan.script.description, style = MaterialTheme.typography.bodySmall)
                if (plan.script.iconUrl != null) {
                    Text(
                        "App icon: From selfh.st/icons, linked by Community Scripts. CC BY 4.0; displayed unchanged. App trademarks belong to their owners.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text("Source: ${plan.sourceUrl}", style = MaterialTheme.typography.bodySmall)
                Text("Runs on the node:", style = MaterialTheme.typography.labelLarge)
                SelectionContainer {
                    Text(
                        plan.command,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                if (phase != UpstreamTerminalPhase.idle) {
                    Text(phase.label, style = MaterialTheme.typography.labelLarge)
                    if (phase.active) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                if (output.isNotEmpty()) {
                    SelectionContainer {
                        Text(
                            output.takeLast(8_000),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
                message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (exitCode == 0) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                }
                if (exitCode != null) {
                    Text(
                        if (exitCode == 0) {
                            "Exit code 0 confirms the script exited; review the node before " +
                                "relying on it."
                        } else {
                            "Exit code $exitCode. Nothing was retried."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            when {
                phase.active -> TextButton(onClick = onCancelInstall) { Text("Cancel") }
                message == null -> Button(onClick = onInstall, enabled = canInstall) {
                    Text("Install")
                }
                else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (canAcknowledge) {
                        TextButton(onClick = onAcknowledgeRun) { Text("I checked the result") }
                    }
                    Button(onClick = onDismiss) { Text("Close") }
                }
            }
        },
        dismissButton = {
            if (!phase.active && message == null) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@FormFactorPreviews
@Composable
private fun ScriptsContentPreview() {
    ProxmieTheme {
        ScriptsContent(
            guest = LiveGuest(
                connectionId = "conn-1", id = 100, kind = GuestKind.vm, node = "pve1",
                name = "web", status = com.prady.proxmie.domain.inventory.GuestStatus.running,
                template = false, metrics = com.prady.proxmie.domain.inventory.ResourceMetrics(),
            ),
            state = ScriptsUiState(),
            onReloadSnapshots = {}, onRefreshCatalog = {}, onSearch = {},
            onSelectScript = {}, onDismissPlan = {}, onInstall = {}, onCancelInstall = {},
            onRequestChange = { _, _ -> }, onConfirmChange = {},
            onRequestDelete = {}, onConfirmDelete = {},
            onRequestClone = { _, _ -> }, onClearCloneFailure = {}, onConfirmClone = {},
            onCancelClone = {},
            onRequestProvision = { _, _, _, _ -> },
            onCheckTask = {},
            presets = emptyList(), onSavePreset = { _, _, _, _, _, _, _ -> }, onDeletePreset = {},
            onDismissPending = {}, onDismissReceipt = {},
        )
    }
}
