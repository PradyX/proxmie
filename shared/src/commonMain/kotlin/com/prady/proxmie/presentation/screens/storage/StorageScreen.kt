package com.prady.proxmie.presentation.screens.storage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.storage.StorageStatus
import com.prady.proxmie.domain.storage.StorageTarget
import com.prady.proxmie.domain.storage.groupedByNode
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.screens.inventory.FreshnessBanner
import com.prady.proxmie.presentation.screens.inventory.InventoryUiState
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import com.prady.proxmie.presentation.screens.inventory.bytes
import com.prady.proxmie.presentation.screens.inventory.percent
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.viewmodel.koinViewModel

/**
 * Storage: every mount per node, never summed across nodes. A mount that is not
 * available says so instead of showing its last reported capacity as current.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageScreen(
    onBack: () -> Unit,
    onStorageClick: (StorageTarget) -> Unit,
    onBackups: () -> Unit,
    viewModel: InventoryViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    DisposableEffect(viewModel) {
        viewModel.startMonitoring()
        onDispose { viewModel.stopMonitoring() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Storage") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = { TextButton(onClick = viewModel::refreshNow) { Text("Refresh") } },
            )
        },
    ) { padding ->
        StorageContent(
            state = state,
            onRefresh = viewModel::refreshNow,
            onStorageClick = onStorageClick,
            onBackups = onBackups,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
fun StorageContent(
    state: InventoryUiState,
    onRefresh: () -> Unit,
    onStorageClick: (StorageTarget) -> Unit,
    onBackups: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snapshot = state.snapshot
    if (snapshot == null) {
        if (state.loading) {
            Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            Column(
                modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    state.failure?.message ?: "I have not read your cluster yet.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = onRefresh) { Text("Read my cluster now") }
            }
        }
        return
    }

    val groups = snapshot.storages.groupedByNode()
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Room for your lab.",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "Storage capacity and a closer look at your backups.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item { FreshnessBanner(state) }
        item {
            OutlinedButton(onClick = onBackups) { Text("Server backup schedules") }
        }
        state.failure?.let { failure ->
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Refresh failed", style = MaterialTheme.typography.titleSmall)
                        Text(
                            failure.message ?: "The read did not finish.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
        if (groups.isEmpty()) {
            item { NoStorageCard() }
        }
        item {
            Text(
                "Shared storage appears once per node; capacities are shown separately.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        groups.forEach { group ->
            val nodeOnline = snapshot.nodes.any { it.name == group.node && it.status == NodeStatus.online }
            item(key = "storage-node-${group.node}") {
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        group.node,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        if (nodeOnline) "online" else "node not confirmed online",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider()
            }
            items(group.mounts, key = { "storage-${it.target.node}-${it.target.storage}" }) { mount ->
                StorageMountCard(
                    mount = mount,
                    fresh = state.fresh && nodeOnline,
                    onClick = { onStorageClick(mount.target) },
                )
            }
        }
        item {
            Text(
                "An empty list does not prove the server has no storage. Check Datastore.Audit for the user and its API token.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StorageMountCard(mount: StorageMount, fresh: Boolean, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    mount.target.storage,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    if (fresh) mount.status.name else "${mount.status.name} · last reported",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (mount.status == StorageStatus.available) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            Text(
                "${mount.backend ?: "Backend unavailable"} · ${sharingLabel(mount)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (mount.status == StorageStatus.available) {
                Text(
                    "${bytes(mount.used)} of ${bytes(mount.total)} · ${percent(mount.fraction)} used",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "${bytes(mount.free)} free",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                mount.fraction?.let { fraction ->
                    LinearProgressIndicator(
                        progress = { fraction.coerceIn(0.0, 1.0).toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                Text(
                    "This mount is ${mount.status.name}; its capacity is not current.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                "Content · ${if (mount.content.isEmpty()) "Unavailable" else mount.content.sorted().joinToString(", ")}",
                style = MaterialTheme.typography.bodySmall,
            )
            if (mount.supportsBackups) {
                Text(
                    "Backup content visible to this sign-in",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

private fun sharingLabel(mount: StorageMount): String = when (mount.shared) {
    true -> "Shared"
    false -> "Node-local"
    null -> "Sharing unknown"
}

@Composable
private fun NoStorageCard() {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("No storage is visible yet.", style = MaterialTheme.typography.titleMedium)
            Text(
                "Check Datastore.Audit for the user, and its API token if using one. An empty list does not prove the server has no storage.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@FormFactorPreviews
@Composable
private fun StorageContentPreview() {
    ProxmieTheme {
        StorageContent(
            state = InventoryUiState(),
            onRefresh = {},
            onStorageClick = {},
            onBackups = {},
        )
    }
}
