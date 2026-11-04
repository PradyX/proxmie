package com.prady.proxmie.domain.changes

/** The two Flutter task-follow flows this port can show: create and clone. */
enum class TrackedTaskKind(val label: String) {
    createVm("Create VM"),
    createLxc("Create LXC"),
    clone("Clone guest"),
}

/**
 * The server task lifecycle. [unreported] is deliberately terminal and
 * distinct from [succeeded]: a stopped task with no usable exit status is not
 * evidence that the guest was created or cloned.
 */
enum class TrackedTaskState(val label: String) {
    accepted("Accepted"),
    running("Still running"),
    succeeded("Finished · reported OK"),
    failed("Finished · reported an error"),
    unreported("Outcome not reported"),
    uncertain("Outcome unconfirmed"),
    ;

    val active: Boolean get() = this == accepted || this == running
    val terminal: Boolean get() = !active
}

/** Distinct user-facing reasons a status read could not be completed. */
enum class TaskPollFailure(val label: String) {
    notAuthorized("Not authorized."),
    offline("Node offline."),
    unreadable("Task status unreadable."),
    reconnect("Reconnect to check this task."),
}

/**
 * One read-only status receipt. No command, log line, user or raw server error
 * is retained; only the task identity and the server's bounded status fields.
 */
data class TrackedTask(
    val taskId: String,
    val node: String,
    val guestId: Long,
    val taskType: String,
    val kind: TrackedTaskKind,
    val serverName: String,
    val guestName: String,
    val state: TrackedTaskState = TrackedTaskState.accepted,
    val failure: TaskPollFailure? = null,
    val message: String? = null,
) {
    val canCheck: Boolean
        get() = state == TrackedTaskState.uncertain
}
