package com.prady.proxmie.data.storage

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.storage.BackupJob
import com.prady.proxmie.domain.storage.JobRetention
import com.prady.proxmie.domain.storage.JobSelection
import com.prady.proxmie.domain.storage.StorageTarget
import kotlin.math.floor

/**
 * Whitelists the documented backup-job fields. Unknown or root-only settings
 * are recorded as facts, so an unsupported job stays visible instead of looking
 * like an ordinary editable schedule.
 */
class BackupJobParser {

    data class Retention(
        val retention: JobRetention,
        val unsupported: Boolean,
    )

    /** A list read plus how many rows could not be read, so a partial read is visible. */
    data class JobList(
        val jobs: List<BackupJob>,
        val skippedRows: Int,
    ) {
        val partial: Boolean get() = skippedRows > 0
    }

    private fun text(value: Any?, maximum: Int = 256): String? {
        if (value !is String || value.isEmpty() || value.length > maximum) return null
        if (CONTROL.containsMatchIn(value)) return null
        return value
    }

    private fun integer(value: Any?, maximum: Long = MAX_SAFE_INTEGER.toLong()): Long? {
        val number = when (value) {
            is Number -> value.toDouble()
            is String -> value.toDoubleOrNull()
            else -> null
        } ?: return null
        if (!number.isFinite() || number < 0.0 || number > maximum || number != floor(number)) {
            return null
        }
        return number.toLong()
    }

    private fun boolean(value: Any?): Boolean? = when (value) {
        true, 1, 1L, "1" -> true
        false, 0, 0L, "0" -> false
        else -> null
    }

    private fun ids(value: Any?): List<Int> {
        val raw: List<Any?> = when (value) {
            is String -> value.split(',')
            is List<*> -> value
            else -> emptyList()
        }
        val result = mutableListOf<Int>()
        for (entry in raw) {
            val id = integer(entry, maximum = 999_999_999)?.toInt() ?: continue
            if (id >= 100 && !result.contains(id)) result.add(id)
        }
        return result.sorted()
    }

    /**
     * `prune-backups` is a property string. An unrecognized key means retention
     * is shown but never rewritten.
     */
    fun retention(value: Any?): Retention {
        if (value == null) return Retention(JobRetention(), unsupported = false)
        if (value !is String || value.length > 512) {
            return Retention(JobRetention(), unsupported = true)
        }
        var keepAll = false
        var unsupported = false
        var last: Int? = null
        var daily: Int? = null
        var weekly: Int? = null
        var monthly: Int? = null
        var yearly: Int? = null
        for (part in value.split(',')) {
            val trimmed = part.trim()
            if (trimmed.isEmpty()) continue
            val split = trimmed.split('=')
            if (split.size != 2) {
                unsupported = true
                continue
            }
            val key = split[0].trim()
            val number = integer(split[1].trim(), maximum = 10_000)?.toInt()
            when (key) {
                "keep-all" -> if (number == 1) keepAll = true else unsupported = true
                "keep-last" -> last = number
                "keep-daily" -> daily = number
                "keep-weekly" -> weekly = number
                "keep-monthly" -> monthly = number
                "keep-yearly" -> yearly = number
                else -> unsupported = true
            }
            if (number == null && key != "keep-all") unsupported = true
        }
        return Retention(
            retention = JobRetention(
                keepLast = last,
                keepDaily = daily,
                keepWeekly = weekly,
                keepMonthly = monthly,
                keepYearly = yearly,
                keepAll = keepAll,
            ),
            unsupported = unsupported,
        )
    }

    fun parse(value: Any?, id: String, fallbackSchedule: String? = null): BackupJob {
        val map = value as? Map<*, *> ?: throw invalid()
        val declaredId = text(map["id"], maximum = 128)
        if (declaredId != null && declaredId != id) throw invalid()
        val schedule = text(map["schedule"], maximum = 128) ?: fallbackSchedule ?: throw invalid()
        val storage = text(map["storage"], maximum = 256)
        if (storage == null || !StorageTarget.validSegment(storage)) throw invalid()
        val node = text(map["node"], maximum = 64)
        val all = boolean(map["all"]) ?: false
        val pool = text(map["pool"], maximum = 256)
        val vmids = ids(map["vmid"])
        val excludes = ids(map["exclude"])
        val selection = when {
            all -> JobSelection.all
            pool != null && vmids.isEmpty() -> JobSelection.pool
            else -> JobSelection.explicit
        }
        val parsedRetention = retention(map["prune-backups"])
        val nextRun = integer(map["next-run"], maximum = 7_258_118_400)
        return BackupJob(
            id = id,
            enabled = boolean(map["enabled"]) ?: true,
            schedule = schedule,
            storage = storage,
            selection = selection,
            node = node,
            nextRun = nextRun,
            nextRunTimezone = text(map["timezone"], maximum = 64),
            vmids = vmids,
            excludes = excludes,
            pool = pool,
            mode = text(map["mode"], maximum = 32),
            compression = text(map["compress"], maximum = 32),
            comment = text(map["comment"], maximum = 512),
            notificationMode = text(map["notification-mode"], maximum = 32),
            repeatMissed = boolean(map["repeat-missed"]),
            retention = parsedRetention.retention,
            all = all,
            rootOnlyScript = map["script"] != null && map["script"] != "",
            retentionUnsupported = parsedRetention.unsupported,
        )
    }

    /** The list endpoint returns every job's full configuration. */
    fun jobs(value: Any?): List<BackupJob> = report(value).jobs

    /** A list read that keeps the count of unreadable rows instead of hiding it. */
    fun report(value: Any?): JobList {
        if (value !is List<*>) throw invalid()
        val jobs = mutableListOf<BackupJob>()
        val seen = mutableSetOf<String>()
        var skipped = 0
        for (row in value) {
            val map = row as? Map<*, *>
            if (map == null) {
                skipped++
                continue
            }
            val id = text(map["id"], maximum = 128)
            if (id == null || !JOB_ID.matches(id) || !seen.add(id)) {
                skipped++
                continue
            }
            try {
                jobs.add(parse(row, id = id, fallbackSchedule = null))
            } catch (_: ConnectionFailure) {
                // One unreadable job never hides the rest, but it is counted.
                skipped++
            }
        }
        return JobList(jobs.sortedBy { it.id }, skipped)
    }

    /** A readable explanation shown beside the untouched expression. */
    fun explain(schedule: String): String {
        val trimmed = schedule.trim()
        if (trimmed.isEmpty()) return "No schedule expression"
        val match = SCHEDULE.matchEntire(trimmed.lowercase())
            ?: return "Custom Proxmox calendar expression, kept exactly as stored"
        val from = match.groupValues[1].takeIf { it.isNotEmpty() }
        val to = match.groupValues[2].takeIf { it.isNotEmpty() }
        val hour = match.groupValues[3].padStart(2, '0')
        val minute = match.groupValues[4].padStart(2, '0')
        if (from == null) return "Every day at $hour:$minute"
        val days = if (to == null) DAYS.getValue(from) else "${DAYS.getValue(from)}–${DAYS.getValue(to)}"
        return "Every $days at $hour:$minute"
    }

    private fun invalid() = ConnectionFailure(
        ConnectionProblem.response,
        "The server returned incomplete backup-job information. Re-read the job before changing anything.",
    )

    companion object {
        private val JOB_ID = Regex("""^[A-Za-z0-9][A-Za-z0-9_.-]{0,127}$""")
        private val CONTROL = Regex("""[\x00-\x1f\x7f]""")
        private const val MAX_SAFE_INTEGER = 9007199254740991.0
        private val SCHEDULE = Regex(
            """^(?:(mon|tue|wed|thu|fri|sat|sun)(?:\.\.(mon|tue|wed|thu|fri|sat|sun))?\s+)?(\d{1,2}):(\d{2})$""",
        )
        private val DAYS = mapOf(
            "mon" to "Mon",
            "tue" to "Tue",
            "wed" to "Wed",
            "thu" to "Thu",
            "fri" to "Fri",
            "sat" to "Sat",
            "sun" to "Sun",
        )
    }
}
