package com.prady.proxmie.presentation.screens.activity

import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.history.HistorySection
import com.prady.proxmie.domain.operations.OperationPhase

/** One non-empty Activity section, in Flutter's power/changes/copies/creation order. */
data class ActivitySectionGroup(
    val section: HistorySection,
    val entries: List<HistoryEntry>,
)

/**
 * Applies the phase filter first, then groups the remaining receipts. Empty
 * sections are omitted, so the UI never renders a header with no records.
 */
fun groupActivity(
    entries: List<HistoryEntry>,
    phase: OperationPhase? = null,
): List<ActivitySectionGroup> {
    val visible = if (phase == null) entries else entries.filter { it.phase == phase }
    return HistorySection.entries.mapNotNull { section ->
        visible.filter { it.section == section }
            .takeIf { it.isNotEmpty() }
            ?.let { ActivitySectionGroup(section, it) }
    }
}
