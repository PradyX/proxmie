package com.prady.proxmie.domain.storage

import com.prady.proxmie.core.network.encodeComponent

/** One line exactly as Proxmox returned it, keyed by its server line number. */
data class TaskLogLine(
    val number: Long,
    val text: String,
)

/** What the task status endpoint says about the operation that owns this log. */
enum class TaskLogRun {
    running,
    succeeded,
    warning,
    failed,
    unknown,
}

/**
 * The documented Proxmox log response is an array of `{n, t}` rows plus a
 * top-level `total` result attribute. [nextStart] is the `start` parameter for
 * the next page; it advances by the rows the server sent, including its
 * synthetic "no content"/"unable to open file" rows that are not log output.
 */
data class TaskLogPage(
    val lines: List<TaskLogLine>,
    val total: Long,
    val start: Int,
    val limit: Int,
    val nextStart: Int,
    val unavailable: Boolean = false,
) {
    val hasMore: Boolean get() = lines.isNotEmpty() && nextStart < total
}

data class TaskLogTarget(
    val node: String,
    val taskId: String,
    val title: String,
)

/** The exact read path and query for one task-log page. */
data class TaskLogRequest(val method: String, val path: String)

object TaskLogRequests {
    fun page(node: String, taskId: String, start: Int, limit: Int): TaskLogRequest =
        TaskLogRequest(
            method = "GET",
            path = "nodes/${encodeComponent(node)}/tasks/${encodeComponent(taskId)}/log" +
                "?start=$start&limit=$limit",
        )
}

/** Fixed reasons the log itself cannot be shown; none of them is a mutation. */
enum class TaskLogFailure {
    notAuthorized,
    nodeOffline,
    expiredOrUnavailable,
    reconnect,
    invalid,
}

val TaskLogFailure.message: String
    get() = when (this) {
        TaskLogFailure.notAuthorized ->
            "This sign-in is not allowed to read this task log. Proxmox allows the task owner " +
                "or an account with Sys.Audit on the node."
        TaskLogFailure.nodeOffline ->
            "The node could not be reached. It may be offline, or the connection may have dropped."
        TaskLogFailure.expiredOrUnavailable ->
            "This task log is no longer available. Proxmox removes old task logs and their task " +
                "files; the backup or restore record can remain."
        TaskLogFailure.reconnect ->
            "Reconnect this server to read the task log."
        TaskLogFailure.invalid ->
            "The server did not return a readable task log."
    }
