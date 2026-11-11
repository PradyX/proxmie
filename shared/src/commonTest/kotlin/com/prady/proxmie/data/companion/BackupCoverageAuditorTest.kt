package com.prady.proxmie.data.companion

import com.prady.proxmie.data.storage.BackupActivityParser
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.LiveNode
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.inventory.ResourceMetrics
import com.prady.proxmie.testing.FAKE_CERT
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-11-07T12:00:00Z")
private val ADDRESS = ServerAddress.parse("https://pve.lab:8006")
private val TOKEN = ApiToken("root@pve!companion", "synthetic-not-a-real-token")

private fun inventory(
    vararg nodes: String,
    partial: Boolean = false,
) = LiveInventory(
    connectionId = "lab",
    sourceUrl = ADDRESS.url,
    checkedAt = NOW,
    nodes = nodes.map { LiveNode(it, NodeStatus.online, ResourceMetrics()) },
    guests = emptyList(),
    skippedRows = if (partial) 1 else 0,
)

private fun taskRow(index: Int, node: String = "pve1"): Map<String, Any?> = mapOf(
    "type" to "vzdump",
    "upid" to "UPID:$node:0000ABCD:00000001:${index.toString(16).padStart(8, '0')}:vzdump:100:root@pam:",
    "node" to node,
    "starttime" to 1_700_000_000 + index,
    "endtime" to 1_700_000_100 + index,
    "status" to "OK",
    "id" to 100,
)

private fun permissions(vararg nodes: String): Map<String, Any?> = nodes.associate {
    "/nodes/$it" to mapOf("Sys.Audit" to 1)
}

class BackupCoverageAuditorTest {

    @Test
    fun auditsAtMostTwoNodesAndLeavesTheNextReadUnknown() = runTest {
        val transport = FakeProxmoxTransport().apply {
            // Empty pages drain immediately for whichever node is selected.
            nodeBackupTasksPayload = emptyList<Any?>()
            nodePermissionsPayload = permissions("pve1", "pve2", "pve3")
        }
        val auditor = BackupCoverageAuditor(transport, BackupActivityParser())
        val snapshot = inventory("pve1", "pve2", "pve3")

        val first = auditor.audit("lab", ADDRESS, TOKEN, FAKE_CERT, snapshot, NOW).coverage

        assertEquals(listOf("pve1", "pve2", "pve3"), first.map { it.node })
        assertTrue(first[0].complete)
        assertTrue(first[1].complete)
        assertFalse(first[2].complete, "an unaudited node is unknown, not clean")
        assertEquals(4, transport.nodeBackupTasksCalls)
        assertEquals(2, transport.nodePermissionCalls)

        val second = auditor.audit("lab", ADDRESS, TOKEN, FAKE_CERT, snapshot, NOW).coverage
        assertTrue(second[0].complete, "rotation starts with the next node")
        assertFalse(second[1].complete, "the previous read is not assumed current")
        assertTrue(second[2].complete)
    }

    @Test
    fun aFullPageWithoutADrainNeverClaimsCompleteCoverage() = runTest {
        val transport = FakeProxmoxTransport().apply {
            nodeBackupTasksPayload = (0 until 50).map { taskRow(it) }
            nodePermissionsPayload = permissions("pve1")
        }
        val auditor = BackupCoverageAuditor(transport, BackupActivityParser())

        val coverage = auditor.audit("lab", ADDRESS, TOKEN, FAKE_CERT, inventory("pve1"), NOW)
            .coverage
            .single()

        assertFalse(coverage.complete)
        assertEquals(4, transport.nodeBackupTasksCalls, "active plus three archive pages")
        assertFalse(coverage.from == NOW, "the bounded window retains its oldest task time")
    }

    @Test
    fun missingAuditPermissionAndMalformedPagesStayIncomplete() = runTest {
        val transport = FakeProxmoxTransport().apply {
            nodeBackupTasksPayload = listOf(taskRow(0))
            nodePermissionsPayload = mapOf("/nodes/pve1" to mapOf("VM.Audit" to 1))
        }
        val auditor = BackupCoverageAuditor(transport, BackupActivityParser())
        assertFalse(
            auditor.audit("lab", ADDRESS, TOKEN, FAKE_CERT, inventory("pve1"), NOW)
                .coverage
                .single()
                .complete,
        )

        val malformed = FakeProxmoxTransport().apply {
            nodeBackupTasksPayload = mapOf("not" to "a list")
            nodePermissionsPayload = permissions("pve1")
        }
        assertFalse(
            BackupCoverageAuditor(malformed, BackupActivityParser())
                .audit("lab", ADDRESS, TOKEN, FAKE_CERT, inventory("pve1"), NOW)
                .coverage
                .single()
                .complete,
        )
    }

    @Test
    fun partialInventoryAndNoInventoryAreNeverComplete() = runTest {
        val transport = FakeProxmoxTransport().apply {
            nodeBackupTasksPayload = listOf(taskRow(0))
            nodePermissionsPayload = permissions("pve1")
        }
        val auditor = BackupCoverageAuditor(transport, BackupActivityParser())

        assertFalse(
            auditor.audit(
                "lab",
                ADDRESS,
                TOKEN,
                FAKE_CERT,
                inventory("pve1", partial = true),
                NOW,
            ).coverage.single().complete,
        )
        assertFalse(
            auditor.audit("lab", ADDRESS, TOKEN, FAKE_CERT, null, NOW)
                .coverage
                .single()
                .complete,
        )
    }

    @Test
    fun aMultiPageCatchupResumesOnTheNextAudit() = runTest {
        val transport = FakeProxmoxTransport().apply {
            nodeBackupTasksPayload = emptyList<Any?>()
            nodeBackupTasksPages = mapOf(
                "archive:0" to (0 until 50).map { taskRow(it) },
                "archive:50" to (50 until 100).map { taskRow(it) },
                "archive:100" to (100 until 150).map { taskRow(it) },
            )
            nodePermissionsPayload = permissions("pve1")
        }
        val auditor = BackupCoverageAuditor(transport, BackupActivityParser())

        val first = auditor.audit("lab", ADDRESS, TOKEN, FAKE_CERT, inventory("pve1"), NOW)
            .coverage
            .single()
        assertFalse(first.complete, "three full pages do not yet prove a drained window")

        val second = auditor.audit("lab", ADDRESS, TOKEN, FAKE_CERT, inventory("pve1"), NOW)
            .coverage
            .single()
        assertTrue(second.complete, "the fourth page drains the resumed window")
        assertEquals(6, transport.nodeBackupTasksCalls)
    }

    @Test
    fun pageTasksAreRetainedForTheTaskLedger() = runTest {
        val transport = FakeProxmoxTransport().apply {
            nodeBackupTasksPayload = listOf(taskRow(0))
            nodePermissionsPayload = permissions("pve1")
        }
        val auditor = BackupCoverageAuditor(transport, BackupActivityParser())

        val audit = auditor.audit("lab", ADDRESS, TOKEN, FAKE_CERT, inventory("pve1"), NOW)

        assertEquals(1, audit.tasks.size)
        assertEquals("UPID:pve1:0000ABCD:00000001:00000000:vzdump:100:root@pam:", audit.tasks.single().taskId)
        assertEquals(100L, audit.tasks.single().guestId)
    }

}
