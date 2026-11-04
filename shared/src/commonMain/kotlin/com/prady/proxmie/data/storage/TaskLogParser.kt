package com.prady.proxmie.data.storage

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.storage.StorageTarget
import com.prady.proxmie.domain.storage.TaskLogLine
import com.prady.proxmie.domain.storage.TaskLogPage
import com.prady.proxmie.domain.storage.TaskLogRun

/**
 * Strict reader for `GET nodes/{node}/tasks/{upid}/log`. Proxmox returns
 * `{n, t}` rows with a top-level `total` result attribute. It has two legacy
 * synthetic one-line responses: "no content" for an empty file and
 * "unable to open file - …" when the log file is gone. Neither is task output,
 * so they are kept out of the visible lines.
 */
object TaskLogParser {
    const val defaultLimit: Int = 100
    const val maxLimit: Int = 500

    val invalid = ConnectionFailure(
        ConnectionProblem.response,
        "The server did not return a readable task log. Refresh to try again.",
    )

    private val CONTROL = Regex("""[\x00-\x20\x7f/]""")
    private val HEX = Regex("""^[a-fA-F0-9]{8,9}$""")
    private const val NO_CONTENT = "no content"
    private const val UNREADABLE_PREFIX = "unable to open file - "

    fun taskId(node: String, value: String): String {
        if (!StorageTarget.validSegment(node) ||
            value.length > 1024 ||
            CONTROL.containsMatchIn(value)
        ) {
            throw invalid
        }
        val parts = value.split(':')
        if (parts.size != 9 ||
            parts[0] != "UPID" ||
            parts[1] != node ||
            parts[5].isEmpty() ||
            parts[7].isEmpty() ||
            parts[8].isNotEmpty() ||
            parts.subList(2, 5).any { !HEX.matches(it) }
        ) {
            throw invalid
        }
        return value
    }

    fun pageParameters(start: Int, limit: Int) {
        if (start < 0 || limit !in 1..maxLimit) throw invalid
    }

    fun status(value: Any?, node: String, taskId: String): TaskLogRun {
        val map = value as? Map<*, *> ?: throw invalid
        if (map["upid"] != taskId || map["node"] != node) throw invalid
        return when (map["status"]) {
            "running" -> if (map["exitstatus"] == null) {
                TaskLogRun.running
            } else {
                throw invalid
            }

            "stopped" -> when (val exit = map["exitstatus"]) {
                "OK" -> TaskLogRun.succeeded
                is String -> when {
                    exit.startsWith("WARNINGS:") -> TaskLogRun.warning
                    exit.isNotEmpty() -> TaskLogRun.failed
                    else -> throw invalid
                }
                else -> throw invalid
            }

            else -> throw invalid
        }
    }

    fun page(value: Any?, start: Int, limit: Int): TaskLogPage {
        pageParameters(start, limit)
        val map = value as? Map<*, *> ?: throw invalid
        val rows = map["lines"] as? List<*> ?: throw invalid
        if (rows.size > limit) throw invalid
        val total = number(map["total"]) ?: (start + rows.size).toLong()
        if (total < start + rows.size) throw invalid

        val seen = mutableSetOf<Long>()
        val parsed = ArrayList<TaskLogLine>(rows.size)
        for (row in rows) {
            val entry = row as? Map<*, *> ?: throw invalid
            val number = number(entry["n"]) ?: throw invalid
            val text = entry["t"] as? String ?: throw invalid
            if (number < 1 || number > total || !seen.add(number)) throw invalid
            parsed.add(TaskLogLine(number, text))
        }
        parsed.sortBy { it.number }

        val unreadable = parsed.size == 1 &&
            parsed[0].number == 1L &&
            parsed[0].text.startsWith(UNREADABLE_PREFIX)
        val emptyMarker = parsed.size == 1 &&
            parsed[0].number == 1L &&
            parsed[0].text == NO_CONTENT
        return TaskLogPage(
            lines = if (unreadable || emptyMarker) emptyList() else parsed,
            total = total,
            start = start,
            limit = limit,
            nextStart = start + rows.size,
            unavailable = unreadable,
        )
    }

    private fun number(value: Any?): Long? = when (value) {
        is Number -> value.toLong().takeIf { value.toDouble() == it.toDouble() }
        is String -> value.toLongOrNull()
        else -> null
    }
}
