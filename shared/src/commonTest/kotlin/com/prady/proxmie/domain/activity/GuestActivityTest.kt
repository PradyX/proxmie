package com.prady.proxmie.domain.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private fun entry(
    at: Long,
    taskId: String = "task-$at",
    outcome: GuestActivityOutcome = GuestActivityOutcome.succeeded,
    type: String = "qmstart",
) = GuestActivityEntry(
    taskId = taskId,
    node = "pve",
    guestId = 100,
    type = type,
    startedAt = Instant.fromEpochMilliseconds(at),
    endedAt = Instant.fromEpochMilliseconds(at + 60_000),
    outcome = outcome,
)

class GuestActivityTest {
    @Test
    fun aRefreshUpdatesARunningTaskInPlaceInsteadOfDuplicatingIt() {
        val task = "UPID:pve:0001A2B3:0000C4D5:60000000:qmigrate:100:root@pam:"
        val running = entry(
            at = 2_000,
            taskId = task,
            outcome = GuestActivityOutcome.running,
            type = "qmigrate",
        )
        val finished = running.copy(outcome = GuestActivityOutcome.succeeded)

        val window = GuestActivityWindow().merge(listOf(running)).merge(listOf(finished))

        assertEquals(1, window.entries.size)
        assertEquals(GuestActivityOutcome.succeeded, window.entries.single().outcome)
    }

    @Test
    fun entriesStayNewestFirstAndUpdateWithoutChangingOrder() {
        val older = entry(at = 1_000, taskId = "a")
        val newer = entry(at = 3_000, taskId = "b")
        val window = GuestActivityWindow()
            .merge(listOf(older, newer))
            .merge(listOf(older.copy(outcome = GuestActivityOutcome.failed)))

        assertEquals(listOf("b", "a"), window.entries.map { it.taskId })
        assertEquals(GuestActivityOutcome.failed, window.entries.last().outcome)
    }

    @Test
    fun anUnknownRefreshDoesNotEraseABetterKnownOutcome() {
        val finished = entry(at = 1_000, taskId = "a", outcome = GuestActivityOutcome.warning)
        val unknown = finished.copy(outcome = GuestActivityOutcome.unknown)

        val window = GuestActivityWindow().merge(listOf(finished)).merge(listOf(unknown))

        assertEquals(GuestActivityOutcome.warning, window.entries.single().outcome)
    }

    @Test
    fun theWindowIsBoundedAndSaysSo() {
        val incoming = (201 downTo 1).map { entry(at = it.toLong(), taskId = "task-$it") }
        val window = GuestActivityWindow().merge(incoming)

        assertEquals(GuestActivityWindow.maxEntries, window.entries.size)
        assertTrue(window.capped)
        assertEquals("task-201", window.entries.first().taskId)
        assertEquals("task-2", window.entries.last().taskId)
    }

    @Test
    fun taskTypesAndOutcomesHaveClosedLabels() {
        assertEquals("Start", GuestActivityLabels.taskType("qmstart"))
        assertEquals("Backup", GuestActivityLabels.taskType("vzdump"))
        assertEquals("custom_task", GuestActivityLabels.taskType("custom_task"))
        assertEquals(
            "Finished · reported warnings",
            GuestActivityLabels.outcome(GuestActivityOutcome.warning),
        )
        assertEquals(
            "Finished · reported an error",
            GuestActivityLabels.outcome(GuestActivityOutcome.failed),
        )
        assertEquals(
            "Outcome not reported",
            GuestActivityLabels.outcome(GuestActivityOutcome.unknown),
        )
    }

    @Test
    fun durationIsUnavailableWithoutAnEndOrWhenTheOrderIsImpossible() {
        val running = entry(at = 1_000).copy(endedAt = null)
        assertEquals("Duration unavailable", GuestActivityLabels.duration(running.duration))
        val impossible = entry(at = 1_000).copy(
            endedAt = Instant.fromEpochMilliseconds(999),
        )
        assertEquals("Duration unavailable", GuestActivityLabels.duration(impossible.duration))
        assertNotNull(entry(at = 1_000).duration)
        assertEquals("1m 00s", GuestActivityLabels.duration(60.seconds))
    }
}
