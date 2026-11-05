package com.prady.proxmie.data.inventory

import com.prady.proxmie.core.common.Result
import com.prady.proxmie.core.common.UiText
import com.prady.proxmie.data.connections.ConnectionStore
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionCredential
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val PIN = "5c3f4286ef69fba4947ade638a6c058a6ae8a2637cabfe01c54319aca6cd25d7"
private const val READ_AT = 1_700_000_000_000L
private val ADDRESS = ServerAddress.parse("https://pve.lab:8006")

private class SavedStore(private val saved: SavedConnection?) : ConnectionStore {
    override suspend fun load(): SavedConnection? = saved

    override suspend fun credentialFor(profile: SavedConnection): ConnectionCredential =
        ApiToken(profile.tokenId, "synthetic-not-a-real-token")

    override suspend fun save(profile: SavedConnection, credential: ConnectionCredential) = Unit

    override suspend fun saveMetadata(profile: SavedConnection) = Unit

    override suspend fun remove(id: String) = Unit
}

private fun saved(autoConnect: Boolean = true) = SavedConnection(
    id = "server-" + "a".repeat(32),
    name = "Home lab",
    primary = ADDRESS,
    kind = AddressKind.other,
    tokenId = "root@pve!companion",
    primaryFingerprint = PIN,
    autoConnect = autoConnect,
)

private fun liveConnection(
    saved: SavedConnection?,
    transport: FakeProxmoxTransport,
): LiveConnectionController = LiveConnectionController(
    ProxmoxClient(transport),
    SavedStore(saved),
)

private fun snapshot(stale: Boolean = false) = InventorySnapshot(
    inventory = LiveInventory(
        connectionId = saved().id,
        sourceUrl = ADDRESS.url,
        checkedAt = Instant.fromEpochMilliseconds(READ_AT),
        nodes = emptyList(),
        guests = emptyList(),
    ),
    stale = stale,
    cachedAtMillis = READ_AT,
)

private class FakeInventorySource : InventorySource {
    var result: Result<InventorySnapshot> = Result.Success(snapshot())
    var calls = 0
    var lastTtl: Duration? = null

    override suspend fun load(
        connectionId: String,
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        ttl: Duration,
    ): Result<InventorySnapshot> {
        calls++
        lastTtl = ttl
        return result
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ResourceRefreshControllerTest {
    @Test
    fun connectedRefreshForcesANetworkReadAndRecordsIt() = runTest {
        val transport = FakeProxmoxTransport()
        val live = liveConnection(saved(), transport)
        assertTrue(live.restore())
        val source = FakeInventorySource()
        val controller = ResourceRefreshController(live, InventoryReadCoordinator(source), ResourceRefreshEvents())

        assertTrue(controller.refresh())

        assertEquals(1, source.calls)
        assertEquals(Duration.ZERO, source.lastTtl)
        assertEquals(Instant.fromEpochMilliseconds(READ_AT), controller.state.value.lastReadAt)
        assertFalse(controller.state.value.stale)
        assertFalse(controller.state.value.running)
        assertNull(controller.state.value.failure)
    }

    @Test
    fun aScreenPollUpdatesTheStateTheShellMenuReads() = runTest {
        val transport = FakeProxmoxTransport()
        val live = liveConnection(saved(), transport)
        assertTrue(live.restore())
        val reads = InventoryReadCoordinator(FakeInventorySource())
        val controller = ResourceRefreshController(live, reads, ResourceRefreshEvents())
        val active = assertNotNull(live.state.value.saved)

        reads.load(
            connectionId = active.id,
            address = ADDRESS,
            token = assertNotNull(live.activeSession),
            certificate = assertNotNull(live.activeCertificate),
            ttl = 1.minutes,
        )

        assertEquals(Instant.fromEpochMilliseconds(READ_AT), controller.state.value.lastReadAt)
        assertFalse(controller.state.value.stale)
        assertNull(controller.state.value.failure)
    }

    @Test
    fun disconnectedRefreshReconnectsBeforeReading() = runTest {
        val transport = FakeProxmoxTransport()
        val live = liveConnection(saved(autoConnect = false), transport)
        assertFalse(live.restore())
        assertFalse(live.state.value.connected)
        val source = FakeInventorySource()
        val controller = ResourceRefreshController(live, InventoryReadCoordinator(source), ResourceRefreshEvents())

        assertTrue(controller.refresh())

        assertTrue(live.state.value.connected)
        assertEquals(1, source.calls)
        assertEquals(1, transport.inspectAddresses.size)
    }

    @Test
    fun missingAuditPrivilegeRechecksAccessBeforeReading() = runTest {
        val transport = FakeProxmoxTransport()
        val live = liveConnection(saved(), transport)
        assertTrue(live.restore())
        assertEquals(1, transport.inspectAddresses.size)
        val source = FakeInventorySource()
        val controller = ResourceRefreshController(live, InventoryReadCoordinator(source), ResourceRefreshEvents())

        assertTrue(controller.refresh())

        // The fixture only grants Sys.Audit, so the shell reconnects to ask the
        // server for permissions again before it accepts the read.
        assertEquals(2, transport.inspectAddresses.size)
        assertEquals(1, source.calls)
    }

    @Test
    fun noSavedProfileFailsWithoutARead() = runTest {
        val transport = FakeProxmoxTransport()
        val live = liveConnection(null, transport)
        val source = FakeInventorySource()
        val controller = ResourceRefreshController(live, InventoryReadCoordinator(source), ResourceRefreshEvents())

        assertFalse(controller.refresh())

        assertEquals(0, source.calls)
        assertNotNull(controller.state.value.failure)
        assertFalse(controller.state.value.running)
    }

    @Test
    fun failedReadLeavesTheReasonForTheMenu() = runTest {
        val transport = FakeProxmoxTransport()
        val live = liveConnection(saved(), transport)
        assertTrue(live.restore())
        val source = FakeInventorySource().apply {
            result = Result.Error(UiText.Dynamic("Synthetic read failure"))
        }
        val controller = ResourceRefreshController(live, InventoryReadCoordinator(source), ResourceRefreshEvents())

        assertFalse(controller.refresh())

        assertEquals("Synthetic read failure", controller.state.value.failure)
        assertNull(controller.state.value.lastReadAt)
        assertFalse(controller.state.value.running)
    }

    @Test
    fun staleFallbackIsReportedAsLastKnown() = runTest {
        val transport = FakeProxmoxTransport()
        val live = liveConnection(saved(), transport)
        assertTrue(live.restore())
        val source = FakeInventorySource().apply {
            result = Result.Success(snapshot(stale = true))
        }
        val controller = ResourceRefreshController(live, InventoryReadCoordinator(source), ResourceRefreshEvents())

        assertTrue(controller.refresh())

        assertTrue(controller.state.value.stale)
        assertEquals(Instant.fromEpochMilliseconds(READ_AT), controller.state.value.lastReadAt)
        assertNull(controller.state.value.failure)
    }

    @Test
    fun completedReadAnnouncesTheChange() = runTest {
        val transport = FakeProxmoxTransport()
        val live = liveConnection(saved(), transport)
        assertTrue(live.restore())
        val events = ResourceRefreshEvents()
        val notified = CompletableDeferred<InventorySnapshot>()
        val subscription = async(UnconfinedTestDispatcher(testScheduler)) {
            notified.complete(events.events.first())
        }
        val controller = ResourceRefreshController(
            live,
            InventoryReadCoordinator(FakeInventorySource()),
            events,
        )

        assertTrue(controller.refresh())
        assertEquals(READ_AT, notified.await().cachedAtMillis)
        subscription.cancel()
    }
}
