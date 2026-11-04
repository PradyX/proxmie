package com.prady.proxmie.presentation.screens.activity

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.data.connections.KtorProxmoxTransport
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.domain.activity.GuestActivityFailure
import com.prady.proxmie.domain.activity.GuestActivityOutcome
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.testing.FakeProxmoxTransport
import com.prady.proxmie.testing.FAKE_CERT
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class ActivityMemoryStorage : SecureStorage {
    private val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun delete(key: String) {
        values.remove(key)
    }
}

private const val ACTIVITY_PATH = "/api2/json/nodes/pve/tasks"

private fun upid(start: Long, type: String = "qmstart") =
    "UPID:pve:0001A2B3:0000C4D5:${start.toString(16).uppercase().padStart(8, '0')}:$type:100:root@pam:"

private fun row(
    start: Long,
    type: String = "qmstart",
    status: String = "OK",
    end: Long? = start + 60,
): String {
    val endJson = end?.toString() ?: "null"
    return """{"upid":"${upid(start, type)}","node":"pve","type":"$type","id":"100","starttime":$start,"endtime":$endJson,"status":"$status","user":"root@pam"}"""
}

private fun body(vararg rows: String) = """{"data":[${rows.joinToString(",")}]}"""

@OptIn(ExperimentalCoroutinesApi::class)
class GuestActivityHttpTest {
    // Real dispatchers: virtual time would fire Ktor's request timeout while
    // the mock endpoint is still answering.
    private val dispatcher = Dispatchers.Unconfined

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private suspend fun connected(): LiveConnectionController {
        // The handshake is not under test; every activity read below goes
        // through the real Ktor transport.
        val setup = FakeProxmoxTransport()
        val live = LiveConnectionController(
            ProxmoxClient(setup),
            SecureConnectionStore(ActivityMemoryStorage(), Json),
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

    private fun transport(
        requests: MutableList<HttpRequestData>,
        route: (HttpRequestData) -> Pair<HttpStatusCode, String>,
    ): KtorProxmoxTransport = KtorProxmoxTransport(Json) { _, _, _ ->
        MockEngine.create {
            addHandler { request ->
                requests += request
                val (status, responseBody) = route(request)
                respond(
                    content = responseBody,
                    status = status,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
    }

    private fun HttpRequestData.path(): String = url.encodedPath

    private fun HttpRequestData.query(): String = url.toString().substringAfter("?", "")

    private suspend fun GuestActivityViewModel.awaitSettled(): GuestActivityUiState =
        state.first { it.readCompleted && !it.loading && !it.loadingMore }

    @Test
    fun aGrantedReadShowsTheGuestTimelineAndItsRequest() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests) { request ->
            when (request.path()) {
                ACTIVITY_PATH -> HttpStatusCode.OK to body(
                    row(start = 1_610_612_992, type = "qmigrate", status = "running", end = null),
                    row(start = 1_610_612_736, type = "qmstart"),
                )
                else -> HttpStatusCode.NotFound to """{"data":null}"""
            }
        }
        val vm = GuestActivityViewModel(connected(), transport)

        vm.load("pve", 100, "web")
        val state = vm.awaitSettled()

        assertEquals(1, requests.size)
        assertEquals(ACTIVITY_PATH, requests.single().path())
        assertEquals("vmid=100&start=0&limit=50", requests.single().query())
        assertTrue(requests.single().headers[HttpHeaders.Authorization].orEmpty().startsWith("PVEAPIToken="))

        assertEquals("Read-only task history", state.statusLabel)
        assertEquals("Recent activity · 2", state.entriesTitle)
        assertNull(state.emptyMessage)
        assertEquals(
            listOf("qmigrate", "qmstart"),
            state.entries.map { it.type },
        )
        assertEquals(
            listOf(GuestActivityOutcome.running, GuestActivityOutcome.succeeded),
            state.entries.map { it.outcome },
        )
        assertFalse(state.canLoadMore)
        assertTrue(state.endNote != null)
    }

    @Test
    fun aRefreshUpdatesARunningTaskWithoutDuplicatingIt() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        var refresh = false
        val transport = transport(requests) { request ->
            when (request.path()) {
                ACTIVITY_PATH -> {
                    val running = row(
                        start = 1_610_612_992,
                        type = "qmigrate",
                        status = if (refresh) "OK" else "running",
                        end = if (refresh) 1_610_613_052 else null,
                    )
                    HttpStatusCode.OK to body(
                        running,
                        row(start = 1_610_612_736, type = "qmstart"),
                    )
                }
                else -> HttpStatusCode.NotFound to """{"data":null}"""
            }
        }
        val vm = GuestActivityViewModel(connected(), transport)

        vm.load("pve", 100, "web")
        vm.awaitSettled()
        refresh = true
        vm.refresh()
        val state = vm.awaitSettled()

        assertEquals(2, requests.size)
        assertEquals("vmid=100&start=0&limit=50", requests.last().query())
        assertEquals(2, state.entries.size)
        assertEquals(GuestActivityOutcome.succeeded, state.entries.first().outcome)
    }

    @Test
    fun olderRowsAreLoadedOnlyWhenAskedAndAreDeduplicated() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val newestPage = (0 until 50).map { index ->
            row(start = 1_610_612_736 + index.toLong())
        }
        val transport = transport(requests) { request ->
            when (request.path()) {
                ACTIVITY_PATH -> if (request.query().contains("start=50")) {
                    HttpStatusCode.OK to body(
                        row(start = 1_610_612_000, type = "vzdump"),
                    )
                } else {
                    HttpStatusCode.OK to """{"data":[${newestPage.joinToString(",")}]}"""
                }
                else -> HttpStatusCode.NotFound to """{"data":null}"""
            }
        }
        val vm = GuestActivityViewModel(connected(), transport)

        vm.load("pve", 100, "web")
        val first = vm.awaitSettled()
        assertTrue(first.canLoadMore)
        assertEquals(50, first.entries.size)
        assertEquals(1, requests.size)

        vm.loadMore()
        val state = vm.state.first { !it.loadingMore && it.entries.size == 51 }

        assertEquals(2, requests.size)
        assertEquals("vmid=100&start=50&limit=50", requests.last().query())
        assertEquals(51, state.entries.size)
        assertFalse(state.canLoadMore)
        assertEquals("vzdump", state.entries.last().type)
        delay(200)
        assertEquals(2, requests.size, "no background polling")
    }

    @Test
    fun aDeniedReadIsNotAnEmptyTimeline() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests) { request ->
            when (request.path()) {
                ACTIVITY_PATH -> HttpStatusCode.Forbidden to """{"errors":"denied"}"""
                else -> HttpStatusCode.NotFound to """{"data":null}"""
            }
        }
        val vm = GuestActivityViewModel(connected(), transport)

        vm.load("pve", 100, "web")
        val state = vm.awaitSettled()

        assertEquals(GuestActivityFailure.notAuthorized, state.failure)
        assertEquals("Not authorized.", state.statusLabel)
        assertNull(state.emptyMessage)
        assertTrue(state.entries.isEmpty())
        assertEquals(1, requests.size)
    }

    @Test
    fun aServerErrorStaysUnreadableRatherThanEmpty() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests) { request ->
            when (request.path()) {
                ACTIVITY_PATH -> HttpStatusCode.InternalServerError to """{"errors":"boom"}"""
                else -> HttpStatusCode.NotFound to """{"data":null}"""
            }
        }
        val vm = GuestActivityViewModel(connected(), transport)

        vm.load("pve", 100, "web")
        val state = vm.awaitSettled()

        assertEquals(GuestActivityFailure.unreadable, state.failure)
        assertNull(state.emptyMessage)
        assertTrue(state.failure!!.message.contains("stays unknown"))
    }

    @Test
    fun aMalformedEnvelopeIsNotAnEmptyTimeline() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests) { request ->
            when (request.path()) {
                ACTIVITY_PATH -> HttpStatusCode.OK to """{"data":{"unexpected":"shape"}}"""
                else -> HttpStatusCode.NotFound to """{"data":null}"""
            }
        }
        val vm = GuestActivityViewModel(connected(), transport)

        vm.load("pve", 100, "web")
        val state = vm.awaitSettled()

        assertEquals(GuestActivityFailure.unreadable, state.failure)
        assertNull(state.emptyMessage)
        assertTrue(state.entries.isEmpty())
    }

    @Test
    fun anEmptyPageSaysWhatTheEndpointAnswered() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests) { request ->
            when (request.path()) {
                ACTIVITY_PATH -> HttpStatusCode.OK to """{"data":[]}"""
                else -> HttpStatusCode.NotFound to """{"data":null}"""
            }
        }
        val vm = GuestActivityViewModel(connected(), transport)

        vm.load("pve", 100, "web")
        val state = vm.awaitSettled()

        assertEquals("Recent activity · 0", state.entriesTitle)
        assertEquals(
            "The server returned no recent tasks for this guest. Older tasks may exist " +
                "beyond this window or be hidden by permissions.",
            state.emptyMessage,
        )
        assertTrue(state.entries.isEmpty())
    }

    @Test
    fun anOfflineNodeIsDistinctFromADeniedRead() = runBlocking {
        val transport = FakeProxmoxTransport()
        val live = connected()
        transport.failGuestActivity = ConnectionFailure(
            ConnectionProblem.unreachable,
            "Synthetic offline",
        )
        val vm = GuestActivityViewModel(live, transport)

        vm.load("pve", 100, "web")
        val state = vm.awaitSettled()

        assertEquals(GuestActivityFailure.guestOffline, state.failure)
        assertEquals("Guest offline.", state.statusLabel)
        assertNull(state.emptyMessage)
        assertEquals(1, transport.guestActivityCalls)
        assertEquals(Triple("pve", 100L, 0 to 50), transport.guestActivityQueries.single())
    }

    @Test
    fun aMissingSessionFailsClosedWithoutARead() = runBlocking {
        val transport = FakeProxmoxTransport()
        val live = LiveConnectionController(
            ProxmoxClient(transport),
            SecureConnectionStore(ActivityMemoryStorage(), Json),
        )
        val vm = GuestActivityViewModel(live, transport)

        vm.load("pve", 100, "web")
        val state = vm.awaitSettled()

        assertEquals(GuestActivityFailure.reconnect, state.failure)
        assertNull(state.emptyMessage)
        assertEquals(0, transport.guestActivityCalls)
    }
}
