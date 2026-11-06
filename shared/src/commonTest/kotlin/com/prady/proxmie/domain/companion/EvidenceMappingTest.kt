package com.prady.proxmie.domain.companion

import com.prady.proxmie.domain.storage.BackupActivity
import com.prady.proxmie.domain.storage.BackupActivityOutcome
import com.prady.proxmie.domain.storage.BackupActivityReport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val CONNECTION = "server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private val NOW = Instant.parse("2026-11-06T12:00:00Z")

class BackupEvidenceTest {

    @Test
    fun aTaskReportIsReducedToTheBriefsBackupShape() {
        val report = BackupActivityReport(
            activities = listOf(
                BackupActivity(
                    taskId = "UPID:pve:1:vzdump:100:root@pam:",
                    node = "pve1",
                    outcome = BackupActivityOutcome.reportedOk,
                    startedAt = NOW - 1.hours,
                    endedAt = NOW - 59.minutes,
                ),
                BackupActivity(
                    taskId = "UPID:pve:2:vzdump:101:root@pam:",
                    node = "pve2",
                    outcome = BackupActivityOutcome.reportedWarning,
                    startedAt = NOW - 2.hours,
                    endedAt = NOW - 2.hours + 30.minutes,
                ),
                BackupActivity(
                    taskId = "UPID:pve:3:vzdump:102:root@pam:",
                    node = "pve1",
                    outcome = BackupActivityOutcome.reportedError,
                    startedAt = NOW - 3.hours,
                ),
            ),
        )

        val evidence = report.toBackupEvidence(CONNECTION, NOW)

        assertEquals(CONNECTION, evidence.connectionId)
        assertEquals(NOW, evidence.checkedAt)
        assertTrue(evidence.fresh)
        assertEquals(listOf("succeeded", "warning", "failed"), evidence.tasks.map { it.result })
        assertEquals(listOf("pve1", "pve2", "pve1"), evidence.tasks.map { it.node })
        assertEquals(60L, evidence.tasks[0].durationSeconds)
        assertTrue(evidence.coverage.single().complete)
    }

    @Test
    fun incompleteReportsAndUndatedTasksStayHonest() {
        val report = BackupActivityReport(
            activities = listOf(
                BackupActivity(
                    taskId = "UPID:pve:1:vzdump:100:root@pam:",
                    node = "pve1",
                    outcome = BackupActivityOutcome.running,
                    startedAt = null,
                ),
                BackupActivity(
                    taskId = "UPID:pve:2:vzdump:101:root@pam:",
                    node = "pve1",
                    outcome = BackupActivityOutcome.unknown,
                    startedAt = NOW,
                ),
            ),
            skippedRows = 1,
        )

        val evidence = report.toBackupEvidence(CONNECTION, NOW, fresh = false)

        assertEquals(listOf("unknown"), evidence.tasks.map { it.result })
        assertEquals(1, evidence.tasks.size)
        assertFalse(evidence.fresh)
        assertFalse(evidence.coverage.single().complete)
    }
}

class JournalEvidenceTest {

    @Test
    fun aSettledReadBecomesTheBriefSourceWithoutChangingItsCounts() {
        val evidence = assertNotNull(
            journalEvidenceOf(
                connectionId = CONNECTION,
                node = "pve1",
                monitored = true,
                permissionChecked = true,
                findings = 3,
                checkedAt = NOW,
            ),
        )
        val brief = evidence.toBriefSource()
        assertEquals("pve1", brief.node)
        assertTrue(brief.monitored)
        assertTrue(brief.permissionChecked)
        assertEquals(3, brief.findings)
        assertEquals(NOW, brief.checkedAt)
    }

    @Test
    fun aReadThatCannotBeAttributedIsNotEvidence() {
        assertNull(
            journalEvidenceOf(
                connectionId = null,
                node = "pve1",
                monitored = true,
                permissionChecked = true,
                findings = 1,
                checkedAt = NOW,
            ),
        )
        assertNull(
            journalEvidenceOf(
                connectionId = CONNECTION,
                node = "",
                monitored = true,
                permissionChecked = true,
                findings = 1,
                checkedAt = NOW,
            ),
        )
    }
}
