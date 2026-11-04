package com.prady.proxmie.domain.activity

import kotlin.time.Duration
import kotlin.time.Instant

/**
 * What the server's task cache says about one guest task. `unknown` is a real
 * state: a row that did not report a usable outcome is never treated as OK.
 */
enum class GuestActivityOutcome {
    running,
    succeeded,
    warning,
    failed,
    unknown,
}

/**
 * One guest-scoped task from `nodes/{node}/tasks`. The initiating user, raw
 * exit text, log content and PIDs are deliberately not copied.
 */
data class GuestActivityEntry(
    /** Canonical UPID identity with the initiating-user segment removed. */
    val taskId: String,
    val node: String,
    val guestId: Long,
    /** Raw Proxmox task type, for example `qmstart` or `vzdump`. */
    val type: String,
    val startedAt: Instant,
    val endedAt: Instant?,
    val outcome: GuestActivityOutcome,
) {
    val taskTypeLabel: String get() = GuestActivityLabels.taskType(type)

    val outcomeLabel: String get() = GuestActivityLabels.outcome(outcome)

    val duration: Duration?
        get() {
            val end = endedAt ?: return null
            if (end < startedAt) return null
            return end - startedAt
        }
}

/** One bounded page of a guest's task cache. */
data class GuestActivityPage(
    val entries: List<GuestActivityEntry>,
    val skipped: Int,
    /** Rows the server returned, including ones that failed whitelisting. */
    val rawCount: Int,
    val start: Int,
    val limit: Int,
) {
    val nextStart: Int get() = start + rawCount
    val reachedEnd: Boolean get() = rawCount < limit
    val partial: Boolean get() = skipped > 0
}

/** Bounded request parameters; all bounds are checked before transport. */
data class GuestActivityQuery(
    val guestId: Long,
    val start: Int = 0,
    val limit: Int = 50,
)

/**
 * Newest-first, identity-keyed window. A refresh updates an existing task in
 * place (for example running → reported OK) instead of adding a second row.
 * The window is capped and says so; older lines are dropped, not silently
 * merged into an unbounded history.
 */
data class GuestActivityWindow(
    val entries: List<GuestActivityEntry> = emptyList(),
    val capped: Boolean = false,
) {
    fun merge(incoming: List<GuestActivityEntry>): GuestActivityWindow {
        if (incoming.isEmpty()) return this
        val byId = LinkedHashMap<String, GuestActivityEntry>(entries.size + incoming.size)
        entries.forEach { byId[it.taskId] = it }
        incoming.forEach { next ->
            val previous = byId[next.taskId]
            // A refresh that only says "unknown" is not evidence that a
            // previously reported outcome changed; keep the better known row.
            byId[next.taskId] = if (
                previous != null &&
                next.outcome == GuestActivityOutcome.unknown &&
                previous.outcome != GuestActivityOutcome.unknown
            ) {
                previous
            } else {
                next
            }
        }
        val ordered = byId.values.sortedWith(
            compareByDescending<GuestActivityEntry> { it.startedAt }
                .thenBy { it.taskId },
        )
        val cappedNow = ordered.size > maxEntries
        return copy(
            entries = if (cappedNow) ordered.take(maxEntries) else ordered,
            capped = capped || cappedNow,
        )
    }

    companion object {
        const val maxEntries: Int = 200
    }
}

/** Distinct user-facing failures; a failed read never renders as empty. */
enum class GuestActivityFailure(val title: String, val message: String) {
    notAuthorized(
        "Not authorized.",
        "The server denied this activity read. Review the permissions assigned to this sign-in.",
    ),
    guestOffline(
        "Guest offline.",
        "The guest's node did not answer. Its activity was not read.",
    ),
    unreadable(
        "The last read failed.",
        "The server's activity rows could not be read as a bounded list. " +
            "This guest's history stays unknown rather than empty.",
    ),
    reconnect(
        "Reconnect to read activity.",
        "Reconnect this server before reading the guest's activity.",
    ),
}

object GuestActivityLabels {
    private val TYPES = mapOf(
        "qmstart" to "Start",
        "vzstart" to "Start",
        "qmstop" to "Stop",
        "vzstop" to "Stop",
        "qmshutdown" to "Shut down",
        "vzshutdown" to "Shut down",
        "qmreboot" to "Reboot",
        "vzreboot" to "Reboot",
        "qmreset" to "Reset",
        "vzreset" to "Reset",
        "qmsuspend" to "Suspend",
        "vzsuspend" to "Suspend",
        "qmresume" to "Resume",
        "vzresume" to "Resume",
        "vzdump" to "Backup",
        "qmigrate" to "Migrate",
        "qmclone" to "Clone",
        "qmcreate" to "Create",
        "qmdestroy" to "Delete",
        "vzdestroy" to "Delete",
        "qmrestore" to "Restore",
        "vzrestore" to "Restore",
        "qmtemplate" to "Convert to template",
        "vztemplate" to "Convert to template",
        "qmsnapshot" to "Snapshot",
        "vzsnapshot" to "Snapshot",
        "qmsnapshotdelete" to "Delete snapshot",
        "vzsnapshotdelete" to "Delete snapshot",
        "qmsnapshotrollback" to "Roll back snapshot",
        "vzsnapshotrollback" to "Roll back snapshot",
    )

    fun taskType(type: String): String = TYPES[type] ?: type

    fun outcome(outcome: GuestActivityOutcome): String = when (outcome) {
        GuestActivityOutcome.running -> "Still running"
        GuestActivityOutcome.succeeded -> "Finished · reported OK"
        GuestActivityOutcome.warning -> "Finished · reported warnings"
        GuestActivityOutcome.failed -> "Finished · reported an error"
        GuestActivityOutcome.unknown -> "Outcome not reported"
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
}
