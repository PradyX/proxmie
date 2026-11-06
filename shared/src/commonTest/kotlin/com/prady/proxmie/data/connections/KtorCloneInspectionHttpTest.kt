package com.prady.proxmie.data.connections

import com.prady.proxmie.data.changes.ChangeParser
import com.prady.proxmie.data.changes.CloneInspectionParser
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.testing.FAKE_CERT
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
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

private const val GIB = 1_073_741_824L
private val ADDRESS = ServerAddress.parse("https://pve.lab:8006")
private val TOKEN = ApiToken("root@pve!companion", "synthetic-not-a-real-token")
private val SOURCE = GuestTarget("conn-1", "pve1", GuestKind.vm, 100)
private val BODY = mapOf(
    "newid" to 150,
    "name" to "web-copy",
    "full" to 1,
    "storage" to "local-lvm",
)

/**
 * The real transport with a fake HTTP engine. The test owns every response so
 * it can prove the endpoint order, payload shape and the exact request path
 * that the production parser consumes.
 */
private class CloneInspectionServer {
    val requests = mutableListOf<HttpRequestData>()
    var failurePath: String? = null
    var failureStatus: HttpStatusCode = HttpStatusCode.Forbidden
    var failureBody: String = """{"errors":"denied"}"""
    var malformedPath: String? = null

    private val digest = "b".repeat(40)
    private val config =
        """{"digest":"$digest","name":"web","scsi0":"local-lvm:vm-100-disk-0,size=8G","net0":"virtio=02:00:00:00:00:01,bridge=vmbr0"}"""
    private val storageConfig = """{"shared":1,"content":"images"}"""
    private val storageStatus = """{"active":1,"enabled":1,"avail":107374182400,"content":"images"}"""
    private val sourcePermissions = """{"/vms/100":{"VM.Clone":1}}"""
    private val targetPermissions =
        """{"/vms/150":{"VM.Allocate":1,"VM.Audit":1,"VM.Config.Options":1,"VM.Config.Cloudinit":1}}"""
    private val storagePermissions =
        """{"/storage/local-lvm":{"Datastore.AllocateSpace":1}}"""
    private val bridgePermissions =
        """{"/sdn/zones/localnetwork/vmbr0":{"SDN.Use":1}}"""

    val transport = KtorProxmoxTransport(Json) { _, _, _ ->
        MockEngine.create {
            addHandler { request ->
                requests += request
                val route = request.url.encodedPath.removePrefix("/api2/json/")
                when {
                    route == failurePath -> respondJson(failureBody, failureStatus)
                    route == malformedPath -> respond(
                        content = "not valid json",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                    else -> {
                        val body = when {
                            route == "nodes/pve1/qemu/100/config" -> config
                            route == "nodes/pve1/qemu/100/pending" -> "[]"
                            route == "nodes/pve1/qemu/100/status/current" ->
                                """{"vmid":100,"status":"stopped","name":"web"}"""
                            route == "access/permissions" &&
                                request.url.parameters["path"] == "/vms/100" -> sourcePermissions
                            route == "nodes/pve1/qemu/100/feature" ->
                                """{"hasFeature":1}"""
                            route == "cluster/nextid" -> "150"
                            route == "nodes" ->
                                """[{"node":"pve1","status":"online"}]"""
                            route == "storage/local-lvm" -> storageConfig
                            route == "nodes/pve1/storage/local-lvm/status" -> storageStatus
                            route == "access/permissions" &&
                                request.url.parameters["path"] == "/vms/150" -> targetPermissions
                            route == "access/permissions" &&
                                request.url.parameters["path"] ==
                                "/sdn/zones/localnetwork/vmbr0" -> bridgePermissions
                            route == "access/permissions" &&
                                request.url.parameters["path"] ==
                                "/storage/local-lvm" -> storagePermissions
                            else -> null
                        }
                        if (body == null) {
                            respondJson("""{"errors":"not found"}""", HttpStatusCode.NotFound)
                        } else {
                            respondJson(body)
                        }
                    }
                }
            }
        }
    }

    private fun MockRequestHandleScope.respondJson(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ) = respond(
        content = """{"data":$body}""",
        status = status,
        headers = headersOf(HttpHeaders.ContentType, "application/json"),
    )
}

class KtorCloneInspectionHttpTest {
    @Test
    fun cloneInspectionReadsEveryEndpointAndParsesTheSource() = runBlocking {
        val server = CloneInspectionServer()

        val raw = server.transport.inspectClone(
            ADDRESS,
            TOKEN,
            FAKE_CERT,
            SOURCE,
            BODY,
        )
        val request = ChangeParser.cloneRequest(SOURCE, BODY)
        val inspection = CloneInspectionParser.parse(request, raw)

        assertEquals(100, inspection.source.target.id)
        assertEquals(150, request.newId)
        assertEquals("web", inspection.source.name)
        assertEquals("local-lvm:vm-100-disk-0", inspection.disks["scsi0"])
        assertEquals(8L * GIB, inspection.sizes["scsi0"])
        assertEquals(
            listOf(
                "nodes/pve1/qemu/100/config",
                "nodes/pve1/qemu/100/config",
                "nodes/pve1/qemu/100/pending",
                "nodes/pve1/qemu/100/status/current",
                "access/permissions",
                "nodes/pve1/qemu/100/feature",
                "cluster/nextid",
                "nodes",
                "storage/local-lvm",
                "nodes/pve1/storage/local-lvm/status",
                "access/permissions",
                "access/permissions",
                "access/permissions",
            ),
            server.requests.map { it.url.encodedPath.removePrefix("/api2/json/") },
        )
        assertEquals(
            listOf(
                "/vms/100",
                "/vms/150",
                "/sdn/zones/localnetwork/vmbr0",
                "/storage/local-lvm",
            ),
            server.requests.mapNotNull { it.url.parameters["path"] },
        )
        assertEquals(
            1,
            server.requests.count {
                it.url.encodedPath.endsWith("/qemu/100/config") &&
                    it.url.parameters["current"] == "1"
            },
        )
        assertEquals(
            "copy",
            server.requests.single { it.url.encodedPath.endsWith("/feature") }
                .url.parameters["feature"],
        )
        assertEquals(
            "150",
            server.requests.single { it.url.encodedPath == "/api2/json/cluster/nextid" }
                .url.parameters["vmid"],
        )
        assertTrue(server.requests.all { it.method == HttpMethod.Get })
        assertTrue(
            server.requests.all {
                it.headers[HttpHeaders.Authorization]?.startsWith(
                    "PVEAPIToken=root@pve!companion=",
                ) == true
            },
        )
    }

    @Test
    fun aForbiddenInspectionReadStopsTheSequenceBeforeAnyCloneRequest() = runBlocking {
        val server = CloneInspectionServer().apply {
            failurePath = "nodes/pve1/qemu/100/pending"
        }

        val failure = assertFailsWith<ConnectionFailure> {
            server.transport.inspectClone(ADDRESS, TOKEN, FAKE_CERT, SOURCE, BODY)
        }

        assertEquals(ConnectionProblem.permission, failure.problem)
        assertEquals(403, failure.httpStatus)
        assertEquals(3, server.requests.size)
        assertTrue(server.requests.none { it.url.encodedPath.endsWith("/feature") })
    }

    @Test
    fun aServerErrorOnAFeatureReadIsAValidatedResponseFailure() = runBlocking {
        val server = CloneInspectionServer().apply {
            failurePath = "nodes/pve1/qemu/100/feature"
            failureStatus = HttpStatusCode.InternalServerError
            failureBody = """{"errors":"synthetic"}"""
        }

        val failure = assertFailsWith<ConnectionFailure> {
            server.transport.inspectClone(ADDRESS, TOKEN, FAKE_CERT, SOURCE, BODY)
        }

        assertEquals(ConnectionProblem.response, failure.problem)
        assertEquals(500, failure.httpStatus)
        assertEquals(6, server.requests.size)
        assertTrue(server.requests.none { it.url.encodedPath == "/api2/json/nodes" })
    }

    @Test
    fun malformedInspectionJsonStopsTheSequenceAndNeverPretendsTheReadPassed() = runBlocking {
        val server = CloneInspectionServer().apply {
            malformedPath = "nodes"
        }

        val failure = assertFailsWith<ConnectionFailure> {
            server.transport.inspectClone(ADDRESS, TOKEN, FAKE_CERT, SOURCE, BODY)
        }

        assertEquals(ConnectionProblem.response, failure.problem)
        assertEquals(8, server.requests.size)
        assertTrue(server.requests.none { it.url.encodedPath.startsWith("/api2/json/storage/") })
    }

    @Test
    fun theInspectionUsesTheRequestedSnapshotConfigAndFeatureName() = runBlocking {
        val snapshotBody = BODY + ("snapname" to "ready-2026")
        val server = CloneInspectionServer()

        val raw = server.transport.inspectClone(
            ADDRESS,
            TOKEN,
            FAKE_CERT,
            SOURCE,
            snapshotBody,
        )
        val request = ChangeParser.cloneRequest(SOURCE, snapshotBody)
        CloneInspectionParser.parse(request, raw)

        assertEquals(
            listOf(
                "nodes/pve1/qemu/100/config",
                "nodes/pve1/qemu/100/config",
                "nodes/pve1/qemu/100/pending",
                "nodes/pve1/qemu/100/status/current",
                "access/permissions",
                "nodes/pve1/qemu/100/config",
                "nodes/pve1/qemu/100/feature",
                "cluster/nextid",
                "nodes",
                "storage/local-lvm",
                "nodes/pve1/storage/local-lvm/status",
                "access/permissions",
                "access/permissions",
                "access/permissions",
            ),
            server.requests.map { it.url.encodedPath.removePrefix("/api2/json/") },
        )
        assertEquals(
            "ready-2026",
            server.requests.single {
                it.url.encodedPath.endsWith("/qemu/100/config") &&
                    it.url.parameters["snapshot"] == "ready-2026"
            }.url.parameters["snapshot"],
        )
        assertEquals(
            "copy",
            server.requests.single { it.url.encodedPath.endsWith("/feature") }
                .url.parameters["feature"],
        )
        assertEquals(
            "ready-2026",
            server.requests.single { it.url.encodedPath.endsWith("/feature") }
                .url.parameters["snapname"],
        )
    }
}
