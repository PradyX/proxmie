package com.prady.proxmie.data.operations

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.ResourceMetrics
import com.prady.proxmie.domain.operations.GuestAction
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.testing.FAKE_CERT
import com.prady.proxmie.testing.FakeProxmoxTransport
import com.prady.proxmie.testing.fixtureTaskId
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Instant

private val ADDRESS = ServerAddress.parse("https://pve.lab:8006")
private val TOKEN = ApiToken("root@pve!companion", "synthetic-not-a-real-token")
private val NOW = Instant.parse("2026-11-03T12:00:00Z")

private fun guest(status: GuestStatus = GuestStatus.stopped) = LiveGuest(
    connectionId = "conn-1",
    id = 100,
    kind = GuestKind.vm,
    node = "pve1",
    name = "web",
    status = status,
    template = false,
    metrics = ResourceMetrics(),
)

private fun verification() = ConnectionVerification(
    version = "9.1.2",
    release = "9.1",
    permissions = mapOf("/" to setOf("Sys.Audit")),
    checkedAt = NOW,
    activeUrl = ADDRESS.url,
    certificate = FAKE_CERT,
)

private fun preflightPayload() = mapOf(
    "permissions" to mapOf("/vms/100" to mapOf("VM.PowerMgmt" to 1)),
    "current" to mapOf("vmid" to 100, "status" to "stopped", "name" to "web"),
)

class GuestOperationsRepositoryTest {
    private fun repo(transport: FakeProxmoxTransport) =
        GuestOperationsRepository(transport) { NOW }

    private suspend fun prepared(repo: GuestOperationsRepository, transport: FakeProxmoxTransport) =
        repo.prepare(
            address = ADDRESS,
            token = TOKEN,
            certificate = FAKE_CERT,
            verification = verification(),
            guest = guest(),
            action = GuestAction.start,
            serverName = "Home lab",
        )

    @Test
    fun prepareStopsBeforePostingWhenTheServerRefuses() = runTest {
        val transport = FakeProxmoxTransport().apply {
            preflightPayload = mapOf(
                "permissions" to mapOf("/vms/100" to emptyMap<String, Any?>()),
                "current" to mapOf("vmid" to 100, "status" to "stopped"),
            )
        }
        val failure = assertFailsWith<ConnectionFailure> { prepared(repo(transport), transport) }
        assertEquals(ConnectionProblem.permission, failure.problem)
        // Nothing was sent: no action reached the server.
        assertEquals(0, transport.actionCalls)
    }

    @Test
    fun submitReturnsAnAcceptedReceiptWithTheServerTask() = runTest {
        val transport = FakeProxmoxTransport().apply {
            preflightPayload = preflightPayload()
            actionPayload = fixtureTaskId(
                com.prady.proxmie.domain.operations.GuestTarget("conn-1", "pve1", GuestKind.vm, 100),
                GuestAction.start,
            )
        }
        val repository = repo(transport)
        val ready = prepared(repository, transport)
        val operation = repository.submit(ADDRESS, TOKEN, FAKE_CERT, ready)

        assertEquals(OperationPhase.accepted, operation.phase)
        assertEquals(1, transport.actionCalls)
        assertEquals(GuestAction.start, transport.actionBodies.single())
        assertEquals(100L, operation.target.id)
    }

    @Test
    fun aLostConnectionAfterPostingIsUncertainNotFailed() = runTest {
        val transport = FakeProxmoxTransport().apply {
            preflightPayload = preflightPayload()
            failAction = ConnectionFailure(
                ConnectionProblem.unreachable,
                "The connection was interrupted. Check your network and retry.",
            )
        }
        val repository = repo(transport)
        val ready = prepared(repository, transport)
        val failure = assertFailsWith<GuestOperationsRepository.SubmissionFailure> {
            repository.submit(ADDRESS, TOKEN, FAKE_CERT, ready)
        }
        // The POST may have landed, so the receipt is kept as uncertain.
        assertEquals(OperationPhase.uncertain, failure.operation.phase)
        assertNull(failure.operation.taskId)
        assertEquals(1, transport.actionCalls)
    }

    @Test
    fun aRefusedPostIsReportedAsRejected() = runTest {
        val transport = FakeProxmoxTransport().apply {
            preflightPayload = preflightPayload()
            failAction = ConnectionFailure(
                ConnectionProblem.permission,
                "The server denied this request.",
            )
        }
        val repository = repo(transport)
        val ready = prepared(repository, transport)
        val failure = assertFailsWith<GuestOperationsRepository.SubmissionFailure> {
            repository.submit(ADDRESS, TOKEN, FAKE_CERT, ready)
        }
        assertEquals(OperationPhase.rejected, failure.operation.phase)
    }

    @Test
    fun trackingReadsTheReceiptForThisSubmission() = runTest {
        val target = com.prady.proxmie.domain.operations.GuestTarget(
            "conn-1", "pve1", GuestKind.vm, 100,
        )
        val task = fixtureTaskId(target, GuestAction.start)
        val transport = FakeProxmoxTransport().apply {
            preflightPayload = preflightPayload()
            actionPayload = task
            taskStatusPayload = mapOf(
                "upid" to task,
                "node" to "pve1",
                "id" to 100,
                "type" to "qmstart",
                "status" to "stopped",
                "exitstatus" to "OK",
            )
        }
        val repository = repo(transport)
        val operation = repository.submit(ADDRESS, TOKEN, FAKE_CERT, prepared(repository, transport))

        assertEquals(
            OperationPhase.succeeded,
            repository.track(ADDRESS, TOKEN, FAKE_CERT, operation),
        )
        assertEquals(1, transport.trackCalls)
    }
}