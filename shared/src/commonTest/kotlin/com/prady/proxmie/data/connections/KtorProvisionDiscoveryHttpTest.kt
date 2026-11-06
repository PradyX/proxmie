package com.prady.proxmie.data.connections

import com.prady.proxmie.data.changes.GuestChangesRepository
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.storage.StorageStatus
import com.prady.proxmie.domain.storage.StorageTarget
import com.prady.proxmie.testing.FAKE_CERT
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

private val ADDRESS = ServerAddress.parse("https://pve.lab:8006")
private val TOKEN = ApiToken("root@pve!companion", "synthetic-not-a-real-token")
private val CHECKED_AT = Instant.parse("2026-11-06T12:00:00Z")
private val MOUNT = StorageMount(
    StorageTarget("conn-1", "pve1", "local"),
    StorageStatus.available,
    content = setOf("vztmpl"),
)

class KtorProvisionDiscoveryHttpTest {
    @Test
    fun discoveryReadsTheExactNextIdNetworkAndMediaRoutes() = runBlocking {
        val paths = mutableListOf<String>()
        val transport = KtorProxmoxTransport(Json) { _, _, _ ->
            MockEngine.create {
                addHandler { request ->
                    val route = request.url.encodedPath.removePrefix("/api2/json/")
                    paths += route
                    val data = when (route) {
                        "cluster/nextid" -> "\"151\""
                        "nodes/pve1/network" ->
                            """[{"iface":"vmbr0","type":"bridge","active":1}]"""
                        "nodes/pve1/storage/local/content" ->
                            """[{"volid":"local:vztmpl/debian-12.tar.zst","content":"vztmpl"}]"""
                        else -> error("Unexpected discovery route $route")
                    }
                    respond(
                        content = """{"data":$data}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            }
        }

        val result = GuestChangesRepository(transport) { CHECKED_AT }.discoverNode(
            ADDRESS,
            TOKEN,
            FAKE_CERT,
            "pve1",
            listOf(MOUNT),
            checkedAt = CHECKED_AT,
        )

        assertEquals(151L, result.nextId.suggested)
        assertEquals(listOf("vmbr0"), result.discovery.bridges)
        assertEquals(
            listOf("local:vztmpl/debian-12.tar.zst"),
            result.discovery.templates.map { it.volid },
        )
        assertEquals(
            listOf(
                "cluster/nextid",
                "nodes/pve1/network",
                "nodes/pve1/storage/local/content",
            ),
            paths,
        )
    }
}
