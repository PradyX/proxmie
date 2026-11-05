package com.prady.proxmie.presentation.screens.history

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.notifications.Alert
import com.prady.proxmie.domain.notifications.NotificationSeverity
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Instant

/**
 * The alert surface: evaluated alerts above the operation receipts that feed
 * them. The screen owns the foreground inventory monitor, so thresholds only
 * see fresh reads made while it is visible; system notification delivery and
 * background observation are deliberately not claimed here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(
    onBack: () -> Unit,
    onPreferences: () -> Unit,
    viewModel: NotificationsViewModel = koinViewModel(),
    inventory: InventoryViewModel = koinViewModel(),
    live: LiveConnectionController = koinInject(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val inventoryState by inventory.uiState.collectAsStateWithLifecycle()
    val connection by live.state.collectAsStateWithLifecycle()

    LaunchedEffect(connection.saved) { viewModel.bind(connection.saved) }
    LaunchedEffect(connection) { viewModel.observeConnection(connection) }
    LaunchedEffect(inventoryState) { viewModel.observeInventory(inventoryState) }
    LaunchedEffect(Unit) { viewModel.reloadPreferences() }
    DisposableEffect(inventory) {
        inventory.startMonitoring()
        onDispose { inventory.stopMonitoring() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Notifications") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    TextButton(onClick = onPreferences) { Text("Preferences") }
                },
            )
        },
    ) { padding ->
        NotificationsContent(
            state = state,
            onFilter = viewModel::filter,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
fun NotificationsContent(
    state: NotificationsUiState,
    onFilter: (OperationPhase?) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Alerts",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "Saved preferences decide what appears here. Alerts are evaluated while this " +
                        "screen is open; system notification delivery and background monitoring " +
                        "are not part of this build.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                state.evaluatedAt?.let {
                    Text(
                        "Last checked ${timeLabel(it)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                state.problem?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }

        if (state.saved == null) {
            item {
                Text(
                    "Connect your server to evaluate alerts.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            return@LazyColumn
        }

        if (state.loading) {
            item {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    CircularProgressIndicator()
                    Spacer(Modifier.padding(6.dp))
                    Text("Reading alerts and preferences…", style = MaterialTheme.typography.bodyMedium)
                }
            }
            return@LazyColumn
        }

        if (state.alerts.isEmpty()) {
            item {
                Text(
                    "No alert currently matches your preferences.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else {
            items(state.alerts, key = { it.id }) { alert -> AlertRow(alert) }
        }

        item {
            Spacer(Modifier.height(8.dp))
            Text(
                "Operation receipts",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                "Receipts stay here independently of alert preferences and retention.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.phase == null,
                    onClick = { onFilter(null) },
                    label = { Text("All") },
                )
                FilterChip(
                    selected = state.phase == OperationPhase.uncertain,
                    onClick = {
                        onFilter(
                            if (state.phase == OperationPhase.uncertain) null else OperationPhase.uncertain,
                        )
                    },
                    label = { Text("Needs review") },
                )
                FilterChip(
                    selected = state.phase == OperationPhase.failed,
                    onClick = {
                        onFilter(if (state.phase == OperationPhase.failed) null else OperationPhase.failed)
                    },
                    label = { Text("Failed") },
                )
            }
        }

        if (state.receipts.isEmpty()) {
            item {
                Text("No notification history", style = MaterialTheme.typography.titleMedium)
                Text("New events will appear here.", style = MaterialTheme.typography.bodyMedium)
            }
        } else if (state.visibleReceipts.isEmpty()) {
            item {
                Text("Nothing in this filter.", style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            items(state.visibleReceipts, key = { it.id }) { entry -> HistoryRow(entry) }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun AlertRow(alert: Alert) {
    val container = when (alert.code.severity) {
        NotificationSeverity.Critical -> MaterialTheme.colorScheme.errorContainer
        NotificationSeverity.Warning -> MaterialTheme.colorScheme.secondaryContainer
        NotificationSeverity.Information -> MaterialTheme.colorScheme.surfaceVariant
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = container),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(alert.code.title, style = MaterialTheme.typography.titleSmall)
                Text(alert.code.severity.label, style = MaterialTheme.typography.labelSmall)
            }
            if (alert.subject.isNotEmpty()) {
                Text(alert.subject, style = MaterialTheme.typography.bodyMedium)
            }
            if (alert.detail.isNotEmpty()) {
                Text(alert.detail, style = MaterialTheme.typography.bodySmall)
            }
            Text(
                if (alert.active) {
                    "Active since ${timeLabel(alert.at)}"
                } else {
                    "Resolved ${timeLabel(alert.resolvedAt ?: alert.at)}"
                },
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

private fun timeLabel(instant: Instant): String {
    val raw = instant.toString()
    val date = raw.substringBefore('T')
    val time = raw.substringAfter('T', "").take(5)
    return if (time.length == 5) "$date $time UTC" else date
}
