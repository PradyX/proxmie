package com.prady.proxmie.presentation.screens.operations

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.operations.GuestAction
import com.prady.proxmie.domain.operations.GuestActionRules
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.operations.label
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.components.PushedPage
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import com.prady.proxmie.presentation.screens.brief.GuestPinsViewModel
import com.prady.proxmie.presentation.screens.inventory.bytes
import com.prady.proxmie.presentation.screens.inventory.memory
import com.prady.proxmie.presentation.screens.inventory.percent
import com.prady.proxmie.presentation.screens.inventory.uptime
import com.prady.proxmie.presentation.screens.storage.BackupJobsViewModel
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GuestDetailScreen(
    guestKey: String,
    onBack: () -> Unit,
    onConsoleClick: (String) -> Unit = {},
    onConfigurationClick: (String) -> Unit = {},
    onScriptsClick: (String) -> Unit = {},
    onActivityClick: (String) -> Unit = {},
    onBackupsClick: () -> Unit = {},
    onBackupJobClick: (String) -> Unit = {},
    inventoryViewModel: InventoryViewModel = koinViewModel(),
    actionsViewModel: GuestActionsViewModel = koinViewModel(),
    pinsViewModel: GuestPinsViewModel = koinViewModel(),
    backupsViewModel: GuestBackupsViewModel = koinViewModel(),
    backupJobsViewModel: BackupJobsViewModel = koinViewModel(),
    live: LiveConnectionController = koinInject(),
) {
    val inventory by inventoryViewModel.uiState.collectAsStateWithLifecycle()
    val actions by actionsViewModel.uiState.collectAsStateWithLifecycle()
    val liveState by live.state.collectAsStateWithLifecycle()
    val pins by pinsViewModel.state.collectAsStateWithLifecycle()
    val backups by backupsViewModel.state.collectAsStateWithLifecycle()
    val jobs by backupJobsViewModel.state.collectAsStateWithLifecycle()
    var backupsOpen by remember { mutableStateOf(false) }

    DisposableEffect(inventoryViewModel) {
        inventoryViewModel.startMonitoring()
        onDispose { inventoryViewModel.stopMonitoring() }
    }

    val guest = inventory.snapshot?.guests?.firstOrNull { it.key == guestKey }
    LaunchedEffect(guest?.connectionId) {
        pinsViewModel.bind(guest?.connectionId)
    }
    LaunchedEffect(backupsOpen) {
        if (backupsOpen) {
            backupJobsViewModel.refresh()
            guest?.let {
                backupsViewModel.bind(it, inventory.snapshot, inventory.fresh, force = true)
            }
        }
    }
    LaunchedEffect(backupsOpen, guest?.key, inventory.snapshot?.checkedAt, inventory.fresh) {
        if (backupsOpen) {
            guest?.let { backupsViewModel.bind(it, inventory.snapshot, inventory.fresh) }
        }
    }
    // Flutter refreshes the inventory when a followed task settles, so the
    // roster and header show the guest's new power state.
    LaunchedEffect(actions.operation?.phase) {
        if (actions.operation?.phase == OperationPhase.succeeded ||
            actions.operation?.phase == OperationPhase.failed
        ) {
            inventoryViewModel.refreshNow()
        }
    }

    PushedPage(
        title = guest?.name ?: "Guest",
        onBack = onBack,
    ) { padding ->
        if (guest == null) {
            Box(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (inventory.loading) "Reading this guest…"
                    else "This guest is no longer in the cluster. Go back and refresh.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            return@PushedPage
        }
        GuestDetailContent(
            guest = guest,
            actions = actions,
            onConsoleClick = { onConsoleClick(guestKey) },
            onConfigurationClick = { onConfigurationClick(guestKey) },
            onScriptsClick = { onScriptsClick(guestKey) },
            onActivityClick = { onActivityClick(guestKey) },
            onOpenBackups = { backupsOpen = true },
            pinned = guest.key in pins.pins,
            onTogglePin = { pinsViewModel.toggle(guest.connectionId, guest.routeId) },
            fresh = inventory.fresh,
            hasPower = GuestActionRules.powerGranted(liveState.verification, guest.id),
            onAction = { actionsViewModel.requestAction(guest, it, inventory.fresh) },
            onConfirm = actionsViewModel::confirm,
            onDismissPreparation = actionsViewModel::dismissPreparation,
            onDismissReceipt = actionsViewModel::dismissReceipt,
            modifier = Modifier.padding(padding),
        )
        if (backupsOpen) {
            GuestBackupsDialog(
                guestId = guest.id,
                fresh = inventory.fresh,
                backups = backups,
                jobs = jobs,
                onRefresh = backupsViewModel::refresh,
                onSnapshots = { onScriptsClick(guestKey) },
                onReviewJob = onBackupJobClick,
                onAllJobs = onBackupsClick,
                onDismiss = { backupsOpen = false },
            )
        }
    }
}

@Composable
fun GuestDetailContent(
    guest: LiveGuest,
    actions: GuestActionsUiState,
    fresh: Boolean = true,
    hasPower: Boolean = true,
    onConsoleClick: () -> Unit = {},
    onConfigurationClick: () -> Unit = {},
    onScriptsClick: () -> Unit = {},
    onActivityClick: () -> Unit = {},
    onOpenBackups: () -> Unit = {},
    pinned: Boolean = false,
    onTogglePin: () -> Unit = {},
    onAction: (GuestAction) -> Unit,
    onConfirm: () -> Unit,
    onDismissPreparation: () -> Unit,
    onDismissReceipt: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        guest.name,
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onTogglePin) {
                        Text(if (pinned) "Unpin" else "Pin")
                    }
                }
                Text(
                    "${guest.kind.name} ${guest.id} · ${guest.node} · ${guest.status.name}",
                    style = MaterialTheme.typography.bodySmall,
                )
                HorizontalDivider()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("CPU", style = MaterialTheme.typography.bodySmall)
                    Text(percent(guest.metrics.cpu), style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Memory", style = MaterialTheme.typography.bodySmall)
                    Text(memory(guest.metrics), style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Disk", style = MaterialTheme.typography.bodySmall)
                    Text(bytes(guest.metrics.disk), style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Uptime", style = MaterialTheme.typography.bodySmall)
                    Text(uptime(guest.metrics.uptime), style = MaterialTheme.typography.bodySmall)
                }
                if (guest.tags.isNotEmpty()) {
                    Text("Tags: ${guest.tags.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
                }
                if (guest.lock != null) {
                    Text(
                        "This guest is locked (${guest.lock}). Actions are unavailable until the lock clears.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        Text("Actions", style = MaterialTheme.typography.labelLarge)
        val blocked = actions.busy || actions.blocks
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GuestAction.entries.forEach { action ->
                val availability = GuestActionRules.availability(
                    guest = guest,
                    action = action,
                    fresh = fresh,
                    hasPower = hasPower,
                    busy = actions.busy,
                    blocked = actions.blocks,
                )
                val spinner = actions.inFlightFor(GuestTarget.fromGuest(guest).key) &&
                    (actions.pendingAction == action || actions.operation?.action == action)
                val content: @Composable () -> Unit = {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (spinner) {
                            CircularProgressIndicator(
                                modifier = Modifier.widthIn(min = 16.dp, max = 16.dp)
                                    .height(16.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                        Text(action.label)
                    }
                }
                if (action == GuestAction.start) {
                    Button(
                        onClick = { onAction(action) },
                        enabled = availability.enabled,
                        modifier = Modifier.semantics { contentDescription = availability.hint },
                    ) { content() }
                } else {
                    OutlinedButton(
                        onClick = { onAction(action) },
                        enabled = availability.enabled,
                        modifier = Modifier.semantics { contentDescription = availability.hint },
                    ) { content() }
                }
            }
        }
        GuestActionRules.detailIssue(guest, fresh, hasPower)?.let { issue ->
            Text(issue, style = MaterialTheme.typography.bodySmall)
        }
        if (blocked) {
            Text(
                "Wait for the current check or review Activity.",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Text("Manage", style = MaterialTheme.typography.labelLarge)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = onConfigurationClick) { Text("Configuration") }
            OutlinedButton(
                onClick = onConsoleClick,
                enabled = guest.status == GuestStatus.running && !guest.template,
            ) {
                Text(
                    if (guest.kind == GuestKind.container) "Open terminal"
                    else "Graphical console",
                )
            }
            OutlinedButton(onClick = onScriptsClick) { Text("Snapshots & scripts") }
            OutlinedButton(onClick = onActivityClick) { Text("Activity") }
        }
        if (guest.template) {
            Text(
                "Templates have no console session.",
                style = MaterialTheme.typography.bodySmall,
            )
        } else if (guest.status != GuestStatus.running) {
            Text(
                "Start it first; opening a console never starts a guest.",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        GuestBackupsSection(onOpen = onOpenBackups)

        actions.failure?.let { message ->
            Notice("This action did not complete", message)
        }

        actions.operation?.let { operation ->
            GuestOperationReceipt(operation, onDismiss = onDismissReceipt)
        }
    }

    actions.prepared?.let { prepared ->
        GuestActionConfirmationDialog(
            prepared = prepared,
            onConfirm = onConfirm,
            onDismiss = onDismissPreparation,
        )
    }
}

@Composable
private fun Notice(title: String, message: String) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@FormFactorPreviews
@Composable
private fun GuestDetailPreview() {
    ProxmieTheme {
        GuestDetailContent(
            guest = LiveGuest(
                connectionId = "server-preview",
                id = 100,
                kind = com.prady.proxmie.domain.companion.GuestKind.vm,
                node = "pve1",
                name = "web",
                status = GuestStatus.running,
                template = false,
                metrics = com.prady.proxmie.domain.inventory.ResourceMetrics(cpu = 0.12),
            ),
            actions = GuestActionsUiState(),
            onAction = {},
            onConfirm = {},
            onDismissPreparation = {},
            onDismissReceipt = {},
        )
    }
}