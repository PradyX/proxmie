package com.prady.proxmie.presentation.screens.nodes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.domain.monitoring.NodeStatusDetail
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.screens.inventory.UNAVAILABLE
import com.prady.proxmie.presentation.screens.inventory.bytes
import com.prady.proxmie.presentation.screens.inventory.percent
import com.prady.proxmie.presentation.screens.inventory.uptime
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.viewmodel.koinViewModel

/**
 * A node's status detail: CPU, memory, swap, root filesystem and load, with a
 * partial-read warning whenever the server omitted values. Nothing missing is
 * rendered as zero.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodeDetailScreen(
    node: String,
    onBack: () -> Unit,
    onJournal: () -> Unit,
    viewModel: NodeDetailViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(node) { viewModel.load(node) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(node) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    TextButton(onClick = { viewModel.load(node, force = true) }) {
                        Text("Refresh")
                    }
                },
            )
        },
    ) { padding ->
        NodeDetailContent(
            state = state,
            onRetry = { viewModel.load(node, force = true) },
            onJournal = onJournal,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
fun NodeDetailContent(
    state: NodeDetailUiState,
    onRetry: () -> Unit,
    onJournal: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val detail = state.detail
    if (detail == null) {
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
                    state.failure ?: "This node has not been read yet.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = onRetry) { Text("Read the node now") }
            }
        }
        return
    }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        state.failure?.let { message ->
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text("Not current", style = MaterialTheme.typography.titleSmall)
                    Text(message, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onRetry) { Text("Try again") }
                }
            }
        }
        if (detail.partial) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "Some values were not readable and are left out, not shown as zero.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Readings", style = MaterialTheme.typography.titleMedium)
                NodeRow("CPU", percent(detail.cpu))
                if (detail.cpu != null) {
                    LinearProgressIndicator(
                        progress = { detail.cpu.coerceIn(0.0, 1.0).toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                NodeRow("Cores", detail.cpus?.toString() ?: UNAVAILABLE)
                NodeRow(
                    "Load average",
                    if (detail.loadAverage.isEmpty()) {
                        UNAVAILABLE
                    } else {
                        detail.loadAverage.joinToString(" · ") { formatLoad(it) }
                    },
                )
                HorizontalDivider()
                NodeRow(
                    "Memory",
                    if (detail.memoryUsed == null || detail.memoryTotal == null) {
                        UNAVAILABLE
                    } else {
                        "${bytes(detail.memoryUsed)} / ${bytes(detail.memoryTotal)}"
                    },
                )
                detail.memoryFraction?.let { fraction ->
                    LinearProgressIndicator(
                        progress = { fraction.coerceIn(0.0, 1.0).toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                NodeRow(
                    "Swap",
                    if (detail.swapUsed == null || detail.swapTotal == null) {
                        UNAVAILABLE
                    } else {
                        "${bytes(detail.swapUsed)} / ${bytes(detail.swapTotal)}"
                    },
                )
                HorizontalDivider()
                NodeRow(
                    "Root filesystem",
                    if (detail.rootUsed == null || detail.rootTotal == null) {
                        UNAVAILABLE
                    } else {
                        "${bytes(detail.rootUsed)} / ${bytes(detail.rootTotal)}"
                    },
                )
                NodeRow("Uptime", uptime(detail.uptimeSeconds))
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Software", style = MaterialTheme.typography.titleMedium)
                NodeRow("Kernel", detail.kernelVersion ?: UNAVAILABLE)
                NodeRow("Proxmox VE", detail.pveVersion ?: UNAVAILABLE)
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Journal", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Reviewed system log observations for this host. The read is bounded; " +
                        "missing journal permission is shown as not monitored, never as zero errors.",
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = onJournal) { Text("View journal") }
            }
        }
    }
}

@Composable
private fun NodeRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

/** Two decimals without a platform formatter, matching Proxmox's load display. */
private fun formatLoad(value: Double): String {
    val scaled = (value * 100).toLong()
    val whole = scaled / 100
    val hundredths = (scaled % 100).toString().padStart(2, '0')
    return "$whole.$hundredths"
}

@FormFactorPreviews
@Composable
private fun NodeDetailPreview() {
    ProxmieTheme {
        NodeDetailContent(
            state = NodeDetailUiState(node = "pve", detail = NodeStatusDetail(node = "pve")),
            onRetry = {},
        )
    }
}
