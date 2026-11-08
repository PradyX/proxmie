package com.prady.proxmie.presentation.screens.operations

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.prady.proxmie.data.storage.BackupJobParser
import com.prady.proxmie.domain.storage.GuestBackupCoverage
import com.prady.proxmie.domain.storage.coverageForGuest
import com.prady.proxmie.domain.storage.timestampLabel
import com.prady.proxmie.presentation.screens.inventory.bytes
import com.prady.proxmie.presentation.screens.storage.BackupJobsUiState
import com.prady.proxmie.presentation.theme.homeDesign
import org.koin.compose.koinInject
import kotlin.time.Instant

/** The reference's Backups panel on a guest's details page. */
@Composable
fun GuestBackupsSection(onOpen: () -> Unit, onSnapshots: (() -> Unit)? = null) {
    val design = homeDesign()
    GuestDetailPanel(title = "Backups", meta = "Archives & schedules") {
        Text(
            "Stored archives, their read status and scheduled coverage for this guest.",
            style = design.body.copy(color = design.inkMuted),
        )
        Spacer(Modifier.height(12.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GuestDetailButton(
                label = "Open backups",
                onClick = onOpen,
                leading = GuestGlyph.archive,
            )
            if (onSnapshots != null) {
                GuestTextAction("Snapshots & scripts", onSnapshots)
            }
        }
    }
}

/**
 * Port of Flutter's `GuestBackupsPanel`: three separate facts, always labelled
 * as such — stored archives, task results and scheduled job settings.
 */
@Composable
fun GuestBackupsDialog(
    guestId: Long,
    fresh: Boolean,
    backups: GuestBackupsUiState,
    jobs: BackupJobsUiState,
    onRefresh: () -> Unit,
    onSnapshots: () -> Unit,
    onReviewJob: (String) -> Unit,
    onAllJobs: () -> Unit,
    onDismiss: () -> Unit,
) {
    val parser = koinInject<BackupJobParser>()
    val coverage = jobs.jobs.orEmpty().coverageForGuest(guestId)
    Dialog(onDismissRequest = onDismiss) {
        Card(Modifier.fillMaxWidth().fillMaxHeight(0.92f)) {
            Column(
                Modifier
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Backups",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                Text(
                    "Backup archives and server-owned schedules for this guest. " +
                        "Open Backups and recovery to manage its snapshots.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton(onClick = onSnapshots) { Text("Snapshots") }

                Text(
                    if (backups.checkedAt == null) {
                        "Not read yet"
                    } else {
                        "${backups.files.size} visible archive" +
                            if (backups.files.size == 1) "" else "s"
                    },
                    style = MaterialTheme.typography.labelLarge,
                )
                backups.checkedAt?.let {
                    Text(
                        "Read ${it.utcLabel()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (backups.checked.isNotEmpty()) {
                    Text(
                        "Checked · ${backups.checked.joinToString(", ")}",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                if (backups.skipped.isNotEmpty()) {
                    Text(
                        "Unavailable · ${backups.skipped.joinToString(", ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(4.dp))
                OutlinedButton(
                    onClick = onRefresh,
                    enabled = backups.canRead && !backups.loading,
                ) { Text("Refresh this VM or LXC’s backups") }
                if (backups.loading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                backups.blockedReason?.let { Text(it) }
                backups.failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (backups.checkedAt != null) {
                    Spacer(Modifier.height(8.dp))
                    if (backups.files.isEmpty()) {
                        Text(
                            "No stored archive was returned for this VM or LXC. " +
                                "Proxmox can hide individual backup volumes from read-only " +
                                "roles, so this does not prove no backup exists.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        backups.files.forEachIndexed { index, file ->
                            if (index > 0) HorizontalDivider()
                            SelectionContainer {
                                Text(
                                    file.displayName,
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            }
                            Text(
                                buildList {
                                    file.createdAt?.let {
                                        add("Created ${timestampLabel(it)}")
                                    }
                                    add(
                                        "Size " + when {
                                            file.size != null -> bytes(file.size)
                                            file.approximateSize != null ->
                                                "approximately ${bytes(file.approximateSize)}"
                                            else -> "unavailable"
                                        },
                                    )
                                    add("Format ${file.format ?: "unavailable"}")
                                    add(
                                        when (file.protected) {
                                            true -> "Protected"
                                            false -> "Not protected"
                                            null -> "Protection unknown"
                                        },
                                    )
                                }.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "A VM/LXC ID can be reused after a deletion, so an old archive with " +
                        "this number may belong to an earlier guest.",
                    style = MaterialTheme.typography.bodySmall,
                )
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("Scheduled coverage", style = MaterialTheme.typography.titleMedium)
                when {
                    jobs.blockedReason != null -> Text(
                        "${jobs.blockedReason} Coverage stays unknown rather than " +
                            "“not scheduled”.",
                    )
                    jobs.loading && jobs.checkedAt == null -> Text(
                        "Reading the server’s backup jobs…",
                    )
                    coverage.isEmpty() -> Text(
                        "No visible backup job includes this VM or LXC. " +
                            if (jobs.checkedAt == null) {
                                "Job visibility has not been read yet."
                            } else {
                                "Missing job visibility means coverage is unknown, " +
                                    "not that nothing is scheduled."
                            },
                    )
                    else -> coverage.forEach { job ->
                        CoverageRow(job = job, parser = parser, onReviewJob = onReviewJob)
                    }
                }
                if (jobs.jobs?.isNotEmpty() == true || jobs.checkedAt != null) {
                    TextButton(onClick = onAllJobs) { Text("All backup jobs") }
                }
                if (!fresh) {
                    Text(
                        "Refresh the VM or LXC first: the covered node and its storage " +
                            "are rechecked from a current read.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun CoverageRow(
    job: GuestBackupCoverage,
    parser: BackupJobParser,
    onReviewJob: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (job.enabled) "Enabled" else "Disabled",
                style = MaterialTheme.typography.labelSmall,
                color = if (job.enabled) Color.Unspecified else MaterialTheme.colorScheme.error,
            )
            Text(job.jobId, style = MaterialTheme.typography.bodyMedium)
        }
        Text(
            "${parser.explain(job.schedule)} · ${job.schedule} · ${job.storage}",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(job.reason, style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { onReviewJob(job.jobId) }) { Text("Review this job") }
    }
}

private fun Instant.utcLabel(): String =
    toString().substringBefore('.').removeSuffix("Z").replace('T', ' ') + " UTC"
