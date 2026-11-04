package com.prady.proxmie.data.activity

import com.prady.proxmie.domain.activity.GuestActivityEntry
import com.prady.proxmie.domain.activity.GuestActivityOutcome
import com.prady.proxmie.domain.activity.GuestActivityPage
import com.prady.proxmie.domain.activity.GuestActivityQuery
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import kotlin.time.Instant

/**
 * Strict reader for a guest-scoped page of `nodes/{node}/tasks`.
 *
 * Only identity, task type, start/end and a closed outcome vocabulary are
 * retained. The initiating user, exit text and logs never enter an entry.
 * Rows that do not match this node and guest are skipped and counted; a page
 * where every row is unreadable is an error, never an empty history.
 */
object GuestActivityParser {
    val invalid = ConnectionFailure(
        ConnectionProblem.response,
        "The server did not return a readable guest activity list. Refresh to try again.",
    )

    private const val MAX_TASK_ID = 1024
    private const val MIN_EPOCH = 946_684_800L
    private const val MAX_EPOCH = 7_258_118_400L

    private val TASK_TYPE = Regex("""^[A-Za-z0-9_-]{1,64}$""")
    private val HEX = Regex("""^[a-fA-F0-9]{8,9}$""")
    private val CONTROL = Regex("""[\x00-\x20\x7f/]""")
    private val WARNINGS = Regex("""^WARNINGS: [0-9]+$""")
    private val UNKNOWN_STATUS = setOf(
        "unexpected status",
        "unknown",
        "UNKNOWN",
        "running",
        "RUNNING",
        "stopped",
    )

    fun parse(
        value: Any?,
        node: String,
        guestId: Long,
        query: GuestActivityQuery,
    ): GuestActivityPage {
        val rows = value as? List<*> ?: throw invalid
        if (rows.size > query.limit) throw invalid
        if (rows.isEmpty()) {
            return GuestActivityPage(
                entries = emptyList(),
                skipped = 0,
                rawCount = 0,
                start = query.start,
                limit = query.limit,
            )
        }

        var skipped = 0
        val seen = HashSet<String>(rows.size)
        val entries = ArrayList<GuestActivityEntry>(rows.size)
        for (row in rows) {
            val map = row as? Map<*, *>
            if (map == null) {
                skipped++
                continue
            }
            val entry = entry(map, node, guestId)
            if (entry == null || !seen.add(entry.taskId)) {
                skipped++
            } else {
                entries.add(entry)
            }
        }
        // A non-empty answer with no readable row is a malformed response.
        // Returning an empty page here would claim the guest had no activity.
        if (entries.isEmpty() && skipped > 0) throw invalid

        entries.sortWith(
            compareByDescending<GuestActivityEntry> { it.startedAt }
                .thenBy { it.taskId },
        )
        return GuestActivityPage(
            entries = entries,
            skipped = skipped,
            rawCount = rows.size,
            start = query.start,
            limit = query.limit,
        )
    }

    private fun entry(
        row: Map<*, *>,
        node: String,
        guestId: Long,
    ): GuestActivityEntry? {
        val upid = row["upid"] as? String ?: return null
        val identity = identity(upid, node, guestId) ?: return null
        if (row["node"] != node) return null
        if (row["type"] != identity.type) return null
        if (!matchesGuestId(row["id"], guestId)) return null

        val start = epoch(row["starttime"]) ?: return null
        if (start != identity.start) return null
        val end = when (val raw = row["endtime"]) {
            null -> null
            else -> epoch(raw) ?: return null
        }
        if (end != null && end < start) return null

        return GuestActivityEntry(
            taskId = identity.taskId,
            node = node,
            guestId = guestId,
            type = identity.type,
            startedAt = start,
            endedAt = end,
            outcome = outcome(row["status"], end),
        )
    }

    private data class Identity(
        val type: String,
        val start: Instant,
        /** Canonical UPID identity with the initiating-user segment removed. */
        val taskId: String,
    )

    /** `UPID:node:pid:pstart:start:type:id:user:`; the id must be this guest. */
    private fun identity(value: String, node: String, guestId: Long): Identity? {
        if (value.length > MAX_TASK_ID || CONTROL.containsMatchIn(value)) return null
        val parts = value.split(':')
        if (parts.size != 9 ||
            parts[0] != "UPID" ||
            parts[1] != node ||
            !TASK_TYPE.matches(parts[5]) ||
            parts[6] != guestId.toString() ||
            parts[7].isEmpty() ||
            parts[8].isNotEmpty() ||
            parts.subList(2, 5).any { !HEX.matches(it) }
        ) {
            return null
        }
        val seconds = parts[4].toLongOrNull(16) ?: return null
        if (seconds !in MIN_EPOCH..MAX_EPOCH) return null
        return Identity(
            type = parts[5],
            start = Instant.fromEpochMilliseconds(seconds * 1000),
            // Node/start/type/guest is enough to identify the guest task;
            // the UPID process fields are validated but not retained.
            taskId = "UPID:${parts[1]}:${parts[4]}:${parts[5]}:${parts[6]}",
        )
    }

    private fun matchesGuestId(value: Any?, guestId: Long): Boolean = when (value) {
        is Number -> value.toDouble() == guestId.toDouble()
        is String -> value.toLongOrNull() == guestId
        else -> false
    }

    private fun epoch(value: Any?): Instant? {
        val number = when (value) {
            is Number -> value.toDouble()
            is String -> value.toDoubleOrNull()
            else -> null
        } ?: return null
        if (!number.isFinite() || number % 1.0 != 0.0) return null
        val seconds = number.toLong()
        if (seconds !in MIN_EPOCH..MAX_EPOCH) return null
        return Instant.fromEpochMilliseconds(seconds * 1000)
    }

    private fun outcome(status: Any?, end: Instant?): GuestActivityOutcome = when {
        status == "running" && end == null -> GuestActivityOutcome.running
        status == "OK" && end != null -> GuestActivityOutcome.succeeded
        status is String && WARNINGS.matches(status) && end != null ->
            GuestActivityOutcome.warning
        status is String &&
            status.isNotEmpty() &&
            status !in UNKNOWN_STATUS &&
            end != null -> GuestActivityOutcome.failed
        else -> GuestActivityOutcome.unknown
    }
}
