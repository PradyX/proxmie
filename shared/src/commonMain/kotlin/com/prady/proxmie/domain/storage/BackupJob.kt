package com.prady.proxmie.domain.storage

import kotlin.time.Instant

/** How a job decides which guests it covers; never flattened into a fixed ID list. */
enum class JobSelection {
    explicit,
    all,
    pool,
}

/**
 * A server-owned backup schedule, read-only in this port. The raw calendar
 * expression and every unmodelled setting are preserved as facts.
 */
data class BackupJob(
    val id: String,
    val enabled: Boolean,
    val schedule: String,
    val storage: String,
    val selection: JobSelection,
    val node: String? = null,
    /** Server-computed next run, epoch seconds. Never recomputed from device time. */
    val nextRun: Long? = null,
    val nextRunTimezone: String? = null,
    val vmids: List<Int> = emptyList(),
    val excludes: List<Int> = emptyList(),
    val pool: String? = null,
    val mode: String? = null,
    val compression: String? = null,
    val comment: String? = null,
    val notificationMode: String? = null,
    val repeatMissed: Boolean? = null,
    val retention: JobRetention = JobRetention(),
    val all: Boolean = false,
    val rootOnlyScript: Boolean = false,
    val retentionUnsupported: Boolean = false,
) {
    val coveredIds: List<Int>
        get() = if (selection == JobSelection.explicit) {
            vmids.filterNot { excludes.contains(it) }
        } else {
            emptyList()
        }

    fun covers(vmid: Int): Boolean = when (selection) {
        JobSelection.explicit -> vmids.contains(vmid) && !excludes.contains(vmid)
        JobSelection.all -> !excludes.contains(vmid)
        JobSelection.pool -> false
    }

    /** 1:1 with Flutter's coverage sentence. Pool membership can change. */
    val selectionLabel: String
        get() = when (selection) {
            JobSelection.explicit ->
                "${vmids.size} listed VM/LXC${if (vmids.size == 1) "" else "s"}" +
                    if (excludes.isEmpty()) "" else " · ${excludes.size} excluded"
            JobSelection.all ->
                "All guests" +
                    if (excludes.isEmpty()) "" else " except ${excludes.joinToString(", ")}" +
                    " (future guests included)"
            JobSelection.pool -> "Pool ${pool ?: "—"} (membership can change)"
        }
}

/** Retention override carried by `prune-backups`; unparsed forms stay unsupported. */
data class JobRetention(
    val keepLast: Int? = null,
    val keepDaily: Int? = null,
    val keepWeekly: Int? = null,
    val keepMonthly: Int? = null,
    val keepYearly: Int? = null,
    val keepAll: Boolean = false,
) {
    val set: Boolean
        get() = keepAll ||
            listOf(keepLast, keepDaily, keepWeekly, keepMonthly, keepYearly).any { it != null }

    val label: String
        get() = when {
            keepAll -> "Keep all"
            set -> listOfNotNull(
                keepLast?.let { "last $it" },
                keepDaily?.let { "daily $it" },
                keepWeekly?.let { "weekly $it" },
                keepMonthly?.let { "monthly $it" },
                keepYearly?.let { "yearly $it" },
            ).joinToString(", ")
            else -> "Storage default (no job override)"
        }

    fun encode(): String = if (keepAll) {
        "keep-all=1"
    } else {
        listOfNotNull(
            keepLast?.let { "keep-last=$it" },
            keepDaily?.let { "keep-daily=$it" },
            keepWeekly?.let { "keep-weekly=$it" },
            keepMonthly?.let { "keep-monthly=$it" },
            keepYearly?.let { "keep-yearly=$it" },
        ).joinToString(",")
    }
}

/**
 * Epoch seconds to a UTC label. The port has no platform timezone formatter, so
 * it says UTC instead of pretending the server's timezone is the device's.
 */
fun timestampLabel(epochSeconds: Long?): String {
    if (epochSeconds == null) return "Unavailable"
    return try {
        val iso = Instant.fromEpochMilliseconds(epochSeconds * 1000).toString()
        iso.substringBefore('.').removeSuffix("Z").replace('T', ' ') + " UTC"
    } catch (_: Exception) {
        "Unavailable"
    }
}
