package com.prady.proxmie.domain.companion

import com.prady.proxmie.domain.storage.BackupActivityOutcome
import com.prady.proxmie.domain.storage.BackupActivityReport
import kotlin.time.Instant

/**
 * Backup evidence the brief can use, scoped to one saved connection. It is
 * built from the cluster's recent task cache — the same `/cluster/tasks`
 * source the Backups screen reads — and never invents a task or a coverage
 * claim the report did not carry.
 */
data class BackupEvidence(
    val connectionId: String,
    val checkedAt: Instant,
    val tasks: List<BriefBackupTask>,
    val coverage: List<BriefBackupCoverage>,
    val fresh: Boolean = true,
)

/** Reduces a real task report to the fields the brief already renders. */
fun BackupActivityReport.toBackupEvidence(
    connectionId: String,
    checkedAt: Instant,
    fresh: Boolean = true,
): BackupEvidence = BackupEvidence(
    connectionId = connectionId,
    checkedAt = checkedAt,
    tasks = activities.mapNotNull { activity ->
        val startedAt = activity.startedAt ?: return@mapNotNull null
        BriefBackupTask(
            startedAt = startedAt,
            node = activity.node,
            result = activity.outcome.briefResult,
            durationSeconds = activity.duration?.inWholeSeconds,
            taskId = activity.taskId,
            guestId = activity.guestId,
        )
    },
    coverage = listOf(BriefBackupCoverage(complete = !partial)),
    fresh = fresh,
)

private val BackupActivityOutcome.briefResult: String
    get() = when (this) {
        BackupActivityOutcome.reportedOk -> "succeeded"
        BackupActivityOutcome.reportedWarning -> "warning"
        BackupActivityOutcome.reportedError -> "failed"
        BackupActivityOutcome.running -> "running"
        BackupActivityOutcome.unknown -> "unknown"
    }
