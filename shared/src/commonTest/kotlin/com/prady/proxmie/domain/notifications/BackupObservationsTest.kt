package com.prady.proxmie.domain.notifications

import com.prady.proxmie.domain.companion.BackupEvidence
import com.prady.proxmie.domain.companion.BriefBackupCoverage
import com.prady.proxmie.domain.companion.BriefBackupTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private val CHECKED_AT = Instant.parse("2026-11-05T12:00:00Z")

private fun task(
    startedAt: Instant,
    node: String = "pve1",
    result: String = "failed",
    taskId: String? = null,
    guestId: Long? = null,
    durationSeconds: Long? = null,
) = BriefBackupTask(
    startedAt = startedAt,
    node = node,
    result = result,
    durationSeconds = durationSeconds,
    taskId = taskId,
    guestId = guestId,
)

private fun evidence(
    tasks: List<BriefBackupTask> = emptyList(),
    coverage: List<BriefBackupCoverage> = listOf(BriefBackupCoverage(complete = true)),
    fresh: Boolean = true,
) = BackupEvidence(
    connectionId = "lab",
    checkedAt = CHECKED_AT,
    tasks = tasks,
    coverage = coverage,
    fresh = fresh,
)

class BackupObservationsTest {

    @Test
    fun tasksMapToStableOccurrencesInsideTheWindow() {
        val observations = backupObservations(
            connectionId = "lab",
            evidence = evidence(
                tasks = listOf(
                    task(
                        startedAt = CHECKED_AT - 2.hours,
                        result = "failed",
                        taskId = "101",
                        guestId = 205,
                    ),
                    task(
                        startedAt = CHECKED_AT - 1.hours,
                        node = "pve2",
                        result = "succeeded",
                        durationSeconds = 65,
                    ),
                    task(
                        startedAt = CHECKED_AT - 3.hours,
                        result = "running",
                        taskId = "102",
                    ),
                    // Exactly at the window edge is outside it, and an older task
                    // must never be replayed as if it were recent.
                    task(startedAt = CHECKED_AT - 24.hours, result = "failed", taskId = "100"),
                    task(startedAt = CHECKED_AT - 30.hours, result = "failed", taskId = "99"),
                ),
            ),
        )

        val occurrences = observations.filterIsInstance<AlertObservation.Occurrence>()
        assertEquals(3, occurrences.size)

        assertEquals(AlertCode.BackupSucceeded, occurrences[0].code)
        assertEquals("backup:lab:2026-11-05T11:00:00Z:pve2:succeeded", occurrences[0].key)
        assertEquals("Backup on pve2", occurrences[0].subject)
        assertEquals("Finished OK · pve2 · 1m05s", occurrences[0].detail)
        assertEquals(CHECKED_AT - 1.hours, occurrences[0].observedAt)

        assertEquals(AlertCode.BackupFailed, occurrences[1].code)
        assertEquals("backup:lab:101:failed", occurrences[1].key)
        assertEquals("VM/LXC 205 on pve1", occurrences[1].subject)
        assertEquals("Failed · pve1", occurrences[1].detail)

        assertEquals(AlertCode.BackupStarted, occurrences[2].code)
        assertEquals("backup:lab:102:running", occurrences[2].key)

        val coverage = observations.filterIsInstance<AlertObservation.Condition>().single()
        assertEquals("backup-coverage:lab", coverage.key)
        assertEquals(AlertCode.BackupCoverageUnknown, coverage.code)
        assertFalse(coverage.active, "fully readable history is not an alert")
    }

    @Test
    fun staleOrPartialEvidenceKeepsCoverageVisibleWithoutReplayingTasks() {
        val stale = backupObservations(
            "lab",
            evidence(tasks = listOf(task(CHECKED_AT - 1.hours)), fresh = false),
        )
        assertTrue(
            stale.filterIsInstance<AlertObservation.Occurrence>().isEmpty(),
            "stale evidence is not proof that the task just happened",
        )
        assertTrue(stale.filterIsInstance<AlertObservation.Condition>().single().active)

        val partial = backupObservations(
            "lab",
            evidence(coverage = listOf(BriefBackupCoverage(complete = false))),
        )
        assertTrue(partial.filterIsInstance<AlertObservation.Condition>().single().active)

        val empty = backupObservations("lab", evidence(coverage = emptyList()))
        assertTrue(
            empty.filterIsInstance<AlertObservation.Condition>().single().active,
            "an absent coverage claim is unknown, not complete",
        )
    }

    @Test
    fun anUnreportedResultIsUnknownRatherThanASuccess() {
        val observations = backupObservations(
            "lab",
            evidence(
                tasks = listOf(
                    task(CHECKED_AT - 24.hours, result = "succeeded", taskId = "100"),
                    task(CHECKED_AT - 2.hours, result = "unexpected", taskId = "101"),
                ),
            ),
        )

        val occurrence = observations.filterIsInstance<AlertObservation.Occurrence>().single()
        assertEquals(AlertCode.BackupUnknown, occurrence.code)
        assertEquals("Outcome unknown · pve1", occurrence.detail)
    }
}
