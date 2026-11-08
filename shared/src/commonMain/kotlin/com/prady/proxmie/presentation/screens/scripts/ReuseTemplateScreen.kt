package com.prady.proxmie.presentation.screens.scripts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.presentation.components.PushedPage
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/**
 * Cluster-level reuse. The roster's action opens this source picker, then the
 * selected guest or template uses the existing [ScriptsViewModel] clone flow:
 * read the source, review the exact body, submit once and follow the receipt.
 */
@Composable
fun ReuseTemplateScreen(
    onBack: () -> Unit,
    inventoryViewModel: InventoryViewModel = koinViewModel(),
    viewModel: ScriptsViewModel = koinViewModel(),
    live: LiveConnectionController = koinInject(),
) {
    val inventory by inventoryViewModel.uiState.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val connection by live.state.collectAsStateWithLifecycle()
    val saved = connection.saved
    val guests = inventory.snapshot?.guests.orEmpty()
        .sortedWith(compareByDescending<LiveGuest> { it.template }.thenBy { it.id })
    val nodes = inventory.snapshot?.nodes.orEmpty()
        .filter { it.status == NodeStatus.online }
        .map { it.name }
    val storages = inventory.snapshot?.storages.orEmpty()
    var selectedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var cloneDialog by remember { mutableStateOf(false) }
    val selected = guests.firstOrNull { it.key == selectedKey }

    LaunchedEffect(selected?.key) {
        val guest = selected ?: return@LaunchedEffect
        viewModel.attach(
            GuestTarget.fromGuest(guest),
            guest.name,
            saved?.name ?: "Server",
        )
    }
    LaunchedEffect(state.pendingClone) {
        if (state.pendingClone != null) cloneDialog = false
    }
    DisposableEffect(inventoryViewModel, viewModel) {
        inventoryViewModel.startMonitoring()
        viewModel.setVisible(true)
        onDispose {
            inventoryViewModel.stopMonitoring()
            viewModel.setVisible(false)
        }
    }

    PushedPage(
        title = "Reuse a guest or template",
        subtitle = "Create a stopped copy with its own id, name and disk volumes. " +
            "Review inherited network settings and credentials before starting it.",
        onBack = onBack,
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "The source is preserved. The copy stays stopped, and automatic start " +
                    "on host boot is disabled after cloning.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "Cloning and configuring the copy are separate steps. If either fails, " +
                    "a partial copy may remain. Activity records the outcome; requests are " +
                    "never automatically repeated.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            state.failure?.let { failure ->
                Text(
                    failure,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            state.pendingClone?.let { pending ->
                CloneReviewCard(
                    pending = pending,
                    onCancel = viewModel::cancelPendingClone,
                    onConfirm = viewModel::confirmClone,
                )
            }

            state.trackedTask?.let { task ->
                Card(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            "${task.kind.label} · ${task.state.label}",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            "${task.guestName.ifBlank { "Guest ${task.guestId}" }} · ${task.node}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (task.state.active) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(
                                "This screen checks the task again only while it is open.",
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
                        task.message?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall)
                        }
                        if (task.canCheck) {
                            TextButton(onClick = viewModel::checkTrackedTask) {
                                Text("Check status")
                            }
                        }
                    }
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Source guest or template", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Templates are listed first. Choose any visible guest or template, " +
                            "then review its suggested id and clone options.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (guests.isEmpty()) {
                        Text(
                            if (inventory.snapshot == null && inventory.loading) {
                                "Reading the cluster…"
                            } else {
                                "Reconnect and refresh to select a visible guest or template."
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        guests.forEach { guest ->
                            ReuseSourceRow(
                                guest = guest,
                                selected = guest.key == selected?.key,
                                onClick = {
                                    if (guest.key != selectedKey) {
                                        viewModel.clearCloneFailure()
                                        selectedKey = guest.key
                                        cloneDialog = true
                                    } else {
                                        cloneDialog = true
                                    }
                                },
                            )
                        }
                    }
                }
            }

            if (selected != null && state.target?.id == selected.id) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        state.suggestedCloneId?.let { "Server suggests id $it." }
                            ?: if (state.cloneInspecting) "Reading the source…"
                            else "The clone form is filled from a live source read.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = { cloneDialog = true },
                        enabled = !state.cloneInspecting && !state.submitting,
                    ) { Text("Clone options") }
                }
            }
        }
    }

    if (cloneDialog && selected != null) {
        CloneDialog(
            guest = selected,
            nodes = nodes,
            storages = storages,
            snapshots = state.snapshots,
            suggestedId = state.suggestedCloneId,
            presets = state.presets,
            presetSupported = state.clonePresetSupported,
            preparing = state.cloneInspecting,
            failure = state.cloneFailure,
            onDismiss = {
                if (!state.cloneInspecting) cloneDialog = false
            },
            onConfirm = viewModel::requestClone,
        )
    }
}

@Composable
private fun ReuseSourceRow(
    guest: LiveGuest,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val kind = if (guest.kind == GuestKind.vm) "VM" else "LXC"
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(guest.name, style = MaterialTheme.typography.titleSmall)
                Text(
                    "$kind ${guest.id} · ${guest.node}" +
                        if (guest.template) " · template" else " · ${guest.status.name}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (selected) {
                Text(
                    "Selected",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun CloneReviewCard(
    pending: com.prady.proxmie.domain.changes.PreparedClone,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val full = when (val value = pending.body["full"]) {
        0, "0", false -> false
        else -> true
    }
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("Review this copy", style = MaterialTheme.typography.titleMedium)
            Text("The clone request was validated against a live source read.")
            Text(
                "Source: ${pending.source.kind.name} ${pending.source.id} · " +
                    pending.source.node,
                style = MaterialTheme.typography.bodySmall,
            )
            pending.destination?.let { destination ->
                Text(
                    "New guest: ${pending.destinationName ?: "—"} · " +
                        "${destination.id} · ${destination.node}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(if (full) "Full copy" else "Linked clone", style = MaterialTheme.typography.bodySmall)
            pending.body["storage"]?.let {
                Text("Storage: $it", style = MaterialTheme.typography.bodySmall)
            }
            Text(
                "Snapshot: ${pending.body["snapname"] ?: "Current state"}",
                style = MaterialTheme.typography.bodySmall,
            )
            if (pending.cloudInit.isNotEmpty()) {
                Text(
                    "Cloud-init preset: ${pending.presetName ?: "Selected"}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "User: ${pending.cloudInit["ciuser"]} · " +
                        "Network: ${pending.cloudInit["ipconfig0"]}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                "The source is preserved. The copy stays stopped and onboot is disabled " +
                    "after the task. This request will be sent once.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onCancel) { Text("Cancel") }
                Button(onClick = onConfirm) { Text("Create this copy") }
            }
        }
    }
}