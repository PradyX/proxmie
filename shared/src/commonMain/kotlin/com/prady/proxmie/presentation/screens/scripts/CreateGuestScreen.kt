package com.prady.proxmie.presentation.screens.scripts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.presentation.components.PushedPage
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import org.koin.compose.viewmodel.koinViewModel

/**
 * Cluster-level provisioning. Flutter offers Create guest from the roster, so a
 * cluster with no guests still has a way to make its first one; the existing
 * [ScriptsViewModel] submission path is reused unchanged, just without attach().
 *
 * The form is part of this page, not a dialog: its fields sit in the page body
 * with the same review and submission states around them.
 */
@Composable
fun CreateGuestScreen(
    onBack: () -> Unit,
    inventoryViewModel: InventoryViewModel = koinViewModel(),
    viewModel: ScriptsViewModel = koinViewModel(),
) {
    val inventory by inventoryViewModel.uiState.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val nodes = inventory.snapshot?.nodes
        ?.filter { it.status == NodeStatus.online }
        ?.map { it.name }
        .orEmpty()
    val storages = inventory.snapshot?.storages.orEmpty()

    DisposableEffect(inventoryViewModel, viewModel) {
        inventoryViewModel.startMonitoring()
        onDispose {
            inventoryViewModel.stopMonitoring()
            viewModel.dismissProvisionDiscovery()
        }
    }
    LaunchedEffect(Unit) { viewModel.loadPresets() }

    PushedPage(
        title = "A new container, step by step.",
        subtitle = "Proxmie reviews exactly what it will send, submits once, and follows the server task separately from the guest being ready.",
        onBack = onBack,
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.failure?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (state.submitting) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    "Sending the create request once…",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            state.trackedTask?.let { task ->
                Card(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(task.kind.label, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${task.guestName.ifBlank { "Guest ${task.guestId}" }} · ${task.node}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(task.state.label, style = MaterialTheme.typography.bodyMedium)
                        task.message?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall)
                        }
                        task.failure?.let {
                            Text(it.label, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (!state.submitting && state.trackedTask == null) {
                if (nodes.isNotEmpty()) {
                    Spacer(Modifier.height(64.dp))
                    ProvisionDialog(
                        initialNode = nodes.first(),
                        nodes = nodes,
                        initialKind = GuestKind.container,
                        storages = storages,
                        discoveryState = state.provisionDiscovery,
                        presets = state.presets,
                        onDiscover = viewModel::discoverNode,
                        onDismiss = {},
                        onConfirm = { node, kind, body, presetId ->
                            viewModel.requestProvision(node, kind, body, presetId)
                        },
                        inlineForm = true,
                    )
                } else if (inventory.snapshot == null && inventory.loading) {
                    Text("Reading the cluster…", style = MaterialTheme.typography.bodySmall)
                } else {
                    Text(
                        "No online node is visible. An offline node cannot accept a new guest.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (state.trackedTask?.state?.terminal == true) {
                TextButton(onClick = onBack) { Text("Back to VMs & LXCs") }
            }
        }
    }
}
