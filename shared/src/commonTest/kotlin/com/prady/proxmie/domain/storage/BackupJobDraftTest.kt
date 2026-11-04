package com.prady.proxmie.domain.storage

import com.prady.proxmie.data.storage.BackupRunParser
import com.prady.proxmie.data.storage.BackupRunReceipt
import com.prady.proxmie.domain.connections.ConnectionFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupJobDraftTest {
    private fun job(
        id: String = "nightly",
        schedule: String = "mon..fri 02:30",
        node: String? = null,
        selection: JobSelection = JobSelection.explicit,
        vmids: List<Int> = listOf(100, 101),
        excludes: List<Int> = emptyList(),
        retention: JobRetention = JobRetention(keepLast = 3),
        unsupportedRetention: Boolean = false,
    ) = BackupJob(
        id = id,
        enabled = true,
        schedule = schedule,
        storage = "backup-store",
        selection = selection,
        node = node,
        vmids = vmids,
        excludes = excludes,
        pool = if (selection == JobSelection.pool) "lab" else null,
        mode = "snapshot",
        compression = "zstd",
        retention = retention,
        retentionUnsupported = unsupportedRetention,
    )

    @Test
    fun aNewDraftStartsWithDocumentedSafeDefaults() {
        val draft = BackupJobDraft.new("backup-0000000000000001", "backup-store")
        assertTrue(draft.enabled)
        assertEquals(JobSelection.explicit, draft.selection)
        assertEquals("snapshot", draft.mode)
        assertEquals("zstd", draft.compression)
        assertEquals(emptyList(), draft.problems().filter { it.field != "vmids" && it.field != "schedule" })
        assertTrue(draft.problems().any { it.field == "schedule" })
        assertTrue(draft.problems().any { it.field == "vmids" })
    }

    @Test
    fun theCreateBodyUsesTheDocumentedClusterBackupFields() {
        val draft = BackupJobDraft.new("backup-0000000000000001", "backup-store").copy(
            schedule = "mon..fri 04:30",
            node = "pve1",
            vmidsText = "101, 100",
            excludesText = "102",
            comment = "Nightly",
            notificationMode = "auto",
            repeatMissed = true,
            keepLast = "7",
            keepDaily = "5",
        )
        assertEquals(emptyList(), draft.problems())
        val body = draft.createFields()
        assertEquals("backup-0000000000000001", body["id"])
        assertEquals(1, body["enabled"])
        assertEquals("mon..fri 04:30", body["schedule"])
        assertEquals("backup-store", body["storage"])
        assertEquals("pve1", body["node"])
        assertEquals("100,101", body["vmid"])
        assertEquals("102", body["exclude"])
        assertEquals("snapshot", body["mode"])
        assertEquals("zstd", body["compress"])
        assertEquals("keep-last=7,keep-daily=5", body["prune-backups"])
        assertEquals("Nightly", body["comment"])
        assertEquals("auto", body["notification-mode"])
        assertEquals(1, body["repeat-missed"])
        assertEquals(
            "cluster/backup",
            BackupJobRequests.create(body).path,
        )
        assertEquals("POST", BackupJobRequests.create(body).method)
    }

    @Test
    fun onlyRealDifferencesAreSentByAnUpdate() {
        val original = job()
        val draft = BackupJobDraft.from(original).copy(
            schedule = "mon..fri 04:30",
            keepLast = "7",
        )
        val body = draft.changedFields(original)
        assertEquals(setOf("schedule", "prune-backups"), body.keys)
        assertEquals("mon..fri 04:30", body["schedule"])
        assertEquals("keep-last=7", body["prune-backups"])
        assertTrue("storage" !in body)
        assertTrue("enabled" !in body)
        assertEquals(
            "cluster/backup/nightly",
            BackupJobRequests.update("nightly", body).path,
        )
        assertEquals("PUT", BackupJobRequests.update("nightly", body).method)
    }

    @Test
    fun switchingToAllGuestsDeletesTheExplicitIdList() {
        val original = job()
        val body = BackupJobDraft.from(original).copy(selection = JobSelection.all)
            .changedFields(original)
        assertEquals(1, body["all"])
        assertEquals("vmid", body["delete"])
        assertTrue("vmid" !in body)
    }

    @Test
    fun switchingToExplicitIdsSendsAllZeroAndTheSortedList() {
        val original = job(selection = JobSelection.all, vmids = emptyList())
        val body = BackupJobDraft.from(original).copy(
            selection = JobSelection.explicit,
            vmidsText = "103,101",
        ).changedFields(original)
        assertEquals(0, body["all"])
        assertEquals("101,103", body["vmid"])
    }

    @Test
    fun clearingNotificationAndCommentUsesDeleteTokens() {
        val original = job().copy(notificationMode = "legacy", comment = "old")
        val body = BackupJobDraft.from(original).copy(
            notificationMode = null,
            comment = "",
        ).changedFields(original)
        assertEquals("comment,notification-mode", body["delete"])
        assertTrue("comment" !in body)
        assertTrue("notification-mode" !in body)
    }

    @Test
    fun aChangedNotificationAndCommentAreSentAsTheirOwnFields() {
        val body = BackupJobDraft.from(job()).copy(
            notificationMode = "auto",
            comment = "Reviewed",
        ).changedFields(job())
        assertEquals("auto", body["notification-mode"])
        assertEquals("Reviewed", body["comment"])
    }

    @Test
    fun unsupportedRetentionIsNeverRewritten() {
        val original = job(retention = JobRetention(keepLast = 3), unsupportedRetention = true)
        val body = BackupJobDraft.from(original).copy(
            schedule = "02:30",
            keepLast = "99",
        ).changedFields(original)
        assertEquals(setOf("schedule"), body.keys)
        assertTrue(BackupJobDraft.from(original).problems().any { it.field == "retention" })
    }

    @Test
    fun aRootOnlyScriptBlocksTheWholeEdit() {
        val draft = BackupJobDraft.from(job().copy(rootOnlyScript = true))
        assertTrue(draft.problems().any { it.field == "script" })
        assertTrue(!draft.canSubmit())
    }

    @Test
    fun invalidIdsAndSchedulesAreRejectedBeforeARequestExists() {
        val draft = BackupJobDraft.new("not a job id", "backup-store").copy(
            vmidsText = "99,abc",
        )
        val problems = draft.problems().map { it.field }
        assertTrue("id" in problems)
        assertTrue("vmids" in problems)
        assertTrue("schedule" in problems)
    }

    @Test
    fun guestIdsMustBeWholeNumbersFromOneHundred() {
        val parsed = parseGuestIdsText("100, 101,100,99,abc,101")
        assertEquals(listOf(100, 101), parsed.ids)
        assertEquals(listOf("99", "abc"), parsed.invalid)
    }

    @Test
    fun theRunNowBodyMatchesTheGuiAndOmitsSchedulerFields() {
        val body = job().copy(
            notificationMode = "auto",
            retention = JobRetention(keepLast = 3, keepDaily = 7),
        ).runNowFields()
        assertEquals("backup-store", body["storage"])
        assertEquals(0, body["all"])
        assertEquals("100,101", body["vmid"])
        assertEquals("snapshot", body["mode"])
        assertEquals("zstd", body["compress"])
        assertEquals("keep-last=3,keep-daily=7", body["prune-backups"])
        assertEquals("auto", body["notification-mode"])
        listOf("enabled", "schedule", "id", "node", "comment", "repeat-missed").forEach {
            assertTrue(it !in body, "run body must omit $it")
        }
        val request = BackupJobRequests.run("pve1", body)
        assertEquals("POST", request.method)
        assertEquals("nodes/pve1/vzdump", request.path)
    }

    @Test
    fun anAllGuestJobRunsOnEveryOnlineNodeButAScopedJobDoesNot() {
        val all = planBackupRun(job(selection = JobSelection.all, vmids = emptyList()), listOf("pve2", "pve1"))
        assertEquals(listOf("pve1", "pve2"), all.targets)
        assertNull(all.problem)

        val scoped = planBackupRun(job(node = "pve1"), listOf("pve1", "pve2"))
        assertEquals(listOf("pve1"), scoped.targets)

        val offline = planBackupRun(job(node = "pve9"), listOf("pve1"))
        assertTrue(offline.targets.isEmpty())
        assertTrue(offline.problem!!.contains("pve9"))
    }

    @Test
    fun noOnlineNodeIsAProblemRatherThanAnEmptySuccess() {
        val plan = planBackupRun(job(selection = JobSelection.all, vmids = emptyList()), emptyList())
        assertTrue(plan.targets.isEmpty())
        assertTrue(plan.problem != null)
    }

    @Test
    fun theDeleteRequestUsesOneDeleteAndNoBody() {
        val request = BackupJobRequests.delete("nightly")
        assertEquals("DELETE", request.method)
        assertEquals("cluster/backup/nightly", request.path)
        assertNull(request.body)
        assertFailsWith<IllegalArgumentException> { BackupJobRequests.delete("../bad") }
    }

    @Test
    fun readbackAcceptsTheSentFieldsAndReportsTheFirstMismatch() {
        val original = job()
        val body = BackupJobDraft.from(original).copy(schedule = "04:30").changedFields(original)
        assertNull(backupReadBackMismatch(body, job(schedule = "04:30")))
        assertEquals(
            "schedule is mon..fri 02:30",
            backupReadBackMismatch(body, original),
        )
    }

    @Test
    fun readbackChecksDeletedFieldsAndRetention() {
        val after = job().copy(vmids = emptyList(), retention = JobRetention())
        assertNull(backupReadBackMismatch(mapOf("delete" to "vmid,prune-backups"), after))
        assertEquals(
            "retention is last 3",
            backupReadBackMismatch(mapOf("prune-backups" to "keep-last=7"), job()),
        )
    }

    @Test
    fun aTaskUpidIsAReceiptButNotCompletion() {
        assertEquals(
            BackupRunReceipt.Accepted("UPID:pve1:0001:0002:0003:vzdump:100:root@pam:"),
            BackupRunParser.parse("UPID:pve1:0001:0002:0003:vzdump:100:root@pam:"),
        )
        assertEquals(BackupRunReceipt.NoLocalGuests, BackupRunParser.parse("OK"))
        assertFailsWith<ConnectionFailure> { BackupRunParser.parse(null) }
        assertFailsWith<ConnectionFailure> { BackupRunParser.parse("not a task") }
    }

    @Test
    fun scheduleTranslationSplitsSimpleExpressionsAndKeepsCustomOnes() {
        assertEquals(SimpleBackupSchedule("mon..fri", 4, 30), BackupSchedule.parse("mon..fri 4:30"))
        assertEquals("mon..fri 04:30", BackupSchedule.expression("mon..fri", 4, 30))
        assertNull(BackupSchedule.expression("funday", 4, 30))
        assertEquals("Every Mon–Fri at 04:30", BackupSchedule.explain("mon..fri 4:30"))
    }
}
