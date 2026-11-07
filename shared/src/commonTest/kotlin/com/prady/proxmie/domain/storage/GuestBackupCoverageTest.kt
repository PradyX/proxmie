package com.prady.proxmie.domain.storage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun job(
    id: String,
    selection: JobSelection,
    enabled: Boolean = true,
    vmids: List<Int> = emptyList(),
    excludes: List<Int> = emptyList(),
    pool: String? = null,
) = BackupJob(
    id = id,
    enabled = enabled,
    schedule = "daily",
    storage = "backup",
    selection = selection,
    vmids = vmids,
    excludes = excludes,
    pool = pool,
)

class GuestBackupCoverageTest {
    @Test
    fun anExplicitJobCoversOnlyItsListedAndUnexcludedGuests() {
        val jobs = listOf(job("nightly", JobSelection.explicit, vmids = listOf(100, 101), excludes = listOf(101)))

        val coverage = jobs.coverageForGuest(100)
        assertEquals(1, coverage.size)
        assertEquals("nightly", coverage.single().jobId)
        assertEquals("This VM or LXC is listed by ID", coverage.single().reason)
        assertTrue(jobs.coverageForGuest(101).isEmpty())
        assertTrue(jobs.coverageForGuest(102).isEmpty())
    }

    @Test
    fun anAllGuestsJobCoversEverythingExceptItsExclusions() {
        val jobs = listOf(job("weekly", JobSelection.all, excludes = listOf(100)))

        assertTrue(jobs.coverageForGuest(100).isEmpty())
        val coverage = jobs.coverageForGuest(200)
        assertEquals(1, coverage.size)
        assertEquals(
            "This job covers all guests, minus its listed exclusions",
            coverage.single().reason,
        )
    }

    @Test
    fun aPoolJobIsListedAsUnprovenUnlessItExcludesTheGuest() {
        val jobs = listOf(
            job("pool", JobSelection.pool, pool = "media", excludes = listOf(300)),
        )

        val coverage = jobs.coverageForGuest(100)
        assertEquals(1, coverage.size)
        assertEquals(
            "Selected by pool media; whether this VM or LXC is currently a member " +
                "is not proven by this read",
            coverage.single().reason,
        )
        assertTrue(jobs.coverageForGuest(300).isEmpty())
    }

    @Test
    fun disabledJobsAreStillReportedWithTheirState() {
        val jobs = listOf(job("paused", JobSelection.explicit, enabled = false, vmids = listOf(100)))

        val coverage = jobs.coverageForGuest(100).single()
        assertEquals(false, coverage.enabled)
        assertEquals("daily", coverage.schedule)
        assertEquals("backup", coverage.storage)
    }
}
