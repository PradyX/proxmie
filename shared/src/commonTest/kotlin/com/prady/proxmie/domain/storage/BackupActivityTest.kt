package com.prady.proxmie.domain.storage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class BackupActivityTest {
    private fun activity(
        taskId: String = "UPID:pve:one",
        node: String = "pve",
        outcome: BackupActivityOutcome = BackupActivityOutcome.reportedOk,
        guestId: Long? = 100,
        start: Instant? = Instant.parse("2026-11-03T12:00:00Z"),
        end: Instant? = Instant.parse("2026-11-03T12:01:05Z"),
    ) = BackupActivity(
        taskId = taskId,
        node = node,
        outcome = outcome,
        guestId = guestId,
        startedAt = start,
        endedAt = end,
    )

    @Test
    fun statusLabelsMatchTheFlutterList() {
        assertEquals("Reported OK", BackupActivityLabels.status(BackupActivityOutcome.reportedOk))
        assertEquals("Reported warnings", BackupActivityLabels.status(BackupActivityOutcome.reportedWarning))
        assertEquals("Reported error", BackupActivityLabels.status(BackupActivityOutcome.reportedError))
        assertEquals("Reported running", BackupActivityLabels.status(BackupActivityOutcome.running))
        assertEquals("Outcome unavailable", BackupActivityLabels.status(BackupActivityOutcome.unknown))
    }

    @Test
    fun durationFormattingKeepsUnknownsAndLargeUnitsHonest() {
        assertEquals("Duration unavailable", BackupActivityLabels.duration(null))
        assertEquals("12s", BackupActivityLabels.duration(12.seconds))
        assertEquals("1m 05s", BackupActivityLabels.duration(65.seconds))
        assertEquals("1h 01m", BackupActivityLabels.duration(3_661.seconds))
        assertEquals("1d 1h", BackupActivityLabels.duration(90_061.seconds))
        assertNull(activity(end = Instant.parse("2026-11-03T11:00:00Z")).duration)
    }

    @Test
    fun titlesFallBackToTheGuestIdRatherThanInventingAName() {
        assertEquals("Backup · web", BackupActivityLabels.title("web", 100))
        assertEquals("Backup · VM/LXC 100", BackupActivityLabels.title(null, 100))
        assertEquals("Backup task", BackupActivityLabels.title(null, null))
    }

    @Test
    fun timingIsUtcAndUsesARealEndClockOnlyWhenPresent() {
        assertEquals(
            "pve · 2026-11-03 12:00:00 UTC → 12:01:05 UTC",
            BackupActivityLabels.timing(activity()),
        )
        assertEquals(
            "pve · Start unavailable",
            BackupActivityLabels.timing(activity(start = null, end = null)),
        )
        assertEquals(
            "pve · 2026-11-03 12:00:00 UTC → end unavailable",
            BackupActivityLabels.timing(activity(end = null)),
        )
    }

    @Test
    fun filtersSeparateProblemsRunningAndCompleteWithoutDroppingUnknown() {
        val tasks = listOf(
            activity("a", outcome = BackupActivityOutcome.reportedOk),
            activity("b", outcome = BackupActivityOutcome.reportedWarning),
            activity("c", outcome = BackupActivityOutcome.reportedError),
            activity("d", outcome = BackupActivityOutcome.running),
            activity("e", outcome = BackupActivityOutcome.unknown),
        )

        assertEquals(5, tasks.filteredBy(BackupActivityFilter.all).size)
        assertEquals(
            listOf("b", "c", "e"),
            tasks.filteredBy(BackupActivityFilter.problems).map { it.taskId },
        )
        assertEquals(
            listOf("d"),
            tasks.filteredBy(BackupActivityFilter.running).map { it.taskId },
        )
        assertEquals(
            listOf("a"),
            tasks.filteredBy(BackupActivityFilter.complete).map { it.taskId },
        )
    }

    @Test
    fun groupingUsesUtcDayHeadingsAndKeepsTheInputOrder() {
        val tasks = listOf(
            activity("new", start = Instant.parse("2026-11-04T00:01:00Z")),
            activity("old", start = Instant.parse("2026-11-03T23:59:00Z")),
            activity("unknown", start = null, end = null),
        )

        val groups = tasks.groupedByUtcDay()
        assertEquals(listOf("04 Nov 2026", "03 Nov 2026", "Start unavailable"), groups.map { it.label })
        assertEquals(listOf("new"), groups[0].activities.map { it.taskId })
        assertEquals(listOf("old"), groups[1].activities.map { it.taskId })
    }

    @Test
    fun pagingDefaultsAndLimitsNeverExceedTheFilteredList() {
        assertEquals(10, BackupActivityLabels.defaultLimit)
        assertEquals(10, BackupActivityLabels.shown(10, 12))
        assertEquals(12, BackupActivityLabels.shown(20, 12))
        assertEquals(20, BackupActivityLabels.nextLimit(10))
        assertTrue(BackupActivityReport(listOf(activity())).completeCount == 1)
    }
}
