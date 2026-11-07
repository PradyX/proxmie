package com.prady.proxmie.presentation.screens.operations

import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.data.history.OperationHistoryStore
import com.prady.proxmie.data.operations.GuestOperationsRepository
import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.ResourceMetrics
import com.prady.proxmie.domain.operations.GuestAction
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.testing.FakeProxmoxTransport
import com.prady.proxmie.testing.fixtureTaskId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val ADDRESS = ServerAddress.parse("https://pve.lab:8006")

private class ActionMemoryStorage : SecureStorage {
    private val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) { values[key] = value }
    override suspend fun delete(key: String) { values.remove(key) }
}

@OptIn(ExperimentalCoroutinesApi::class)
class GuestActionsViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private suspend fun connected(transport: FakeProxmoxTransport): LiveConnectionController {
        transport.readPayload = mapOf(
            "version" to mapOf("version" to "9.1.2", "release" to "9.1"),
            "permissions" to mapOf("/vms/100" to mapOf("VM.PowerMgmt" to 1)),
        )
        val live = LiveConnectionController(
            ProxmoxClient(transport),
            SecureConnectionStore(ActionMemoryStorage(), Json),
        )
        live.connectAndSave(
            name = "Home lab",
            primary = ADDRESS,
            kind = AddressKind.local,
            localBackup = null,
            credential = ApiToken("root@pve!companion", "synthetic-not-a-real-token"),
            approvedFingerprint = null,
        )
        return live
    }

    private fun guest(live: LiveConnectionController, status: GuestStatus = GuestStatus.stopped): LiveGuest =
        LiveGuest(
            connectionId = assertNotNull(live.state.value.saved).id,
            id = 100,
            kind = GuestKind.vm,
            node = "pve1",
            name = "web",
            status = status,
            template = false,
            metrics = ResourceMetrics(),
        )

    private fun viewModel(
        live: LiveConnectionController,
        transport: FakeProxmoxTransport,
        history: OperationHistoryStore = OperationHistoryStore(),
    ) = GuestActionsViewModel(
        live = live,
        operations = GuestOperationsRepository(transport),
        history = history,
    )

    private fun readyTransport(live: LiveConnectionController): FakeProxmoxTransport {
        val target = GuestTarget(
            connectionId = assertNotNull(live.state.value.saved).id,
            node = "pve1",
            kind = GuestKind.vm,
            id = 100,
        )
        return FakeProxmoxTransport().apply {
            preflightPayload = mapOf(
                "permissions" to mapOf("/vms/100" to mapOf("VM.PowerMgmt" to 1)),
                "current" to mapOf("vmid" to 100, "status" to "stopped", "name" to "web"),
            )
            actionPayload = fixtureTaskId(target, GuestAction.start)
            taskStatusPayload = mapOf(
                "upid" to fixtureTaskId(target, GuestAction.start),
                "node" to "pve1",
                "id" to 100,
                "type" to "qmstart",
                "status" to "stopped",
                "exitstatus" to "OK",
            )
        }
    }

    @Test
    fun cancellingTheConfirmationSendsNothing() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val live = connected(transport)
        val ready = readyTransport(live)
        val vm = viewModel(live, ready)
        val guest = guest(live)

        vm.requestAction(guest, GuestAction.start)
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.prepared)
        assertEquals(0, ready.actionCalls)

        vm.dismissPreparation()
        assertNull(vm.uiState.value.prepared)
        assertEquals(0, ready.actionCalls)
    }

    @Test
    fun confirmingShowsTheInFlightReceiptThenSucceedsAndRefreshesHistory() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val live = connected(transport)
        val history = OperationHistoryStore()
        val ready = readyTransport(live)
        val vm = viewModel(live, ready, history)
        val guest = guest(live)
        val targetKey = GuestTarget.fromGuest(guest).key

        vm.requestAction(guest, GuestAction.start)
        advanceUntilIdle()
        vm.confirm()
        runCurrent()

        val inFlight = assertNotNull(vm.uiState.value.operation)
        assertEquals(OperationPhase.accepted, inFlight.phase)
        assertTrue(vm.uiState.value.inFlightFor(targetKey))
        assertEquals(1, ready.actionCalls)

        advanceUntilIdle()
        assertEquals(OperationPhase.succeeded, vm.uiState.value.operation?.phase)
        assertEquals(1, ready.actionCalls)
        assertEquals(1, ready.trackCalls)
        assertEquals(OperationPhase.succeeded, history.entries.value.single().phase)
    }

    @Test
    fun aServerTaskFailureIsKeptAsAFailedReceipt() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val live = connected(transport)
        val ready = readyTransport(live).apply {
            taskStatusPayload = (taskStatusPayload as Map<*, *>).toMutableMap().apply {
                put("exitstatus", "ERROR: start failed")
            }
        }
        val vm = viewModel(live, ready)
        val guest = guest(live)

        vm.requestAction(guest, GuestAction.start)
        advanceUntilIdle()
        vm.confirm()
        advanceUntilIdle()

        assertEquals(OperationPhase.failed, vm.uiState.value.operation?.phase)
        assertFalse(vm.uiState.value.inFlightFor(GuestTarget.fromGuest(guest).key))
    }

    @Test
    fun losingTrackOfTheTaskIsUncertainNotSuccess() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val live = connected(transport)
        val ready = readyTransport(live).apply {
            failTrack = ConnectionFailure(ConnectionProblem.unreachable, "The connection dropped.")
        }
        val vm = viewModel(live, ready)
        val guest = guest(live)

        vm.requestAction(guest, GuestAction.start)
        advanceUntilIdle()
        vm.confirm()
        advanceUntilIdle()

        assertEquals(OperationPhase.uncertain, vm.uiState.value.operation?.phase)
        assertEquals("The connection dropped.", vm.uiState.value.failure)
        assertEquals(1, ready.actionCalls)
    }

    @Test
    fun aRejectedPostKeepsTheReceiptAndDoesNotRetry() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val live = connected(transport)
        val ready = readyTransport(live).apply {
            failAction = ConnectionFailure(ConnectionProblem.permission, "The server denied this request.")
        }
        val vm = viewModel(live, ready)
        val guest = guest(live)

        vm.requestAction(guest, GuestAction.start)
        advanceUntilIdle()
        vm.confirm()
        advanceUntilIdle()

        assertEquals(OperationPhase.rejected, vm.uiState.value.operation?.phase)
        assertEquals("The server denied this request.", vm.uiState.value.failure)
        assertEquals(1, ready.actionCalls)
    }

    @Test
    fun aStaleGuestIsRefusedBeforeThePreflight() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val live = connected(transport)
        val ready = readyTransport(live)
        val vm = viewModel(live, ready)

        vm.requestAction(guest(live), GuestAction.start, fresh = false)

        assertEquals("Refresh the VM or LXC first.", vm.uiState.value.failure)
        assertNull(vm.uiState.value.prepared)
        assertEquals(0, ready.actionCalls)
    }

    @Test
    fun aPermissionRefusalDuringPrepareLeavesNoConfirmation() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val live = connected(transport)
        val ready = readyTransport(live).apply {
            preflightPayload = mapOf(
                "permissions" to mapOf("/vms/100" to emptyMap<String, Any?>()),
                "current" to mapOf("vmid" to 100, "status" to "stopped", "name" to "web"),
            )
        }
        val vm = viewModel(live, ready)

        vm.requestAction(guest(live), GuestAction.start)
        advanceUntilIdle()

        assertNull(vm.uiState.value.prepared)
        assertNotNull(vm.uiState.value.failure)
        assertEquals(0, ready.actionCalls)
    }
}
