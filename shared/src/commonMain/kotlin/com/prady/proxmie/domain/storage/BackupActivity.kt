package com.prady.proxmie.domain.storage

import kotlin.time.Duration
import kotlin.time.Instant

/** What the server's task cache says happened; never inferred from a filename. */
enum class BackupActivityOutcome {
    reportedOk,
    reportedWarning,
    reportedError,
    running,
    unknown,
}

/**
 * One `vzdump` task from `cluster/tasks`. Only the fields Flutter keeps are
 * modelled: the raw user field, task logs and raw error text never enter this
 * object.
 */
data class BackupActivity(
    val taskId: String,
    val node: String,
    val outcome: BackupActivityOutcome,
    val guestId: Long? = null,
    val startedAt: Instant? = null,
    val endedAt: Instant? = null,
) {
    val duration: Duration?
        get() {
            val start = startedAt ?: return null
            val end = endedAt ?: return null
            if (end < start) return null
            return end - start
        }
}

/** A list read plus how many rows/fields were unreadable, so partial is visible. */
data class BackupActivityReport(
    val activities: List<BackupActivity>,
    val skippedRows: Int = 0,
    val invalidFields: Int = 0,
) {
    val partial: Boolean get() = skippedRows > 0 || invalidFields > 0
    val completeCount: Int get() = activities.count { it.outcome == BackupActivityOutcome.reportedOk }
}

/** One bounded node task page, with its raw row count for cursor paging. */
data class BackupTaskPage(
    val tasks: List<BackupActivity>,
    val rowCount: Int,
    val partial: Boolean,
)

/**
 * The exact request Flutter's `backupTasks` reader makes. Kept separate from
 * the UI so the method and path can be asserted without a live server.
 */
data class BackupActivityRequest(val method: String, val path: String)

object BackupActivityRequests {
    fun list(): BackupActivityRequest = BackupActivityRequest(
        method = "GET",
        path = "cluster/tasks",
    )
}

/** The list's local view controls. Filtering is pure, never done in a composable. */
enum class BackupActivityFilter(val label: String) {
    all("All"),
    problems("Problems"),
    running("Running"),
    complete("Reported OK"),
    ;

    fun matches(activity: BackupActivity): Boolean = when (this) {
        all -> true
        problems -> activity.outcome == BackupActivityOutcome.reportedWarning ||
            activity.outcome == BackupActivityOutcome.reportedError ||
            activity.outcome == BackupActivityOutcome.unknown
        running -> activity.outcome == BackupActivityOutcome.running
        complete -> activity.outcome == BackupActivityOutcome.reportedOk
    }
}

fun List<BackupActivity>.filteredBy(selection: BackupActivityFilter): List<BackupActivity> =
    filter { selection.matches(it) }

/** A date heading in UTC, because the port has no platform timezone formatter. */
data class BackupActivityDay(
    val label: String,
    val activities: List<BackupActivity>,
)

fun List<BackupActivity>.groupedByUtcDay(): List<BackupActivityDay> {
    val groups = linkedMapOf<String, MutableList<BackupActivity>>()
    for (activity in this) {
        val label = activity.startedAt?.let(::utcDayLabel) ?: "Start unavailable"
        groups.getOrPut(label) { mutableListOf() }.add(activity)
    }
    return groups.map { (label, activities) -> BackupActivityDay(label, activities) }
}

/** Fixed labels and formatting; all of this is unit-tested rather than in Compose. */
object BackupActivityLabels {
    const val defaultLimit: Int = 10

    fun status(outcome: BackupActivityOutcome): String = when (outcome) {
        BackupActivityOutcome.reportedOk -> "Reported OK"
        BackupActivityOutcome.reportedWarning -> "Reported warnings"
        BackupActivityOutcome.reportedError -> "Reported error"
        BackupActivityOutcome.running -> "Reported running"
        BackupActivityOutcome.unknown -> "Outcome unavailable"
    }

    fun title(guestName: String?, guestId: Long?): String = when {
        guestName != null -> "Backup · $guestName"
        guestId != null -> "Backup · VM/LXC $guestId"
        else -> "Backup task"
    }

    fun timing(activity: BackupActivity): String {
        val start = activity.startedAt ?: return "${activity.node} · Start unavailable"
        val startLabel = timestampLabel(start.toEpochMilliseconds() / 1000)
        val endLabel = activity.endedAt?.let(::utcClock) ?: "end unavailable"
        return "${activity.node} · $startLabel → $endLabel"
    }

    fun duration(duration: Duration?): String {
        if (duration == null) return "Duration unavailable"
        val totalSeconds = duration.inWholeSeconds.coerceAtLeast(0)
        val days = totalSeconds / 86_400
        val hours = totalSeconds % 86_400 / 3_600
        val minutes = totalSeconds % 3_600 / 60
        val seconds = totalSeconds % 60
        return when {
            days > 0 -> "${days}d ${hours}h"
            hours > 0 -> "${hours}h ${minutes.toString().padStart(2, '0')}m"
            minutes > 0 -> "${minutes}m ${seconds.toString().padStart(2, '0')}s"
            else -> "${seconds}s"
        }
    }

    fun readAt(checkedAt: Instant?): String =
        checkedAt?.let { timestampLabel(it.toEpochMilliseconds() / 1000) } ?: "not read yet"

    fun shown(limit: Int, total: Int): Int = limit.coerceIn(0, total)

    fun nextLimit(limit: Int): Int = limit + defaultLimit
}

fun utcDayLabel(instant: Instant): String {
    val date = instant.toString().substringBefore('T')
    val parts = date.split('-')
    if (parts.size != 3) return date
    val month = parts[1].toIntOrNull()?.let { MONTHS.getOrNull(it - 1) } ?: return date
    return "${parts[2]} $month ${parts[0]}"
}

private fun utcClock(instant: Instant): String {
    val time = instant.toString().substringAfter('T').substringBefore('.').removeSuffix("Z")
    return "$time UTC"
}

private val MONTHS = listOf(
    "Jan", "Feb", "Mar", "Apr", "May", "Jun",
    "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
)
