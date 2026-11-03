package com.prady.proxmie.data.history

import com.prady.proxmie.domain.history.HistoryEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The timeline of receipts behind the History screen. Newest first, capped so
 * a long-lived session cannot grow it without bound. In-memory only for now:
 * persisting it across restarts (the Flutter app keeps its ledger in secure
 * storage) is still open, and is recorded as such.
 */
class OperationHistoryStore(private val maxEntries: Int = 200) {
    private val _entries = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val entries: StateFlow<List<HistoryEntry>> = _entries.asStateFlow()

    fun record(entry: HistoryEntry) {
        _entries.update { current ->
            (listOf(entry) + current.filterNot { it.id == entry.id }).take(maxEntries)
        }
    }

    fun clear() {
        _entries.value = emptyList()
    }
}
