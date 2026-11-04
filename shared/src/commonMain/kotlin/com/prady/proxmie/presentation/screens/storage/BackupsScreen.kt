package com.prady.proxmie.presentation.screens.storage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.storage.BackupJobParser
import com.prady.proxmie.domain.storage.BackupActivity
import com.prady.proxmie.domain.storage.BackupActivityFilter
import com.prady.proxmie.domain.storage.BackupActivityLabels
import com.prady.proxmie.domain.storage.BackupActivityOutcome
import com.prady.proxmie.domain.storage.BackupJob
import com.prady.proxmie.domain.storage.filteredBy
import com.prady.proxmie.domain.storage.groupedByUtcDay
import com.prady.proxmie.domain.storage.timestampLabel
import com.prady.proxmie.presentation.components.CompanionPanel
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.viewmodel.koinViewModel

/**
 * Backups and recovery: the cluster's server-owned schedules, read-only. The
 * screen says what it cannot see: permissions or an empty answer mean coverage
 * is unknown, never that nothing is scheduled.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupsScreen(
    onBack: () -> Unit,
    onJobClick: (String) -> Unit,
    onNewJob: () -> Unit,
    viewModel: BackupJobsViewModel = koinViewModel(),
    activityViewModel: BackupActivityViewModel = koinViewModel(),
    taskLogViewModel: TaskLogViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val activity by activityViewModel.state.collectAsStateWithLifecycle()
    val taskLog by taskLogViewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        viewModel.refresh()
        activityViewModel.refresh()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Backups and recovery") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    TextButton(onClick = {
                        viewModel.refresh()
                        activityViewModel.refresh()
                    }) { Text("Refresh") }
                },
            )
        },
    ) { padding ->
        BackupsContent(
            state = state,
            activity = activity,
            onRefresh = viewModel::refresh,
            onRefreshActivity = activityViewModel::refresh,
            onJobClick = onJobClick,
            onNewJob = onNewJob,
            onOpenTaskLog = taskLogViewModel::open,
            modifier = Modifier.padding(padding),
        )
        if (taskLog.visible) {
            TaskLogDialog(
                state = taskLog,
                onRefresh = taskLogViewModel::refresh,
                onLoadMore = taskLogViewModel::loadMore,
                onDismiss = taskLogViewModel::close,
            )
        }
    }
}

@Composable
fun BackupsContent(
    state: BackupJobsUiState,
    onRefresh: () -> Unit,
    onJobClick: (String) -> Unit,
    onNewJob: () -> Unit,
    activity: BackupActivityUiState = BackupActivityUiState(),
    onRefreshActivity: () -> Unit = {},
    onOpenTaskLog: (String, String, String) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Backups and recovery",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "Guest snapshots, stored backups, recovery and server-owned schedules.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            BackupActivityPanel(
                state = activity,
                onRefresh = onRefreshActivity,
                onOpenTaskLog = onOpenTaskLog,
            )
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Reading jobs needs Sys.Audit at /. Editing one needs Sys.Modify at /, plus Datastore.Allocate on the current or new destination, which is broader than a guest-only role. Proxmie never changes ACLs and never recommends blanket Administrator access.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "Only jobs with a modern calendar schedule are listed. A job that uses legacy starttime/dow fields stays untouched in Proxmox and is not shown here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    state.checkedAt?.let {
                        Text(
                            "Read ${it.toString().substringBefore('.').removeSuffix("Z").replace('T', ' ')} UTC · " +
                                "${state.jobs?.size ?: 0} visible job${if ((state.jobs?.size ?: 0) == 1) "" else "s"}",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onRefresh,
                            enabled = state.blockedReason == null && !state.loading,
                        ) { Text("Refresh jobs") }
                        OutlinedButton(onClick = onNewJob) { Text("New backup job") }
                    }
                    if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
        state.blockedReason?.let { reason ->
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Jobs are not readable right now.", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "$reason Missing visibility means coverage is unknown, not that nothing is scheduled.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
        state.failure?.let { failure ->
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            when {
                                state.permissionDenied -> "Let's check job access."
                                state.stale -> "Backup data is not current."
                                else -> "I couldn't read the backup jobs."
                            },
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            if (state.permissionDenied) {
                                "Upstream checks Sys.Audit at / for the job list and details. Keep your read-only setup; Proxmie does not request more access to fill this screen."
                            } else {
                                failure
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
        if (state.skippedRows > 0) {
            item {
                Text(
                    "Partial read · ${state.skippedRows} job row(s) could not be read and are left out, not shown as absent.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        val jobs = state.jobs.orEmpty()
        if (state.checkedAt != null && jobs.isEmpty() && state.failure == null) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("No backup jobs were returned.", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "This sign-in sees no cluster backup jobs. It may have none, or your role may hide them; an empty list never proves there are no schedules.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
        items(jobs, key = { "backup-job-${it.id}" }) { job ->
            BackupJobCard(job = job, onOpen = { onJobClick(job.id) })
        }
        if (jobs.isNotEmpty()) {
            item {
                Text(
                    "Stored archives are not proof of restorability. Coverage describes the schedule, not a completed backup.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun BackupActivityPanel(
    state: BackupActivityUiState,
    onRefresh: () -> Unit,
    onOpenTaskLog: (String, String, String) -> Unit,
) {
    var filterName by rememberSaveable { mutableStateOf(BackupActivityFilter.all.name) }
    var limit by rememberSaveable { mutableStateOf(BackupActivityLabels.defaultLimit) }
    val filter = BackupActivityFilter.entries.firstOrNull { it.name == filterName }
        ?: BackupActivityFilter.all
    LaunchedEffect(filterName) { limit = BackupActivityLabels.defaultLimit }
    val report = state.report
    val all = report?.activities.orEmpty()
    val filtered = all.filteredBy(filter)
    val visible = filtered.take(limit)
    CompanionPanel(
        title = "Recent backup activity",
        action = {
            TextButton(
                onClick = onRefresh,
                enabled = !state.loading && state.blockedReason == null,
            ) { Text("Refresh") }
        },
    ) {
        if (state.loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
        }
        if (report != null) {
            Text(
                "${report.completeCount} of ${report.activities.size} complete · read " +
                    BackupActivityLabels.readAt(state.checkedAt),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
        }
        state.blockedReason?.let { reason ->
            BackupActivityNotice(reason)
        }
        state.failure?.let { failure ->
            BackupActivityNotice(
                if (state.permissionDenied) {
                    "This activity read was denied. Sys.Audit at / allows server-wide recent activity. " +
                        "Check both read-only permission entries in Connection settings."
                } else {
                    failure
                },
            )
        }
        if (state.stale) {
            BackupActivityNotice(
                "Activity is last-known. Refresh this list before relying on its results.",
            )
        }
        if (report?.partial == true) {
            BackupActivityNotice(
                "Some activity records were invalid or incomplete. The visible list may be partial.",
            )
        }
        if (report != null && all.isEmpty()) {
            BackupActivityNotice(
                "No recent backup tasks were returned. Older tasks or tasks hidden by permissions may still exist.",
            )
        }
        if (report == null && state.failure == null && state.blockedReason == null && !state.loading) {
            BackupActivityNotice("Activity has not been read yet.")
        }
        if (all.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BackupActivityFilter.entries.forEach { option ->
                    FilterChip(
                        selected = filter == option,
                        onClick = { filterName = option.name },
                        label = { Text(option.label) },
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }
        if (report != null && all.isNotEmpty() && filtered.isEmpty()) {
            BackupActivityNotice("No activity matches the ${filter.label.lowercase()} filter.")
        }
        for ((groupIndex, day) in visible.groupedByUtcDay().withIndex()) {
            if (groupIndex > 0) Spacer(Modifier.height(12.dp))
            Text(
                day.label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            for ((index, task) in day.activities.withIndex()) {
                if (index > 0) HorizontalDivider()
                BackupActivityRow(
                    activity = task,
                    onOpenLog = {
                        onOpenTaskLog(
                            task.node,
                            task.taskId,
                            BackupActivityLabels.title(null, task.guestId),
                        )
                    },
                )
            }
        }
        if (filtered.size > limit) {
            TextButton(
                onClick = { limit = BackupActivityLabels.nextLimit(limit) },
            ) {
                Text(
                    "Show more · ${BackupActivityLabels.shown(limit, filtered.size)} of ${filtered.size}",
                )
            }
        }
        if (report != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Server-wide recent tasks · read ${BackupActivityLabels.readAt(state.checkedAt)} · " +
                    "not a complete history or a list of restorable files.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BackupActivityRow(
    activity: BackupActivity,
    onOpenLog: () -> Unit,
) {
    val statusColor = when (activity.outcome) {
        BackupActivityOutcome.reportedOk -> MaterialTheme.colorScheme.primary
        BackupActivityOutcome.reportedWarning,
        BackupActivityOutcome.running,
        -> MaterialTheme.colorScheme.tertiary
        BackupActivityOutcome.reportedError -> MaterialTheme.colorScheme.error
        BackupActivityOutcome.unknown -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                BackupActivityLabels.title(null, activity.guestId),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                BackupActivityLabels.status(activity.outcome),
                style = MaterialTheme.typography.labelSmall,
                color = statusColor,
            )
        }
        Text(
            BackupActivityLabels.timing(activity),
            style = MaterialTheme.typography.bodySmall,
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            Text(
                BackupActivityLabels.duration(activity.duration),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onOpenLog) { Text("View task log") }
        }
    }
}

@Composable
private fun BackupActivityNotice(message: String) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            message,
            modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun BackupJobCard(job: BackupJob, onOpen: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(job.id, style = MaterialTheme.typography.titleLarge)
                Text(
                    if (job.enabled) "Enabled" else "Disabled",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (job.enabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
            }
            Text(
                job.node ?: "All nodes",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (job.rootOnlyScript) {
                Text(
                    "Root-only script · editing unavailable",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            HorizontalDivider()
            BackupJobLines(job)
            OutlinedButton(onClick = onOpen) { Text("Review this job") }
        }
    }
}

/** The shared field set for the list card and the read-only detail screen. */
@Composable
internal fun BackupJobLines(job: BackupJob) {
    val parser = remember { BackupJobParser() }
    val explanation = remember(job.schedule) { parser.explain(job.schedule) }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("Schedule · ${job.schedule} — $explanation", style = MaterialTheme.typography.bodySmall)
        Text(
            when {
                !job.enabled -> "Next run · not scheduled while disabled"
                job.nextRun == null -> "Next run · the server reported no next run"
                else -> "Next run · ${timestampLabel(job.nextRun)}" +
                    (job.nextRunTimezone?.let { " · $it" } ?: "")
            },
            style = MaterialTheme.typography.bodySmall,
        )
        Text("Storage · ${job.storage}", style = MaterialTheme.typography.bodySmall)
        Text(
            "Mode · ${job.mode ?: "server default"} · Compression · ${job.compression ?: "server default"}",
            style = MaterialTheme.typography.bodySmall,
        )
        Text("Retention · ${job.retention.label}", style = MaterialTheme.typography.bodySmall)
        if (job.retentionUnsupported) {
            Text(
                "Retention uses a form this port does not rewrite; it is shown, not edited.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Text("Coverage · ${job.selectionLabel}", style = MaterialTheme.typography.bodySmall)
        job.notificationMode?.let {
            Text("Notification mode · $it", style = MaterialTheme.typography.bodySmall)
        }
        job.repeatMissed?.let {
            Text("Repeat missed · ${if (it) "yes" else "no"}", style = MaterialTheme.typography.bodySmall)
        }
        job.comment?.let {
            Text("Comment · $it", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@FormFactorPreviews
@Composable
private fun BackupsPreview() {
    ProxmieTheme {
        BackupsContent(
            state = BackupJobsUiState(),
            onRefresh = {},
            onJobClick = {},
            onNewJob = {},
        )
    }
}
