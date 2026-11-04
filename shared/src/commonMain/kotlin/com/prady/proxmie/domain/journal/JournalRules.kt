package com.prady.proxmie.domain.journal

/**
 * A small reviewed rule set, not a keyword-only "error" scan. Rules prefer
 * structured severity and known evidence shapes; every rule explains itself
 * and none claims a node is clean. Rules read capped, control-stripped
 * messages only.
 */
data class JournalRule(
    val kind: String,
    val label: String,
    val signature: String,
    val matches: (JournalEntry) -> Boolean,
)

/** OOM kills, storage I/O failures, filesystem/ZFS faults, service failures. */
val journalRules: List<JournalRule> = listOf(
    JournalRule("oom", "Out-of-memory kill", "oom-kill", ::isOutOfMemory),
    JournalRule("io", "Storage I/O error", "io-error", ::isStorageIo),
    JournalRule("filesystem", "Filesystem or ZFS fault", "fs-fault", ::isFilesystemFault),
    JournalRule("service", "Repeated service failure", "service-failure", ::isServiceFailure),
)

private fun isOutOfMemory(entry: JournalEntry): Boolean {
    val text = entry.message.lowercase()
    if (!entry.kernel && !text.contains("oom") && !text.contains("out of memory")) {
        return false
    }
    return text.contains("oom-kill") ||
        text.contains("oom_kill") ||
        text.contains("killed process") ||
        text.contains("out of memory") ||
        text.contains("memory cgroup out of")
}

private fun isStorageIo(entry: JournalEntry): Boolean {
    val text = entry.message.lowercase()
    return (text.contains("i/o error") ||
        text.contains("blk_update_request") ||
        (text.contains("scsi") && text.contains("error")) ||
        (text.contains("nvme") && text.contains("error")) ||
        (text.contains("ata") && text.contains("error")) ||
        text.contains("medium error") ||
        text.contains("critical target error")) &&
        !text.contains("error count is stale")
}

private fun isFilesystemFault(entry: JournalEntry): Boolean {
    val text = entry.message.lowercase()
    return (text.contains("zfs") &&
        (text.contains("fault") ||
            text.contains("degraded") ||
            text.contains("checksum") ||
            text.contains("resilver"))) ||
        ((text.contains("ext4") || text.contains("xfs")) &&
            (text.contains("error") ||
                text.contains("corrupt") ||
                text.contains("abort"))) ||
        text.contains("filesystem read-only") ||
        text.contains("remounting filesystem read-only")
}

private fun isServiceFailure(entry: JournalEntry): Boolean {
    val text = entry.message.lowercase()
    return text.contains("failed with result") ||
        text.contains("failed to start") ||
        text.contains("failed to reload") ||
        text.contains("entered failed state") ||
        (text.contains("main process exited") && text.contains("failure")) ||
        text.contains("unit entered failed")
}

/**
 * Classifies one bounded page into findings. Repeats of the same signature are
 * grouped with a count and range; a problem-severity entry no rule recognizes
 * becomes one generic finding so severe messages are never silently dropped.
 */
fun classifyJournal(
    entries: Iterable<JournalEntry>,
    repeatThreshold: Int = 1,
): List<JournalFinding> {
    val grouped = LinkedHashMap<String, Accumulator>()
    for (entry in entries) {
        var kind: String? = null
        var label: String? = null
        for (rule in journalRules) {
            if (rule.matches(entry)) {
                kind = rule.kind
                label = rule.label
                break
            }
        }
        if (kind == null) {
            if (!entry.severity.isProblem) continue
            kind = "severe"
        }
        val resolvedKind = kind
        val key = "$resolvedKind|${entry.groupingKey}"
        val bucket = grouped.getOrPut(key) {
            Accumulator(
                kind = resolvedKind,
                label = label ?: if (resolvedKind == "severe") "Severe message" else resolvedKind,
                signature = entry.groupingKey,
            )
        }
        bucket.add(entry)
    }
    return grouped.values
        .filter { it.count >= repeatThreshold }
        .map { it.finding() }
        .sortedWith(
            Comparator { a, b ->
                val byCount = b.count.compareTo(a.count)
                if (byCount != 0) return@Comparator byCount
                val aLast = a.last
                val bLast = b.last
                when {
                    aLast == null && bLast == null -> 0
                    aLast == null -> 1
                    bLast == null -> -1
                    else -> bLast.compareTo(aLast)
                }
            },
        )
}

private class Accumulator(
    val kind: String,
    val label: String,
    val signature: String,
) {
    var count: Int = 0
    var first: kotlin.time.Instant? = null
    var last: kotlin.time.Instant? = null
    var example: JournalEntry? = null

    fun add(entry: JournalEntry) {
        count++
        val at = entry.timestamp
        if (at != null) {
            if (first == null || at < first!!) first = at
            if (last == null || at > last!!) last = at
        }
        if (example == null) example = entry
    }

    fun finding(): JournalFinding = JournalFinding(
        kind = kind,
        label = label,
        signature = signature,
        count = count,
        first = first,
        last = last,
        example = example!!,
    )
}
