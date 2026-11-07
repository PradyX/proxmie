package com.prady.proxmie.data.companion

import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.data.storage.BackupActivityParser
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.LiveNode
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.inventory.ResourceMetrics
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-11-07T12:00:00Z")

private class TestMemoryStorage : com.prady.proxmie.core.secure.SecureStorage {
    private val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun delete(key: String) {
        values.remove(key)
    }
}

private fun inventory(connectionId: String, vararg nodes: String) = LiveInventory(
    connectionId = connectionId,
    sourceUrl = "https://pve.lab:8006",
    checkedAt = NOW,
    nodes = nodes.map { LiveNode(it, NodeStatus.online, ResourceMetrics()) },
    guests = emptyList(),
)

private fun permissions(vararg nodes: String): Map<String, Any?> = nodes.associate {
    "/nodes/$it" to mapOf("Sys.Audit" to 1)
}

/**
 * Delegates everything to the scripted transport but holds every per-node
 * backup page until the test opens [gate], while recording how many page
 * readers were in flight at once.
 */
private class GatedTransport(
    private val delegate: ProxmoxTransport,
    private val gate: CompletableDeferred<Unit>,
) : ProxmoxTransport by delegate {
    var active = 0
    var maxActive = 0

    override suspend fun nodeBackupTasks(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        source: String,
        start: Int,
        limit: Int,
        since: Instant,
        until: Instant,
    ): Any? {
        active++
        maxActive = maxOf(maxActive, active)
        try {
            gate.await()
            return delegate.nodeBackupTasks(
                address, token, certificate, node, source, start, limit, since, until,
            )
        } finally {
            active--
        }
    }
}

class BackupEvidenceRepositoryTest {

    private suspend fun connected(transport: ProxmoxTransport): LiveConnectionController {
        val live = LiveConnectionController(
            ProxmoxClient(transport),
            SecureConnectionStore(TestMemoryStorage(), Json),
        )
        assertTrue(
            live.connectAndSave(
                name = "Home lab",
                primary = ServerAddress.parse("https://pve.lab:8006"),
                kind = AddressKind.local,
                localBackup = null,
                credential = ApiToken("root@pve!companion", "synthetic-not-a-real-token"),
                approvedFingerprint = null,
            ),
        )
        assertNotNull(live.state.value.saved)
        return live
    }

    @Test
    fun twoConcurrentReadersCannotShareOrCorruptThePagingCursor() = runTest {
        val fake = FakeProxmoxTransport().apply {
            backupTasksPayload = emptyList<Any?>()
            nodeBackupTasksPayload = emptyList<Any?>()
            nodePermissionsPayload = permissions("pve1", "pve2", "pve3")
        }
        val gate = CompletableDeferred<Unit>()
        val transport = GatedTransport(fake, gate)
        val live = connected(transport)
        val saved = assertNotNull(live.state.value.saved)
        val repository = BackupEvidenceRepository(
            live = live,
            transport = transport,
            parser = BackupActivityParser(),
            currentInventory = { inventory(saved.id, "pve1", "pve2", "pve3") },
        )

        val first = async { repository.read(saved.id) }
        yield()
        assertEquals(
            1,
            transport.active,
            "the first reader must reach the shared audit and block there",
        )

        val second = async { repository.read(saved.id) }
        yield()
        assertEquals(
            1,
            transport.active,
            "a concurrent reader must wait for the shared cursor, not advance it",
        )

        gate.complete(Unit)
        val one = assertNotNull(first.await())
        val two = assertNotNull(second.await())

        assertEquals(1, transport.maxActive, "audits must never overlap")
        assertEquals(
            setOf("pve1", "pve2"),
            one.coverage.filter { it.complete }.mapNotNull { it.node }.toSet(),
            "the first reader audits the first rotation slice",
        )
        assertEquals(
            setOf("pve3", "pve1"),
            two.coverage.filter { it.complete }.mapNotNull { it.node }.toSet(),
            "the second reader resumes the rotated cursor instead of restarting it",
        )
        assertEquals(8, fake.nodeBackupTasksCalls, "each read drains its own two nodes")
        assertEquals(2, fake.backupTasksCalls)
    }
}
