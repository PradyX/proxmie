package com.prady.proxmie.presentation.screens.scripts

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.data.changes.CloudInitPresetStore
import com.prady.proxmie.data.changes.GuestChangesRepository
import com.prady.proxmie.data.connections.KtorProxmoxTransport
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.data.console.ConsoleRepository
import com.prady.proxmie.data.console.ConsoleSocketFactory
import com.prady.proxmie.data.history.OperationHistoryStore
import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.data.scripts.CatalogPage
import com.prady.proxmie.data.scripts.CommunityScriptsRepository
import com.prady.proxmie.data.scripts.UpstreamRunStore
import com.prady.proxmie.domain.changes.TaskPollFailure
import com.prady.proxmie.domain.changes.TrackedTask
import com.prady.proxmie.domain.changes.TrackedTaskState
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.testing.FakeProxmoxTransport
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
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
import kotlin.test.assertTrue

private class TaskMemoryStorage : SecureStorage {
    private val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun delete(key: String) {
        values.remove(key)
    }
}

private const val TASK = "UPID:pve1:0000ABCD:00000001:00000002:vzcreate:200:root@pam:"
private val TARGET = GuestTarget("conn-1", "pve1", GuestKind.container, 200)
private val NOW = kotlin.time.Instant.parse("2026-11-04T12:00:00Z")
private val ADDRESS = ServerAddress.parse("https://pve.lab:8006")
private fun catalogBody(): String =
    """{"categories":[],"scripts":[]}"""

private fun page(initData: String): String {
    val literal = kotlinx.serialization.json.JsonPrimitive(
        "{\"initData\":$initData}",
    ).toString()
    return "<html><body><script>self.__next_f.push([1,$literal])</script></body></html>"
}

private class TaskHttpServer {
    var statusBody: String =
        """{"data":{"upid":"$TASK","node":"pve1","id":200,"type":"vzcreate","status":"running"}}"""
    var statusCode: HttpStatusCode = HttpStatusCode.OK
    var failStatus: Boolean = false
    private val _statusCalls = MutableStateFlow(0)

    val transport: KtorProxmoxTransport = KtorProxmoxTransport(Json) { _, _, _ ->
        MockEngine.create {
            addHandler { request ->
                if (request.url.encodedPath.contains("/tasks/") &&
                    request.url.encodedPath.endsWith("/status")
                ) {
                    _statusCalls.update { it + 1 }
                }
                when {
                    request.method == HttpMethod.Post &&
                        request.url.encodedPath.endsWith("/lxc") ->
                        respondJson("""{"data":"$TASK"}""")

                    request.url.encodedPath.contains("/tasks/") &&
                        request.url.encodedPath.endsWith("/status") -> {
                        if (failStatus) throw ConnectTimeoutException("offline")
                        respondJson(statusBody, statusCode)
                    }

                    request.url.encodedPath.endsWith("/snapshot") ->
                        respondJson("""{"data":[]}""")

                    request.url.encodedPath.endsWith("/feature") ->
                        respondJson("""{"data":{"hasFeature":1}}""")

                    else -> respondJson(
                        """{"errors":"not found"}""",
                        HttpStatusCode.NotFound,
                    )
                }
            }
        }
    }

    fun statusCalls(): Int = _statusCalls.value

    private fun io.ktor.client.engine.mock.MockRequestHandleScope.respondJson(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ) = respond(
        content = body,
        status = status,
        headers = headersOf(HttpHeaders.ContentType, "application/json"),
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
class ScriptsTaskHttpTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private suspend fun connected(): LiveConnectionController {
        val setup = FakeProxmoxTransport()
        val live = LiveConnectionController(
            ProxmoxClient(setup),
            SecureConnectionStore(TaskMemoryStorage(), Json),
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
        transport: KtorProxmoxTransport,
        live: LiveConnectionController,
        history: OperationHistoryStore = OperationHistoryStore(),
    ) = ScriptsViewModel(
        live = live,
        changes = GuestChangesRepository(transport) { NOW },
        scripts = CommunityScriptsRepository(
            source = { _, _ -> CatalogPage(page(catalogBody())) },
            now = { NOW },
        ),
        console = ConsoleRepository(transport) { NOW },
        history = history,
        presetsStore = CloudInitPresetStore(),
        sockets = ConsoleSocketFactory { _, _ -> error("not used in this test") },
        runs = UpstreamRunStore(
            object : PreferenceStore {
                private val values = mutableMapOf<String, String>()
                override suspend fun read(key: String): String? = values[key]
                override suspend fun write(key: String, value: String) { values[key] = value }
                override suspend fun remove(key: String) { values.remove(key) }
            },
        ),
    )

    private fun TestScope.attached(vm: ScriptsViewModel) {
        vm.attach(TARGET, "web", "Home lab")
        runCurrent()
    }

    private fun provisionBody(): Map<String, Any?> = mapOf(
        "vmid" to 200,
        "hostname" to "web",
        "memory" to 512,
        "rootfs" to "local-lvm:1",
        "ostemplate" to "local:vztmpl/debian-12-standard_12.0-1_amd64.tar.zst",
    )

    private suspend fun TestScope.startProvision(server: TaskHttpServer, vm: ScriptsViewModel) {
        vm.requestProvision("pve1", GuestKind.container, provisionBody())
        awaitTask(vm) { it != TrackedTaskState.accepted }
        awaitStatusCalls(server, 1)
    }

    /**
     * The Ktor mock can complete on its own dispatcher after the test scheduler
     * has advanced. Give it real time as well as virtual time so assertions see
     * the resolved receipt instead of sampling between `accepted` and the read.
     */
    private suspend fun TestScope.awaitOutcome(
        vm: ScriptsViewModel,
        done: (TrackedTask) -> Boolean,
    ) {
        repeat(5_000) {
            runCurrent()
            vm.state.value.trackedTask?.let { if (done(it)) return }
            advanceTimeBy(1)
            Thread.sleep(1)
        }
        error("Task outcome did not arrive")
    }

    /** Let the dispatcher apply the response, not merely record the request. */
    private suspend fun TestScope.awaitTask(
        vm: ScriptsViewModel,
        done: (TrackedTaskState) -> Boolean,
    ) {
        repeat(5_000) {
            runCurrent()
            val state = vm.state.value.trackedTask?.state
            if (state != null && done(state)) return
            // Stay below both the 3 s poll interval and the 10 s HTTP timeout.
            advanceTimeBy(1)
            // The MockEngine completes on another dispatcher, so virtual time
            // alone can outrun the response on a loaded test host.
            Thread.sleep(1)
        }
        error("Task state did not arrive")
    }

    /** Wait for the status request itself, not just the state transition it feeds. */
    private suspend fun TestScope.awaitStatusCalls(server: TaskHttpServer, expected: Int) {
        repeat(5_000) {
            runCurrent()
            if (server.statusCalls() >= expected) return
            advanceTimeBy(1)
            Thread.sleep(1)
        }
        error("Task status request did not arrive")
    }

    @Test
    fun aCreateTaskIsPolledUntilItReportsTerminalSuccessThenStops() = runTest(dispatcher) {
        val server = TaskHttpServer()
        val vm = viewModel(server.transport, connected())
        attached(vm)
        startProvision(server, vm)

        assertEquals(1, server.statusCalls())
        assertEquals(TrackedTaskState.running, vm.state.value.trackedTask?.state)

        server.statusBody =
            """{"data":{"upid":"$TASK","node":"pve1","id":200,"type":"vzcreate","status":"stopped","exitstatus":"OK"}}"""
        advanceTimeBy(3_000)
        awaitTask(vm) { it.terminal }

        assertEquals(TrackedTaskState.succeeded, vm.state.value.trackedTask?.state)
        assertEquals(2, server.statusCalls())
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(2, server.statusCalls(), "terminal tasks are not polled again")
    }

    @Test
    fun leavingTheScreenStopsPollingAndReturningCanCheckAgain() = runTest(dispatcher) {
        val server = TaskHttpServer()
        val vm = viewModel(server.transport, connected())
        attached(vm)
        startProvision(server, vm)
        assertEquals(1, server.statusCalls())

        vm.setVisible(false)
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(1, server.statusCalls())

        server.statusBody =
            """{"data":{"upid":"$TASK","node":"pve1","id":200,"type":"vzcreate","status":"stopped","exitstatus":"OK"}}"""
        vm.setVisible(true)
        awaitTask(vm) { it.terminal }
        assertEquals(TrackedTaskState.succeeded, vm.state.value.trackedTask?.state)
        assertEquals(2, server.statusCalls())
    }

    @Test
    fun anOfflineStatusReadIsReportedAsOffline() = runTest(dispatcher) {
        val server = TaskHttpServer().apply { failStatus = true }
        val vm = viewModel(server.transport, connected())
        attached(vm)
        startProvision(server, vm)
        awaitOutcome(vm) { it.failure == TaskPollFailure.offline }

        assertEquals(TrackedTaskState.uncertain, vm.state.value.trackedTask?.state)
        assertEquals(TaskPollFailure.offline, vm.state.value.trackedTask?.failure)
        assertTrue(vm.state.value.trackedTask?.message?.contains("could not be confirmed") == true)
    }

    @Test
    fun aMalformedStatusIsUnreadableAndNotSuccess() = runTest(dispatcher) {
        val server = TaskHttpServer().apply {
            statusBody = """{"data":{"unexpected":"shape"}}"""
        }
        val vm = viewModel(server.transport, connected())
        attached(vm)
        startProvision(server, vm)
        awaitOutcome(vm) { it.failure == TaskPollFailure.unreadable }

        assertEquals(TrackedTaskState.uncertain, vm.state.value.trackedTask?.state)
        assertEquals(TaskPollFailure.unreadable, vm.state.value.trackedTask?.failure)
        assertTrue(vm.state.value.trackedTask?.message?.contains("could not be confirmed") == true)
    }

    @Test
    fun aDeniedStatusReadIsNotReportedAsFinished() = runTest(dispatcher) {
        val server = TaskHttpServer().apply {
            statusCode = HttpStatusCode.Forbidden
            statusBody = """{"errors":"denied"}"""
        }
        val vm = viewModel(server.transport, connected())
        attached(vm)
        startProvision(server, vm)
        awaitOutcome(vm) { it.failure == TaskPollFailure.notAuthorized }

        assertEquals(TrackedTaskState.uncertain, vm.state.value.trackedTask?.state)
        assertEquals(TaskPollFailure.notAuthorized, vm.state.value.trackedTask?.failure)
    }

    @Test
    fun aServerErrorIsUnreadableAndStopsTheLoop() = runTest(dispatcher) {
        val server = TaskHttpServer().apply {
            statusCode = HttpStatusCode.InternalServerError
            statusBody = """{"errors":"boom"}"""
        }
        val vm = viewModel(server.transport, connected())
        attached(vm)
        startProvision(server, vm)
        awaitOutcome(vm) { it.failure == TaskPollFailure.unreadable }

        assertEquals(TaskPollFailure.unreadable, vm.state.value.trackedTask?.failure)
        val calls = server.statusCalls()
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(calls, server.statusCalls())
    }
}
