package com.prady.proxmie.domain.journal

import kotlin.time.Instant

/**
 * Closed severity vocabulary from syslog priority. A missing or unreadable
 * priority stays unknown rather than guessed.
 */
enum class JournalSeverity(val label: String) {
    emergency("Emergency"),
    alert("Alert"),
    critical("Critical"),
    error("Error"),
    warning("Warning"),
    notice("Notice"),
    informational("Info"),
    debug("Debug"),
    unknown("Unknown"),
    ;

    /**
     * Coarse review band used by filters. Higher severity is a lower index;
     * unknown sits above error so it never masquerades as clean.
     */
    val isProblem: Boolean get() = ordinal <= error.ordinal

    companion object {
        /** Syslog priority 0..7; every other value stays unknown. */
        fun fromPriority(value: Any?): JournalSeverity {
            val number = when (value) {
                is Int -> value
                is Long -> value.takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt()
                is Short -> value.toInt()
                is Byte -> value.toInt()
                is Double -> value.takeIf { it >= 0.0 && it <= 7.0 && it % 1.0 == 0.0 }?.toInt()
                is Float -> value.takeIf { it >= 0f && it <= 7f && it % 1f == 0f }?.toInt()
                is String -> value.toIntOrNull()
                else -> null
            } ?: return unknown
            return JournalSeverity.entries.getOrNull(number) ?: unknown
        }
    }
}

/**
 * What a whitelisted entry carries. The message is capped and control
 * characters are stripped by the parser before this object exists.
 */
data class JournalEntry(
    /** Epoch of the entry; null when the source could not be read. */
    val timestamp: Instant?,
    /** Opaque upstream cursor used for bounded catch-up. Never interpreted. */
    val cursor: String?,
    /** Capped, control-stripped message text. Not a full log export. */
    val message: String,
    val severity: JournalSeverity,
    /** Syslog identifier (for example `pved` or `sshd`), capped. */
    val identifier: String? = null,
    /** Systemd unit without the `.service` suffix, when one was exposed. */
    val unit: String? = null,
    val pid: Int? = null,
    /** Kernel-journal observation. Never presented as a live dmesg ring buffer. */
    val kernel: Boolean = false,
    /** Boot identity when the source exposed it; null is honest unknown. */
    val bootId: String? = null,
) {
    /**
     * Stable grouping signature: same source and same normalized message
     * template belong together, regardless of timestamps or PIDs.
     */
    val groupingKey: String
        get() = "${if (kernel) "kernel" else unit ?: identifier ?: "unknown"}|${normalize(message)}"

    /** What the UI labels the origin. Missing origin is not invented. */
    val sourceLabel: String
        get() = if (kernel) "kernel" else unit ?: identifier ?: "unknown"

    private companion object {
        private val DIGITS = Regex("\\d+")
        private val WHITESPACE = Regex("\\s+")

        fun normalize(message: String): String {
            val replaced = message
                .replace(DIGITS, "#")
                .replace(WHITESPACE, " ")
                .trim()
            return if (replaced.length > 160) replaced.substring(0, 160) else replaced
        }
    }
}

/** One reviewed finding derived from a bounded read. */
data class JournalFinding(
    val kind: String,
    val label: String,
    val signature: String,
    val count: Int,
    val first: Instant?,
    val last: Instant?,
    /** One representative capped message; the only text surfaced by default. */
    val example: JournalEntry,
)

/**
 * Cursor of the newest entry in a list, for resumption. Upstream sends
 * newest-first, so the newest entry is the first cursor-bearing one; a plain
 * last-row walk would resume from the oldest line and re-read.
 */
fun newestCursor(entries: Iterable<JournalEntry>): String? {
    for (entry in entries) {
        if (entry.cursor != null) return entry.cursor
    }
    return null
}

/** Bounded query parameters; every bound is enforced before transport. */
data class JournalQuery(
    val lastLines: Int = 400,
    val since: Instant? = null,
    val startCursor: String? = null,
) {
    fun parameters(): List<Pair<String, String>> = buildList {
        add("lastentries" to lastLines.coerceIn(1, maxLines).toString())
        since?.let { add("since" to (it.toEpochMilliseconds() / 1000).toString()) }
        // A cursor longer than the request budget would make the whole query
        // invalid; the bounded window is still readable without catch-up.
        startCursor?.takeIf { it.isNotEmpty() && it.length <= 200 }?.let {
            add("startcursor" to it)
        }
    }

    companion object {
        const val maxLines = 1000
    }
}

/**
 * Result of one bounded read. `monitored == false` must render as
 * "not monitored", never as zero errors.
 */
data class JournalPage(
    val entries: List<JournalEntry>,
    val monitored: Boolean,
    val partial: Boolean,
    val oldest: Instant? = null,
    val newest: Instant? = null,
    val lastCursor: String? = null,
    /** Count of records that failed whitelisting; never their content. */
    val skipped: Int = 0,
) {
    companion object {
        fun unmonitored(): JournalPage = JournalPage(
            entries = emptyList(),
            monitored = false,
            partial = true,
        )
    }
}
