package com.prady.proxmie.presentation.screens.inventory

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.prady.proxmie.cache.AppDatabase
import com.prady.proxmie.core.common.DispatcherProvider
import com.prady.proxmie.core.database.ApiCache
import com.prady.proxmie.core.database.CacheStore
import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.data.inventory.InventoryReadCoordinator
import com.prady.proxmie.data.inventory.InventoryRepository
import com.prady.proxmie.data.inventory.InventorySnapshot
import com.prady.proxmie.data.inventory.InventorySource
import com.prady.proxmie.data.inventory.ResourceParser
import com.prady.proxmie.data.inventory.ResourceRefreshEvents
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private class MemoryStorage : SecureStorage {
    private val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun delete(key: String) {
        values.remove(key)
    }
}

private object TestDispatchers : DispatcherProvider {
    override val main = Dispatchers.Unconfined
    override val io = Dispatchers.Unconfined
    override val default = Dispatchers.Unconfined
    override val unconfined = Dispatchers.Unconfined
}

private fun inventoryPayload() = buildJsonArray {
    add(
        buildJsonObject {
            put("id", "node/pve1")
            put("type", "node")
            put("node", "pve1")
            put("status", "online")
            put("maxcpu", 4)
        },
    )
    add(
        buildJsonObject {
            put("id", "qemu/100")
            put("type", "qemu")
            put("node", "pve1")
            put("vmid", 100)
            put("name", "web")
            put("status", "running")
        },
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
class InventoryViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private var nowMillis = 1_700_000_000_000L

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun cache(): ApiCache {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        return ApiCache(CacheStore(AppDatabase(driver)), Json, TestDispatchers) { nowMillis }
    }

    private suspend fun connected(transport: FakeProxmoxTransport): LiveConnectionController {
        val live = LiveConnectionController(
            ProxmoxClient(transport),
            SecureConnectionStore(MemoryStorage(), Json),
        )
        live.connectAndSave(
            name = "Home lab",
            primary = ServerAddress.parse("https://pve.lab:8006"),
            kind = AddressKind.local,
            localBackup = null,
            credential = ApiToken("root@pve!companion", "synthetic-not-a-real-token"),
            approvedFingerprint = null,
        )
        return live
    }

    private fun viewModel(
        live: LiveConnectionController,
        transport: FakeProxmoxTransport,
        refreshEvents: ResourceRefreshEvents = ResourceRefreshEvents(),
        reads: InventorySource = InventoryReadCoordinator(
            InventoryRepository(transport, ResourceParser(), cache()),
            clock = { nowMillis },
        ),
    ) = InventoryViewModel(
        live,
        reads,
        refreshEvents = refreshEvents,
        policy = RefreshPolicy(interval = 10.seconds, freshFor = 30.seconds, maxBackoff = 60.seconds),
    )

    @Test
    fun aSuccessfulReadIsMarkedLive() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport(inventoryPayload())
        val vm = viewModel(connected(transport), transport)

        vm.pollOnce()

        val state = vm.uiState.value
        assertNotNull(state.snapshot)
        assertEquals(1, state.snapshot.nodes.size)
        assertEquals("web", state.snapshot.guests.single().name)
        assertTrue(state.fresh)
        assertEquals("Live", state.freshnessLabel)
        assertFalse(state.showingLastKnown)
        assertNull(state.failure)
        assertFalse(state.loading)
        assertNotNull(state.lastKnownAt)
    }

    @Test
    fun aScreenPollUpdatesTheShellReadState() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport(inventoryPayload())
        val reads = InventoryReadCoordinator(
            InventoryRepository(transport, ResourceParser(), cache()),
            clock = { nowMillis },
        )
        val vm = viewModel(connected(transport), transport, reads = reads)

        vm.pollOnce()

        assertNotNull(reads.state.value.lastReadAt)
        assertFalse(reads.state.value.stale)
        assertNull(reads.state.value.failure)
    }

    @Test
    fun aStalePollUpdatesTheShellStaleState() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport(inventoryPayload())
        val reads = InventoryReadCoordinator(
            InventoryRepository(transport, ResourceParser(), cache()),
            clock = { nowMillis },
        )
        val vm = viewModel(connected(transport), transport, reads = reads)
        vm.pollOnce()
        transport.failEverything = ConnectionFailure(
            ConnectionProblem.unreachable,
            "Synthetic offline",
        )
        nowMillis += 31_000

        vm.pollOnce()

        assertNotNull(reads.state.value.lastReadAt)
        assertTrue(reads.state.value.stale)
        assertNull(reads.state.value.failure)
    }

    @Test
    fun aShellRefreshAppliesWithoutAnotherRead() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport(inventoryPayload())
        val events = ResourceRefreshEvents()
        val vm = viewModel(connected(transport), transport, events)
        vm.startMonitoring()
        dispatcher.scheduler.runCurrent()
        assertEquals(1, transport.resourcesCalls)
        val current = assertNotNull(vm.uiState.value.snapshot)

        events.emit(
            InventorySnapshot(
                inventory = current,
                stale = false,
                cachedAtMillis = nowMillis,
            ),
        )
        dispatcher.scheduler.runCurrent()

        assertEquals(1, transport.resourcesCalls)
        assertTrue(vm.uiState.value.fresh)
        assertTrue(vm.uiState.value.monitoring)
        vm.stopMonitoring()
    }

    @Test
    fun aShellSnapshotForAnotherConnectionIsIgnored() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport(inventoryPayload())
        val events = ResourceRefreshEvents()
        val vm = viewModel(connected(transport), transport, events)
        vm.startMonitoring()
        dispatcher.scheduler.runCurrent()
        val current = assertNotNull(vm.uiState.value.snapshot)

        events.emit(
            InventorySnapshot(
                inventory = current.copy(connectionId = "server-" + "b".repeat(32)),
                stale = false,
                cachedAtMillis = nowMillis,
            ),
        )
        dispatcher.scheduler.runCurrent()

        assertEquals(current, vm.uiState.value.snapshot)
        assertEquals(1, transport.resourcesCalls)
        vm.stopMonitoring()
    }

    @Test
    fun aServedCacheHitIsStillLive() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport(inventoryPayload())
        val vm = viewModel(connected(transport), transport)
        vm.pollOnce()
        val reads = transport.resourcesCalls

        vm.pollOnce()

        // Inside the TTL the cache answers: no extra request, still live data.
        assertEquals(reads, transport.resourcesCalls)
        assertTrue(vm.uiState.value.fresh)
    }

    @Test
    fun aFailedRefreshFallsBackToLastKnownAndSaysSo() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport(inventoryPayload())
        val vm = viewModel(connected(transport), transport)
        vm.pollOnce()
        assertEquals(1, vm.uiState.value.snapshot?.nodes?.size)

        transport.failEverything = ConnectionFailure(
            ConnectionProblem.unreachable,
            "Synthetic offline",
        )
        nowMillis += 20_000
        vm.pollOnce()

        val state = vm.uiState.value
        // The cluster is still shown, but it is no longer claimed as live.
        assertEquals(1, state.snapshot?.nodes?.size)
        assertFalse(state.fresh)
        assertTrue(state.showingLastKnown)
        assertEquals("Last known", state.freshnessLabel)
        assertNotNull(state.lastKnownAt)
    }

    @Test
    fun noConnectionMeansAReasonAndNoReadAtAll() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport(inventoryPayload())
        val live = connected(transport)
        live.disconnect()
        val vm = viewModel(live, transport)

        vm.pollOnce()

        assertNull(vm.uiState.value.snapshot)
        assertNotNull(vm.uiState.value.failure)
        assertEquals(0, transport.resourcesCalls)
    }

    @Test
    fun anEmptyServerAnswerFailsInsteadOfShowingAnEmptyCluster() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport(inventoryPayload())
        val vm = viewModel(connected(transport), transport)
        vm.pollOnce()
        assertEquals(1, vm.uiState.value.snapshot?.nodes?.size)

        // The server answers with no data at all: that is a failure, not an
        // empty lab, and the last known cluster stays on screen unclaimed.
        transport.resourcesPayload = kotlinx.serialization.json.JsonNull
        nowMillis += 20_000
        vm.pollOnce()

        assertFalse(vm.uiState.value.fresh)
        assertNotNull(vm.uiState.value.failure)
        assertEquals(1, vm.uiState.value.snapshot?.nodes?.size)
    }
}
