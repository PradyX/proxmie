package com.prady.proxmie.testing

import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.console.ConsoleMode
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.PasswordCredential
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.connections.SecondFactor
import com.prady.proxmie.domain.connections.SecondFactorChallenge
import com.prady.proxmie.domain.connections.TicketAuthentication
import com.prady.proxmie.domain.operations.GuestAction
import com.prady.proxmie.domain.operations.GuestOperation
import com.prady.proxmie.domain.operations.GuestTarget
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlin.time.Instant

val FAKE_CERT = CertificateDetails(
    fingerprint = "d".repeat(64),
    subject = "Synthetic test endpoint",
    issuer = "Synthetic test issuer",
    validFrom = Instant.parse("2020-01-01T00:00:00Z"),
    validUntil = Instant.parse("2100-01-01T00:00:00Z"),
)

/** The version and permission payload a real server returns for `read`. */
fun fixtureReadData(): Map<String, Any?> = mapOf(
    "version" to mapOf("version" to "9.1.2", "release" to "9.1"),
    "permissions" to mapOf("/" to mapOf("Sys.Audit" to 1)),
)

/**
 * One configurable transport for every test, so a new endpoint only has to be
 * implemented once and never silently diverges between fakes.
 */
class FakeProxmoxTransport(
    var resourcesPayload: JsonElement = JsonNull,
) : ProxmoxTransport {
    var failEverything: ConnectionFailure? = null
    var failAction: ConnectionFailure? = null
    var failTrack: ConnectionFailure? = null
    var failChange: ConnectionFailure? = null
    var nodeStatusPayload: Any? = null
    var storageContentPayload: Any? = null
    var preflightPayload: Any? = null
    var actionPayload: Any? = null
    var taskStatusPayload: Any? = null
    var taskLogPayload: Any? = null
    var taskLogPages: Map<Int, Any?> = emptyMap()
    var failTaskLog: ConnectionFailure? = null
    var taskLogCalls = 0
    val taskLogStarts = mutableListOf<Int>()
    var guestInterfacesPayload: Any? = null
    var failGuestInterfaces: ConnectionFailure? = null
    var guestInterfacesCalls = 0
    val guestInterfaceTargets = mutableListOf<GuestTarget>()
    var snapshotsPayload: Any? = null
    var configurationPayload: Any? = null
    var configurationPayloadAfterClone: Any? = null
    var configurationPayloadAfterConfigure: Any? = null
    var nodePermissionsPayload: Any? = null
    var nodeJournalPayload: Any? = null
    var failNodePermissions: ConnectionFailure? = null
    var failNodeJournal: ConnectionFailure? = null
    var nodePermissionCalls = 0
    var nodeJournalCalls = 0
    val nodeJournalQueries = mutableListOf<String>()
    val nodeJournalNodes = mutableListOf<String>()
    var nodeDisksPayload: Any? = null
    var diskSmartPayload: Any? = null
    var backupTasksPayload: Any? = null
    var backupTasksCalls = 0
    var guestActivityPayload: Any? = null
    var failGuestActivity: ConnectionFailure? = null
    var guestActivityCalls = 0
    val guestActivityQueries = mutableListOf<Triple<String, Long, Pair<Int, Int>>>()
    var backupJobsPayload: Any? = null
    var backupJobPayload: Any? = null
    var backupMutationPayload: Any? = null
    var backupRunPayload: Any? = null
    var failBackupMutation: ConnectionFailure? = null
    var failBackupRun: ConnectionFailure? = null
    var backupCreateCalls = 0
    var backupUpdateCalls = 0
    var backupDeleteCalls = 0
    var backupRunCalls = 0
    val backupCreateBodies = mutableListOf<Map<String, Any?>>()
    val backupUpdateBodies = mutableListOf<Pair<String, Map<String, Any?>>>()
    val backupDeletedIds = mutableListOf<String>()
    val backupRunBodies = mutableListOf<Pair<String, Map<String, Any?>>>()
    var changePayload: Any? = null
    var clonePayload: Any? = null
    val cloneBodies = mutableListOf<Map<String, Any?>>()
    var createPayload: Any? = null
    var restorePayload: Any? = null
    var failRestore: ConnectionFailure? = null
    var restoreCalls = 0
    val restoreBodies = mutableListOf<Map<String, Any?>>()

    var nextIdPayload: Any? = "150"
    var nextIdCalls = 0
    var resourcesCalls = 0
    var actionCalls = 0
    var trackCalls = 0
    var changeCalls = 0
    var changeTrackCalls = 0
    var cloneCalls = 0
    var configureCloneCalls = 0
    var failConfigureClone: ConnectionFailure? = null
    var configureClonePayload: Any? = null
    val configuredCloneBodies = mutableListOf<Map<String, Any?>>()
    var createCalls = 0
    var snapshotCalls = 0
    val actionBodies = mutableListOf<GuestAction>()
    val changeBodies = mutableListOf<Pair<GuestChangeKind, Map<String, Any?>>>()

    private fun guard() {
        failEverything?.let { throw it }
    }

    val inspectAddresses = mutableListOf<ServerAddress>()
    val inspectFingerprints = mutableListOf<String?>()
    var failInspectAddress: String? = null

    override suspend fun inspect(address: ServerAddress, expectedFingerprint: String?): CertificateDetails {
        inspectAddresses += address
        inspectFingerprints += expectedFingerprint
        if (address.url == failInspectAddress) {
            throw ConnectionFailure(
                ConnectionProblem.unreachable,
                "Synthetic endpoint unreachable.",
            )
        }
        return FAKE_CERT
    }

    override suspend fun login(
        address: ServerAddress,
        credential: PasswordCredential,
        certificate: CertificateDetails,
    ): TicketAuthentication = throw UnsupportedOperationException()

    override suspend fun completeSecondFactor(
        address: ServerAddress,
        challenge: SecondFactorChallenge,
        factor: SecondFactor,
        code: String,
        certificate: CertificateDetails,
    ): TicketAuthentication = throw UnsupportedOperationException()

    override suspend fun renew(
        address: ServerAddress,
        session: TicketAuthentication,
        certificate: CertificateDetails,
    ): TicketAuthentication = throw UnsupportedOperationException()

    /** Overrides the fixed version/permission payload when a test needs a grant. */
    var readPayload: Any? = null

    override suspend fun read(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Map<String, Any?> {
        guard()
        return readPayload as? Map<String, Any?> ?: fixtureReadData()
    }

    override suspend fun nextId(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Any? {
        nextIdCalls++
        guard()
        return nextIdPayload
    }

    override suspend fun resources(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Any? = resourcesJson(address, token, certificate)

    override suspend fun resourcesJson(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): JsonElement {
        resourcesCalls++
        guard()
        return resourcesPayload
    }

    override suspend fun nodeStatus(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
    ): Any? {
        guard()
        return nodeStatusPayload
    }

    override suspend fun nodePermissions(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
    ): Any? {
        nodePermissionCalls++
        failNodePermissions?.let { throw it }
        guard()
        return nodePermissionsPayload
    }

    override suspend fun nodeJournal(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        query: String,
    ): Any? {
        nodeJournalCalls++
        nodeJournalQueries.add(query)
        nodeJournalNodes.add(node)
        failNodeJournal?.let { throw it }
        guard()
        return nodeJournalPayload
    }

    override suspend fun storageContent(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        storage: String,
    ): Any? {
        guard()
        return storageContentPayload
    }

    override suspend fun nodeDisks(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
    ): Any? {
        guard()
        return nodeDisksPayload
    }

    override suspend fun diskSmart(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        device: String,
    ): Any? {
        guard()
        return diskSmartPayload
    }

    override suspend fun backupTasks(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Any? {
        backupTasksCalls++
        guard()
        return backupTasksPayload
    }

    override suspend fun guestActivity(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        guestId: Long,
        start: Int,
        limit: Int,
    ): Any? {
        guestActivityCalls++
        guestActivityQueries.add(Triple(node, guestId, start to limit))
        failGuestActivity?.let { throw it }
        guard()
        return guestActivityPayload
    }

    override suspend fun clusterBackupJobs(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Any? {
        guard()
        return backupJobsPayload
    }

    override suspend fun clusterBackupJob(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        id: String,
    ): Any? {
        guard()
        return backupJobPayload
    }

    override suspend fun createClusterBackupJob(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        body: Map<String, Any?>,
    ): Any? {
        backupCreateCalls++
        backupCreateBodies.add(body)
        failBackupMutation?.let { throw it }
        guard()
        return backupMutationPayload
    }

    override suspend fun updateClusterBackupJob(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        id: String,
        body: Map<String, Any?>,
    ): Any? {
        backupUpdateCalls++
        backupUpdateBodies.add(id to body)
        failBackupMutation?.let { throw it }
        guard()
        return backupMutationPayload
    }

    override suspend fun deleteClusterBackupJob(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        id: String,
    ): Any? {
        backupDeleteCalls++
        backupDeletedIds.add(id)
        failBackupMutation?.let { throw it }
        guard()
        return backupMutationPayload
    }

    override suspend fun runNodeBackup(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        body: Map<String, Any?>,
    ): Any? {
        backupRunCalls++
        backupRunBodies.add(node to body)
        failBackupRun?.let { throw it }
        guard()
        return backupRunPayload
    }

    override suspend fun guestPreflight(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
    ): Any? {
        guard()
        return preflightPayload
    }

    override suspend fun guestAction(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        action: GuestAction,
    ): Any? {
        actionCalls++
        actionBodies.add(action)
        failAction?.let { throw it }
        guard()
        return actionPayload
    }

    override suspend fun taskStatus(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        operation: GuestOperation,
    ): Any? {
        trackCalls++
        failTrack?.let { throw it }
        guard()
        return taskStatusPayload
    }

    override suspend fun guestInterfaces(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
    ): Any? {
        guestInterfacesCalls++
        guestInterfaceTargets += target
        failGuestInterfaces?.let { throw it }
        guard()
        return guestInterfacesPayload
    }

    override suspend fun guestSnapshots(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
    ): Any? {
        snapshotCalls++
        guard()
        return snapshotsPayload
    }

    override suspend fun guestConfiguration(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
    ): Any? {
        guard()
        return when {
            configureCloneCalls > 0 && configurationPayloadAfterConfigure != null ->
                configurationPayloadAfterConfigure
            cloneCalls > 0 && configurationPayloadAfterClone != null ->
                configurationPayloadAfterClone
            else -> configurationPayload
        }
    }

    override suspend fun cloneGuest(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        source: GuestTarget,
        body: Map<String, Any?>,
    ): Any? {
        cloneCalls++
        cloneBodies.add(body)
        guard()
        return clonePayload
    }

    override suspend fun configureClone(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        body: Map<String, Any?>,
    ): Any? {
        configureCloneCalls++
        configuredCloneBodies.add(body)
        failConfigureClone?.let { throw it }
        guard()
        return configureClonePayload
    }

    override suspend fun submitGuestChange(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        kind: GuestChangeKind,
        body: Map<String, Any?>,
    ): Any? {
        changeCalls++
        changeBodies.add(kind to body)
        failChange?.let { throw it }
        guard()
        return changePayload
    }

    var consolePayload: Any? = null
    var consoleCalls = 0
    var consoleModes = mutableListOf<ConsoleMode>()

    override suspend fun consoleTicket(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        mode: ConsoleMode,
    ): Any? {
        consoleCalls++
        consoleModes.add(mode)
        guard()
        return consolePayload
    }

    override suspend fun nodeShellTicket(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
    ): Any? {
        consoleCalls++
        guard()
        return consolePayload
    }

    var deleteSnapshotPayload: Any? = null
    var deleteSnapshotCalls = 0
    val deletedSnapshots = mutableListOf<String>()

    override suspend fun deleteGuestSnapshot(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        name: String,
    ): Any? {
        deleteSnapshotCalls++
        deletedSnapshots.add(name)
        guard()
        return deleteSnapshotPayload
    }

    override suspend fun taskLog(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        taskId: String,
        start: Int,
        limit: Int,
    ): Any? {
        taskLogCalls++
        taskLogStarts.add(start)
        failTaskLog?.let { throw it }
        guard()
        return taskLogPages[start] ?: taskLogPayload
    }

    override suspend fun changeTaskStatus(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        taskId: String,
    ): Any? {
        changeTrackCalls++
        failTrack?.let { throw it }
        guard()
        return taskStatusPayload
    }

    val createdBodies = mutableListOf<Map<String, Any?>>()

    override suspend fun createGuest(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        kind: GuestKind,
        body: Map<String, Any?>,
    ): Any? {
        createCalls++
        createdBodies.add(body)
        guard()
        return createPayload
    }

    override suspend fun restoreGuest(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        kind: com.prady.proxmie.domain.storage.RestoreKind,
        body: Map<String, Any?>,
    ): Any? {
        restoreCalls++
        restoreBodies.add(body)
        failRestore?.let { throw it }
        guard()
        return restorePayload
    }
}

/** A syntactically valid Proxmox task id for the given target and action. */
fun fixtureTaskId(target: GuestTarget, action: GuestAction): String =
    "UPID:${target.node}:0000ABCD:00000001:00000002:${target.taskType(action)}:" +
        "${target.id}:root@pam:"
