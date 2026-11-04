package com.prady.proxmie.domain.journal

/**
 * State of the accumulated bounded journal window for one node, kept pure so
 * catch-up behavior is fixture-testable. The window is capped: it never grows
 * into an unbounded log store, and rotation/older content is honestly marked
 * partial rather than silently forgotten.
 */
data class JournalWindow(
    /** Oldest-first. */
    val entries: List<JournalEntry> = emptyList(),
    /** Cursor of the newest accepted entry; null until a cursor-bearing read. */
    val lastCursor: String? = null,
    /** Boot identity the window belongs to. A different boot starts fresh. */
    val bootId: String? = null,
    val partial: Boolean = false,
    /** True when the entry cap was hit; the window is bounded, not complete. */
    val capped: Boolean = false,
) {
    /**
     * Merges one freshly read page (newest-first upstream) into the window.
     *
     * - Dedupes by cursor when cursors exist, else by (timestamp, message).
     * - A page whose newest boot differs from the window's boot replaces the
     *   window: pre-reboot lines are not presented as one continuous timeline.
     * - Entries older than the window's oldest visible line are dropped with
     *   `partial` staying true (rotation/overlaps are not re-shown).
     * - The result keeps at most [maxEntries] newest lines and reports capped.
     */
    fun merge(page: JournalPage): JournalWindow {
        if (!page.monitored) return this
        if (entries.isEmpty() && !partial && lastCursor == null) return fresh(page)

        // A page whose own newest boot differs from the window's boot replaces
        // the window: pre-reboot lines are not presented as one timeline.
        val incomingBoot = page.entries.maxWithOrNull(BY_TIME)?.bootId
        if (incomingBoot != null && bootId != null && incomingBoot != bootId) {
            return fresh(page)
        }

        val seen = entries.mapTo(HashSet()) { it.dedupeKey() }
        val kept = page.entries.filter { seen.add(it.dedupeKey()) }
        val merged = (kept + entries).sortedWith(BY_TIME)
        val cappedNow = merged.size > maxEntries
        // Dropping overflow silently would hide evidence: a capped merge is a
        // partial window, exactly like rotation gaps are.
        val bounded = if (cappedNow) merged.takeLast(maxEntries) else merged
        return JournalWindow(
            entries = bounded,
            lastCursor = newestCursor(page.entries) ?: lastCursor,
            bootId = incomingBoot ?: bootId,
            // Exact duplicates are normal catch-up overlap, not missing
            // evidence: partial stays honest for real gaps only.
            partial = partial || page.partial || cappedNow,
            capped = cappedNow,
        )
    }

    private fun fresh(page: JournalPage): JournalWindow {
        val ordered = page.entries.sortedWith(BY_TIME)
        val cappedNow = ordered.size > maxEntries
        val bounded = if (cappedNow) ordered.takeLast(maxEntries) else ordered
        return JournalWindow(
            entries = bounded,
            lastCursor = newestCursor(page.entries),
            bootId = page.entries.maxWithOrNull(BY_TIME)?.bootId,
            partial = page.partial || cappedNow,
            capped = cappedNow,
        )
    }

    companion object {
        const val maxEntries = 600

        private val BY_TIME = Comparator<JournalEntry> { a, b ->
            when {
                a.timestamp == null && b.timestamp == null -> 0
                a.timestamp == null -> 1
                b.timestamp == null -> -1
                else -> a.timestamp.compareTo(b.timestamp)
            }
        }
    }
}

private fun JournalEntry.dedupeKey(): String =
    cursor ?: "${timestamp?.toEpochMilliseconds() ?: "none"}|$message"
