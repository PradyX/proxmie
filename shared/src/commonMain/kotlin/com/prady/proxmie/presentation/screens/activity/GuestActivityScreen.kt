package com.prady.proxmie.presentation.screens.activity

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.domain.activity.GuestActivityEntry
import com.prady.proxmie.domain.activity.GuestActivityLabels
import com.prady.proxmie.domain.activity.GuestActivityOutcome
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.storage.timestampLabel
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.components.PushedPage
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import com.prady.proxmie.presentation.theme.ProxmieTheme
import kotlin.time.Instant
import org.koin.compose.viewmodel.koinViewModel

/**
 * One guest's bounded, read-only task-cache timeline. Opening reads the newest
 * page; refresh and load-older are explicit. No polling, export or mutation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GuestActivityScreen(
    guestKey: String,
    onBack: () -> Unit,
    inventoryViewModel: InventoryViewModel = koinViewModel(),
    viewModel: GuestActivityViewModel = koinViewModel(),
) {
    val inventory by inventoryViewModel.uiState.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val guest = inventory.snapshot?.guests?.firstOrNull { it.key == guestKey }

    LaunchedEffect(guest?.key) {
        guest?.let { viewModel.load(it.node, it.id, it.name) }
    }
    DisposableEffect(inventoryViewModel) {
        inventoryViewModel.startMonitoring()
        onDispose { inventoryViewModel.stopMonitoring() }
    }

    PushedPage(
        title = guest?.name?.let { "Activity · $it" } ?: "Activity",
        onBack = onBack,
        actions = {
            TextButton(
                onClick = viewModel::refresh,
                enabled = guest != null && !state.loading,
            ) { Text(if (state.loading) "Reading…" else "Refresh") }
        },
    ) { padding ->
        if (guest == null) {
            Box(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (inventory.snapshot == null || inventory.loading) "Reading this guest…"
                    else "This guest is no longer in the cluster. Go back and refresh.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            return@PushedPage
        }
        GuestActivityContent(
            state = state,
            onRefresh = viewModel::refresh,
            onLoadMore = viewModel::loadMore,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
fun GuestActivityContent(
    state: GuestActivityUiState,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.padding(end = 8.dp)) {
                    Text(
                        state.statusLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (state.failure != null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                    Text(
                        state.checkedAt?.let {
                            "Read ${timestampLabel(it.toEpochMilliseconds() / 1000)} · " +
                                "no background polling"
                        } ?: "No activity read yet · nothing is fetched in the background",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onRefresh, enabled = !state.loading) {
                    Text(if (state.loading) "Reading…" else "Refresh")
                }
            }
        }

        if (state.loading) {
            item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        }

        state.failure?.let { failure ->
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(failure.title, style = MaterialTheme.typography.titleSmall)
                        Text(failure.message, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = onRefresh) { Text("Try again") }
                    }
                }
            }
        }

        if (state.readCompleted || state.entries.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(state.entriesTitle, style = MaterialTheme.typography.titleSmall)
                    state.skippedNote?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (state.entries.isNotEmpty()) {
                        Text(
                            "Times are UTC; the server reports task times in seconds.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        state.emptyMessage?.let { message ->
            item {
                Card(Modifier.fillMaxWidth()) {
                    Text(
                        message,
                        Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        items(state.entries, key = { it.taskId }) { entry ->
            GuestActivityRow(entry)
        }

        if (state.entries.isNotEmpty() && state.failure == null) {
            item {
                if (state.canLoadMore) {
                    OutlinedButton(
                        onClick = onLoadMore,
                        enabled = !state.loadingMore,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (state.loadingMore) "Reading older tasks…" else "Load older activity")
                    }
                } else {
                    state.endNote?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        item {
            Text(
                "Activity is the server's recent task cache, filtered to this guest. It is " +
                    "not a complete audit history; tasks hidden by permissions are not shown.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun GuestActivityRow(entry: GuestActivityEntry) {
    val outcomeColor: Color = when (entry.outcome) {
        GuestActivityOutcome.running -> MaterialTheme.colorScheme.tertiary
        GuestActivityOutcome.succeeded -> MaterialTheme.colorScheme.primary
        GuestActivityOutcome.warning -> MaterialTheme.colorScheme.tertiary
        GuestActivityOutcome.failed -> MaterialTheme.colorScheme.error
        GuestActivityOutcome.unknown -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(entry.taskTypeLabel, style = MaterialTheme.typography.titleSmall)
                Text(
                    entry.outcomeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = outcomeColor,
                )
            }
            Text(
                "${timestampLabel(entry.startedAt.toEpochMilliseconds() / 1000)} · " +
                    GuestActivityLabels.duration(entry.duration),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (entry.type != entry.taskTypeLabel) {
                Text(
                    "Server task type: ${entry.type}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@FormFactorPreviews
@Composable
private fun GuestActivityPreview() {
    val now = Instant.fromEpochMilliseconds(1_762_300_000_000)
    ProxmieTheme {
        GuestActivityContent(
            state = GuestActivityUiState(
                node = "pve",
                guestId = 100,
                guestName = "web",
                entries = listOf(
                    GuestActivityEntry(
                        taskId = "UPID:pve:0001A2B3:0000C4D5:60000000:qmstart:100:root@pam:",
                        node = "pve",
                        guestId = 100,
                        type = "qmstart",
                        startedAt = now,
                        endedAt = now,
                        outcome = GuestActivityOutcome.succeeded,
                    ),
                ),
                checkedAt = now,
                readCompleted = true,
                reachedEnd = true,
            ),
            onRefresh = {},
            onLoadMore = {},
        )
    }
}
