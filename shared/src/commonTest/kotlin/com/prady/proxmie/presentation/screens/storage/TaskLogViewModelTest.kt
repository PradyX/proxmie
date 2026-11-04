package com.prady.proxmie.presentation.screens.storage

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.storage.TaskLogFailure
import com.prady.proxmie.domain.storage.TaskLogRun
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val TASK = "UPID:pve:0000ABCD:00000001:00000002:vzdump:100:root@pam:"

private class TaskLogMemoryStorage : SecureStorage {
    private val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun delete(key: String) {
        values.remove(key)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class TaskLogViewModelTest {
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
            SecureConnectionStore(TaskLogMemoryStorage(), Json),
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

    private fun status(
        value: String,
        exit: String? = null,
    ): Map<String, Any?> = buildMap {
        put("upid", TASK)
        put("node", "pve")
        put("status", value)
        if (exit != null) put("exitstatus", exit)
    }

    private fun page(
        lines: List<Pair<Int, String>>,
        total: Int,
    ): Map<String, Any?> = mapOf(
        "lines" to lines.map { (number, text) -> mapOf("n" to number, "t" to text) },
        "total" to total,
    )

    @Test
    fun aFinishedTaskShowsItsOrderedLines() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            taskStatusPayload = status("stopped", "OK")
            taskLogPayload = page(listOf(2 to "second", 1 to "first"), total = 2)
        }
        val vm = TaskLogViewModel(connected(transport), transport)

        vm.open("pve", TASK, "Backup · VM/LXC 100")
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(TaskLogRun.succeeded, state.run)
        assertEquals(listOf("first", "second"), state.lines.map { it.text })
        assertEquals(2, state.total)
        assertFalse(state.hasMore)
        assertFalse(state.truncated)
        assertNull(state.failure)
        assertEquals(1, transport.taskLogCalls)
        assertEquals(1, transport.changeTrackCalls)
    }

    @Test
    fun aRunningTaskKeepsPartialLinesAndDoesNotPoll() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            taskStatusPayload = status("running")
            taskLogPayload = page(listOf(1 to "still working"), total = 1)
        }
        val vm = TaskLogViewModel(connected(transport), transport)

        vm.open("pve", TASK, "Backup · VM/LXC 100")
        advanceUntilIdle()
        advanceTimeBy(120_000)
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(TaskLogRun.running, state.run)
        assertEquals(1, state.lines.size)
        assertEquals(1, transport.taskLogCalls)
        assertEquals(1, transport.changeTrackCalls)
        assertTrue(state.message.orEmpty().contains("still running"))
        assertTrue(state.message.orEmpty().contains("refresh"))
    }

    @Test
    fun pagingReadsOnlyWhenAskedAndReportsTheTruncatedPrefix() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            taskStatusPayload = status("stopped", "OK")
            taskLogPages = mapOf(
                0 to page(listOf(1 to "one", 2 to "two"), total = 3),
                2 to page(listOf(3 to "three"), total = 3),
            )
        }
        val vm = TaskLogViewModel(connected(transport), transport)

        vm.open("pve", TASK, "Backup · VM/LXC 100")
        advanceUntilIdle()
        assertTrue(vm.state.value.truncated)
        assertTrue(vm.state.value.hasMore)

        vm.loadMore()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(listOf("one", "two", "three"), state.lines.map { it.text })
        assertFalse(state.truncated)
        assertFalse(state.hasMore)
        assertEquals(listOf(0, 2), transport.taskLogStarts)
        assertEquals(1, transport.changeTrackCalls)
    }

    @Test
    fun aMissingLogFileIsReportedAsExpiredOrUnavailable() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            taskStatusPayload = status("stopped", "OK")
            taskLogPayload = page(
                listOf(1 to "unable to open file - No such file or directory"),
                total = 1,
            )
        }
        val vm = TaskLogViewModel(connected(transport), transport)

        vm.open("pve", TASK, "Backup · VM/LXC 100")
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(TaskLogFailure.expiredOrUnavailable, state.failure)
        assertTrue(state.lines.isEmpty())
    }

    @Test
    fun anOfflineNodeIsDistinctFromAnAuthorizationFailure() = runTest(dispatcher) {
        val offline = FakeProxmoxTransport().apply {
            taskStatusPayload = status("running")
            failTaskLog = ConnectionFailure(ConnectionProblem.unreachable, "Synthetic offline")
        }
        val offlineVm = TaskLogViewModel(connected(offline), offline)
        offlineVm.open("pve", TASK, "Backup · VM/LXC 100")
        advanceUntilIdle()
        assertEquals(TaskLogFailure.nodeOffline, offlineVm.state.value.failure)

        val denied = FakeProxmoxTransport().apply {
            taskStatusPayload = status("running")
            failTaskLog = ConnectionFailure(ConnectionProblem.permission, "Synthetic denial")
        }
        val deniedVm = TaskLogViewModel(connected(denied), denied)
        deniedVm.open("pve", TASK, "Backup · VM/LXC 100")
        advanceUntilIdle()
        assertEquals(TaskLogFailure.notAuthorized, deniedVm.state.value.failure)
    }

    @Test
    fun aMissingSessionFailsClosedWithoutARead() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val live = LiveConnectionController(
            ProxmoxClient(transport),
            SecureConnectionStore(TaskLogMemoryStorage(), Json),
        )
        val vm = TaskLogViewModel(live, transport)

        vm.open("pve", TASK, "Backup · VM/LXC 100")
        advanceUntilIdle()

        assertEquals(TaskLogFailure.reconnect, vm.state.value.failure)
        assertEquals(0, transport.taskLogCalls)
        assertEquals(0, transport.changeTrackCalls)
    }

    @Test
    fun anInvalidTaskIdNeverBecomesARequest() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val vm = TaskLogViewModel(connected(transport), transport)

        vm.open("pve", "not-a-task", "Backup · VM/LXC 100")
        advanceUntilIdle()

        assertEquals(TaskLogFailure.invalid, vm.state.value.failure)
        assertEquals(0, transport.taskLogCalls)
        assertEquals(0, transport.changeTrackCalls)
    }
}
