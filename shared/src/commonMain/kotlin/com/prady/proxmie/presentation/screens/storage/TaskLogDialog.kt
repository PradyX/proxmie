package com.prady.proxmie.presentation.screens.storage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.prady.proxmie.domain.storage.TaskLogRun
import com.prady.proxmie.domain.storage.message

/**
 * The task log is displayed as the server returned it. It is never persisted,
 * and this dialog has no resend, cancel or delete action.
 */
@Composable
fun TaskLogDialog(
    state: TaskLogUiState,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onDismiss: () -> Unit,
) {
    val target = state.target ?: return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Task log")
                Text(
                    target.title,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    headline(state),
                    style = MaterialTheme.typography.titleSmall,
                )
                if (state.loading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                state.failure?.let { failure ->
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            failure.message,
                            modifier = Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                state.message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.lines.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(state.lines, key = { it.number }) { line ->
                            Row(Modifier.fillMaxWidth()) {
                                Text(
                                    line.number.toString(),
                                    modifier = Modifier.width(44.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    textAlign = TextAlign.End,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    line.text,
                                    modifier = Modifier.padding(start = 8.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                } else if (!state.loading && state.failure == null) {
                    Text(
                        "No log lines were returned for this task.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.lines.isNotEmpty()) {
                    Text(
                        "Showing ${state.lines.size} of ${state.total} line" +
                            if (state.total == 1L) "" else "s",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.loadingMore) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                if (state.hasMore) {
                    TextButton(
                        onClick = onLoadMore,
                        enabled = !state.loading && !state.loadingMore,
                    ) { Text("Load more lines") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
        dismissButton = {
            TextButton(
                onClick = onRefresh,
                enabled = !state.loading && !state.loadingMore,
            ) { Text("Refresh") }
        },
    )
}

private fun headline(state: TaskLogUiState): String {
    if (state.failure != null && state.lines.isEmpty()) return "Log not available"
    return when (state.run) {
        TaskLogRun.running -> "Still running"
        TaskLogRun.succeeded -> "Finished · reported OK"
        TaskLogRun.warning -> "Finished · reported warnings"
        TaskLogRun.failed -> "Finished · reported an error"
        TaskLogRun.unknown -> if (state.loading) "Reading the log…" else "Outcome not reported"
    }
}
