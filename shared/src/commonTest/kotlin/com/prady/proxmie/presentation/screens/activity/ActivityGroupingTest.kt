package com.prady.proxmie.presentation.screens.activity

import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.history.HistorySection
import com.prady.proxmie.domain.operations.OperationPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-11-08T12:00:00Z")

private fun receipt(
    id: String,
    section: HistorySection,
    phase: OperationPhase,
) = HistoryEntry.custom(
    id = id,
    at = NOW,
    serverName = "Home lab",
    guestName = "web",
    summary = "Fixture $id",
    section = section,
    phase = phase,
)

class ActivityGroupingTest {

    private fun seeded() = listOf(
        receipt("power-ok", HistorySection.power, OperationPhase.succeeded),
        receipt("power-review", HistorySection.power, OperationPhase.uncertain),
        receipt("change-failed", HistorySection.changes, OperationPhase.failed),
        receipt("change-review", HistorySection.changes, OperationPhase.uncertain),
        receipt("change-ok", HistorySection.changes, OperationPhase.succeeded),
        receipt("copy-review", HistorySection.copies, OperationPhase.uncertain),
        receipt("copy-failed", HistorySection.copies, OperationPhase.failed),
        receipt("create-ok", HistorySection.creation, OperationPhase.succeeded),
    )

    @Test
    fun everySectionAppearsInPowerChangesCopiesCreationOrder() {
        val groups = groupActivity(seeded())
        assertEquals(
            listOf(
                HistorySection.power,
                HistorySection.changes,
                HistorySection.copies,
                HistorySection.creation,
            ),
            groups.map { it.section },
        )
        assertEquals(listOf(2, 3, 2, 1), groups.map { it.entries.size })
        assertEquals("power-review", groups[0].entries[1].id)
        assertEquals("create-ok", groups[3].entries.single().id)
    }

    @Test
    fun emptySectionsDoNotProduceHeaders() {
        val groups = groupActivity(
            listOf(
                receipt("power", HistorySection.power, OperationPhase.succeeded),
                receipt("copy", HistorySection.copies, OperationPhase.succeeded),
            ),
        )
        assertEquals(
            listOf(HistorySection.power, HistorySection.copies),
            groups.map { it.section },
        )
        assertTrue(groups.none { it.entries.isEmpty() })
    }

    @Test
    fun needsReviewFiltersFirstAndKeepsCrossSectionGroups() {
        val groups = groupActivity(seeded(), OperationPhase.uncertain)
        assertEquals(
            listOf(HistorySection.power, HistorySection.changes, HistorySection.copies),
            groups.map { it.section },
        )
        assertEquals(
            listOf("power-review"),
            groups.first { it.section == HistorySection.power }.entries.map { it.id },
        )
        assertEquals(
            listOf("change-review"),
            groups.first { it.section == HistorySection.changes }.entries.map { it.id },
        )
        assertTrue(groups.none { it.section == HistorySection.creation })
    }

    @Test
    fun failedFiltersFirstAndOmitsUnmatchedSections() {
        val groups = groupActivity(seeded(), OperationPhase.failed)
        assertEquals(
            listOf(HistorySection.changes, HistorySection.copies),
            groups.map { it.section },
        )
        assertEquals(
            listOf("change-failed", "copy-failed"),
            groups.flatMap { group -> group.entries.map { it.id } },
        )
    }

    @Test
    fun aFilterWithNoMatchesProducesNoGroups() {
        assertEquals(emptyList(), groupActivity(seeded(), OperationPhase.resolved))
    }

    @Test
    fun anEmptyLedgerProducesNoGroups() {
        assertEquals(emptyList(), groupActivity(emptyList()))
        assertEquals(emptyList(), groupActivity(emptyList(), OperationPhase.uncertain))
    }
}
