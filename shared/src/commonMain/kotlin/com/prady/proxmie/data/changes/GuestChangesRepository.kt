package com.prady.proxmie.data.changes

import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.domain.changes.CloudInitPreset
import com.prady.proxmie.domain.changes.GuestChange
import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.changes.GuestConfiguration
import com.prady.proxmie.domain.changes.GuestSnapshots
import com.prady.proxmie.domain.changes.MediaVolume
import com.prady.proxmie.domain.changes.NextIdSuggestion
import com.prady.proxmie.domain.changes.NodeDiscovery
import com.prady.proxmie.domain.changes.NodeDiscoveryResult
import com.prady.proxmie.domain.changes.PreparedClone
import com.prady.proxmie.domain.changes.PreparedGuestChange
import com.prady.proxmie.domain.changes.taskType
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.storage.StorageStatus
import kotlin.random.Random
import kotlin.time.Instant

/**
 * Guest lifecycle changes: snapshots, rollback, backups, configuration edits,
 * disk growth, clone and provisioning.
 *
 * Every write follows the same three steps as a power action: read the live
 * guest and its permissions, submit exactly one request, then follow the task
 * receipt. A request that may have reached the server after the connection was
 * lost is reported as [OperationPhase.uncertain] and is never retried here.
 */
class GuestChangesRepository(
    private val transport: ProxmoxTransport,
    private val now: () -> Instant = ::nowInstant,
) {
    private val unsupportedPreset = CloneInspectionParser.unsupportedPreset

    /** The server's suggested free guest id, validated before the form uses it. */
    suspend fun suggestCloneId(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Long = ChangeParser.nextGuestId(transport.nextId(address, token, certificate))

    /**
     * Reads everything the create wizard may offer for one node: the
     * cluster's suggested id, its active bridges/vnets, and the template/ISO
     * volumes actually visible on its available mounts. Media reads are capped
     * and a permission refusal on one mount is counted instead of hiding the
     * rest of the node.
     */
    suspend fun discoverNode(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        mounts: List<StorageMount>,
        checkedAt: Instant = now(),
    ): NodeDiscoveryResult {
        val suggestion = NextIdSuggestion(
            suggested = ProvisionDiscoveryParser.nextId(
                transport.nextId(address, token, certificate),
            ),
            confirmedFree = false,
            sourceUrl = address.url,
            checkedAt = checkedAt,
        )
        val links = ProvisionDiscoveryParser.networks(
            transport.nodeNetworks(address, token, certificate, node),
            node,
        )
        val templates = mutableListOf<MediaVolume>()
        val isos = mutableListOf<MediaVolume>()
        var reads = 0
        var failed = 0
        val selected = mounts.filter {
            it.target.node == node && it.status == StorageStatus.available
        }
        for (mount in selected) {
            for (content in MEDIA_CONTENT) {
                if (reads >= MAX_MEDIA_READS) break
                if (content !in mount.content) continue
                reads++
                try {
                    val volumes = ProvisionDiscoveryParser.media(
                        transport.storageContent(
                            address, token, certificate,
                            node = node,
                            storage = mount.target.storage,
                        ),
                        node = node,
                        storage = mount.target.storage,
                        content = content,
                    )
                    if (content == "vztmpl") templates += volumes else isos += volumes
                } catch (failure: ConnectionFailure) {
                    if (failure.problem == ConnectionProblem.permission) {
                        failed++
                        continue
                    }
                    throw failure
                }
            }
        }
        return NodeDiscoveryResult(
            discovery = NodeDiscovery(
                node = node,
                templates = templates.toList(),
                isos = isos.toList(),
                links = links,
                checkedAt = checkedAt,
                failedReads = failed,
            ),
            nextId = suggestion,
        )
    }

    /** The snapshot list and whether this guest can take new ones. */
    suspend fun snapshots(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
    ): GuestSnapshots = GuestSnapshots.parse(
        transport.guestSnapshots(address, token, certificate, target),
    )

    /** Reads the guest configuration for an editor without preparing a write. */
    suspend fun configuration(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
    ): GuestConfiguration = GuestConfiguration.parse(
        target,
        transport.guestConfiguration(address, token, certificate, target),
    )

    /** Reads the guest and pins the digest the change will be written against. */
    suspend fun prepare(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        verification: ConnectionVerification,
        target: GuestTarget,
        guestName: String,
        serverName: String,
        kind: GuestChangeKind,
        body: Map<String, Any?>,
    ): PreparedGuestChange {
        val data = transport.guestConfiguration(address, token, certificate, target)
        val configuration = GuestConfiguration.parse(target, data)
        val digest = ChangeParser.preflight(data, target, guestName, kind)
        // The submitted digest and the reviewed digest must be the same read,
        // otherwise the write would land on a configuration nobody reviewed.
        // A body without a digest pins the read just taken; a body that pins
        // a different digest is refused, so a stale screen cannot overwrite
        // a configuration it never saw.
        val claimed = body["digest"]
        if (claimed != null && claimed != digest) throw ChangeParser.invalid
        val pinned = if (claimed == null) body + ("digest" to digest) else body
        ChangeParser.validateBody(target, kind, pinned)
        if (kind == GuestChangeKind.edit || kind == GuestChangeKind.grow) {
            configuration.authorize(kind, pinned)
        }
        if (kind == GuestChangeKind.grow) {
            val disk = pinned["disk"] as? String ?: throw ChangeParser.invalid
            val size = pinned["size"] as? String ?: throw ChangeParser.invalid
            configuration.requireGrowth(disk, size)
        }
        return PreparedGuestChange(
            target = target,
            guestName = guestName,
            serverName = serverName,
            kind = kind,
            body = pinned.toMap(),
            digest = digest,
            verification = verification,
            createdAt = now(),
        )
    }

    /** Sends the prepared change once and returns the receipt to follow. */
    suspend fun submit(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        prepared: PreparedGuestChange,
    ): GuestChange {
        val base = GuestChange(
            id = newId(),
            target = prepared.target,
            guestName = prepared.guestName,
            serverName = prepared.serverName,
            kind = prepared.kind,
            phase = OperationPhase.submitting,
            submittedAt = now(),
            fingerprint = prepared.verification.certificate.fingerprint,
            routes = listOf(prepared.verification.activeUrl),
            expected = prepared.body.filterKeys { it != "digest" },
        )
        val raw = try {
            transport.submitGuestChange(
                address, token, certificate, prepared.target, prepared.kind, prepared.body,
            )
        } catch (failure: ConnectionFailure) {
            throw SubmissionFailure(
                change = base.copy(
                    phase = if (failure.mayHaveLanded) {
                        OperationPhase.uncertain
                    } else {
                        OperationPhase.rejected
                    },
                    message = failure.message,
                ),
                failure = failure,
            )
        }
        // A synchronous configuration write returns no task receipt. It is
        // complete when the server accepts the PUT; every other change must
        // return a matching UPID before it can be tracked.
        val taskId = if (prepared.kind == GuestChangeKind.edit && raw == null) {
            null
        } else {
            ChangeParser.taskId(raw, prepared.target, prepared.kind)
        }
        return base.copy(
            phase = if (taskId == null) OperationPhase.succeeded else OperationPhase.accepted,
            taskId = taskId,
            message = if (taskId == null) "The server accepted the configuration change." else null,
        )
    }

    /** Reads a create/clone task's receipt with the same strict status rules. */
    suspend fun trackTask(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        taskId: String,
        taskType: String,
        guestId: Long,
    ): com.prady.proxmie.domain.changes.TrackedTaskState {
        val data = transport.changeTaskStatus(address, token, certificate, node, taskId)
        return TaskFollowParser.status(data, taskId, node, taskType, guestId)
    }

    /** Reads the receipt of a submitted change. */
    suspend fun track(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        change: GuestChange,
    ): OperationPhase {
        val taskId = change.taskId ?: throw ChangeParser.invalid
        val data = transport.changeTaskStatus(address, token, certificate, change.target.node, taskId)
        return ChangeParser.taskStatus(data, change.target, change.kind, taskId)
    }

    /**
     * Deletes one snapshot by name and returns the task id to follow. The name
     * is validated twice — once before the DELETE reaches the path, once
     * against the returned receipt — so a mismatched task is never tracked.
     */
    suspend fun deleteSnapshot(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        name: String,
    ): String {
        if (!com.prady.proxmie.domain.changes.validSnapshotName(name)) throw ChangeParser.invalid
        val raw = transport.deleteGuestSnapshot(address, token, certificate, target, name)
        return ChangeParser.snapshotDeleteTaskId(raw, target)
    }

    /** Reads the receipt of a submitted snapshot deletion. */
    suspend fun trackDeletion(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        taskId: String,
    ): OperationPhase {
        val data = transport.changeTaskStatus(address, token, certificate, target.node, taskId)
        return ChangeParser.snapshotDeleteStatus(data, target, taskId)
    }

    /** Validates a clone against its source and the current server state. */
    suspend fun prepareClone(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        verification: ConnectionVerification,
        source: GuestTarget,
        serverName: String,
        body: Map<String, Any?>,
        preset: CloudInitPreset? = null,
    ): PreparedClone {
        val request = ChangeParser.cloneRequest(source, body)
        val cloudInit = preset?.let { selected ->
            if (selected.connectionId != source.connectionId) throw CloudInitPreset.invalid
            selected.configuration
        } ?: emptyMap()
        val inspection = CloneInspectionParser.parse(
            request,
            transport.inspectClone(address, token, certificate, source, body),
            cloudInit = preset != null,
        )
        return PreparedClone(
            source = source,
            serverName = serverName,
            description = body["description"] as? String ?: "",
            body = body.toMap(),
            verification = verification,
            createdAt = now(),
            cloudInit = cloudInit,
            presetName = preset?.name,
            request = request,
            inspection = inspection,
        )
    }

    /** Whether the source can receive a preset, read without changing anything. */
    suspend fun cloneCloudInitSupported(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        source: GuestTarget,
    ): Boolean = GuestConfiguration.parse(
        source,
        transport.guestConfiguration(address, token, certificate, source),
    ).supportsCloudInit()

    /** Clones once, keeping the task receipt for the caller to follow. */
    suspend fun clone(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        prepared: PreparedClone,
    ): String {
        val request = prepared.request ?: throw ChangeParser.cloneInvalid
        val previous = prepared.inspection ?: throw ChangeParser.cloneInvalid
        val fresh = CloneInspectionParser.parse(
            request,
            transport.inspectClone(
                address, token, certificate, prepared.source, prepared.body,
            ),
            cloudInit = prepared.cloudInit.isNotEmpty(),
        )
        if (!CloneInspectionParser.unchanged(previous, fresh)) {
            throw ChangeParser.cloneInvalid
        }
        val raw = transport.cloneGuest(address, token, certificate, prepared.source, prepared.body)
        if (raw !is String || raw.isEmpty()) throw ChangeParser.invalid
        return raw
    }

    /**
     * Applies a preset once, after the clone task reports OK, then reads the
     * destination back. The caller marks an exception or a false result as
     * uncertain and must not call this again; verification-only reads are safe
     * to retry.
     */
    suspend fun applyCloneConfiguration(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        prepared: PreparedClone,
    ): Boolean {
        val target = prepared.destination ?: throw ChangeParser.invalid
        val before = readCloneDestination(address, token, certificate, target)
        requireCloneDestination(before, prepared)
        val body = ChangeParser.cloneConfigurationBody(before, prepared.cloudInit)
        val raw = transport.configureClone(address, token, certificate, target, body)
        if (raw != null) throw ChangeParser.invalid
        val after = readCloneDestination(address, token, certificate, target)
        return ChangeParser.cloneConfigurationMatches(after, prepared.cloudInit)
    }

    /** Re-reads a clone without writing, for a safe status check. */
    suspend fun verifyCloneConfiguration(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        prepared: PreparedClone,
    ): Boolean {
        val target = prepared.destination ?: throw ChangeParser.invalid
        val configuration = readCloneDestination(address, token, certificate, target)
        return ChangeParser.cloneConfigurationMatches(configuration, prepared.cloudInit)
    }

    private suspend fun readCloneDestination(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
    ): GuestConfiguration = GuestConfiguration.parse(
        target,
        transport.guestConfiguration(address, token, certificate, target),
    )

    private fun requireCloneDestination(
        configuration: GuestConfiguration,
        prepared: PreparedClone,
    ) {
        if (configuration.template || configuration.locked ||
            configuration.current["status"] != "stopped"
        ) {
            throw ChangeParser.invalid
        }
        val expectedName = prepared.destinationName
        if (expectedName != null && configuration.name != expectedName) {
            throw ChangeParser.invalid
        }
        if (prepared.description.isNotBlank() &&
            configuration.config["description"]?.toString()?.trim() != prepared.description
        ) {
            throw ChangeParser.invalid
        }
        if ("VM.Config.Options" !in configuration.permissions) {
            throw ConnectionFailure(
                ConnectionProblem.permission,
                "The clone's configuration needs VM.Config.Options permission.",
            )
        }
        if (prepared.cloudInit.isNotEmpty()) {
            if ("VM.Config.Cloudinit" !in configuration.permissions) {
                throw ConnectionFailure(
                    ConnectionProblem.permission,
                    "The clone's cloud-init settings need VM.Config.Cloudinit permission.",
                )
            }
            if (!configuration.supportsCloudInit(templateRequired = true)) {
                throw unsupportedPreset
            }
        }
    }

    /**
     * Creates a VM or LXC with a cloud-init preset merged in. The preset must
     * belong to [connectionId]; anything else is refused before any request.
     */
    suspend fun createWithPreset(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        kind: GuestKind,
        body: Map<String, Any?>,
        preset: CloudInitPreset,
        connectionId: String,
    ): String = create(
        address, token, certificate, node, kind,
        ChangeParser.applyPreset(body, preset, connectionId),
    )

    /** Creates a VM or LXC from a validated body, after reading the node. */
    suspend fun create(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        kind: GuestKind,
        body: Map<String, Any?>,
    ): String {
        ChangeParser.validateProvision(node, kind, body)
        val raw = transport.createGuest(address, token, certificate, node, kind, body)
        if (raw !is String || raw.isEmpty()) throw ChangeParser.invalid
        return raw
    }

    private companion object {
        val MEDIA_CONTENT = listOf("vztmpl", "iso")
        const val MAX_MEDIA_READS = 8
    }

    private fun newId(): String = buildString {
        repeat(4) { append(Random.nextInt().toUInt().toString(16).padStart(8, '0')) }
    }

    /** Carries the receipt so the UI can keep it instead of guessing. */
    class SubmissionFailure(
        val change: GuestChange,
        val failure: ConnectionFailure,
    ) : Exception(failure.message)
}

/**
 * Failures where the request certainly never reached Proxmox, so the change is
 * rejected rather than uncertain.
 */
private val ConnectionFailure.mayHaveLanded: Boolean
    get() = problem == ConnectionProblem.unreachable || problem == ConnectionProblem.response
