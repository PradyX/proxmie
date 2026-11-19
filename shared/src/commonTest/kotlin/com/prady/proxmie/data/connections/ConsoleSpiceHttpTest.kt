package com.prady.proxmie.data.connections

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.console.parseSpiceTicket
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.testing.FAKE_CERT
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Instant

private val ADDRESS = ServerAddress.parse("https://pve.lab:8006")
private val TOKEN = ApiToken("root@pve!companion", "synthetic-not-a-real-token")
private val VM = GuestTarget("conn-1", "pve1", GuestKind.vm, 200)
private val CONTAINER = GuestTarget("conn-1", "pve1", GuestKind.container, 100)
private val ISSUED = Instant.parse("2026-11-19T10:00:00Z")

/**
 * The real transport, a fake engine. Proxmox answers `spiceproxy` with the
 * `.vv` fields as a JSON object; the request must carry `proxy` as a bare host,
 * because a URL in that field is refused with HTTP 400.
 */
private class SpiceServer {
    val requests = mutableListOf<HttpRequestData>()
    var status = HttpStatusCode.OK

    private val answer =
        """{"host":"10.0.0.5","tls-port":61000,"port":60000,""" +
            """"host-subject":"CN=pve1","password":"synthetic-ticket","type":"spice"}"""

    val transport = KtorProxmoxTransport(Json) { _, _, _ ->
        MockEngine.create {
            addHandler { request ->
                requests += request
                respondJson(answer, status)
            }
        }
    }

    private fun MockRequestHandleScope.respondJson(
        body: String,
        status: HttpStatusCode,
    ) = respond(
        content = """{"data":$body}""",
        status = status,
        headers = headersOf(HttpHeaders.ContentType, "application/json"),
    )
}

class ConsoleSpiceHttpTest {

    @Test
    fun theProxyParameterIsTheBareHost() = runBlocking {
        val server = SpiceServer()

        server.transport.spiceProxy(ADDRESS, TOKEN, FAKE_CERT, VM, "https://pve.lab:8006/")

        val request = server.requests.single()
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("/api2/json/nodes/pve1/qemu/200/spiceproxy", request.url.encodedPath)
        val form = (request.body as FormDataContent).formData
        assertEquals("pve.lab", form["proxy"])
    }

    @Test
    fun theTicketIsValidatedFromTheRealAnswerShape() = runBlocking {
        val server = SpiceServer()

        val raw = server.transport.spiceProxy(ADDRESS, TOKEN, FAKE_CERT, VM, "https://pve.lab:8006")
        val ticket = parseSpiceTicket(raw, VM, ISSUED)

        assertEquals("10.0.0.5:61000", ticket.endpoint)
        assertTrue(ticket.tls)
        assertEquals("CN=pve1", ticket.hostSubject)
        assertTrue(ticket.toString().contains("10.0.0.5:61000"))
        assertTrue(!ticket.toString().contains("synthetic-ticket"))
    }

    @Test
    fun aRefusalKeepsTheServerStatus() = runBlocking {
        val server = SpiceServer()
        server.status = HttpStatusCode.InternalServerError

        val failure = assertFailsWith<ConnectionFailure> {
            server.transport.spiceProxy(ADDRESS, TOKEN, FAKE_CERT, VM, "https://pve.lab:8006")
        }

        assertEquals(500, failure.httpStatus)
    }

    @Test
    fun aContainerNeverReachesTheServer() = runBlocking {
        val server = SpiceServer()

        assertFailsWith<ConnectionFailure> {
            server.transport.spiceProxy(ADDRESS, TOKEN, FAKE_CERT, CONTAINER, "https://pve.lab:8006")
        }

        assertTrue(server.requests.isEmpty())
    }
}
