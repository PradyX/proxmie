package com.prady.proxmie.presentation.screens.nodes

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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import com.prady.proxmie.domain.inventory.LiveNode
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.screens.inventory.FreshnessBanner
import com.prady.proxmie.presentation.screens.inventory.InventoryUiState
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import com.prady.proxmie.presentation.screens.inventory.UNAVAILABLE
import com.prady.proxmie.presentation.screens.inventory.bytes
import com.prady.proxmie.presentation.screens.inventory.memory
import com.prady.proxmie.presentation.screens.inventory.percent
import com.prady.proxmie.presentation.screens.inventory.uptime
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.viewmodel.koinViewModel

/**
 * Nodes: every node the cluster reported, with its own readings and how many
 * guests it carries. Tapping a node opens its status detail; a node that is
 * offline says so instead of showing stale counters as live.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodesScreen(
    onNodeClick: (String) -> Unit,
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
                title = { Text("Nodes") },
                actions = { TextButton(onClick = viewModel::refreshNow) { Text("Refresh") } },
            )
        },
    ) { padding ->
        NodesContent(
            state = state,
            onRefresh = viewModel::refreshNow,
            onNodeClick = onNodeClick,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
fun NodesContent(
    state: InventoryUiState,
    onRefresh: () -> Unit,
    onNodeClick: (String) -> Unit,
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

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { FreshnessBanner(state) }
        state.failure?.let { failure ->
            item {
                Card(Modifier.fillMaxWidth()) {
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
        if (snapshot.nodes.isEmpty()) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("No nodes reported", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "The cluster returned no nodes. Check the connection before acting on anything.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
        items(snapshot.nodes, key = { "node-${it.name}" }) { node ->
            val guests = snapshot.guests.count { it.node == node.name && !it.template }
            NodeCard(
                node = node,
                guestCount = guests,
                storageCount = snapshot.storages.count { it.target.node == node.name },
                onClick = { onNodeClick(node.name) },
            )
        }
    }
}

@Composable
private fun NodeCard(
    node: LiveNode,
    guestCount: Int,
    storageCount: Int,
    onClick: () -> Unit,
) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    node.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    if (node.status == NodeStatus.online) "online" else node.status.name,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (node.status == NodeStatus.online) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            Text(
                "$guestCount guests · $storageCount storage mounts",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (node.status == NodeStatus.online) {
                NodeMetric("CPU", percent(node.metrics.cpu), node.metrics.cpu)
                NodeMetric("Memory", memory(node.metrics), node.metrics.memoryFraction)
                Text("Uptime ${uptime(node.metrics.uptime)}", style = MaterialTheme.typography.bodySmall)
            } else {
                Text(
                    "This node is ${node.status.name}; its readings are not current.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun NodeMetric(label: String, value: String, fraction: Double?) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text(
                if (value == UNAVAILABLE) UNAVAILABLE else value,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { fraction.coerceIn(0.0, 1.0).toFloat() },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        }
    }
}

@FormFactorPreviews
@Composable
private fun NodesContentPreview() {
    ProxmieTheme {
        NodesContent(state = InventoryUiState(), onRefresh = {}, onNodeClick = {})
    }
}
