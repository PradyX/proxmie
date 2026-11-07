package com.prady.proxmie.domain.notifications

import com.prady.proxmie.domain.companion.BackupEvidence
import com.prady.proxmie.domain.companion.BriefBackupTask
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.NodeStatus
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Flutter's backup-age expectations: only the guests the user selected are
 * judged, and only against successful tasks naming that exact guest ID on its
 * own node inside the selected interval.
 *
 * A guest with a matching task is [AlertCode.BackupRecent]. Without one it is
 * [AlertCode.BackupOverdue] only when the evidence is strong enough to say so:
 * no ambiguous task in the window, a complete inventory, every visible node
 * online, and a fully drained coverage window that reaches back past the
 * cutoff and was read within the freshness bound. Anything less is
 * [AlertCode.BackupAgeUnknown]; missing history never means no backup.
 */
fun backupAgeObservations(
    connectionId: String,
    inventory: LiveInventory,
    preferences: NotificationPreferences,
    evidence: BackupEvidence,
    now: Instant,
): List<AlertObservation> {
    val policy = preferences.health.normalised()
    if (policy.protectedGuests.isEmpty()) return emptyList()
    val cutoff = now - policy.backupAgeDays.days

    // A task this old cannot be used either way while its shape is unclear:
    // an unattributed VM job, an unknown outcome or a success without an end
    // time would make "overdue" a claim the evidence cannot support.
    val ambiguous = evidence.tasks.any { task ->
        task.startedAt >= cutoff &&
            (task.guestId == null ||
                task.result == "unknown" ||
                (task.result == "succeeded" && task.endedAt() == null))
    }
    val enough = !ambiguous &&
        !inventory.partial &&
        inventory.nodes.isNotEmpty() &&
        inventory.nodes.all { node ->
            node.status == NodeStatus.online &&
                evidence.coverage.any { coverage ->
                    coverage.node == node.name &&
                        coverage.complete &&
                        coverage.from?.let { it <= cutoff } == true &&
                        coverage.through?.let { now - it <= CoverageFreshness } == true
                }
        }

    return inventory.guests
        .asSequence()
        .filter { !it.template && it.routeId in policy.protectedGuests }
        .map { guest ->
            val successful = evidence.tasks.any { task ->
                task.guestId == guest.id &&
                    task.node == guest.node &&
                    task.result == "succeeded" &&
                    task.endedAt()?.let { it >= cutoff } == true
            }
            val code = when {
                successful -> AlertCode.BackupRecent
                enough -> AlertCode.BackupOverdue
                else -> AlertCode.BackupAgeUnknown
            }
            AlertObservation.Health(
                key = "age:$connectionId:${guest.routeId}",
                code = code,
                subject = guest.name,
                detail = when (code) {
                    AlertCode.BackupRecent ->
                        "${guest.name} has a successful task inside the last " +
                            "${policy.backupAgeDays} " +
                            (if (policy.backupAgeDays == 1) "day" else "days") +
                            ". This is task evidence, not a restore check."
                    AlertCode.BackupOverdue ->
                        "No successful task naming ${guest.name} was visible inside " +
                            "the last ${policy.backupAgeDays} " +
                            (if (policy.backupAgeDays == 1) "day" else "days") +
                            ". The task window was fully readable; this is guidance, " +
                            "not proof that no backup file exists."
                    else ->
                        "Permissions, unread pages, ambiguous tasks or missing " +
                            "evidence limit what can be said about ${guest.name}. " +
                            "Missing history does not mean no backup."
                },
                observedAt = now,
                initialCode = AlertCode.BackupAgeUnknown,
                initialEvent = true,
                confirmations = policy.samples,
            )
        }
        .toList()
}

private fun BriefBackupTask.endedAt(): Instant? =
    durationSeconds?.takeIf { it >= 0 }?.let { startedAt + it.seconds }

private val CoverageFreshness = 3.minutes
