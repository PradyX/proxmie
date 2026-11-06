package com.prady.proxmie.data.changes

import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.testing.FAKE_CERT
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Instant

private val ADDRESS = ServerAddress.parse("https://pve.lab:8006")
private val TOKEN = ApiToken("root@pve!companion", "synthetic-not-a-real-token")
private val NOW = Instant.parse("2026-11-03T12:00:00Z")
private val TARGET = GuestTarget("conn-1", "pve1", GuestKind.vm, 100)
private val DIGEST = "b".repeat(40)
private val TASK = "UPID:pve1:0000ABCD:00000001:00000002:qmsnapshot:100:root@pam:"

/** A syntactically valid public key: the wire blob names its own algorithm. */
private fun fixtureKey(): String {
    val algoBytes = "ssh-ed25519".encodeToByteArray()
    val body = byteArrayOf(0, 0, 0, algoBytes.size.toByte()) + algoBytes +
        byteArrayOf(0, 0, 0, 32) + ByteArray(32) { (it + 1).toByte() }
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    val out = StringBuilder()
    var i = 0
    while (i < body.size) {
        val b0 = body[i].toInt() and 0xFF
        val b1 = if (i + 1 < body.size) body[i + 1].toInt() and 0xFF else 0
        val b2 = if (i + 2 < body.size) body[i + 2].toInt() and 0xFF else 0
        out.append(alphabet[b0 shr 2])
        out.append(alphabet[((b0 and 0x3) shl 4) or (b1 shr 4)])
        out.append(if (i + 1 < body.size) alphabet[((b1 and 0xF) shl 2) or (b2 shr 6)] else '=')
        out.append(if (i + 2 < body.size) alphabet[b2 and 0x3F] else '=')
        i += 3
    }
    return "ssh-ed25519 $out fixture"
}

private fun verification() = ConnectionVerification(
    version = "9.1.2",
    release = "9.1",
    permissions = mapOf("/" to setOf("Sys.Audit")),
    checkedAt = NOW,
    activeUrl = ADDRESS.url,
    certificate = FAKE_CERT,
)

private fun configurationPayload(
    digest: String = DIGEST,
    permissions: Map<String, Any?> = mapOf("VM.Snapshot" to 1),
    pending: List<Any?> = emptyList(),
) = mapOf(
    "configuration" to mapOf("digest" to digest, "name" to "web"),
    "pending" to pending,
    "current" to mapOf("vmid" to 100, "status" to "stopped", "name" to "web"),
    "permissions" to mapOf("/vms/100" to permissions),
)

private fun snapshotBody(digest: String = DIGEST): Map<String, Any?> =
    mapOf("digest" to digest, "snapname" to "before-upgrade", "description" to "pre 9.1")

class GuestChangesRepositoryTest {
    private fun repo(transport: FakeProxmoxTransport) =
        GuestChangesRepository(transport) { NOW }

    private suspend fun prepared(
        repository: GuestChangesRepository,
        body: Map<String, Any?> = snapshotBody(),
        kind: GuestChangeKind = GuestChangeKind.snapshot,
    ) = repository.prepare(
        address = ADDRESS,
        token = TOKEN,
        certificate = FAKE_CERT,
        verification = verification(),
        target = TARGET,
        guestName = "web",
        serverName = "Home lab",
        kind = kind,
        body = body,
    )

    @Test
    fun preparePinsTheDigestThatWasJustRead() = runTest {
        val transport = FakeProxmoxTransport().apply { configurationPayload = configurationPayload() }
        val ready = prepared(repo(transport))
        assertEquals(DIGEST, ready.digest)
        assertEquals(GuestChangeKind.snapshot, ready.kind)
        assertEquals(0, transport.changeCalls, "prepare must not write anything")
    }

    @Test
    fun aBodyThatPinsAnotherDigestIsRefusedBeforePosting() = runTest {
        val transport = FakeProxmoxTransport().apply { configurationPayload = configurationPayload() }
        val stale = "c".repeat(40)
        assertFailsWith<ConnectionFailure> {
            prepared(repo(transport), body = snapshotBody(digest = stale))
        }
        assertEquals(0, transport.changeCalls)
    }

    @Test
    fun missingPermissionStopsTheChangeBeforeItIsBuilt() = runTest {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = configurationPayload(permissions = emptyMap())
        }
        val failure = assertFailsWith<ConnectionFailure> { prepared(repo(transport)) }
        assertEquals(ConnectionProblem.permission, failure.problem)
        assertEquals(0, transport.changeCalls)
    }

    @Test
    fun aPendingChangeBlocksAnotherOne() = runTest {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = configurationPayload(pending = listOf(mapOf("key" to "memory", "pending" to 4096)))
        }
        assertFailsWith<ConnectionFailure> { prepared(repo(transport)) }
        assertEquals(0, transport.changeCalls)
    }

    @Test
    fun submitSendsExactlyOneChangeAndKeepsTheReceipt() = runTest {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = configurationPayload()
            changePayload = TASK
        }
        val repository = repo(transport)
        val change = repository.submit(ADDRESS, TOKEN, FAKE_CERT, prepared(repository))

        assertEquals(OperationPhase.accepted, change.phase)
        assertEquals(TASK, change.taskId)
        assertEquals(1, transport.changeCalls)
        assertEquals(GuestChangeKind.snapshot, transport.changeBodies.single().first)
        assertEquals("before-upgrade", transport.changeBodies.single().second["snapname"])
    }

    @Test
    fun aLostConnectionAfterPostingIsUncertainNotFailed() = runTest {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = configurationPayload()
            failChange = ConnectionFailure(
                ConnectionProblem.unreachable,
                "The connection was interrupted. Check your network and retry.",
            )
        }
        val repository = repo(transport)
        val ready = prepared(repository)
        val failure = assertFailsWith<GuestChangesRepository.SubmissionFailure> {
            repository.submit(ADDRESS, TOKEN, FAKE_CERT, ready)
        }
        assertEquals(OperationPhase.uncertain, failure.change.phase)
        assertEquals(null, failure.change.taskId)
        assertEquals(1, transport.changeCalls)
    }

    @Test
    fun aRefusedChangeIsRejected() = runTest {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = configurationPayload()
            failChange = ConnectionFailure(ConnectionProblem.permission, "The server denied this request.")
        }
        val repository = repo(transport)
        val failure = assertFailsWith<GuestChangesRepository.SubmissionFailure> {
            repository.submit(ADDRESS, TOKEN, FAKE_CERT, prepared(repository))
        }
        assertEquals(OperationPhase.rejected, failure.change.phase)
    }

    @Test
    fun trackingReadsTheChangeReceipt() = runTest {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = configurationPayload()
            changePayload = TASK
            taskStatusPayload = mapOf(
                "upid" to TASK, "node" to "pve1", "id" to 100, "type" to "qmsnapshot",
                "status" to "stopped", "exitstatus" to "OK",
            )
        }
        val repository = repo(transport)
        val change = repository.submit(ADDRESS, TOKEN, FAKE_CERT, prepared(repository))
        assertEquals(OperationPhase.succeeded, repository.track(ADDRESS, TOKEN, FAKE_CERT, change))
        assertEquals(1, transport.changeTrackCalls)
    }

    @Test
    fun snapshotsAreParsedFromTheServerList() = runTest {
        val transport = FakeProxmoxTransport().apply {
            snapshotsPayload = mapOf(
                "snapshots" to listOf(
                    mapOf("name" to "current"),
                    mapOf("name" to "before-upgrade", "description" to "pre 9.1"),
                ),
                "feature" to mapOf("hasFeature" to 1),
            )
        }
        val parsed = repo(transport).snapshots(ADDRESS, TOKEN, FAKE_CERT, TARGET)
        assertEquals(listOf("before-upgrade"), parsed.entries.map { it.name })
        assertEquals(true, parsed.canCreate)
    }

    @Test
    fun aCloneIsPreparedAndPostedOnce() = runTest {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = configurationPayload()
            clonePayload = "UPID:pve1:0000ABCD:00000001:00000002:qmclone:100:root@pam:"
        }
        val repository = repo(transport)
        val body = mapOf("newid" to 150, "node" to "pve1", "name" to "web-copy", "full" to 0)
        val plan = repository.prepareClone(
            address = ADDRESS,
            token = TOKEN,
            certificate = FAKE_CERT,
            verification = verification(),
            source = TARGET,
            serverName = "Home lab",
            body = body,
        )
        val task = repository.clone(ADDRESS, TOKEN, FAKE_CERT, plan)
        assertEquals(1, transport.cloneCalls)
        assertEquals("UPID:pve1:0000ABCD:00000001:00000002:qmclone:100:root@pam:", task)
    }

    @Test
    fun aReservedNameIsNeverSentToTheDeleteEndpoint() = runTest {
        val transport = FakeProxmoxTransport()
        val repository = repo(transport)
        assertFailsWith<ConnectionFailure> {
            repository.deleteSnapshot(ADDRESS, TOKEN, FAKE_CERT, TARGET, "current")
        }
        assertEquals(0, transport.deleteSnapshotCalls)
    }

    @Test
    fun aDeletionReturnsTheValidatedTaskId() = runTest {
        val task = "UPID:pve1:0000ABCD:00000001:00000002:qmdelsnapshot:100:root@pam:"
        val transport = FakeProxmoxTransport().apply { deleteSnapshotPayload = task }
        val repository = repo(transport)
        assertEquals(task, repository.deleteSnapshot(ADDRESS, TOKEN, FAKE_CERT, TARGET, "before-upgrade"))
        assertEquals(listOf("before-upgrade"), transport.deletedSnapshots)
    }

    @Test
    fun aDeletionTaskOfAnotherKindIsRefused() = runTest {
        val transport = FakeProxmoxTransport().apply { deleteSnapshotPayload = TASK }
        val repository = repo(transport)
        assertFailsWith<ConnectionFailure> {
            repository.deleteSnapshot(ADDRESS, TOKEN, FAKE_CERT, TARGET, "before-upgrade")
        }
    }

    @Test
    fun deletionTrackingReadsTheDeleteReceipt() = runTest {
        val task = "UPID:pve1:0000ABCD:00000001:00000002:qmdelsnapshot:100:root@pam:"
        val transport = FakeProxmoxTransport().apply {
            taskStatusPayload = mapOf(
                "upid" to task, "node" to "pve1", "id" to 100, "type" to "qmdelsnapshot",
                "status" to "stopped", "exitstatus" to "OK",
            )
        }
        val repository = repo(transport)
        assertEquals(OperationPhase.succeeded, repository.trackDeletion(ADDRESS, TOKEN, FAKE_CERT, TARGET, task))
        assertEquals(1, transport.changeTrackCalls)
    }

    @Test
    fun provisioningIsValidatedBeforeAnyRequest() = runTest {
        val transport = FakeProxmoxTransport()
        val repository = repo(transport)
        assertFailsWith<ConnectionFailure> {
            // No ostemplate and no rootfs: an LXC that could not boot.
            repository.create(
                ADDRESS, TOKEN, FAKE_CERT, "pve1", GuestKind.container,
                mapOf("vmid" to 200, "hostname" to "tools", "memory" to 1024),
            )
        }
        assertEquals(0, transport.createCalls)
    }

    @Test
    fun aPresetMergesIntoTheProvisionBodyAndNothingElse() = runTest {
        val transport = FakeProxmoxTransport().apply { createPayload = "new-guest" }
        val repository = repo(transport)
        val preset = com.prady.proxmie.domain.changes.CloudInitPreset(
            id = "preset-eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee",
            connectionId = "server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            name = "Linux DHCP",
            user = "operator",
            sshKeys = fixtureKey(),
        )
        repository.createWithPreset(
            ADDRESS, TOKEN, FAKE_CERT, "pve1", GuestKind.vm,
            mapOf("vmid" to 200, "name" to "web", "memory" to 1024, "scsi0" to "local-lvm:1"),
            preset, "server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        )
        assertEquals(1, transport.createCalls)
        val sent = transport.createdBodies.single()
        assertEquals("operator", sent["ciuser"])
        assertEquals("ip=dhcp", sent["ipconfig0"])
        assertEquals("nocloud", sent["citype"])
    }

    @Test
    fun aForeignPresetNeverReachesTheServer() = runTest {
        val transport = FakeProxmoxTransport().apply { createPayload = "new-guest" }
        val repository = repo(transport)
        val preset = com.prady.proxmie.domain.changes.CloudInitPreset(
            id = "preset-eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee",
            connectionId = "server-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
            name = "Linux DHCP",
            user = "operator",
            sshKeys = fixtureKey(),
        )
        assertFailsWith<ConnectionFailure> {
            repository.createWithPreset(
                ADDRESS, TOKEN, FAKE_CERT, "pve1", GuestKind.vm,
                mapOf("vmid" to 200, "name" to "web", "memory" to 1024, "scsi0" to "local-lvm:1"),
                preset, "server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            )
        }
        assertEquals(0, transport.createCalls)
    }

    @Test
    fun anEditCanSucceedWithoutATaskReceipt() = runTest {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = mapOf(
                "configuration" to mapOf("digest" to DIGEST, "name" to "web", "tags" to "old"),
                "pending" to emptyList<Any?>(),
                "current" to mapOf("vmid" to 100, "status" to "stopped", "name" to "web"),
                "permissions" to mapOf("/vms/100" to mapOf("VM.Config.Options" to 1)),
            )
            changePayload = null
        }
        val repository = repo(transport)
        val ready = prepared(
            repository,
            body = mapOf("tags" to "prod"),
            kind = GuestChangeKind.edit,
        )
        val change = repository.submit(ADDRESS, TOKEN, FAKE_CERT, ready)
        assertEquals(1, transport.changeCalls)
        assertEquals(OperationPhase.succeeded, change.phase)
        assertNull(change.taskId)
        assertFalse(change.tracking)
    }

    @Test
    fun anEditRequiresThePermissionForEveryChangedField() = runTest {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = configurationPayload(
                permissions = mapOf("VM.Config.Options" to 1),
            )
        }
        val repository = repo(transport)
        val failure = assertFailsWith<ConnectionFailure> {
            prepared(
                repository,
                body = mapOf("cores" to 2, "tags" to "prod"),
                kind = GuestChangeKind.edit,
            )
        }
        assertEquals(ConnectionProblem.permission, failure.problem)
        assertEquals(0, transport.changeCalls)
    }

    @Test
    fun growthIsCheckedAgainstTheDiskInTheSameRead() = runTest {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = mapOf(
                "configuration" to mapOf(
                    "digest" to DIGEST,
                    "name" to "web",
                    "scsi0" to "local-lvm:vm-100-disk-0,size=32G",
                ),
                "pending" to emptyList<Any?>(),
                "current" to mapOf("vmid" to 100, "status" to "stopped", "name" to "web"),
                "permissions" to mapOf("/vms/100" to mapOf("VM.Config.Disk" to 1)),
            )
        }
        val repository = repo(transport)
        assertFailsWith<ConnectionFailure> {
            prepared(
                repository,
                body = mapOf("disk" to "scsi0", "size" to "16G"),
                kind = GuestChangeKind.grow,
            )
        }
        assertEquals(0, transport.changeCalls)

        val ready = prepared(
            repository,
            body = mapOf("disk" to "scsi0", "size" to "64G"),
            kind = GuestChangeKind.grow,
        )
        assertEquals("64G", ready.body["size"])
        assertEquals(0, transport.changeCalls)
    }
}
