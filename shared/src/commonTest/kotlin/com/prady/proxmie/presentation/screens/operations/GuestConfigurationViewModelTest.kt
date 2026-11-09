package com.prady.proxmie.presentation.screens.operations

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.data.changes.GuestChangesRepository
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.data.history.OperationHistoryStore
import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant

private class MemoryStorage : SecureStorage {
    private val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) { values[key] = value }
    override suspend fun delete(key: String) { values.remove(key) }
}

private val ADDRESS = ServerAddress.parse("https://pve.lab:8006")
private val NOW = Instant.parse("2026-11-03T12:00:00Z")
private val TARGET = GuestTarget("conn-1", "pve1", GuestKind.vm, 100)
private val DIGEST = "c".repeat(40)
private const val TASK = "UPID:pve1:0000ABCD:00000001:00000002:resize:100:root@pam:"

private fun trackedHistory(
    phase: OperationPhase = OperationPhase.running,
) = HistoryEntry.change(
    id = "history-task",
    at = NOW,
    serverName = "Home lab",
    guestName = "web",
    guestId = 100,
    kind = GuestChangeKind.grow,
    phase = phase,
    taskId = TASK,
    targetNode = "pve1",
    guestKind = GuestKind.vm,
    connectionId = "conn-1",
)

private fun payload(
    config: Map<String, Any?> = mapOf(
        "digest" to DIGEST,
        "name" to "web",
        "tags" to "old",
        "scsi0" to "local-lvm:vm-100-disk-0,size=32G",
    ),
    permissions: Map<String, Any?> = mapOf(
        "VM.Config.Options" to 1,
        "VM.Config.Disk" to 1,
    ),
) = mapOf(
    "configuration" to config,
    "pending" to emptyList<Any?>(),
    "current" to mapOf("vmid" to 100, "status" to "stopped", "name" to "web"),
    "permissions" to mapOf("/vms/100" to permissions),
)

@OptIn(ExperimentalCoroutinesApi::class)
class GuestConfigurationViewModelTest {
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
        val live = LiveConnectionController(
            ProxmoxClient(transport),
            SecureConnectionStore(MemoryStorage(), Json),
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

    private fun viewModel(
        transport: FakeProxmoxTransport,
        live: LiveConnectionController,
        history: OperationHistoryStore = OperationHistoryStore(),
    ) = GuestConfigurationViewModel(
        live = live,
        changes = GuestChangesRepository(transport) { NOW },
        history = history,
        now = { NOW },
    )

    @Test
    fun aSynchronousEditIsConfirmedOnceAndHasNoTaskToFollow() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = payload()
            changePayload = null
        }
        val history = OperationHistoryStore()
        val vm = viewModel(transport, connected(transport), history)
        vm.attach(TARGET, "web")
        advanceUntilIdle()
        assertEquals("old", vm.state.value.configuration?.tags)

        vm.requestEdit(mapOf("tags" to "prod"))
        advanceUntilIdle()
        val pending = assertNotNull(vm.state.value.pending)
        assertEquals(GuestChangeKind.edit, pending.kind)
        assertEquals("prod", pending.body["tags"])
        assertEquals(DIGEST, pending.digest)
        assertEquals(0, transport.changeCalls)

        vm.confirm()
        advanceUntilIdle()
        assertEquals(1, transport.changeCalls)
        assertEquals(OperationPhase.succeeded, vm.state.value.receipt?.phase)
        assertNull(vm.state.value.receipt?.taskId)
        assertEquals(1, history.entries.value.size)
        assertEquals(OperationPhase.succeeded, history.entries.value.single().phase)
        assertEquals("Edit configuration", history.entries.value.single().summary)
    }

    @Test
    fun growthIsRejectedLocallyThenFollowedToSuccess() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = payload()
            changePayload = TASK
            taskStatusPayload = mapOf(
                "upid" to TASK, "node" to "pve1", "id" to 100, "type" to "resize",
                "status" to "stopped", "exitstatus" to "OK",
            )
        }
        val history = OperationHistoryStore()
        val vm = viewModel(transport, connected(transport), history)
        vm.attach(TARGET, "web")
        advanceUntilIdle()

        vm.requestGrow("scsi0", "16G")
        advanceUntilIdle()
        assertNull(vm.state.value.pending)
        assertNotNull(vm.state.value.failure)
        assertEquals(0, transport.changeCalls)

        vm.requestGrow("scsi0", "64G")
        advanceUntilIdle()
        assertEquals(GuestChangeKind.grow, vm.state.value.pending?.kind)
        vm.confirm()
        advanceUntilIdle()
        assertEquals(1, transport.changeCalls)
        assertEquals(OperationPhase.succeeded, vm.state.value.receipt?.phase)
        assertEquals(1, transport.changeTrackCalls)
        val recorded = history.entries.value.single()
        assertEquals(TASK, recorded.taskId)
        assertEquals(TARGET, recorded.target)
        assertEquals(GuestChangeKind.grow, recorded.changeKind)
    }

    @Test
    fun aRunningHistoryTaskCanBeCheckedToSuccess() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = payload()
            taskStatusPayload = mapOf(
                "upid" to TASK, "node" to "pve1", "id" to 100, "type" to "resize",
                "status" to "stopped", "exitstatus" to "OK",
            )
        }
        val history = OperationHistoryStore()
        val running = trackedHistory()
        history.record(running)
        val vm = viewModel(transport, connected(transport), history)
        vm.attach(TARGET, "web")
        advanceUntilIdle()

        vm.checkHistory(running.id)
        advanceUntilIdle()

        assertEquals(1, transport.changeTrackCalls)
        val checked = history.entries.value.single()
        assertEquals(OperationPhase.succeeded, checked.phase)
        assertEquals(null, checked.message)
        assertEquals(null, vm.state.value.historyChecking)
    }

    @Test
    fun anUncertainHistoryTaskCanBeMarkedReviewedWithoutAResend() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply { configurationPayload = payload() }
        val history = OperationHistoryStore()
        val uncertain = trackedHistory(OperationPhase.uncertain)
        history.record(uncertain)
        val vm = viewModel(transport, connected(transport), history)
        vm.attach(TARGET, "web")
        advanceUntilIdle()

        vm.resolveHistory(uncertain.id)
        advanceUntilIdle()

        val resolved = history.entries.value.single()
        assertEquals(OperationPhase.resolved, resolved.phase)
        assertEquals(
            "Reviewed in Proxmox by you; success was not verified.",
            resolved.message,
        )
        assertEquals(0, transport.changeTrackCalls)
        assertEquals(0, transport.changeCalls)
        assertEquals(null, vm.state.value.historyFailure)
    }
}
