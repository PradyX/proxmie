package com.prady.proxmie.presentation.screens.journal

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.data.companion.JournalEvidenceStore
import com.prady.proxmie.data.connections.KtorProxmoxTransport
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.AuthenticationMethod
import com.prady.proxmie.testing.FakeProxmoxTransport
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class JournalMemoryStorage : SecureStorage {
    private val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun delete(key: String) {
        values.remove(key)
    }
}

private const val PERMISSIONS_PATH = "/api2/json/access/permissions"
private const val JOURNAL_PATH = "/api2/json/nodes/pve/journal"

private const val GRANTED = """{"data":{"/nodes/pve":{"Sys.Syslog":1}}}"""
private const val DENIED = """{"data":{"/nodes/pve":{"VM.Audit":1}}}"""

/**
 * Exercises the journal through the real HTTP request path: a real
 * [KtorProxmoxTransport] against a mock Proxmox endpoint, feeding the real
 * [NodeJournalViewModel]. Screen copy is asserted from the state the screen
 * renders, not from a parser-only fixture.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NodeJournalHttpTest {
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
        // The connection handshake is not the feature under test; the journal
        // read itself below always goes over the Ktor engine.
        val setup = FakeProxmoxTransport()
        val live = LiveConnectionController(
            ProxmoxClient(setup),
            SecureConnectionStore(JournalMemoryStorage(), Json),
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
                val (status, body) = route(request)
                respond(
                    content = body,
                    status = status,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
    }

    private fun HttpRequestData.path(): String = url.encodedPath

    private fun HttpRequestData.query(): String = url.toString().substringAfter("?", "")

    private suspend fun NodeJournalViewModel.awaitSettled(): NodeJournalUiState =
        state.first { !it.loading && it.checkedAt != null }

    @Test
    fun aGrantedReadShowsTheBoundedEntriesAndItsObservations() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests) { request ->
            when (request.path()) {
                PERMISSIONS_PATH -> HttpStatusCode.OK to GRANTED
                JOURNAL_PATH -> HttpStatusCode.OK to """
                    {"data":[
                      {"timestamp":1762300060,"priority":3,"message":"pved[123]: Failed to start pveproxy.service","cursor":"c2","ident":"pved","unit":"pveproxy.service","boot":"boot-a"},
                      {"timestamp":1762300000,"priority":4,"message":"kernel: Out of memory: Killed process 123 (postgres)","cursor":"c1","ident":"kernel","boot":"boot-a"}
                    ]}
                """.trimIndent()
                else -> HttpStatusCode.NotFound to """{"data":null}"""
            }
        }
        val evidence = JournalEvidenceStore()
        val vm = NodeJournalViewModel(connected(), transport, evidence)

        vm.load("pve")
        val state = vm.awaitSettled()

        assertEquals(2, requests.size)
        assertEquals(PERMISSIONS_PATH, requests[0].path())
        assertEquals("path=%2Fnodes%2Fpve", requests[0].query())
        assertEquals(JOURNAL_PATH, requests[1].path())
        assertEquals("lastentries=400", requests[1].query())
        assertTrue(requests[1].headers[HttpHeaders.Authorization].orEmpty().startsWith("PVEAPIToken="))

        assertTrue(state.monitored)
        assertEquals("Monitored · bounded read", state.statusLabel)
        assertEquals("Recent entries · 2", state.entriesTitle)
        assertNull(state.emptyMessage)
        assertEquals(
            listOf(
                "kernel: Out of memory: Killed process 123 (postgres)",
                "pved[123]: Failed to start pveproxy.service",
            ),
            state.displayedEntries.map { it.message },
        )
        assertEquals(setOf("oom", "service"), state.findings.map { it.kind }.toSet())
        assertEquals(AuthenticationMethod.apiToken, state.authenticationMethod)
        val observed = assertNotNull(evidence.state.value)
        assertEquals("pve", observed.node)
        assertEquals(state.connectionId, observed.connectionId)
        assertEquals(state.findings.size, observed.findings)
        assertTrue(observed.monitored)
        assertTrue(observed.permissionChecked)
    }

    @Test
    fun aRefreshUsesTheCursorAndDoesNotDuplicateOrPoll() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests) { request ->
            when (request.path()) {
                PERMISSIONS_PATH -> HttpStatusCode.OK to GRANTED
                JOURNAL_PATH -> {
                    if (request.query().contains("startcursor=c2")) {
                        HttpStatusCode.OK to """
                            {"data":[{"timestamp":1762300120,"priority":6,"message":"new line","cursor":"c3","ident":"pved","boot":"boot-a"}]}
                        """.trimIndent()
                    } else {
                        HttpStatusCode.OK to """
                            {"data":[{"timestamp":1762300060,"priority":6,"message":"old line","cursor":"c2","ident":"pved","boot":"boot-a"}]}
                        """.trimIndent()
                    }
                }
                else -> HttpStatusCode.NotFound to """{"data":null}"""
            }
        }
        val vm = NodeJournalViewModel(connected(), transport, JournalEvidenceStore())

        vm.load("pve")
        vm.awaitSettled()
        vm.refresh()
        val state = vm.awaitSettled()
        assertEquals(2, state.entries.size, "failure=${state.failure} message=${state.failure?.message}")

        assertEquals("lastentries=400&startcursor=c2", requests.last().query())
        assertEquals(listOf("old line", "new line"), state.entries.map { it.message })
        assertEquals(4, requests.size)

        // Explicit reads only: no timer may trigger another request.
        delay(200)
        assertEquals(4, requests.size)
    }

    @Test
    fun aFailedRefreshKeepsTheLastSettledJournalEvidence() = runBlocking {
        var fail = false
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests) { request ->
            when (request.path()) {
                PERMISSIONS_PATH -> HttpStatusCode.OK to GRANTED
                JOURNAL_PATH -> if (fail) {
                    HttpStatusCode.InternalServerError to """{"errors":"boom"}"""
                } else {
                    HttpStatusCode.OK to """
                        {"data":[{"timestamp":1762300000,"priority":4,"message":"kernel: Out of memory: Killed process 123 (postgres)","cursor":"c1","ident":"kernel","boot":"boot-a"}]}
                    """.trimIndent()
                }
                else -> HttpStatusCode.NotFound to """{"data":null}"""
            }
        }
        val evidence = JournalEvidenceStore()
        val vm = NodeJournalViewModel(connected(), transport, evidence)
        vm.load("pve")
        vm.awaitSettled()
        val observed = assertNotNull(evidence.state.value)
        assertEquals(1, observed.findings)
        assertTrue(observed.monitored)

        fail = true
        vm.refresh()
        val failed = vm.awaitSettled()

        assertEquals(JournalFailure.unreadable, failed.failure)
        assertEquals(observed, evidence.state.value)
    }

    @Test
    fun aMissingSyslogGrantIsNotMonitoredAndIsNotZeroErrors() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests) { request ->
            when (request.path()) {
                PERMISSIONS_PATH -> HttpStatusCode.OK to DENIED
                else -> HttpStatusCode.OK to """{"data":[]}"""
            }
        }
        val vm = NodeJournalViewModel(connected(), transport, JournalEvidenceStore())

        vm.load("pve")
        val state = vm.awaitSettled()

        assertEquals(1, requests.size, "no journal read without permission")
        assertEquals(JournalFailure.permission, state.failure)
        assertEquals("Not monitored.", state.statusLabel)
        assertNull(state.emptyMessage)
        assertTrue(state.failure!!.message.contains("not a report of zero errors"))
        assertTrue(state.entries.isEmpty())
        assertFalse(state.monitored)

        delay(200)
        assertEquals(1, requests.size)
    }

    @Test
    fun aPermissionProbeErrorIsNotAMissingPermission() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests) { request ->
            when (request.path()) {
                PERMISSIONS_PATH -> HttpStatusCode.InternalServerError to """{"errors":"boom"}"""
                else -> HttpStatusCode.OK to """{"data":[]}"""
            }
        }
        val vm = NodeJournalViewModel(connected(), transport, JournalEvidenceStore())

        vm.load("pve")
        val state = vm.awaitSettled()

        assertEquals(JournalFailure.unreadable, state.failure)
        assertFalse(state.monitored)
        assertEquals(1, requests.size, "no journal read after a failed probe")
    }

    @Test
    fun aDeniedJournalReadIsDistinctFromNoPermissionAndDoesNotRetry() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests) { request ->
            when (request.path()) {
                PERMISSIONS_PATH -> HttpStatusCode.OK to GRANTED
                JOURNAL_PATH -> HttpStatusCode.Forbidden to """{"errors":{"permission":"denied"}}"""
                else -> HttpStatusCode.NotFound to """{"data":null}"""
            }
        }
        val vm = NodeJournalViewModel(connected(), transport, JournalEvidenceStore())

        vm.load("pve")
        val state = vm.awaitSettled()

        assertEquals(
            JournalFailure.notAuthorized,
            state.failure,
            "message=${state.failure?.message}",
        )
        assertEquals("Not authorized.", state.statusLabel)
        assertEquals(2, requests.size)
        delay(200)
        assertEquals(2, requests.size)
    }

    @Test
    fun aServerErrorStaysUnreadableRatherThanEmpty() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests) { request ->
            when (request.path()) {
                PERMISSIONS_PATH -> HttpStatusCode.OK to GRANTED
                JOURNAL_PATH -> HttpStatusCode.InternalServerError to """{"errors":"boom"}"""
                else -> HttpStatusCode.NotFound to """{"data":null}"""
            }
        }
        val vm = NodeJournalViewModel(connected(), transport, JournalEvidenceStore())

        vm.load("pve")
        val state = vm.awaitSettled()

        assertEquals(
            JournalFailure.unreadable,
            state.failure,
            "message=${state.failure?.message}",
        )
        assertNull(state.emptyMessage)
        assertTrue(state.failure!!.message.contains("stays unknown"))
        assertEquals(2, requests.size)
    }

    @Test
    fun anEmptyJournalSaysWhatTheEndpointAnswered() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests) { request ->
            when (request.path()) {
                PERMISSIONS_PATH -> HttpStatusCode.OK to GRANTED
                JOURNAL_PATH -> HttpStatusCode.OK to """{"data":[]}"""
                else -> HttpStatusCode.NotFound to """{"data":null}"""
            }
        }
        val vm = NodeJournalViewModel(connected(), transport, JournalEvidenceStore())

        vm.load("pve")
        val state = vm.awaitSettled()

        assertTrue(state.monitored, "failure=${state.failure} message=${state.failure?.message}")
        assertEquals("Recent entries · 0", state.entriesTitle)
        assertEquals(
            "The read returned no entries for this window. This is what the endpoint " +
                "answered, not a promise that nothing was logged before it.",
            state.emptyMessage,
        )
        assertTrue(state.findings.isEmpty())
    }

    @Test
    fun aMalformedEnvelopeIsNotAnEmptyJournal() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests) { request ->
            when (request.path()) {
                PERMISSIONS_PATH -> HttpStatusCode.OK to GRANTED
                JOURNAL_PATH -> HttpStatusCode.OK to """{"data":{"unexpected":"shape"}}"""
                else -> HttpStatusCode.NotFound to """{"data":null}"""
            }
        }
        val vm = NodeJournalViewModel(connected(), transport, JournalEvidenceStore())

        vm.load("pve")
        val state = vm.awaitSettled()

        assertEquals(JournalFailure.unreadable, state.failure)
        assertNull(state.emptyMessage)
        assertTrue(state.entries.isEmpty())
    }
}
