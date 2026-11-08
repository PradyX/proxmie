package com.prady.proxmie.domain.history

/**
 * Flutter's Activity groups by the kind of guest operation. New receipts carry
 * this explicitly; old ledgers fall back to their summary so upgrading does not
 * lose or mislabel an existing record.
 */
enum class HistorySection(val label: String) {
    power("Power actions"),
    changes("Guest changes"),
    copies("Guest copies"),
    creation("Guest creations"),
    ;

    companion object {
        fun fromStored(value: String?): HistorySection? =
            HistorySection.entries.firstOrNull { it.name == value }

        /** Classifies receipts written before the section field existed. */
        fun fromLegacySummary(summary: String): HistorySection = when {
            summary in PowerSummaries -> power
            summary == "Clone guest" -> copies
            summary == "Create VM" || summary == "Create LXC" -> creation
            else -> changes
        }

        private val PowerSummaries = setOf("Start", "Graceful shutdown", "Reboot")
    }
}
