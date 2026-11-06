package com.prady.proxmie.domain.companion

import kotlinx.serialization.Serializable
import kotlin.time.Instant

/**
 * What the app observed when Home was last opened, 1:1 with Flutter's
 * `VisitSnapshot`. Only evidence the app actually collected is stored; a
 * missing metric stays missing rather than becoming zero.
 *
 * The document keeps ISO-8601 strings so it round-trips Flutter's stored
 * shape exactly; parsing rejects a snapshot that cannot be read whole instead
 * of half-guessing it.
 */
data class VisitSnapshot(
    val checkedAt: Instant,
    val running: Int,
    val stopped: Int,
    val offlineNodes: Int,
    val backupOutcome: String? = null,
    val backupAt: Instant? = null,
    val monitoredNodes: Int = 0,
    val journalFindings: Int = 0,
) {
    fun toStored(): StoredVisitSnapshot = StoredVisitSnapshot(
        checkedAt = checkedAt.toString(),
        running = running,
        stopped = stopped,
        offlineNodes = offlineNodes,
        backupOutcome = backupOutcome,
        backupAt = backupAt?.toString(),
        monitoredNodes = monitoredNodes,
        journalFindings = journalFindings,
    )

    companion object {
        val BackupOutcomes = setOf("running", "succeeded", "warning", "failed", "unknown")

        fun fromStored(stored: StoredVisitSnapshot): VisitSnapshot? {
            val checkedAt = instantOrNull(stored.checkedAt) ?: return null
            if (stored.running < 0 || stored.stopped < 0 || stored.offlineNodes < 0) {
                return null
            }
            val outcome = stored.backupOutcome
            if (outcome != null && outcome !in BackupOutcomes) return null
            val backupAt = stored.backupAt?.let { instantOrNull(it) ?: return null }
            return VisitSnapshot(
                checkedAt = checkedAt,
                running = stored.running,
                stopped = stored.stopped,
                offlineNodes = stored.offlineNodes,
                backupOutcome = outcome,
                backupAt = backupAt,
                monitoredNodes = stored.monitoredNodes.takeIf { it >= 0 } ?: 0,
                journalFindings = stored.journalFindings.takeIf { it >= 0 } ?: 0,
            )
        }

        private fun instantOrNull(value: String): Instant? =
            runCatching { Instant.parse(value) }.getOrNull()
    }
}

@Serializable
data class StoredVisitSnapshot(
    val checkedAt: String,
    val running: Int,
    val stopped: Int,
    val offlineNodes: Int,
    val backupOutcome: String? = null,
    val backupAt: String? = null,
    val monitoredNodes: Int = 0,
    val journalFindings: Int = 0,
)

/**
 * Plain-language change lines between two visits. Only deltas both snapshots
 * actually measured are described; everything else is silence. Ported
 * exactly from Flutter's `describeVisitChanges`, including its four-line cap.
 */
fun describeVisitChanges(previous: VisitSnapshot, current: VisitSnapshot): List<String> {
    val lines = mutableListOf<String>()

    fun delta(
        before: Int,
        after: Int,
        upOne: String,
        upMany: String,
        downOne: String,
        downMany: String,
    ) {
        val change = after - before
        when {
            change > 0 -> lines += if (change == 1) upOne else "$change $upMany"
            change < 0 -> {
                val magnitude = -change
                lines += if (magnitude == 1) downOne else "$magnitude $downMany"
            }
        }
    }

    // Counts, not events: a guest that started shows as one more running and
    // one fewer stopped, never as two separate stories.
    delta(
        previous.running,
        current.running,
        "1 more guest running",
        "more guests running",
        "1 fewer guest running",
        "fewer guests running",
    )
    delta(
        previous.stopped,
        current.stopped,
        "1 more guest stopped",
        "more guests stopped",
        "1 fewer guest stopped",
        "fewer guests stopped",
    )
    delta(
        previous.offlineNodes,
        current.offlineNodes,
        "1 more node is not online",
        "more nodes are not online",
        "1 node is back online",
        "nodes are back online",
    )

    val previousBackupAt = previous.backupAt
    val currentBackupAt = current.backupAt
    when {
        current.backupOutcome == null && previous.backupOutcome != null ->
            lines += "Backup evidence is no longer visible"
        previousBackupAt == null && currentBackupAt != null ->
            lines += "First backup evidence appeared (${outcomeLabel(current)})"
        previousBackupAt != null && currentBackupAt != null &&
            currentBackupAt > previousBackupAt ->
            lines += "New backup: ${outcomeLabel(current)}"
    }

    val monitoredChange = current.monitoredNodes - previous.monitoredNodes
    val monitoredLabel = if (current.monitoredNodes == 1) {
        "1 node"
    } else {
        "${current.monitoredNodes} nodes"
    }
    if (monitoredChange > 0) {
        lines += "Node journals now monitored on $monitoredLabel"
    } else if (monitoredChange < 0) {
        lines += "Journal monitoring is back to $monitoredLabel"
    }
    val findingsChange = current.journalFindings - previous.journalFindings
    if (findingsChange == 1) {
        lines += "1 new journal finding"
    } else if (findingsChange > 1) {
        lines += "$findingsChange new journal findings"
    }

    return lines.take(4)
}

private fun outcomeLabel(snapshot: VisitSnapshot): String = when (snapshot.backupOutcome) {
    "running" -> "running"
    "succeeded" -> "finished OK"
    "warning" -> "finished with warnings"
    "failed" -> "failed"
    else -> "outcome unknown"
}
