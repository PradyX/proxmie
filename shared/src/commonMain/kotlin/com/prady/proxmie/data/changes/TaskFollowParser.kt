package com.prady.proxmie.data.changes

import com.prady.proxmie.domain.changes.TrackedTaskState
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem

/**
 * Strict reader for the task receipt and status of a create/clone task.
 *
 * The status endpoint is three-valued in practice: running, stopped with a
 * definite exit status, or stopped with no usable outcome. The last case is
 * [TrackedTaskState.unreported] and never becomes success by default.
 */
object TaskFollowParser {
    val invalid = ConnectionFailure(
        ConnectionProblem.response,
        "The server did not return a readable task status. The task was not treated as finished.",
    )

    private const val MAX_TASK_ID = 1024
    private val HEX_PART = Regex("""^[A-Fa-f0-9]{8,16}$""")
    private val CONTROL = Regex("""[\x00-\x20\x7f/]""")
    private val TASK_TYPE = Regex("""^[a-z][a-z0-9]{1,32}$""")
    private val CREATE_OR_CLONE = setOf(
        "qmcreate",
        "vzcreate",
        "qmclone",
        "vzclone",
    )

    /** Validates the UPID returned by a create or clone POST. */
    fun receipt(
        value: Any?,
        node: String,
        taskType: String,
        guestId: Long,
    ): String {
        if (value !is String ||
            value.length > MAX_TASK_ID ||
            CONTROL.containsMatchIn(value) ||
            !TASK_TYPE.matches(taskType) ||
            taskType !in CREATE_OR_CLONE
        ) {
            throw invalid
        }
        val parts = value.split(':')
        if (parts.size != 9 ||
            parts[0] != "UPID" ||
            parts[1] != node ||
            parts[5] != taskType ||
            parts[6] != guestId.toString() ||
            parts[7].isEmpty() ||
            parts[8].isNotEmpty() ||
            parts.subList(2, 5).any { !HEX_PART.matches(it) }
        ) {
            throw invalid
        }
        return value
    }

    /** Maps a bounded task status response; unknown shapes are an error. */
    fun status(
        value: Any?,
        taskId: String,
        node: String,
        taskType: String,
        guestId: Long,
    ): TrackedTaskState {
        val map = value as? Map<*, *> ?: throw invalid
        if (map["upid"] != taskId ||
            map["node"] != node ||
            map["id"].toString() != guestId.toString() ||
            map["type"] != taskType
        ) {
            throw invalid
        }
        return when (map["status"]) {
            "running" -> if (map["exitstatus"] == null) {
                TrackedTaskState.running
            } else {
                throw invalid
            }

            "stopped" -> when (val exit = map["exitstatus"]) {
                "OK" -> TrackedTaskState.succeeded
                is String -> if (exit.isNotBlank()) {
                    TrackedTaskState.failed
                } else {
                    TrackedTaskState.unreported
                }

                null -> TrackedTaskState.unreported
                else -> throw invalid
            }

            else -> throw invalid
        }
    }
}
