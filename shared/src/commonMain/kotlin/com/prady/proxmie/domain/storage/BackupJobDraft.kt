package com.prady.proxmie.domain.storage

/** The documented values accepted by `cluster/backup`; no free-form guesswork. */
object BackupJobContract {
    val MODES = listOf("snapshot", "suspend", "stop")
    val COMPRESSIONS = listOf("0", "gzip", "lzo", "zstd")
    val NOTIFICATION_MODES = listOf("auto", "legacy")

    private val JOB_ID = Regex("""^[A-Za-z0-9][A-Za-z0-9_.-]{0,127}$""")
    private val NODE = Regex("""^[A-Za-z0-9][A-Za-z0-9-]{0,63}$""")

    fun validJobId(value: String): Boolean = JOB_ID.matches(value)

    fun validNode(value: String): Boolean = NODE.matches(value)

    /** A client-chosen, documented `id`; Proxmox accepts it on create. */
    fun generatedJobId(token: Long): String =
        "backup-${token.toULong().toString(16).padStart(16, '0')}"
}

data class BackupJobProblem(
    val field: String,
    val message: String,
)

data class ParsedGuestIds(
    val ids: List<Int>,
    val invalid: List<String>,
) {
    val valid: Boolean get() = invalid.isEmpty()
}

fun parseGuestIdsText(value: String): ParsedGuestIds {
    val ids = mutableListOf<Int>()
    val invalid = mutableListOf<String>()
    for (part in value.split(',')) {
        val token = part.trim()
        if (token.isEmpty()) continue
        val id = token.toIntOrNull()
        if (id == null || id < 100 || id > 999_999_999) {
            invalid.add(token)
        } else if (!ids.contains(id)) {
            ids.add(id)
        }
    }
    return ParsedGuestIds(ids.sorted(), invalid)
}

/**
 * A reviewed edit of one backup job, or the starting point of a new one.
 * Values stay close to Proxmox: nullable mode/compression mean "server
 * default", and an unsupported retention expression is never rewritten.
 */
data class BackupJobDraft(
    val id: String,
    val enabled: Boolean = true,
    val schedule: String = "",
    val node: String = "",
    val storage: String = "",
    val selection: JobSelection = JobSelection.explicit,
    val vmidsText: String = "",
    val excludesText: String = "",
    val pool: String? = null,
    val mode: String? = "snapshot",
    val compression: String? = "zstd",
    val notificationMode: String? = null,
    val repeatMissed: Boolean? = null,
    val comment: String = "",
    val keepLast: String = "",
    val keepDaily: String = "",
    val keepWeekly: String = "",
    val keepMonthly: String = "",
    val keepYearly: String = "",
    val keepAll: Boolean = false,
    val retentionUnsupported: Boolean = false,
    val rootOnlyScript: Boolean = false,
) {
    val vmids: List<Int> get() = parseGuestIdsText(vmidsText).ids
    val excludes: List<Int> get() = parseGuestIdsText(excludesText).ids

    fun scheduleExplanation(): String = BackupSchedule.explain(schedule)

    fun retentionOrNull(): JobRetention? {
        if (keepAll) return JobRetention(keepAll = true)

        fun number(raw: String): Int? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val value = trimmed.toIntOrNull() ?: return null
            return value.takeIf { it in 0..10_000 }
        }

        val last = number(keepLast) ?: if (keepLast.isBlank()) null else return null
        val daily = number(keepDaily) ?: if (keepDaily.isBlank()) null else return null
        val weekly = number(keepWeekly) ?: if (keepWeekly.isBlank()) null else return null
        val monthly = number(keepMonthly) ?: if (keepMonthly.isBlank()) null else return null
        val yearly = number(keepYearly) ?: if (keepYearly.isBlank()) null else return null
        return JobRetention(
            keepLast = last,
            keepDaily = daily,
            keepWeekly = weekly,
            keepMonthly = monthly,
            keepYearly = yearly,
            keepAll = keepAll,
        )
    }

    /** Human checks only. Proxmox remains the authority on schedule semantics. */
    fun problems(): List<BackupJobProblem> {
        val result = mutableListOf<BackupJobProblem>()
        if (!BackupJobContract.validJobId(id)) {
            result += BackupJobProblem("id", "Use 1–128 letters, digits, dots, dashes or underscores.")
        }
        BackupSchedule.problem(schedule)?.let { result += BackupJobProblem("schedule", it) }
        node.trim().let {
            if (it.isNotEmpty() && !BackupJobContract.validNode(it)) {
                result += BackupJobProblem("node", "Enter one node name, or leave it empty for all nodes.")
            }
        }
        if (storage.isBlank() || !StorageTarget.validSegment(storage)) {
            result += BackupJobProblem("storage", "Choose a valid destination storage.")
        }
        when (selection) {
            JobSelection.explicit -> {
                val parsed = parseGuestIdsText(vmidsText)
                if (parsed.invalid.isNotEmpty()) {
                    result += BackupJobProblem(
                        "vmids",
                        "VM/LXC IDs are whole numbers from 100, separated by commas.",
                    )
                } else if (parsed.ids.isEmpty()) {
                    result += BackupJobProblem("vmids", "List at least one VM or LXC, or choose all guests.")
                }
            }

            JobSelection.all -> Unit

            JobSelection.pool -> {
                if (pool.isNullOrBlank() || !StorageTarget.validSegment(pool)) {
                    result += BackupJobProblem("pool", "This pool selection cannot be changed here.")
                }
            }
        }
        val excluded = parseGuestIdsText(excludesText)
        if (excluded.invalid.isNotEmpty()) {
            result += BackupJobProblem(
                "excludes",
                "Excluded IDs are whole numbers from 100, separated by commas.",
            )
        }
        if (mode != null && mode !in BackupJobContract.MODES) {
            result += BackupJobProblem("mode", "Choose snapshot, suspend or stop.")
        }
        if (compression != null && compression !in BackupJobContract.COMPRESSIONS) {
            result += BackupJobProblem("compression", "Choose 0, gzip, lzo or zstd.")
        }
        if (notificationMode != null && notificationMode !in BackupJobContract.NOTIFICATION_MODES) {
            result += BackupJobProblem("notification", "Choose auto, legacy or the server default.")
        }
        if (comment.length > 512) {
            result += BackupJobProblem("comment", "The comment must be 512 characters or fewer.")
        }
        if (Regex("""[\x00-\x1f\x7f]""").containsMatchIn(comment)) {
            result += BackupJobProblem("comment", "The comment contains a control character.")
        }
        if (retentionOrNull() == null) {
            result += BackupJobProblem("retention", "Retention counts must be whole numbers from 0 to 10000.")
        }
        if (retentionUnsupported) {
            result += BackupJobProblem(
                "retention",
                "This job has a retention expression Proxmie does not rewrite. Edit it in Proxmox.",
            )
        }
        if (rootOnlyScript) {
            result += BackupJobProblem(
                "script",
                "This job runs a root-only script. Proxmie cannot verify its effect, so the job is not editable here.",
            )
        }
        return result
    }

    fun canSubmit(): Boolean = problems().isEmpty()

    /** A create body using the documented `POST /cluster/backup` fields. */
    fun createFields(): Map<String, Any?> {
        val body = LinkedHashMap<String, Any?>()
        body["id"] = id.trim()
        body["enabled"] = if (enabled) 1 else 0
        body["schedule"] = schedule.trim()
        body["storage"] = storage
        if (node.trim().isNotEmpty()) body["node"] = node.trim()
        when (selection) {
            JobSelection.explicit -> body["vmid"] = vmids.joinToString(",")
            JobSelection.all -> body["all"] = 1
            JobSelection.pool -> body["pool"] = pool
        }
        if (excludes.isNotEmpty()) body["exclude"] = excludes.joinToString(",")
        mode?.let { body["mode"] = it }
        compression?.let { body["compress"] = it }
        retentionOrNull()?.takeIf { it.set }?.let { body["prune-backups"] = it.encode() }
        if (comment.isNotBlank()) body["comment"] = comment.trim()
        notificationMode?.let { body["notification-mode"] = it }
        repeatMissed?.let { body["repeat-missed"] = if (it) 1 else 0 }
        return body
    }

    /**
     * Only real differences, matching Flutter's update editor. A pool-selected
     * job keeps its pool selection; its other fields stay editable.
     */
    fun changedFields(original: BackupJob): Map<String, Any?> {
        val body = LinkedHashMap<String, Any?>()
        val deletions = mutableListOf<String>()
        if (enabled != original.enabled) body["enabled"] = if (enabled) 1 else 0
        if (schedule.trim() != original.schedule) body["schedule"] = schedule.trim()
        if (node.trim() != (original.node ?: "")) body["node"] = node.trim()
        if (storage != original.storage) body["storage"] = storage
        if (mode != original.mode && mode != null) body["mode"] = mode
        if (compression != original.compression && compression != null) {
            body["compress"] = compression
        }
        if (notificationMode != original.notificationMode) {
            if (notificationMode == null) deletions.add("notification-mode") else {
                body["notification-mode"] = notificationMode
            }
        }
        if (repeatMissed != null && repeatMissed != original.repeatMissed) {
            body["repeat-missed"] = if (repeatMissed) 1 else 0
        }
        if (original.selection != JobSelection.pool) {
            if (selection != original.selection) {
                if (selection == JobSelection.all) {
                    body["all"] = 1
                    if (original.vmids.isNotEmpty()) deletions.add("vmid")
                } else {
                    body["all"] = 0
                    val ids = vmids
                    if (ids.isNotEmpty()) body["vmid"] = ids.joinToString(",")
                }
            } else if (selection == JobSelection.explicit && !sameIds(vmids, original.vmids)) {
                body["vmid"] = vmids.joinToString(",")
            }
            if (selection != JobSelection.pool && !sameIds(excludes, original.excludes)) {
                if (excludes.isEmpty()) deletions.add("exclude") else {
                    body["exclude"] = excludes.joinToString(",")
                }
            }
            if (selection == JobSelection.all && original.selection == JobSelection.all) {
                // Existing exclusions stay put unless the user edited them above.
            }
        }
        if (!original.retentionUnsupported) {
            val next = retentionOrNull()
            if (next != null && next != original.retention && next.set) {
                body["prune-backups"] = next.encode()
            }
        }
        if (comment.trim() != (original.comment ?: "")) {
            if (comment.isBlank()) deletions.add("comment") else body["comment"] = comment.trim()
        }
        if (deletions.isNotEmpty()) body["delete"] = deletions.sorted().joinToString(",")
        return body
    }

    companion object {
        fun from(job: BackupJob): BackupJobDraft = BackupJobDraft(
            id = job.id,
            enabled = job.enabled,
            schedule = job.schedule,
            node = job.node.orEmpty(),
            storage = job.storage,
            selection = job.selection,
            vmidsText = job.vmids.joinToString(","),
            excludesText = job.excludes.joinToString(","),
            pool = job.pool,
            mode = job.mode,
            compression = job.compression,
            notificationMode = job.notificationMode,
            repeatMissed = job.repeatMissed,
            comment = job.comment.orEmpty(),
            keepLast = job.retention.keepLast?.toString().orEmpty(),
            keepDaily = job.retention.keepDaily?.toString().orEmpty(),
            keepWeekly = job.retention.keepWeekly?.toString().orEmpty(),
            keepMonthly = job.retention.keepMonthly?.toString().orEmpty(),
            keepYearly = job.retention.keepYearly?.toString().orEmpty(),
            keepAll = job.retention.keepAll,
            retentionUnsupported = job.retentionUnsupported,
            rootOnlyScript = job.rootOnlyScript,
        )

        fun new(id: String, storage: String = ""): BackupJobDraft = BackupJobDraft(
            id = id,
            storage = storage,
        )
    }
}

private fun sameIds(left: List<Int>, right: List<Int>): Boolean =
    left.sorted() == right.sorted()

/** Exact request shapes for the four mutations; no path is built in a screen. */
object BackupJobRequests {
    data class Request(
        val method: String,
        val path: String,
        val body: Map<String, Any?>? = null,
    )

    fun create(body: Map<String, Any?>): Request {
        val id = body["id"] as? String
            ?: throw IllegalArgumentException("A backup job id is required.")
        if (!BackupJobContract.validJobId(id) || body.isEmpty() || body.size > 64) {
            throw IllegalArgumentException("This backup job is incomplete.")
        }
        return Request("POST", "cluster/backup", body)
    }

    fun update(id: String, body: Map<String, Any?>): Request {
        if (!BackupJobContract.validJobId(id) || body.isEmpty() || body.size > 64) {
            throw IllegalArgumentException("Select a valid backup job and change at least one field.")
        }
        return Request("PUT", "cluster/backup/${encode(id)}", body)
    }

    fun delete(id: String): Request {
        if (!BackupJobContract.validJobId(id)) {
            throw IllegalArgumentException("Select a valid backup job.")
        }
        return Request("DELETE", "cluster/backup/${encode(id)}")
    }

    /** The Proxmox GUI's Run now: one `vzdump` POST per target node. */
    fun run(node: String, body: Map<String, Any?>): Request {
        if (!BackupJobContract.validNode(node) || body.isEmpty() || body.size > 64) {
            throw IllegalArgumentException("The backup run is incomplete.")
        }
        return Request("POST", "nodes/${encode(node)}/vzdump", body)
    }

    private fun encode(value: String): String =
        value.replace("%", "%25").replace("/", "%2F").replace(" ", "%20")
}

/**
 * The GUI's run-now body strips scheduler fields and sends the rest to the
 * node's vzdump endpoint. It is built from the read job, never the form.
 */
fun BackupJob.runNowFields(): Map<String, Any?> {
    val body = LinkedHashMap<String, Any?>()
    body["storage"] = storage
    when (selection) {
        JobSelection.explicit -> {
            body["all"] = 0
            body["vmid"] = vmids.joinToString(",")
        }
        JobSelection.all -> body["all"] = 1
        JobSelection.pool -> {
            body["all"] = 0
            pool?.let { body["pool"] = it }
        }
    }
    if (excludes.isNotEmpty()) body["exclude"] = excludes.joinToString(",")
    mode?.let { body["mode"] = it }
    compression?.let { body["compress"] = it }
    if (!retentionUnsupported && retention.set) {
        body["prune-backups"] = retention.encode()
    }
    notificationMode?.let { body["notification-mode"] = it }
    return body
}

data class BackupRunPlan(
    val targets: List<String>,
    val problem: String? = null,
)

/**
 * A job scoped to a node runs only on that node; an all-node job runs on every
 * online node Proxmie can currently see. A stale or empty inventory never
 * becomes a guessed target list.
 */
fun describeBackupChange(field: String, value: Any?): String = when (field) {
    "enabled" -> if (value == 1) "enabled" else "disabled"
    "all" -> if (value == 1) "all guests" else "listed guests"
    "prune-backups" -> "retention $value"
    "delete" -> "clear $value"
    else -> value?.toString() ?: "unset"
}

fun planBackupRun(job: BackupJob, onlineNodes: List<String>): BackupRunPlan {
    val online = onlineNodes.map { it.trim() }.filter { BackupJobContract.validNode(it) }.distinct().sorted()
    val scoped = job.node
    if (scoped != null) {
        return if (scoped in online) {
            BackupRunPlan(listOf(scoped))
        } else {
            BackupRunPlan(
                emptyList(),
                "Node $scoped is not online in the current inventory. Refresh the rack before running this job.",
            )
        }
    }
    if (online.isEmpty()) {
        return BackupRunPlan(
            emptyList(),
            "No online nodes are visible. Refresh the rack before running this job.",
        )
    }
    return BackupRunPlan(online)
}
