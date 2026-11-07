package com.prady.proxmie.domain.companion

import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.NodeStatus
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * The Home lab brief, 1:1 with Flutter's `lab_brief.dart`: every entry is
 * assembled from evidence the app already collected, carries its provenance,
 * and links to the screen where that evidence lives. Nothing here runs a new
 * read, and no entry claims a clean bill of health its source cannot prove.
 */
data class BriefJournalSource(
    val node: String,
    /** True only when a bounded read answered for this node. */
    val monitored: Boolean,
    /** Grouped finding count from the node's last bounded read. */
    val findings: Int,
    val permissionChecked: Boolean = false,
    val checkedAt: Instant? = null,
)

enum class BriefKind { changes, backup, attention, journal }

/** Where a brief line's evidence lives, so "See details" can open it. */
enum class BriefTarget { storage, nodes, guests }

data class BriefEntry(
    val kind: BriefKind,
    val headline: String,
    val detail: String,
    /** The full "Why am I seeing this?" explanation, shown verbatim. */
    val why: String,
    val target: BriefTarget? = null,
    /** True when the source was not fresh at brief time. */
    val lastKnown: Boolean = false,
    val checkedAt: Instant? = null,
)

data class LabBrief(
    val generatedAt: Instant,
    val entries: List<BriefEntry>,
) {
    val isEmpty: Boolean get() = entries.isEmpty()
}

/** One already-collected backup task, enough for the brief's backup line. */
data class BriefBackupTask(
    val startedAt: Instant,
    val node: String,
    val result: String,
    val durationSeconds: Long? = null,
    val taskId: String? = null,
    val guestId: Long? = null,
)

data class BriefBackupCoverage(
    val complete: Boolean,
    /** The node this history window belongs to, when the reader audited one. */
    val node: String? = null,
    /** Oldest task start the bounded window reached, when known. */
    val from: Instant? = null,
    /** End of the audited window; never later than the evidence's check time. */
    val through: Instant? = null,
)

/**
 * Builds the brief from collected evidence only. The backup window is a day;
 * missing evidence inside it is unknown, never proof of none. Journal
 * coverage is exactly what the user has read on node screens — nodes that
 * were never read are "not monitored", never "zero errors".
 */
fun buildLabBrief(
    inventory: LiveInventory?,
    inventoryFresh: Boolean = false,
    backupTasks: List<BriefBackupTask> = emptyList(),
    backupCoverage: List<BriefBackupCoverage> = emptyList(),
    backupCheckedAt: Instant? = null,
    backupFresh: Boolean = false,
    journalSources: List<BriefJournalSource> = emptyList(),
    previousVisit: VisitSnapshot? = null,
    currentVisit: VisitSnapshot? = null,
    now: Instant,
): LabBrief {
    val entries = mutableListOf<BriefEntry>()

    if (previousVisit != null && currentVisit != null) {
        val changes = describeVisitChanges(previousVisit, currentVisit)
        if (changes.isNotEmpty()) {
            entries += BriefEntry(
                kind = BriefKind.changes,
                headline = "Since your last visit (${clock(previousVisit.checkedAt)})",
                detail = changes.joinToString(" · "),
                why = "Compares only what this app observed when you last opened " +
                    "Home (${clock(previousVisit.checkedAt)}) with what it observes " +
                    "now. Anything the app could not see at either visit is not " +
                    "part of this line, and none of it is a claim that nothing " +
                    "else happened in between.",
                lastKnown = true,
                checkedAt = previousVisit.checkedAt,
            )
        }
    }

    if (backupCheckedAt != null) {
        val windowStart = now - 24.hours
        val recent = backupTasks
            .filter { it.startedAt > windowStart }
            .sortedByDescending { it.startedAt }
        val partialCoverage = backupCoverage.any { !it.complete }
        val route = BriefTarget.storage
        if (recent.isEmpty()) {
            entries += BriefEntry(
                kind = BriefKind.backup,
                headline = "No backup evidence in the last day",
                detail = "Coverage for this window is unknown. Missing evidence " +
                    "is not evidence of absence.",
                why = "Assembled from backup task evidence the app already read " +
                    "on ${clock(backupCheckedAt)} with a bounded 24-hour window. " +
                    "The window holds what the server exposed to this sign-in; a " +
                    "missing result is unknown, not proof of none.",
                target = route,
                lastKnown = !backupFresh || partialCoverage,
                checkedAt = backupCheckedAt,
            )
        } else {
            val latest = recent.first()
            val rawDuration = latest.durationSeconds
            val duration = rawDuration?.takeIf { it >= 0 }
            val suffix = when (latest.result) {
                "running" -> "Backup running"
                "succeeded" -> "Backup finished OK"
                "warning" -> "Backup finished with warnings"
                "failed" -> "Backup failed"
                else -> "Backup outcome unknown"
            }
            val extras = buildList {
                add("node ${latest.node}")
                duration?.let { add(durationText(it)) }
                if (partialCoverage) add("coverage partial")
            }.joinToString(" · ")
            entries += BriefEntry(
                kind = BriefKind.backup,
                headline = suffix,
                detail = extras.ifEmpty { "From the server’s task evidence" },
                why = "The newest backup task in the last 24 hours of the " +
                    "evidence the app already read on ${clock(backupCheckedAt)}. " +
                    "Older tasks, nodes without coverage, or tasks this sign-in " +
                    "cannot see are not part of this line.",
                target = route,
                lastKnown = !backupFresh || partialCoverage,
                checkedAt = backupCheckedAt,
            )
            val failed = recent.count {
                it.result == "failed" || it.result == "warning"
            }
            if (failed > 1) {
                entries += BriefEntry(
                    kind = BriefKind.backup,
                    headline = "$failed more backup tasks ended with warnings or failures",
                    detail = "All within the last day · open storage for the list",
                    why = "Counted from the same bounded evidence window as the " +
                        "line above; grouped so repeated outcomes stay low-noise.",
                    target = route,
                    lastKnown = !backupFresh || partialCoverage,
                    checkedAt = backupCheckedAt,
                )
            }
        }
    }

    if (inventory != null) {
        val offline = inventory.nodes.count { it.status != NodeStatus.online }
        val flagged = inventory.guests
            .filter {
                !it.template &&
                    it.status == GuestStatus.running &&
                    (it.metrics.memoryFraction ?: 0.0) >= 0.85
            }
            .sortedByDescending { it.metrics.memoryFraction ?: 0.0 }
        val checkedAt = inventory.checkedAt
        val lastKnown = !inventoryFresh
        if (offline > 0 || flagged.isNotEmpty()) {
            val parts = buildList {
                if (offline > 0) add("$offline ${if (offline == 1) "node" else "nodes"} not online")
                if (flagged.isNotEmpty()) {
                    add(
                        "${flagged.size} ${if (flagged.size == 1) "guest" else "guests"} " +
                            "at high memory",
                    )
                }
            }
            entries += BriefEntry(
                kind = BriefKind.attention,
                headline = parts.joinToString(" · "),
                detail = if (flagged.isEmpty()) {
                    "Open Nodes to inspect the affected hosts"
                } else {
                    "Highest: ${flagged.first().name} · open Guests for the list"
                },
                why = "From the inventory the app read on ${clock(checkedAt)}. " +
                    "Memory flags at 85% or above are a heads-up, not a diagnosis; " +
                    "a node that is simply not visible to this sign-in is not " +
                    "counted as offline.",
                target = if (flagged.isEmpty()) BriefTarget.nodes else BriefTarget.guests,
                lastKnown = lastKnown,
                checkedAt = checkedAt,
            )
        } else if (inventoryFresh) {
            entries += BriefEntry(
                kind = BriefKind.attention,
                headline = "All visible nodes online, no flagged guests",
                detail = "${inventory.running} running · ${inventory.stopped} " +
                    "stopped · from the latest read",
                why = "From the latest inventory read on ${clock(checkedAt)}. " +
                    "This describes what the server reported to this sign-in; " +
                    "memory flags apply at 85% or above and are a heads-up, not a " +
                    "diagnosis. Guests or nodes outside its permissions are not " +
                    "part of it.",
                target = BriefTarget.nodes,
                lastKnown = lastKnown,
                checkedAt = checkedAt,
            )
        }
    }

    val monitored = journalSources.filter { it.monitored }
    if (monitored.isEmpty()) {
        val configured = journalSources.any { it.permissionChecked }
        entries += BriefEntry(
            kind = BriefKind.journal,
            headline = "Node journals are not monitored yet",
            detail = if (configured) {
                "Open a node’s View journal card to run a bounded read"
            } else {
                "Open a node and use View journal to start a bounded read"
            },
            why = "Journal findings only exist for nodes whose bounded read you " +
                "triggered from node screens. Nodes you have not read are not " +
                "monitored — that is never a report of zero errors.",
            target = BriefTarget.nodes,
            lastKnown = true,
        )
    } else {
        val total = monitored.sumOf { it.findings }
        val newestChecked = monitored.mapNotNull { it.checkedAt }.maxOrNull()
        val stale = newestChecked == null || now - newestChecked > 30.minutes
        entries += BriefEntry(
            kind = BriefKind.journal,
            headline = if (total == 0) {
                "No reviewed journal findings on ${monitored.size} " +
                    "${if (monitored.size == 1) "node" else "nodes"}"
            } else {
                "$total journal ${if (total == 1) "finding" else "findings"} on " +
                    "${monitored.size} ${if (monitored.size == 1) "node" else "nodes"}"
            },
            detail = "Bounded recent reads · open a node’s journal for details",
            why = "Accounts come from the bounded journal reads shown on node " +
                "screens. Nodes without a read are not monitored; findings group " +
                "repeated messages and none of this claims the logs contain " +
                "nothing else.",
            target = BriefTarget.nodes,
            lastKnown = stale,
            checkedAt = newestChecked,
        )
    }

    return LabBrief(generatedAt = now, entries = entries)
}

/** UTC clock label; the shared layer has no platform time-zone formatter. */
fun clock(instant: Instant): String {
    val text = instant.toString()
    val start = text.indexOf('T')
    if (start < 0 || text.length < start + 6) return text
    return text.substring(start + 1, start + 6)
}

private fun durationText(seconds: Long): String {
    if (seconds < 60) return "${seconds}s"
    val minutes = seconds / 60
    val rest = seconds % 60
    return "${minutes}m${rest.toString().padStart(2, '0')}s"
}
