package com.prady.proxmie.presentation.screens.storage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.viewmodel.koinViewModel

/**
 * One server-owned backup job, shown exactly as read. Editing is deliberately
 * absent from this port; the screen says so instead of offering a dead control.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupDetailScreen(
    id: String,
    onBack: () -> Unit,
    viewModel: BackupJobsViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(id) { viewModel.loadJob(id) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Backup job") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = { TextButton(onClick = { viewModel.loadJob(id) }) { Text("Refresh") } },
            )
        },
    ) { padding ->
        val job = state.detail
        if (job == null) {
            if (state.detailLoading) {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                Column(
                    Modifier.fillMaxSize().padding(padding).padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        if (state.detailPermissionDenied) {
                            "Let's check job access."
                        } else {
                            "I couldn't read this backup job."
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (state.detailPermissionDenied) {
                            "Upstream checks Sys.Audit at / for job details. Keep your read-only setup; Proxmie does not request more access to fill this screen."
                        } else {
                            state.detailFailure ?: "The backup job could not be read. Refresh this screen and try again."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            return@Scaffold
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                job.id,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                job.node ?: "All nodes",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.detailLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.detailFailure?.let { message ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Not current", style = MaterialTheme.typography.titleSmall)
                        Text(message, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (job.enabled) "Enabled" else "Disabled",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    BackupJobLines(job)
                }
            }
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Read-only view", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Editing a backup job is not ported yet. This screen reads the schedule and never changes it.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (job.rootOnlyScript) {
                        Text(
                            "This job uses a root-only script, so its real effect cannot be verified here.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}

@FormFactorPreviews
@Composable
private fun BackupDetailPreview() {
    ProxmieTheme {
        Column(Modifier.padding(16.dp)) {
            Text("Backup job", style = MaterialTheme.typography.headlineSmall)
        }
    }
}
