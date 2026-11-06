package com.prady.proxmie.domain.companion

import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.LiveNode
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.inventory.ResourceMetrics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val CONNECTION = "server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private val NOW = Instant.parse("2026-11-06T12:00:00Z")

private fun node(name: String, status: NodeStatus = NodeStatus.online) =
    LiveNode(name = name, status = status, metrics = ResourceMetrics())

private fun guest(
    id: Long,
    name: String,
    status: GuestStatus = GuestStatus.running,
    template: Boolean = false,
    memory: Long? = null,
) = LiveGuest(
    connectionId = CONNECTION,
    id = id,
    kind = GuestKind.vm,
    node = "pve1",
    name = name,
    status = status,
    template = template,
    metrics = ResourceMetrics(memory = memory, maxMemory = if (memory == null) null else 100),
)

private fun inventory(
    nodes: List<LiveNode> = listOf(node("pve1")),
    guests: List<LiveGuest> = emptyList(),
    checkedAt: Instant = NOW,
) = LiveInventory(
    connectionId = CONNECTION,
    sourceUrl = "https://pve.lab:8006",
    checkedAt = checkedAt,
    nodes = nodes,
    guests = guests,
)

class LabBriefTest {

    @Test
    fun withNoEvidenceTheBriefStillSaysJournalsAreUnmonitored() {
        val brief = buildLabBrief(inventory = null, now = NOW)
        val entry = brief.entries.single()
        assertEquals("Node journals are not monitored yet", entry.headline)
        assertEquals(BriefTarget.nodes, entry.target)
        assertTrue(entry.lastKnown)
        assertEquals(0, brief.entries.count { it.kind == BriefKind.attention })
    }

    @Test
    fun offlineNodesAndHighMemoryGuestsBecomeOneAttentionLine() {
        val brief = buildLabBrief(
            inventory = inventory(
                nodes = listOf(node("pve1"), node("pve2", NodeStatus.offline)),
                guests = listOf(
                    guest(100, "hot", memory = 90),
                    guest(101, "cold", memory = 40),
                    guest(102, "hot-template", template = true, memory = 95),
                    guest(103, "hot-stopped", status = GuestStatus.stopped, memory = 95),
                ),
            ),
            inventoryFresh = true,
            now = NOW,
        )
        val attention = brief.entries.single { it.kind == BriefKind.attention }
        assertEquals("1 node not online · 1 guest at high memory", attention.headline)
        assertEquals("Highest: hot · open Guests for the list", attention.detail)
        assertEquals(BriefTarget.guests, attention.target)
        assertFalse(attention.lastKnown)
        assertEquals(NOW, attention.checkedAt)
    }

    @Test
    fun aCleanReadOnlyDescribesWhatTheServerReported() {
        val brief = buildLabBrief(
            inventory = inventory(guests = listOf(guest(100, "web"))),
            inventoryFresh = true,
            now = NOW,
        )
        val attention = brief.entries.single { it.kind == BriefKind.attention }
        assertEquals("All visible nodes online, no flagged guests", attention.headline)
        assertEquals("1 running · 0 stopped · from the latest read", attention.detail)
        assertEquals(BriefTarget.nodes, attention.target)
    }

    @Test
    fun aStaleReadIsMarkedLastKnown() {
        val brief = buildLabBrief(
            inventory = inventory(nodes = listOf(node("pve1", NodeStatus.offline))),
            inventoryFresh = false,
            now = NOW,
        )
        assertTrue(brief.entries.single { it.kind == BriefKind.attention }.lastKnown)
    }

    @Test
    fun aBackupWindowWithoutEvidenceIsUnknownNotAbsent() {
        val brief = buildLabBrief(
            inventory = null,
            backupCheckedAt = NOW - 5.minutes,
            backupFresh = true,
            now = NOW,
        )
        val backup = brief.entries.single { it.kind == BriefKind.backup }
        assertEquals("No backup evidence in the last day", backup.headline)
        assertEquals("Coverage for this window is unknown. Missing evidence is not evidence of absence.", backup.detail)
        assertEquals(BriefTarget.storage, backup.target)
        assertFalse(backup.lastKnown)
    }

    @Test
    fun theNewestRecentBackupLeadsAndFailuresAreGrouped() {
        val brief = buildLabBrief(
            inventory = null,
            backupTasks = listOf(
                BriefBackupTask(NOW - 1.hours, "pve1", "succeeded", durationSeconds = 95),
                BriefBackupTask(NOW - 2.hours, "pve1", "failed"),
                BriefBackupTask(NOW - 3.hours, "pve2", "warning"),
                BriefBackupTask(NOW - 25.hours, "pve2", "failed"),
            ),
            backupCheckedAt = NOW - 5.minutes,
            backupFresh = true,
            now = NOW,
        )
        val backup = brief.entries.filter { it.kind == BriefKind.backup }
        assertEquals(2, backup.size)
        assertEquals("Backup finished OK", backup[0].headline)
        assertEquals("node pve1 · 1m35s", backup[0].detail)
        assertEquals("2 more backup tasks ended with warnings or failures", backup[1].headline)
        assertFalse(backup[0].lastKnown)
    }

    @Test
    fun partialBackupCoverageIsMarkedLastKnown() {
        val brief = buildLabBrief(
            inventory = null,
            backupTasks = listOf(BriefBackupTask(NOW - 1.hours, "pve1", "failed")),
            backupCoverage = listOf(BriefBackupCoverage(complete = false)),
            backupCheckedAt = NOW,
            backupFresh = true,
            now = NOW,
        )
        val backup = brief.entries.single { it.kind == BriefKind.backup }
        assertEquals("Backup failed", backup.headline)
        assertTrue(backup.lastKnown)
        assertTrue("coverage partial" in backup.detail)
    }

    @Test
    fun visitChangesAreOnlyTheDeltasBothVisitsMeasured() {
        val previous = VisitSnapshot(NOW - 1.hours, running = 1, stopped = 2, offlineNodes = 0)
        val current = VisitSnapshot(NOW, running = 2, stopped = 1, offlineNodes = 0)
        val brief = buildLabBrief(
            inventory = null,
            previousVisit = previous,
            currentVisit = current,
            now = NOW,
        )
        val changes = brief.entries.single { it.kind == BriefKind.changes }
        assertEquals("Since your last visit (11:00)", changes.headline)
        assertEquals("1 more guest running · 1 fewer guest stopped", changes.detail)
        assertTrue(changes.lastKnown)
        assertEquals(NOW - 1.hours, changes.checkedAt)
    }

    @Test
    fun journalCoverageComesOnlyFromBoundedReads() {
        val brief = buildLabBrief(
            inventory = null,
            journalSources = listOf(
                BriefJournalSource(
                    node = "pve1",
                    monitored = true,
                    findings = 2,
                    checkedAt = NOW - 1.minutes,
                ),
                BriefJournalSource(node = "pve2", monitored = false, findings = 0),
            ),
            now = NOW,
        )
        val journal = brief.entries.single { it.kind == BriefKind.journal }
        assertEquals("2 journal findings on 1 node", journal.headline)
        assertEquals(BriefTarget.nodes, journal.target)
        assertFalse(journal.lastKnown)
    }

    @Test
    fun anOldJournalReadIsMarkedLastKnown() {
        val brief = buildLabBrief(
            inventory = null,
            journalSources = listOf(
                BriefJournalSource(
                    node = "pve1",
                    monitored = true,
                    findings = 0,
                    checkedAt = NOW - 2.hours,
                ),
            ),
            now = NOW,
        )
        val journal = brief.entries.single { it.kind == BriefKind.journal }
        assertEquals("No reviewed journal findings on 1 node", journal.headline)
        assertTrue(journal.lastKnown)
    }

    @Test
    fun anUnmonitoredPermissionCheckOnlyChangesTheHint() {
        val brief = buildLabBrief(
            inventory = null,
            journalSources = listOf(
                BriefJournalSource(node = "pve1", monitored = false, findings = 0, permissionChecked = true),
            ),
            now = NOW,
        )
        val journal = brief.entries.single { it.kind == BriefKind.journal }
        assertEquals("Open a node’s View journal card to run a bounded read", journal.detail)
        assertNull(journal.checkedAt)
    }
}
