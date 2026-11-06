package com.prady.proxmie.data.changes

import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.domain.changes.CloudInitPreset
import com.prady.proxmie.domain.changes.GuestChange
import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.changes.GuestConfiguration
import com.prady.proxmie.domain.changes.GuestSnapshots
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
    private val unsupportedPreset = ConnectionFailure(
        ConnectionProblem.unsupported,
        "This guest cannot take a cloud-init preset. Choose a Linux VM template with one " +
            "network device and one cloud-init drive.",
    )

    /** The server's suggested free guest id, validated before the form uses it. */
    suspend fun suggestCloneId(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Long = ChangeParser.nextGuestId(transport.nextId(address, token, certificate))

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
        val digest = ChangeParser.preflight(data, target, guestName)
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
        ChangeParser.validateClone(source, body)
        val sourceConfiguration = GuestConfiguration.parse(
            source,
            transport.guestConfiguration(address, token, certificate, source),
        )
        val full = when (val value = body["full"] ?: 1) {
            is Boolean -> value
            1, "1" -> true
            0, "0" -> false
            else -> throw ChangeParser.invalid
        }
        val snapshot = body["snapname"]
        if (sourceConfiguration.locked ||
            (!full && !sourceConfiguration.template) ||
            (source.kind == GuestKind.container &&
                sourceConfiguration.current["status"] == "running" &&
                snapshot == null)
        ) {
            throw ConnectionFailure(
                ConnectionProblem.unsupported,
                "This guest cannot be cloned with these options. A linked clone needs a " +
                    "template source, a running container needs a snapshot, and a locked " +
                    "guest cannot be cloned.",
            )
        }
        val cloudInit = preset?.let { selected ->
            if (selected.connectionId != source.connectionId) throw CloudInitPreset.invalid
            val values = selected.configuration
            if (!sourceConfiguration.supportsCloudInit()) throw unsupportedPreset
            values
        } ?: emptyMap()
        return PreparedClone(
            source = source,
            serverName = serverName,
            description = body["description"] as? String ?: "",
            body = body.toMap(),
            verification = verification,
            createdAt = now(),
            cloudInit = cloudInit,
            presetName = preset?.name,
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
