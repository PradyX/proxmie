package com.prady.proxmie.data.storage

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.storage.BackupActivityOutcome
import com.prady.proxmie.domain.storage.BackupActivityRequests
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupActivityParserTest {
    private fun task(
        id: String = "UPID:pve:0000ABCD:00000001:00000002:vzdump:100:root@pam:",
        start: Any? = 1_700_000_000,
        end: Any? = 1_700_000_100,
        status: Any? = "OK",
        guest: Any? = 100,
    ): Map<String, Any?> = mapOf(
        "type" to "vzdump",
        "upid" to id,
        "node" to "pve",
        "starttime" to start,
        "endtime" to end,
        "status" to status,
        "id" to guest,
    )

    @Test
    fun requestMatchesFluttersClusterTaskRead() {
        val request = BackupActivityRequests.list()
        assertEquals("GET", request.method)
        assertEquals("cluster/tasks", request.path)
    }

    @Test
    fun parserKeepsOnlyBackupTasksAndMapsReportedOutcomes() {
        val report = BackupActivityParser().parse(
            listOf(
                task(),
                task(
                    id = "UPID:pve:0000ABCE:00000003:00000004:vzdump:101:root@pam:",
                    start = 1_700_000_200,
                    end = 1_700_000_300,
                    status = "WARNINGS: 2",
                    guest = 101,
                ),
                mapOf("type" to "qmstart", "upid" to "ignored"),
            ),
        )

        assertEquals(2, report.activities.size)
        assertEquals(100L, report.activities.last().guestId)
        assertEquals(BackupActivityOutcome.reportedOk, report.activities.last().outcome)
        assertEquals(101L, report.activities.first().guestId)
        assertEquals(BackupActivityOutcome.reportedWarning, report.activities.first().outcome)
        assertTrue(!report.partial)
    }

    @Test
    fun missingStatusAndInconsistentTimesStayUnknown() {
        val parser = BackupActivityParser()
        assertNull(
            parser.parse(listOf(task(status = null, end = null))).activities.single().endedAt,
        )
        assertEquals(
            BackupActivityOutcome.unknown,
            parser.parse(listOf(task(status = null, end = null))).activities.single().outcome,
        )
        assertEquals(
            BackupActivityOutcome.running,
            parser.parse(listOf(task(status = "running", end = null))).activities.single().outcome,
        )
        val invalid = parser.parse(listOf(task(end = 0)))
        assertEquals(BackupActivityOutcome.unknown, invalid.activities.single().outcome)
        assertNull(invalid.activities.single().endedAt)
        assertTrue(invalid.partial)
    }

    @Test
    fun uppercaseRunningWarningsAndUnknownUseTheSameEncodingsAsUpstream() {
        val parser = BackupActivityParser()
        assertEquals(
            BackupActivityOutcome.running,
            parser.parse(listOf(task(status = "RUNNING", end = null))).activities.single().outcome,
        )
        assertEquals(
            BackupActivityOutcome.reportedWarning,
            parser.parse(listOf(task(status = "WARNINGS: 12"))).activities.single().outcome,
        )
        assertEquals(
            BackupActivityOutcome.unknown,
            parser.parse(listOf(task(status = "unexpected status"))).activities.single().outcome,
        )
    }

    @Test
    fun malformedDuplicateAndUnsafeRowsAreCountedButDoNotHideTheRest() {
        val report = BackupActivityParser().parse(
            listOf(
                task(),
                task(),
                "bad",
                mapOf(
                    "type" to "vzdump",
                    "node" to "../bad",
                    "upid" to "UPID:unsafe",
                ),
            ),
        )

        assertEquals(1, report.activities.size)
        assertEquals(3, report.skippedRows)
        assertTrue(report.partial)
        assertFailsWith<ConnectionFailure> { BackupActivityParser().parse(mapOf<String, Any?>()) }
        assertTrue(BackupActivityParser().parse(emptyList<Any?>()).activities.isEmpty())
    }

    @Test
    fun nodePagesKeepTheirRowCountAndNeverHideForeignOrMixedRows() {
        val parser = BackupActivityParser()
        val page = parser.parsePage(listOf(task()), "pve")
        assertEquals(1, page.rowCount)
        assertFalse(page.partial)

        assertTrue(parser.parsePage(listOf(task()), "pve2").partial)
        assertTrue(
            parser.parsePage(
                listOf(task(), mapOf("type" to "qmstart", "upid" to "ignored")),
                "pve",
            ).partial,
        )
        assertFailsWith<ConnectionFailure> {
            parser.parsePage((0..50).map { task() }, "pve")
        }
    }

    @Test
    fun rawErrorTextAndUserFieldNeverReachTheModel() {
        val report = BackupActivityParser().parse(
            listOf(
                task(status = "ERROR: token=secret") + mapOf(
                    "user" to "raw-user-field",
                    "log" to "raw task log",
                ),
            ),
        )
        val activity = report.activities.single()
        assertEquals(BackupActivityOutcome.reportedError, activity.outcome)
        assertTrue(activity.toString().contains("raw-user-field").not())
        assertTrue(activity.toString().contains("raw task log").not())
        assertTrue(activity.toString().contains("token=secret").not())
    }
}
