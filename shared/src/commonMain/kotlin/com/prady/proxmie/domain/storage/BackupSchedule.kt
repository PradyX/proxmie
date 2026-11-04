package com.prady.proxmie.domain.storage

/**
 * The simple calendar form Flutter explains: an optional weekday range, then
 * a 24-hour time. Custom Proxmox calendar expressions are deliberately kept
 * as-is and are never translated into something else.
 */
data class SimpleBackupSchedule(
    val days: String?,
    val hour: Int,
    val minute: Int,
) {
    val expression: String
        get() = buildString {
            days?.let {
                append(it)
                append(' ')
            }
            append(hour.toString().padStart(2, '0'))
            append(':')
            append(minute.toString().padStart(2, '0'))
        }
}

object BackupSchedule {
    private val SIMPLE = Regex(
        """^(?:(mon|tue|wed|thu|fri|sat|sun)(?:\.\.(mon|tue|wed|thu|fri|sat|sun))?\s+)?(\d{1,2}):(\d{2})$""",
    )
    private val CONTROL = Regex("""[\x00-\x1f\x7f]""")
    private val DAYS = mapOf(
        "mon" to "Mon",
        "tue" to "Tue",
        "wed" to "Wed",
        "thu" to "Thu",
        "fri" to "Fri",
        "sat" to "Sat",
        "sun" to "Sun",
    )

    fun parse(expression: String): SimpleBackupSchedule? {
        val match = SIMPLE.matchEntire(expression.trim().lowercase()) ?: return null
        val hour = match.groupValues[3].toIntOrNull() ?: return null
        val minute = match.groupValues[4].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        val from = match.groupValues[1].takeIf { it.isNotEmpty() }
        val to = match.groupValues[2].takeIf { it.isNotEmpty() }
        if (from == null && to != null) return null
        return SimpleBackupSchedule(
            days = if (from == null) null else if (to == null) from else "$from..$to",
            hour = hour,
            minute = minute,
        )
    }

    fun expression(days: String?, hour: Int, minute: Int): String? {
        if (hour !in 0..23 || minute !in 0..59) return null
        val normalized = days?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (normalized != null) {
            val match = Regex("""^(mon|tue|wed|thu|fri|sat|sun)(?:\.\.(mon|tue|wed|thu|fri|sat|sun))?$""")
                .matchEntire(normalized) ?: return null
        }
        return SimpleBackupSchedule(normalized, hour, minute).expression
    }

    /** The exact Flutter explanation, used beside the untouched expression. */
    fun explain(expression: String): String {
        val trimmed = expression.trim()
        if (trimmed.isEmpty()) return "No schedule expression"
        val match = SIMPLE.matchEntire(trimmed.lowercase())
            ?: return "Custom Proxmox calendar expression, kept exactly as stored"
        val from = match.groupValues[1].takeIf { it.isNotEmpty() }
        val to = match.groupValues[2].takeIf { it.isNotEmpty() }
        val hour = match.groupValues[3].padStart(2, '0')
        val minute = match.groupValues[4].padStart(2, '0')
        if (from == null) return "Every day at $hour:$minute"
        val days = if (to == null) DAYS.getValue(from) else "${DAYS.getValue(from)}–${DAYS.getValue(to)}"
        return "Every $days at $hour:$minute"
    }

    /** A local shape check only; Proxmox remains the authority on calendar syntax. */
    fun problem(expression: String): String? {
        val trimmed = expression.trim()
        if (trimmed.isEmpty()) return "Enter a backup schedule."
        if (trimmed.length > 128) return "The schedule must be 128 characters or fewer."
        if (CONTROL.containsMatchIn(expression)) return "The schedule contains a control character."
        return null
    }
}
