package com.prady.proxmie.data.storage

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.storage.BackupActivity
import com.prady.proxmie.domain.storage.BackupActivityOutcome
import com.prady.proxmie.domain.storage.BackupActivityReport
import com.prady.proxmie.domain.storage.BackupTaskPage
import com.prady.proxmie.domain.storage.StorageTarget
import kotlin.math.floor
import kotlin.time.Instant

/**
 * Cluster task caches and one-node task pages are not a complete backup
 * history. Only `vzdump` rows are kept; the initiating user, task logs and raw
 * error text are deliberately not copied.
 */
class BackupActivityParser {
    private var invalidFields = 0

    fun parse(value: Any?): BackupActivityReport {
        if (value !is List<*>) throw invalid()
        invalidFields = 0
        var skippedRows = 0
        val seen = mutableSetOf<String>()
        val activities = mutableListOf<BackupActivity>()
        for (row in value) {
            val map = row as? Map<*, *>
            if (map == null) {
                skippedRows++
                continue
            }
            if (map["type"] != "vzdump") continue
            val taskId = map["upid"]
            val node = map["node"]
            if (taskId !is String ||
                !taskId.startsWith("UPID:") ||
                taskId.length > 1024 ||
                CONTROL.containsMatchIn(taskId) ||
                node !is String ||
                !StorageTarget.validSegment(node) ||
                !seen.add(taskId)
            ) {
                skippedRows++
                continue
            }
            val start = instant(map["starttime"])
            val end = instant(map["endtime"])
            val invalidOrder = start != null && end != null && end < start
            if (invalidOrder) invalidFields++
            activities.add(
                BackupActivity(
                    taskId = taskId,
                    node = node,
                    outcome = outcome(map["status"], end, invalidOrder),
                    guestId = guestId(map["id"]),
                    startedAt = start,
                    endedAt = if (invalidOrder) null else end,
                ),
            )
        }
        activities.sortWith(
            compareByDescending<BackupActivity> { it.startedAt?.toEpochMilliseconds() ?: -1L }
                .thenBy { it.taskId },
        )
        return BackupActivityReport(
            activities = activities,
            skippedRows = skippedRows,
            invalidFields = invalidFields,
        )
    }

    /**
     * One node-scoped page. Unlike the cluster cache, every row must belong to
     * the requested node and the raw row count is retained for the next cursor.
     * Any unreadable row makes the page partial; it never disappears silently.
     */
    fun parsePage(value: Any?, node: String): BackupTaskPage {
        if (value !is List<*> || value.size > PAGE_LIMIT) throw invalidPage()
        val report = parse(value)
        val nonBackup = value.count { row -> row !is Map<*, *> || row["type"] != "vzdump" }
        val foreign = report.activities.any { it.node != node }
        return BackupTaskPage(
            tasks = report.activities,
            rowCount = value.size,
            partial = report.partial || foreign || nonBackup > 0,
        )
    }

    private fun instant(value: Any?): Instant? {
        if (value == null) return null
        val number = when (value) {
            is Number -> value.toDouble()
            is String -> value.toDoubleOrNull()
            else -> null
        }
        if (number == null ||
            !number.isFinite() ||
            number < 0 ||
            number > 253402300799 ||
            number != floor(number)
        ) {
            invalidFields++
            return null
        }
        return Instant.fromEpochMilliseconds(number.toLong() * 1000)
    }

    private fun guestId(value: Any?): Long? {
        val number = when (value) {
            is Number -> value.toDouble()
            is String -> value.toDoubleOrNull()
            else -> null
        } ?: return null
        if (!number.isFinite() ||
            number < 1 ||
            number > MAX_SAFE_INTEGER ||
            number != floor(number)
        ) {
            return null
        }
        return number.toLong()
    }

    private fun outcome(
        status: Any?,
        end: Instant?,
        invalidOrder: Boolean,
    ): BackupActivityOutcome {
        if (invalidOrder) return BackupActivityOutcome.unknown
        return when {
            status == "OK" && end != null -> BackupActivityOutcome.reportedOk
            status == "running" || status == "RUNNING" ->
                if (end == null) BackupActivityOutcome.running else BackupActivityOutcome.unknown
            status == "unexpected status" ||
                status == "unknown" ||
                status == "UNKNOWN" ->
                BackupActivityOutcome.unknown
            status is String && WARNINGS.matches(status) && end != null ->
                BackupActivityOutcome.reportedWarning
            status is String && status.isNotEmpty() && end != null ->
                BackupActivityOutcome.reportedError
            else -> BackupActivityOutcome.unknown
        }
    }

    private fun invalid() = ConnectionFailure(
        ConnectionProblem.response,
        "The server did not return valid recent backup activity. Try refreshing the activity list.",
    )

    private fun invalidPage() = ConnectionFailure(
        ConnectionProblem.response,
        "Backup task evidence is incomplete. Its outcome and history coverage remain unknown.",
    )

    private companion object {
        private val CONTROL = Regex("""[\x00-\x1f\x7f]""")
        private val WARNINGS = Regex("""^WARNINGS: [0-9]+$""")
        private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991.0
        private const val PAGE_LIMIT = 50
    }
}
