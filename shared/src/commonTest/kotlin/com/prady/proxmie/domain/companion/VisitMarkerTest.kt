package com.prady.proxmie.domain.companion

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private val NOW = Instant.parse("2026-11-06T12:00:00Z")

private fun snapshot(
    checkedAt: Instant = NOW,
    running: Int = 1,
    stopped: Int = 0,
    offlineNodes: Int = 0,
    backupOutcome: String? = null,
    backupAt: Instant? = null,
    monitoredNodes: Int = 0,
    journalFindings: Int = 0,
) = VisitSnapshot(
    checkedAt = checkedAt,
    running = running,
    stopped = stopped,
    offlineNodes = offlineNodes,
    backupOutcome = backupOutcome,
    backupAt = backupAt,
    monitoredNodes = monitoredNodes,
    journalFindings = journalFindings,
)

class StoredVisitSnapshotTest {

    @Test
    fun theStoredShapeKeepsIsoTimesAndEveryMeasuredField() {
        val visit = snapshot(
            running = 3,
            stopped = 2,
            offlineNodes = 1,
            backupOutcome = "succeeded",
            backupAt = NOW - 2.hours,
            monitoredNodes = 4,
            journalFindings = 5,
        )
        val stored = visit.toStored()
        assertEquals("2026-11-06T12:00:00Z", stored.checkedAt)
        assertEquals("2026-11-06T10:00:00Z", stored.backupAt)
        assertEquals(visit, assertNotNull(VisitSnapshot.fromStored(stored)))
    }

    @Test
    fun aSnapshotThatCannotBeReadWholeIsRejected() {
        assertNull(
            VisitSnapshot.fromStored(
                StoredVisitSnapshot(
                    checkedAt = "not-a-time",
                    running = 1,
                    stopped = 0,
                    offlineNodes = 0,
                ),
            ),
        )
        assertNull(
            VisitSnapshot.fromStored(
                StoredVisitSnapshot(
                    checkedAt = NOW.toString(),
                    running = -1,
                    stopped = 0,
                    offlineNodes = 0,
                ),
            ),
        )
        assertNull(
            VisitSnapshot.fromStored(
                StoredVisitSnapshot(
                    checkedAt = NOW.toString(),
                    running = 1,
                    stopped = 0,
                    offlineNodes = 0,
                    backupOutcome = "exploded",
                ),
            ),
        )
        assertNull(
            VisitSnapshot.fromStored(
                StoredVisitSnapshot(
                    checkedAt = NOW.toString(),
                    running = 1,
                    stopped = 0,
                    offlineNodes = 0,
                    backupAt = "yesterday",
                ),
            ),
        )
        assertEquals(
            0,
            assertNotNull(
                VisitSnapshot.fromStored(
                    StoredVisitSnapshot(
                        checkedAt = NOW.toString(),
                        running = 1,
                        stopped = 0,
                        offlineNodes = 0,
                        monitoredNodes = -3,
                        journalFindings = -4,
                    ),
                ),
            ).monitoredNodes,
        )
    }
}

class DescribeVisitChangesTest {

    @Test
    fun countsAreDescribedOnceEachAndNewEvidenceIsNamed() {
        val previous = snapshot(
            running = 1,
            stopped = 2,
            offlineNodes = 2,
        )
        val current = snapshot(
            running = 1,
            stopped = 0,
            offlineNodes = 0,
            backupOutcome = "succeeded",
            backupAt = NOW,
            monitoredNodes = 2,
            journalFindings = 1,
        )
        assertEquals(
            listOf(
                "2 fewer guests stopped",
                "2 nodes are back online",
                "First backup evidence appeared (finished OK)",
                "Node journals now monitored on 2 nodes",
            ),
            describeVisitChanges(previous, current),
        )
    }

    @Test
    fun theChangeListStopsAtFourLines() {
        val previous = snapshot(
            running = 0,
            stopped = 3,
            offlineNodes = 3,
        )
        val current = snapshot(
            running = 3,
            stopped = 0,
            offlineNodes = 0,
            backupOutcome = "warning",
            backupAt = NOW,
            monitoredNodes = 2,
            journalFindings = 1,
        )
        val lines = describeVisitChanges(previous, current)
        assertEquals(4, lines.size)
        assertEquals("3 more guests running", lines.first())
    }

    @Test
    fun aNewerBackupIsNamedWithItsOutcome() {
        val previous = snapshot(
            backupOutcome = "succeeded",
            backupAt = NOW - 2.hours,
        )
        val current = snapshot(
            backupOutcome = "warning",
            backupAt = NOW - 1.hours,
        )
        assertEquals(
            listOf("New backup: finished with warnings"),
            describeVisitChanges(previous, current),
        )
    }

    @Test
    fun disappearingBackupEvidenceAndSingularChangesReadNaturally() {
        val previous = snapshot(
            running = 0,
            stopped = 1,
            backupOutcome = "succeeded",
            backupAt = NOW - 1.hours,
        )
        val current = snapshot(
            running = 1,
            stopped = 0,
            offlineNodes = 1,
            monitoredNodes = 1,
            journalFindings = 1,
        )
        assertEquals(
            listOf(
                "1 more guest running",
                "1 fewer guest stopped",
                "1 more node is not online",
                "Backup evidence is no longer visible",
            ),
            describeVisitChanges(previous, current),
        )
    }

    @Test
    fun noMeasuredDeltaMeansNoLine() {
        val visit = snapshot(running = 2, stopped = 1)
        assertTrue(describeVisitChanges(visit, visit).isEmpty())
    }

    @Test
    fun losingJournalCoverageIsDescribed() {
        val previous = snapshot(monitoredNodes = 3, journalFindings = 2)
        val current = snapshot(monitoredNodes = 1, journalFindings = 2)
        assertEquals(
            listOf("Journal monitoring is back to 1 node"),
            describeVisitChanges(previous, current),
        )
    }
}

class ClockTest {

    @Test
    fun theClockLabelIsUtcHoursAndMinutes() {
        assertEquals("09:05", clock(Instant.parse("2026-11-06T09:05:30Z")))
        assertEquals("23:59", clock(Instant.parse("2026-11-06T23:59:59Z")))
    }
}
