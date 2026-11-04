package com.prady.proxmie.presentation.screens.journal

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.domain.connections.AuthenticationMethod
import com.prady.proxmie.domain.journal.JournalEntry
import com.prady.proxmie.domain.journal.JournalFinding
import com.prady.proxmie.domain.journal.JournalSeverity
import com.prady.proxmie.domain.journal.JournalSeverityFilter
import com.prady.proxmie.domain.journal.JournalSourceFilter
import com.prady.proxmie.domain.journal.JournalViewFilter
import com.prady.proxmie.domain.storage.timestampLabel
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.screens.connections.ApiConnectionHelpDialog
import com.prady.proxmie.presentation.theme.ProxmieTheme
import kotlin.time.Instant
import org.koin.compose.viewmodel.koinViewModel

/**
 * Bounded node journal viewer. Explicit load only — no background polling.
 * A missing Sys.Syslog permission renders as "not monitored", never as zero
 * errors. Lines are capped and control-stripped; there is no export path.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodeJournalScreen(
    node: String,
    onBack: () -> Unit,
    viewModel: NodeJournalViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var help by remember { mutableStateOf(false) }

    LaunchedEffect(node) { viewModel.load(node) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Journal · $node")
                        Text(
                            "Reviewed system log observations for this host.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    TextButton(
                        onClick = { viewModel.load(node, force = true) },
                        enabled = !state.loading,
                    ) { Text("Refresh") }
                },
            )
        },
    ) { padding ->
        NodeJournalContent(
            state = state,
            onRefresh = { viewModel.load(node, force = true) },
            onFilter = viewModel::updateFilter,
            onHelp = { help = true },
            modifier = Modifier.padding(padding),
        )
    }

    if (help) {
        ApiConnectionHelpDialog(
            method = state.authenticationMethod ?: AuthenticationMethod.apiToken,
            onDismiss = { help = false },
        )
    }
}

@Composable
fun NodeJournalContent(
    state: NodeJournalUiState,
    onRefresh: () -> Unit,
    onFilter: (JournalViewFilter) -> Unit,
    onHelp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.padding(end = 8.dp)) {
                    Text(state.statusLabel, style = MaterialTheme.typography.titleSmall)
                    Text(
                        state.checkedAt?.let {
                            "Read ${timestampLabel(it.toEpochMilliseconds() / 1000)} · " +
                                "no background polling"
                        } ?: "No journal read yet · nothing is fetched in the background",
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

        val failure = state.failure
        if (failure != null) {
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
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = onRefresh) { Text("Try again") }
                            if (failure == JournalFailure.permission) {
                                TextButton(onClick = onHelp) { Text("Why can’t I read this?") }
                            }
                        }
                    }
                }
            }
        } else {
            val kernel = state.kernelObservations
            if (kernel.isNotEmpty()) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                "Kernel journal observations · ${kernel.size}",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                "Selected kernel journal records for review. This is not a " +
                                    "complete live dmesg ring buffer and does not claim to be one.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            kernel.take(12).forEach { entry ->
                                JournalEntryRow(entry)
                            }
                            if (kernel.size > 12) {
                                Text(
                                    "${kernel.size - 12} more kernel records in the filtered " +
                                        "list below.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            if (state.findings.isNotEmpty()) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "Reviewed observations",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            state.findings.forEach { finding -> FindingRow(finding) }
                        }
                    }
                }
            }

            item { JournalFilterBar(state.filter, onFilter) }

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
                            "Times are UTC; this host's journal is read as the server reports it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (!state.loading) {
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
            }

            items(state.displayedEntries) { entry -> JournalEntryRow(entry) }

            state.overflowMessage?.let { message ->
                item {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun JournalFilterBar(
    filter: JournalViewFilter,
    onFilter: (JournalViewFilter) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = filter.search,
                onValueChange = { onFilter(filter.withSearch(it)) },
                label = { Text("Search this window") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text("Severity", style = MaterialTheme.typography.labelSmall)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                JournalSeverityFilter.entries.forEach { option ->
                    FilterChip(
                        selected = filter.severity == option,
                        onClick = { onFilter(filter.withSeverity(option)) },
                        label = { Text(option.label) },
                    )
                }
            }
            Text("Source", style = MaterialTheme.typography.labelSmall)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                JournalSourceFilter.entries.forEach { option ->
                    FilterChip(
                        selected = filter.source == option,
                        onClick = { onFilter(filter.withSource(option)) },
                        label = {
                            Text(
                                when (option) {
                                    JournalSourceFilter.all -> "All"
                                    JournalSourceFilter.kernel -> "Kernel"
                                    JournalSourceFilter.services -> "Services"
                                },
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun FindingRow(finding: JournalFinding) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                if (finding.count == 1) {
                    finding.label
                } else {
                    "${finding.label} · ${finding.count} messages"
                },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.error,
            )
            finding.last?.let {
                Text(
                    journalClock(it),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            finding.example.message,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 3,
        )
        HorizontalDivider()
    }
}

@Composable
private fun JournalEntryRow(entry: JournalEntry) {
    val color = when {
        entry.severity.isProblem -> MaterialTheme.colorScheme.error
        entry.severity == JournalSeverity.warning -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                journalClock(entry.timestamp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(entry.severity.label, style = MaterialTheme.typography.labelSmall, color = color)
            Text(
                entry.sourceLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            entry.message,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
    }
}

/** The port has no platform timezone formatter, so it says UTC explicitly. */
private fun journalClock(instant: Instant?): String {
    if (instant == null) return "time unavailable"
    val text = instant.toString()
    val date = text.substringBefore('T')
    val clock = text.substringAfter('T').substringBefore('.').removeSuffix("Z")
    return "$date $clock UTC"
}

@FormFactorPreviews
@Composable
private fun NodeJournalPreview() {
    val entries = listOf(
        JournalEntry(
            timestamp = Instant.fromEpochMilliseconds(1_762_300_000_000),
            cursor = "c1",
            message = "kernel: Out of memory: Killed process 123 (postgres)",
            severity = JournalSeverity.error,
            kernel = true,
        ),
        JournalEntry(
            timestamp = Instant.fromEpochMilliseconds(1_762_300_060_000),
            cursor = "c2",
            message = "pved[123]: starting pveproxy",
            severity = JournalSeverity.informational,
            identifier = "pved",
        ),
    )
    ProxmieTheme {
        NodeJournalContent(
            state = NodeJournalUiState(
                node = "pve",
                connectionId = "server-preview",
                entries = entries,
                findings = com.prady.proxmie.domain.journal.classifyJournal(entries),
                monitored = true,
                permissionChecked = true,
                partial = true,
                checkedAt = Instant.fromEpochMilliseconds(1_762_300_120_000),
            ),
            onRefresh = {},
            onFilter = {},
            onHelp = {},
        )
    }
}
