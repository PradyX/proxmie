package com.prady.proxmie.data.storage

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.storage.JobSelection
import com.prady.proxmie.domain.storage.timestampLabel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BackupJobParserTest {
    private val parser = BackupJobParser()

    private fun job(id: String, extra: Map<String, Any?> = emptyMap()) = mapOf<String, Any?>(
        "id" to id,
        "schedule" to "mon..fri 02:30",
        "storage" to "backup-store",
        "vmid" to "100,101",
        "enabled" to 1,
        "next-run" to 1_700_000_000,
        "timezone" to "Europe/Berlin",
    ) + extra

    @Test
    fun aJobCarriesItsScheduleStorageAndCoverage() {
        val parsed = parser.parse(job("nightly"), id = "nightly")
        assertEquals("nightly", parsed.id)
        assertEquals("mon..fri 02:30", parsed.schedule)
        assertEquals("backup-store", parsed.storage)
        assertEquals(listOf(100, 101), parsed.vmids)
        assertEquals(JobSelection.explicit, parsed.selection)
        assertEquals(1_700_000_000L, parsed.nextRun)
        assertEquals("Europe/Berlin", parsed.nextRunTimezone)
        assertTrue(parsed.enabled)
        assertEquals(listOf(100, 101), parsed.coveredIds)
    }

    @Test
    fun allAndPoolSelectionsAreNotFlattenedIntoIds() {
        val all = parser.parse(job("all", mapOf("all" to 1, "exclude" to "101")), id = "all")
        assertEquals(JobSelection.all, all.selection)
        assertTrue(all.covers(100))
        assertEquals(false, all.covers(101))
        assertEquals("All guests except 101 (future guests included)", all.selectionLabel)

        val pool = parser.parse(
            job("pooled", mapOf("all" to 0, "pool" to "lab", "vmid" to null)),
            id = "pooled",
        )
        assertEquals(JobSelection.pool, pool.selection)
        assertEquals(false, pool.covers(100))
        assertEquals("Pool lab (membership can change)", pool.selectionLabel)
    }

    @Test
    fun explicitJobsRemoveExcludedGuestsFromCoverage() {
        val parsed = parser.parse(job("partial", mapOf("exclude" to "101")), id = "partial")
        assertEquals(listOf(100), parsed.coveredIds)
        assertEquals(1, parsed.excludes.size)
        assertEquals("2 listed VM/LXCs · 1 excluded", parsed.selectionLabel)
    }

    @Test
    fun retentionIsParsedAndUnknownFormsStayUnsupported() {
        val daily = parser.retention("keep-last=3,keep-daily=7")
        assertEquals(3, daily.retention.keepLast)
        assertEquals(7, daily.retention.keepDaily)
        assertEquals(false, daily.unsupported)
        assertEquals("last 3, daily 7", daily.retention.label)

        val unknown = parser.retention("keep-last=3,keep-hourly=24")
        assertTrue(unknown.unsupported)
        assertEquals(3, unknown.retention.keepLast)
        assertEquals("last 3", unknown.retention.label)
    }

    @Test
    fun jobsSkipsUnreadableRowsWithoutHidingTheRest() {
        val jobs = parser.jobs(
            listOf(
                job("b"),
                job("a"),
                mapOf("id" to "bad id", "schedule" to "02:00", "storage" to "local"),
                mapOf("id" to "no-storage", "schedule" to "02:00"),
                "not a row",
            ),
        )
        assertEquals(listOf("a", "b"), jobs.map { it.id })
    }

    @Test
    fun unreadableJobRowsAreCountedAsAPartialRead() {
        val report = parser.report(
            listOf(
                job("a"),
                mapOf("id" to "bad id", "schedule" to "02:00", "storage" to "local"),
                mapOf("id" to "no-storage", "schedule" to "02:00"),
                "not a row",
            ),
        )
        assertEquals(1, report.jobs.size)
        assertEquals(3, report.skippedRows)
        assertTrue(report.partial)
    }

    @Test
    fun aWrongIdOrMissingScheduleIsRefused() {
        assertFailsWith<ConnectionFailure> {
            parser.parse(job("other"), id = "expected")
        }
        assertFailsWith<ConnectionFailure> {
            parser.parse(mapOf("id" to "x", "storage" to "local"), id = "x")
        }
    }

    @Test
    fun scheduleExplanationMatchesFlutterCopy() {
        assertEquals("Every day at 02:30", parser.explain("2:30"))
        assertEquals("Every Mon–Fri at 02:30", parser.explain("mon..fri 02:30"))
        assertEquals("Every Sat at 23:00", parser.explain("sat 23:00"))
        assertEquals(
            "Custom Proxmox calendar expression, kept exactly as stored",
            parser.explain("*/15 * * * *"),
        )
    }

    @Test
    fun rootOnlyScriptsAndUnreadableRetentionAreRecordedAsFacts() {
        val parsed = parser.parse(
            job("root-only", mapOf("script" to "/root/backup.sh", "prune-backups" to "keep-hourly=4")),
            id = "root-only",
        )
        assertTrue(parsed.rootOnlyScript)
        assertTrue(parsed.retentionUnsupported)
    }

    @Test
    fun timestampsSayUnavailableRatherThanGuessing() {
        assertEquals("Unavailable", timestampLabel(null))
        assertTrue(timestampLabel(1_700_000_000).endsWith("UTC"))
    }
}
