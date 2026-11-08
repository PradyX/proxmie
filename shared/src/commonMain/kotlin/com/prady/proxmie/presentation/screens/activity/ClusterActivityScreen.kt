package com.prady.proxmie.presentation.screens.activity

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.presentation.components.PushedPage
import com.prady.proxmie.presentation.screens.history.HistoryRow
import com.prady.proxmie.presentation.screens.history.HistoryViewModel
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/**
 * The active server's submitted-operation journal. It is local Proxmie state,
 * not the server's task cache: acceptance and task completion remain separate,
 * and an uncertain receipt is never rewritten here.
 */
@Composable
fun ClusterActivityScreen(
    onBack: () -> Unit,
    historyViewModel: HistoryViewModel = koinViewModel(),
    live: LiveConnectionController = koinInject(),
) {
    val history by historyViewModel.state.collectAsStateWithLifecycle()
    val connection by live.state.collectAsStateWithLifecycle()
    val saved = connection.saved
    val entries = history.entries
    val groups = groupActivity(entries, history.phase)

    PushedPage(
        title = "Following things through.",
        subtitle = "Guest operations requested from Proxmie, and their outcomes.",
        onBack = onBack,
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "intro") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Request acceptance and task completion are separate. Leaving a " +
                            "page or closing the app does not cancel a server task.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "This journal keeps the latest local records on this device, labelled " +
                            "with the server that produced them. It is not the server's complete " +
                            "task history.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (saved != null) {
                item(key = "filters") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = history.phase == null,
                            onClick = { historyViewModel.filter(null) },
                            label = { Text("All") },
                        )
                        FilterChip(
                            selected = history.phase == OperationPhase.uncertain,
                            onClick = {
                                historyViewModel.filter(
                                    if (history.phase == OperationPhase.uncertain) null
                                    else OperationPhase.uncertain,
                                )
                            },
                            label = { Text("Needs review") },
                        )
                        FilterChip(
                            selected = history.phase == OperationPhase.failed,
                            onClick = {
                                historyViewModel.filter(
                                    if (history.phase == OperationPhase.failed) null
                                    else OperationPhase.failed,
                                )
                            },
                            label = { Text("Failed") },
                        )
                    }
                }
            }

            when {
                saved == null -> item(key = "no server") {
                    Text(
                        "Connect your server to follow its power actions and copies.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                entries.isEmpty() -> item(key = "empty") {
                    Text(
                        "No Proxmie actions have been recorded yet.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                groups.isEmpty() -> item(key = "empty filter") {
                    Text(
                        "Nothing in this filter.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                else -> groups.forEach { group ->
                    item(key = "section:${group.section.name}") {
                        Text(
                            group.section.label,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    items(group.entries, key = { it.id }) { entry ->
                        HistoryRow(entry)
                    }
                }
            }
        }
    }
}