package com.prady.proxmie.presentation.screens.services

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.data.connections.KtorProxmoxTransport
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.data.services.ServiceLinkStore
import com.prady.proxmie.data.services.ServiceProbe
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.ResourceMetrics
import com.prady.proxmie.domain.services.ServiceEndpoint
import com.prady.proxmie.testing.FakeProxmoxTransport
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class ServicesMemoryStorage : SecureStorage {
    private val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun delete(key: String) {
        values.remove(key)
    }
}

private const val LXC_PATH = "/api2/json/nodes/pve/lxc/101/interfaces"
private const val VM_PATH = "/api2/json/nodes/pve/qemu/100/agent/network-get-interfaces"

/**
 * Drives the real pinned transport through a Ktor MockEngine endpoint, then the
 * real view model and credential-free probe seam. The local saved-link list is
 * deliberately absent from this matrix: it has no HTTP path in Flutter either.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ServiceLinksHttpTest {
    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private suspend fun connected(): LiveConnectionController {
        // The handshake is not under test; every interface read below uses the
        // real Ktor transport.
        val setup = FakeProxmoxTransport()
        val store = SecureConnectionStore(ServicesMemoryStorage(), Json)
        val live = LiveConnectionController(ProxmoxClient(setup), store)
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

    private fun guest(
        live: LiveConnectionController?,
        id: Long = 101,
        kind: GuestKind = GuestKind.container,
    ) = LiveGuest(
        connectionId = live?.state?.value?.saved?.id ?: "server-${"a".repeat(32)}",
        id = id,
        kind = kind,
        node = "pve",
        name = if (kind == GuestKind.vm) "windows" else "media",
        status = GuestStatus.running,
        template = false,
        metrics = ResourceMetrics(),
    )

    private fun transport(
        requests: MutableList<HttpRequestData>,
        respondWith: (HttpRequestData) -> Pair<HttpStatusCode, String> = { HttpStatusCode.OK to "{\"data\":[]}" },
    ): KtorProxmoxTransport = KtorProxmoxTransport(Json) { _, _, _ ->
        MockEngine.create {
            addHandler { request ->
                requests += request
                val (status, body) = respondWith(request)
                respond(
                    content = body,
                    status = status,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
    }

    private val openProbe = ServiceProbe { host, port ->
        if (port == 8096) ServiceEndpoint(host, port, "http") else null
    }

    private fun viewModel(
        live: LiveConnectionController,
        transport: KtorProxmoxTransport,
        probe: ServiceProbe = openProbe,
    ) = ServiceLinksViewModel(
        live = live,
        store = ServiceLinkStore(null),
        transport = transport,
        probe = probe,
    )

    private suspend fun ServiceLinksViewModel.awaitDiscovery(): ServicesUiState =
        withTimeout(5_000) {
            state.first { !it.discovery.busy && it.discovery.message != null }
        }

    @Test
    fun aGrantedGuestReadFindsAWebEndpointAndUsesThePinnedTransport() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests) {
            HttpStatusCode.OK to
                """{"data":[{"name":"eth0","inet":"192.0.2.11/24"}]}"""
        }
        val live = connected()
        val vm = viewModel(live, transport)
        vm.attach(live.state.value.saved!!.id, "Home lab", "https://pve.lab:8006")

        vm.startDiscovery(listOf(guest(live)))
        val state = vm.awaitDiscovery()

        assertEquals(1, requests.size)
        assertEquals(LXC_PATH, requests.single().url.encodedPath)
        assertTrue(
            requests.single().headers[HttpHeaders.Authorization].orEmpty()
                .startsWith("PVEAPIToken="),
        )
        assertEquals(1, state.discovery.results.size)
        assertEquals("192.0.2.11", state.discovery.results.single().endpoint.host)
        assertEquals(8096, state.discovery.results.single().endpoint.port)
        assertTrue(state.discovery.notes.isEmpty())
    }

    @Test
    fun aVmUsesTheGuestAgentPath() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests) {
            HttpStatusCode.OK to
                """{"data":{"result":[{"name":"ens18","ip-addresses":[{"ip-address":"192.0.2.50"}]}]}}"""
        }
        val live = connected()
        val vm = viewModel(live, transport, ServiceProbe { _, _ -> null })

        vm.startDiscovery(listOf(guest(live, id = 100, kind = GuestKind.vm)))
        vm.awaitDiscovery()

        assertEquals(VM_PATH, requests.single().url.encodedPath)
    }

    @Test
    fun anEmptyInterfaceListIsAnHonestEmptyResult() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests) {
            HttpStatusCode.OK to """{"data":[]}"""
        }
        val live = connected()
        val vm = viewModel(live, transport)
        vm.attach(live.state.value.saved!!.id, "Home lab", "https://pve.lab:8006")

        vm.startDiscovery(listOf(guest(live)))
        val state = vm.awaitDiscovery()

        assertTrue(state.discovery.results.isEmpty())
        assertTrue(state.discovery.notes.single().contains("no usable IP reported"))
        assertTrue(state.discovery.message!!.contains("No web endpoints found"))
    }

    @Test
    fun aMalformedPayloadBecomesANoteRatherThanACrash() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests) {
            HttpStatusCode.OK to """{"data":{"unexpected":"shape"}}"""
        }
        val live = connected()
        val vm = viewModel(live, transport)
        vm.attach(live.state.value.saved!!.id, "Home lab", "https://pve.lab:8006")

        vm.startDiscovery(listOf(guest(live)))
        val state = vm.awaitDiscovery()

        assertTrue(state.discovery.results.isEmpty())
        assertTrue(state.discovery.notes.single().contains("no usable IP reported"))
        assertTrue(state.discovery.notes.single().contains("media"))
    }

    @Test
    fun forbiddenIsAReportedGuestFailureNotAnEmptyScan() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests) {
            HttpStatusCode.Forbidden to """{"errors":"denied"}"""
        }
        val live = connected()
        val vm = viewModel(live, transport)
        vm.attach(live.state.value.saved!!.id, "Home lab", "https://pve.lab:8006")

        vm.startDiscovery(listOf(guest(live)))
        val state = vm.awaitDiscovery()

        assertTrue(state.discovery.notes.single().contains("denied"))
        assertTrue(state.discovery.results.isEmpty())
    }

    @Test
    fun aServerErrorIsReportedAsUnreadable() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests) {
            HttpStatusCode.InternalServerError to """{"errors":"boom"}"""
        }
        val live = connected()
        val vm = viewModel(live, transport)
        vm.attach(live.state.value.saved!!.id, "Home lab", "https://pve.lab:8006")

        vm.startDiscovery(listOf(guest(live)))
        val state = vm.awaitDiscovery()

        assertTrue(state.discovery.notes.single().contains("valid Proxmox VE response"))
        assertTrue(state.discovery.results.isEmpty())
    }

    @Test
    fun anUnreachableEngineIsMappedToTheOfflineMessage() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine.create {
            addHandler {
                requests += it
                throw HttpRequestTimeoutException(it.url.toString(), 1_000)
            }
        }
        val transport = KtorProxmoxTransport(Json) { _, _, _ -> engine }
        val live = connected()
        val vm = viewModel(live, transport)
        vm.attach(live.state.value.saved!!.id, "Home lab", "https://pve.lab:8006")

        vm.startDiscovery(listOf(guest(live)))
        val state = vm.awaitDiscovery()

        assertTrue(state.discovery.notes.single().contains("connection was interrupted"))
        assertTrue(state.discovery.results.isEmpty())
    }

    @Test
    fun aConnectionWithoutASessionStopsBeforeAnyRead() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val transport = transport(requests)
        val live = LiveConnectionController(
            ProxmoxClient(FakeProxmoxTransport()),
            SecureConnectionStore(ServicesMemoryStorage(), Json),
        )
        val vm = viewModel(live, transport)

        vm.startDiscovery(listOf(guest(null)))
        val state = vm.awaitDiscovery()

        assertTrue(requests.isEmpty())
        assertTrue(state.discovery.message!!.contains("Reconnect"))
    }
}
