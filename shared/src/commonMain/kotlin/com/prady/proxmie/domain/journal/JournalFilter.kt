package com.prady.proxmie.domain.journal

/** What the viewer keeps visible; all filtering is client-side and bounded. */
enum class JournalSourceFilter {
    all,
    kernel,
    services,
}

enum class JournalSeverityFilter(val label: String) {
    all("All severities"),
    problems("Problems only"),
    warningsAndUp("Warning and above"),
    errorsAndUp("Error and above"),
    ;

    fun matches(severity: JournalSeverity): Boolean = when (this) {
        all -> true
        problems -> severity.isProblem
        // Higher severity is a lower index (emergency=0 … debug=7, unknown=8).
        // Unknown never passes a severity band.
        warningsAndUp -> severity != JournalSeverity.unknown &&
            severity.ordinal <= JournalSeverity.warning.ordinal
        errorsAndUp -> severity != JournalSeverity.unknown &&
            severity.ordinal <= JournalSeverity.error.ordinal
    }
}

data class JournalViewFilter(
    val severity: JournalSeverityFilter = JournalSeverityFilter.all,
    val source: JournalSourceFilter = JournalSourceFilter.all,
    /** Kept as typed; matching lowercases a copy. */
    val search: String = "",
) {
    private val hasSearch: Boolean get() = search.trim().isNotEmpty()

    fun withSearch(value: String): JournalViewFilter = copy(search = value)

    fun clearSearch(): JournalViewFilter = copy(search = "")

    fun withSeverity(value: JournalSeverityFilter): JournalViewFilter = copy(severity = value)

    fun withSource(value: JournalSourceFilter): JournalViewFilter = copy(source = value)

    fun matches(entry: JournalEntry): Boolean {
        if (!severity.matches(entry.severity)) return false
        when (source) {
            JournalSourceFilter.all -> Unit
            JournalSourceFilter.kernel -> if (!entry.kernel) return false
            JournalSourceFilter.services -> if (entry.kernel) return false
        }
        if (!hasSearch) return true
        val needle = search.trim().lowercase()
        return entry.message.lowercase().contains(needle) ||
            entry.sourceLabel.lowercase().contains(needle)
    }

    fun apply(entries: Iterable<JournalEntry>): List<JournalEntry> =
        entries.filter(::matches)
}
