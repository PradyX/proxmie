package com.prady.proxmie.domain.notifications

import com.prady.proxmie.domain.companion.BackupEvidence
import com.prady.proxmie.domain.companion.BriefBackupTask
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/**
 * Backup observations for the notification timeline. Flutter distinguishes
 * running, successful, warning, failed and unknown task results, and records
 * coverage separately because a bounded task list is not proof that no backup
 * exists. Tasks come from `/cluster/tasks`; coverage comes from the bounded
 * per-node audit in [com.prady.proxmie.data.companion.BackupCoverageAuditor],
 * so an unreadable node never becomes a clean bill of health.
 */
fun backupObservations(
    connectionId: String,
    evidence: BackupEvidence,
    window: Duration = 24.hours,
): List<AlertObservation> {
    val observations = mutableListOf<AlertObservation>()
    if (evidence.fresh) {
        val cutoff = evidence.checkedAt - window
        evidence.tasks
            .asSequence()
            .filter { it.startedAt > cutoff }
            .sortedByDescending { it.startedAt }
            .forEach { task ->
                val identity = task.taskId ?: "${task.startedAt}:${task.node}"
                observations += AlertObservation.Occurrence(
                    key = "backup:${connectionId}:${identity}:${task.result}",
                    code = task.alertCode,
                    subject = task.guestId?.let { "VM/LXC $it on ${task.node}" }
                        ?: "Backup on ${task.node}",
                    detail = task.detail,
                    observedAt = task.startedAt,
                )
            }
    }

    val complete = evidence.fresh &&
        evidence.coverage.isNotEmpty() &&
        evidence.coverage.all { it.complete }
    observations += AlertObservation.Condition(
        key = "backup-coverage:$connectionId",
        code = AlertCode.BackupCoverageUnknown,
        subject = "Backup history",
        detail = if (complete) {
            "The recent backup task history for this connection is fully readable."
        } else {
            "Only part of this connection's backup task history was readable. " +
                "Missing evidence is not proof that no backup exists."
        },
        observedAt = evidence.checkedAt,
        active = !complete,
    )
    return observations
}

private val BriefBackupTask.alertCode: AlertCode
    get() = when (result) {
        "running" -> AlertCode.BackupStarted
        "succeeded" -> AlertCode.BackupSucceeded
        "warning" -> AlertCode.BackupWarning
        "failed" -> AlertCode.BackupFailed
        else -> AlertCode.BackupUnknown
    }

private val BriefBackupTask.detail: String
    get() = buildList {
        add(
            when (result) {
                "running" -> "Running"
                "succeeded" -> "Finished OK"
                "warning" -> "Finished with warnings"
                "failed" -> "Failed"
                else -> "Outcome unknown"
            },
        )
        add(node)
        durationSeconds?.let { add(durationLabel(it)) }
    }.joinToString(" · ")

private fun durationLabel(seconds: Long): String {
    if (seconds < 60) return "${seconds}s"
    val minutes = seconds / 60
    val rest = seconds % 60
    if (minutes < 60) return "${minutes}m${rest.toString().padStart(2, '0')}s"
    return "${minutes / 60}h ${minutes % 60}m"
}
