package com.prady.proxmie.presentation.screens.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.viewmodel.koinViewModel

/**
 * The notification/history timeline: one row per submitted mutation with the
 * phase it actually ended in. `uncertain` rows keep their warning copy —
 * the timeline never rewrites a receipt it did not re-read.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    onBack: () -> Unit,
    viewModel: HistoryViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("History") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        HistoryContent(
            state = state,
            onFilter = viewModel::filter,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
fun HistoryContent(
    state: HistoryUiState,
    onFilter: (OperationPhase?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = state.phase == null,
                onClick = { onFilter(null) },
                label = { Text("All") },
            )
            FilterChip(
                selected = state.phase == OperationPhase.uncertain,
                onClick = {
                    onFilter(if (state.phase == OperationPhase.uncertain) null else OperationPhase.uncertain)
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

        if (state.entries.isEmpty()) {
            Text(
                "No notification history",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                "New events will appear here.",
                style = MaterialTheme.typography.bodyMedium,
            )
            return@Column
        }
        if (state.visible.isEmpty()) {
            Text("Nothing in this filter.", style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.visible, key = { it.id }) { entry ->
                HistoryRow(entry)
            }
        }
    }
}

@Composable
internal fun HistoryRow(entry: HistoryEntry) {
    val warning = entry.phase == OperationPhase.uncertain ||
        entry.phase == OperationPhase.failed
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (warning) MaterialTheme.colorScheme.errorContainer
            else MaterialTheme.colorScheme.surfaceVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(entry.summary, style = MaterialTheme.typography.titleSmall)
            Text(
                "${entry.guestName} · ${entry.serverName} · ${entry.phase.name}",
                style = MaterialTheme.typography.bodySmall,
            )
            entry.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@FormFactorPreviews
@Composable
private fun HistoryContentPreview() {
    ProxmieTheme {
        HistoryContent(
            state = HistoryUiState(entries = emptyList()),
            onFilter = {},
        )
    }
}
