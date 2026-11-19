package com.prady.proxmie.data.connections

import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.core.network.classifyEngineError
import com.prady.proxmie.core.network.encodeComponent
import com.prady.proxmie.core.network.endpointOf
import com.prady.proxmie.core.network.fetchLeafCertificate
import com.prady.proxmie.core.network.plainHostOf
import com.prady.proxmie.core.network.proxmoxEngine
import com.prady.proxmie.core.network.TlsCertificateMissing
import com.prady.proxmie.core.network.TlsHandshakeFailure
import com.prady.proxmie.core.network.TlsSecureFailure
import com.prady.proxmie.core.network.TlsUnreachable
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.PasswordCredential
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.connections.SecondFactor
import com.prady.proxmie.domain.connections.SecondFactorChallenge
import com.prady.proxmie.domain.connections.SecondFactorRequired
import com.prady.proxmie.domain.connections.TicketAuthentication
import com.prady.proxmie.domain.operations.GuestAction
import com.prady.proxmie.domain.operations.GuestOperation
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.data.activity.GuestActivityRequests
import com.prady.proxmie.data.journal.NodeJournalRequests
import com.prady.proxmie.data.storage.TaskLogParser
import com.prady.proxmie.domain.storage.BackupActivityRequests
import com.prady.proxmie.domain.storage.BackupJobRequests
import com.prady.proxmie.domain.storage.StorageTarget
import com.prady.proxmie.domain.activity.GuestActivityQuery
import com.prady.proxmie.domain.storage.TaskLogRequests
import com.prady.proxmie.data.changes.ChangeParser
import com.prady.proxmie.data.changes.CloneInspectionParser
import com.prady.proxmie.data.operations.OperationParser
import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.console.ConsoleMode
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.statement.bodyAsText
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.headersOf
import io.ktor.http.Parameters
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlin.time.Instant

private const val PROXMOX_TIMEOUT_MILLIS = 10_000L

/**
 * Ktor implementation of [ProxmoxTransport]. TLS is checked before
 * credentials are sent: every client is pinned to the exact leaf
 * certificate established for its configured origin, and redirects are
 * never followed. Never logs request headers or bodies.
 */
class KtorProxmoxTransport(
    private val json: Json,
    /**
     * Engine seam for the HTTP-path tests. Production always uses the pinned
     * [proxmoxEngine]; a fake engine must never weaken TLS outside tests.
     */
    private val engineFactory: (host: String, port: Int, fingerprint: String) -> HttpClientEngine =
        { host, port, fingerprint -> proxmoxEngine(host, port, fingerprint).create {} },
) : ProxmoxTransport {

    override suspend fun inspect(
        address: ServerAddress,
        expectedFingerprint: String?,
    ): CertificateDetails {
        if (address.scheme != "https") {
            throw ConnectionFailure(
                ConnectionProblem.address,
                "Real connections require HTTPS.",
            )
        }
        currentCoroutineContext().ensureActive()
        val (host, port) = endpointOf(address.url)
        val leaf = try {
            fetchLeafCertificate(host, port, PROXMOX_TIMEOUT_MILLIS, expectedFingerprint)
        } catch (e: CancellationException) {
            throw e
        } catch (e: TlsUnreachable) {
            throw ConnectionFailure(ConnectionProblem.unreachable, e.message ?: "Unreachable.")
        } catch (e: TlsHandshakeFailure) {
            val presented = e.leaf
            if (expectedFingerprint != null && presented != null &&
                presented.fingerprint != expectedFingerprint
            ) {
                throw ConnectionFailure(
                    ConnectionProblem.certificateChanged,
                    "This endpoint uses a different certificate. Review it before sending credentials.",
                    presented.toDetails(),
                )
            }
            throw ConnectionFailure(
                ConnectionProblem.certificate,
                if (presented != null && !presented.isCurrent(nowInstant())) {
                    "The certificate has expired or is not valid yet. Renew it on the server."
                } else {
                    "I couldn't verify this server's certificate. Compare its fingerprint with your server before trusting it."
                },
                presented?.toDetails(),
            )
        } catch (e: TlsCertificateMissing) {
            throw ConnectionFailure(
                ConnectionProblem.certificate,
                "The server did not provide a certificate.",
            )
        } catch (e: TlsSecureFailure) {
            throw ConnectionFailure(
                ConnectionProblem.certificate,
                e.message ?: "I couldn't establish a secure connection to this address.",
            )
        }
        val details = leaf.toDetails()
        val now = nowInstant()
        if (!details.isCurrentAt(now)) {
            throw ConnectionFailure(
                ConnectionProblem.certificate,
                "This certificate has expired or is not valid yet. Renew it on the server.",
                details,
            )
        }
        if (expectedFingerprint != null && leaf.fingerprint != expectedFingerprint) {
            throw ConnectionFailure(
                ConnectionProblem.certificateChanged,
                "The server certificate has changed. Review it before reconnecting; no credentials were sent.",
                details,
            )
        }
        return details
    }

    override suspend fun login(
        address: ServerAddress,
        credential: PasswordCredential,
        certificate: CertificateDetails,
    ): TicketAuthentication {
        val result = request(
            address, null, certificate, listOf("access/ticket"),
            method = "POST",
            body = mapOf("username" to credential.id, "password" to credential.secretForStorage),
        )
        val now = nowInstant()
        val challenge = SecondFactorChallenge.fromLogin(result["access/ticket"], credential.id, now)
        if (challenge != null) throw SecondFactorRequired(challenge)
        return TicketAuthentication.parse(result["access/ticket"], credential.id, now)
    }

    override suspend fun completeSecondFactor(
        address: ServerAddress,
        challenge: SecondFactorChallenge,
        factor: SecondFactor,
        code: String,
        certificate: CertificateDetails,
    ): TicketAuthentication {
        val now = nowInstant()
        val result = request(
            address, null, certificate, listOf("access/ticket"),
            method = "POST",
            body = challenge.responseForm(factor, code, now),
        )
        return TicketAuthentication.parse(result["access/ticket"], challenge.username, nowInstant())
    }

    override suspend fun renew(
        address: ServerAddress,
        session: TicketAuthentication,
        certificate: CertificateDetails,
    ): TicketAuthentication {
        val now = nowInstant()
        val result = request(
            address, null, certificate, listOf("access/ticket"),
            method = "POST",
            body = session.renewalForm(now),
        )
        return TicketAuthentication.parse(result["access/ticket"], session.id, nowInstant())
    }

    override suspend fun read(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Map<String, Any?> {
        val data = request(
            address, token, certificate,
            listOf("access/permissions", "version"),
        )
        if (data["access/permissions"] !is Map<*, *> || data["version"] !is Map<*, *>) {
            throw ConnectionFailure(
                ConnectionProblem.response,
                "The server did not return valid Proxmox VE information.",
            )
        }
        return mapOf(
            "permissions" to data["access/permissions"],
            "version" to data["version"],
        )
    }

    override suspend fun nextId(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        requestedId: Long?,
    ): Any? {
        val path = if (requestedId == null) {
            "cluster/nextid"
        } else {
            "cluster/nextid?vmid=$requestedId"
        }
        return request(address, token, certificate, listOf(path))[path]
    }

    override suspend fun resources(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Any? = request(
        address, token, certificate,
        listOf("cluster/resources"),
    )["cluster/resources"]

    override suspend fun resourcesJson(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): JsonElement = requestElements(
        address, token, certificate,
        listOf("cluster/resources"),
    )["cluster/resources"] ?: JsonNull

    override suspend fun nodeStatus(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
    ): Any? {
        val path = "nodes/${requireNode(node)}/status"
        return request(address, token, certificate, listOf(path))[path]
    }

    override suspend fun rrdData(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        guest: GuestTarget?,
        timeframe: com.prady.proxmie.domain.monitoring.RrdTimeframe,
    ): JsonElement {
        val base = if (guest == null) {
            "nodes/${requireNode(node)}/rrddata"
        } else {
            if (!guest.valid || guest.node != node) {
                throw ConnectionFailure(ConnectionProblem.address, "Select a valid guest for history.")
            }
            "nodes/${requireNode(node)}/${guest.apiKind}/${guest.id}/rrddata"
        }
        // The range is an enum, never caller text, so the query cannot be widened.
        val path = "$base?timeframe=${timeframe.api}&cf=AVERAGE"
        return requestElements(address, token, certificate, listOf(path))[path] ?: JsonNull
    }

    override suspend fun nodeNetworks(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
    ): Any? {
        val path = "nodes/${requireNode(node)}/network"
        return request(address, token, certificate, listOf(path))[path]
    }

    override suspend fun nodePermissions(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
    ): Any? {
        val path = NodeJournalRequests.permissions(node)
        return request(address, token, certificate, listOf(path))[path]
    }

    override suspend fun nodeJournal(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        query: String,
    ): Any? {
        val path = NodeJournalRequests.journal(node, query)
        return request(address, token, certificate, listOf(path))[path]
    }

    override suspend fun storageContent(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        storage: String,
    ): Any? {
        if (!StorageTarget.validSegment(node) || !StorageTarget.validSegment(storage)) {
            throw ConnectionFailure(ConnectionProblem.address, "Select a valid node and storage.")
        }
        val path = "nodes/$node/storage/${encodeComponent(storage)}/content"
        return request(address, token, certificate, listOf(path))[path]
    }

    override suspend fun nodeDisks(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
    ): Any? {
        val path = "nodes/${requireNode(node)}/disks/list"
        return request(address, token, certificate, listOf(path))[path]
    }

    override suspend fun diskSmart(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        device: String,
    ): Any? {
        if (!DEVICE_PATH.matches(device)) {
            throw ConnectionFailure(
                ConnectionProblem.address,
                "Enter a device path such as /dev/sda. Proxmox reads SMART from one device at a time.",
            )
        }
        val path = "nodes/${requireNode(node)}/disks/smart?disk=${encodeComponent(device)}"
        return request(address, token, certificate, listOf(path))[path]
    }

    override suspend fun backupTasks(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Any? {
        val shape = BackupActivityRequests.list()
        return request(
            address, token, certificate, listOf(shape.path), method = shape.method,
        )[shape.path]
    }

    override suspend fun nodeBackupTasks(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        source: String,
        start: Int,
        limit: Int,
        since: Instant,
        until: Instant,
    ): Any? {
        val safe = requireNode(node)
        if (source != "active" && source != "archive" ||
            start !in 0..10_000 ||
            limit !in 1..50 ||
            since > until
        ) {
            throw ConnectionFailure(
                ConnectionProblem.response,
                "Backup task evidence is incomplete. Its outcome and history coverage remain unknown.",
            )
        }
        val path = "nodes/$safe/tasks?typefilter=vzdump&source=$source&start=$start" +
            "&limit=$limit&since=${since.toEpochMilliseconds() / 1000}" +
            "&until=${until.toEpochMilliseconds() / 1000}"
        return request(address, token, certificate, listOf(path))[path]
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
        val path = GuestActivityRequests.list(
            node,
            GuestActivityQuery(guestId = guestId, start = start, limit = limit),
        )
        return request(address, token, certificate, listOf(path))[path]
    }

    override suspend fun clusterBackupJobs(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Any? {
        val path = "cluster/backup"
        return request(address, token, certificate, listOf(path))[path]
    }

    override suspend fun clusterBackupJob(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        id: String,
    ): Any? {
        if (!BACKUP_JOB_ID.matches(id)) {
            throw ConnectionFailure(ConnectionProblem.address, "Select a valid backup job.")
        }
        val path = "cluster/backup/${encodeComponent(id)}"
        return request(address, token, certificate, listOf(path))[path]
    }

    override suspend fun createClusterBackupJob(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        body: Map<String, Any?>,
    ): Any? {
        val shape = try {
            BackupJobRequests.create(body)
        } catch (invalid: IllegalArgumentException) {
            throw ConnectionFailure(ConnectionProblem.address, invalid.message ?: "This backup job is incomplete.")
        }
        return request(
            address, token, certificate, listOf(shape.path),
            method = shape.method, body = shape.body,
        )[shape.path]
    }

    override suspend fun updateClusterBackupJob(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        id: String,
        body: Map<String, Any?>,
    ): Any? {
        val shape = try {
            BackupJobRequests.update(id, body)
        } catch (invalid: IllegalArgumentException) {
            throw ConnectionFailure(ConnectionProblem.address, invalid.message ?: "This backup job is incomplete.")
        }
        return request(
            address, token, certificate, listOf(shape.path),
            method = shape.method, body = shape.body,
        )[shape.path]
    }

    override suspend fun deleteClusterBackupJob(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        id: String,
    ): Any? {
        val shape = try {
            BackupJobRequests.delete(id)
        } catch (invalid: IllegalArgumentException) {
            throw ConnectionFailure(ConnectionProblem.address, invalid.message ?: "Select a valid backup job.")
        }
        return request(
            address, token, certificate, listOf(shape.path), method = shape.method,
        )[shape.path]
    }

    override suspend fun runNodeBackup(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        body: Map<String, Any?>,
    ): Any? {
        val shape = try {
            BackupJobRequests.run(node, body)
        } catch (invalid: IllegalArgumentException) {
            throw ConnectionFailure(ConnectionProblem.address, invalid.message ?: "The backup run is incomplete.")
        }
        return request(
            address, token, certificate, listOf(shape.path),
            method = shape.method, body = shape.body,
        )[shape.path]
    }

    override suspend fun guestPreflight(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
    ): Any? {
        if (!target.valid) {
            throw ConnectionFailure(ConnectionProblem.address, "Select a valid VM or LXC and node.")
        }
        val permissionPath = "access/permissions?path=${encodeComponent("/vms/${target.id}")}"
        val currentPath = "${target.apiPath}/status/current"
        val data = request(address, token, certificate, listOf(permissionPath, currentPath))
        return mapOf(
            "permissions" to data[permissionPath],
            "current" to data[currentPath],
        )
    }

    override suspend fun guestAction(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        action: GuestAction,
    ): Any? {
        if (!target.valid) {
            throw ConnectionFailure(ConnectionProblem.address, "Select a valid VM or LXC and node.")
        }
        val path = "${target.apiPath}/status/${action.name}"
        // One POST, no redirects, no retries, no lock skipping, no route fallback.
        return request(
            address, token, certificate, listOf(path),
            method = "POST",
            body = if (action == GuestAction.shutdown) {
                mapOf("forceStop" to 0, "timeout" to 60)
            } else {
                emptyMap()
            },
        )[path]
    }

    override suspend fun taskStatus(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        operation: GuestOperation,
    ): Any? {
        val task = OperationParser.taskId(operation.taskId, operation.target, operation.action)
        val path = "nodes/${operation.target.node}/tasks/${encodeComponent(task)}/status"
        return request(address, token, certificate, listOf(path))[path]
    }

    override suspend fun guestInterfaces(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
    ): Any? {
        if (!target.valid) {
            throw ConnectionFailure(ConnectionProblem.address, "Select a valid VM or LXC and node.")
        }
        val path = if (target.kind == GuestKind.vm) {
            "${target.apiPath}/agent/network-get-interfaces"
        } else {
            "${target.apiPath}/interfaces"
        }
        return request(address, token, certificate, listOf(path))[path]
    }

    override suspend fun guestStatus(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
    ): Any? {
        if (!target.valid) {
            throw ConnectionFailure(ConnectionProblem.address, "Select a valid guest.")
        }
        val path = "nodes/${requireNode(target.node)}/${target.apiKind}/${target.id}/status/current"
        return request(address, token, certificate, listOf(path))[path]
    }

    override suspend fun guestSnapshots(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
    ): Any? {
        if (!target.valid) {
            throw ConnectionFailure(ConnectionProblem.address, "Select a valid VM or LXC and node.")
        }
        val listPath = "${target.apiPath}/snapshot"
        val featurePath = "${target.apiPath}/feature?feature=snapshot"
        val list = request(address, token, certificate, listOf(listPath))[listPath]
        // A server that does not offer snapshots answers 403/501 here; that is a
        // capability answer, not a failed read, and the list above still stands.
        val feature = try {
            request(address, token, certificate, listOf(featurePath))[featurePath]
        } catch (failure: ConnectionFailure) {
            when (failure.problem) {
                ConnectionProblem.permission, ConnectionProblem.unsupported,
                ConnectionProblem.response,
                -> mapOf("hasFeature" to 0)
                else -> throw failure
            }
        }
        return mapOf("snapshots" to list, "feature" to feature)
    }

    override suspend fun guestConfiguration(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
    ): Any? {
        if (!target.valid) {
            throw ConnectionFailure(ConnectionProblem.address, "Select a valid VM or LXC and node.")
        }
        val configPath = "${target.apiPath}/config"
        val currentConfigPath = "$configPath?current=1"
        val pendingPath = "${target.apiPath}/pending"
        val currentPath = "${target.apiPath}/status/current"
        val permissionPath = "access/permissions?path=${encodeComponent("/vms/${target.id}")}"
        val data = request(
            address, token, certificate,
            listOf(configPath, currentConfigPath, pendingPath, currentPath, permissionPath),
        )
        return mapOf(
            "configuration" to data[configPath],
            "currentConfig" to data[currentConfigPath],
            "pending" to data[pendingPath],
            "current" to data[currentPath],
            "permissions" to data[permissionPath],
        )
    }

    override suspend fun inspectClone(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        source: GuestTarget,
        body: Map<String, Any?>,
    ): Any? {
        val request = ChangeParser.cloneRequest(source, body)
        val configuration = guestConfiguration(
            address, token, certificate, source,
        ) as? Map<*, *> ?: throw CloneInspectionParser.invalid
        val selectedRaw = if (request.snapshot == null) {
            configuration["currentConfig"]
        } else {
            val path = "${source.apiPath}/config?snapshot=${
                encodeComponent(request.snapshot)
            }"
            request(address, token, certificate, listOf(path))[path]
        }
        val selectedMap = selectedRaw as? Map<*, *> ?: throw CloneInspectionParser.invalid
        val selected = selectedMap.entries.associate { (key, value) ->
            (key as? String ?: throw CloneInspectionParser.invalid) to value
        }
        val disks = CloneInspectionParser.volumeDisks(source.kind, selected)
        val storageIds = disks.values.mapTo(linkedSetOf()) { it.substringBefore(':') }
        val permissionPaths = linkedSetOf("/vms/${request.newId}")
        selected.forEach { (key, value) ->
            if (value is String && VM_DEVICE.matches(key)) {
                val volume = value.substringBefore(',')
                if (volume.contains(':') && volume != "none" && volume != "cdrom") {
                    storageIds.add(volume.substringBefore(':'))
                }
            }
            if (NET.matches(key)) {
                val bridge = BRIDGE.find(value.toString())?.groupValues?.get(1)
                if (bridge != null && StorageTarget.validSegment(bridge)) {
                    permissionPaths.add("/sdn/zones/localnetwork/$bridge")
                }
            }
        }
        request.storage?.let(storageIds::add)
        if (storageIds.size > 16 || permissionPaths.size > 16) {
            throw CloneInspectionParser.invalid
        }

        val featurePath = "${source.apiPath}/feature?feature=${
            if (request.full) "copy" else "clone"
        }${
            if (request.snapshot == null) "" else "&snapname=${
                encodeComponent(request.snapshot)
            }"
        }"
        val freeIdPath = "cluster/nextid?vmid=${request.newId}"
        val data = request(
            address, token, certificate,
            listOf(featurePath, freeIdPath, "nodes"),
        )
        val permissions = linkedMapOf<String, Any?>()
        val stores = linkedMapOf<String, Any?>()
        for (storage in storageIds) {
            if (!StorageTarget.validSegment(storage)) throw CloneInspectionParser.invalid
            permissionPaths.add("/storage/$storage")
            val sourceStatusPath = "nodes/${source.node}/storage/$storage/status"
            val targetStatusPath = "nodes/${request.node}/storage/$storage/status"
            val configPath = "storage/$storage"
            val reads = mutableListOf(configPath, sourceStatusPath)
            if (targetStatusPath != sourceStatusPath) reads += targetStatusPath
            val rows = request(address, token, certificate, reads)
            stores[storage] = mapOf(
                "config" to rows[configPath],
                "sourceStatus" to rows[sourceStatusPath],
                "targetStatus" to rows[targetStatusPath],
            )
        }
        for (path in permissionPaths) {
            val query = "access/permissions?path=${encodeComponent(path)}"
            val row = request(address, token, certificate, listOf(query))[query]
                as? Map<*, *> ?: throw CloneInspectionParser.invalid
            row.forEach { (key, value) ->
                permissions[key as? String ?: throw CloneInspectionParser.invalid] = value
            }
        }
        return mapOf(
            "configuration" to configuration,
            "selected" to selectedRaw,
            "feature" to data[featurePath],
            "freeId" to data[freeIdPath],
            "nodes" to data["nodes"],
            "permissions" to permissions,
            "stores" to stores,
        )
    }

    override suspend fun cloneGuest(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        source: GuestTarget,
        body: Map<String, Any?>,
    ): Any? {
        ChangeParser.validateClone(source, body)
        val path = "${source.apiPath}/clone"
        return request(address, token, certificate, listOf(path), method = "POST", body = body)[path]
    }

    override suspend fun configureClone(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        body: Map<String, Any?>,
    ): Any? {
        ChangeParser.validateCloneConfiguration(target, body)
        val path = "${target.apiPath}/config"
        return request(address, token, certificate, listOf(path), method = "PUT", body = body)[path]
    }

    override suspend fun submitGuestChange(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        kind: GuestChangeKind,
        body: Map<String, Any?>,
    ): Any? {
        ChangeParser.validateBody(target, kind, body)
        val snapshotName = body["snapname"] as? String
        val path = when (kind) {
            GuestChangeKind.backup -> "nodes/${target.node}/vzdump"
            GuestChangeKind.edit -> "${target.apiPath}/config"
            GuestChangeKind.grow -> "${target.apiPath}/resize"
            GuestChangeKind.snapshot -> "${target.apiPath}/snapshot"
            GuestChangeKind.rollback ->
                "${target.apiPath}/snapshot/${encodeComponent(snapshotName.orEmpty())}/rollback"
        }
        // The digest only gates the write; Proxmox does not accept it on the
        // snapshot, rollback or backup endpoints, and the snapshot name travels
        // in the path for a rollback.
        val payload = LinkedHashMap<String, Any?>(body)
        if (kind != GuestChangeKind.edit && kind != GuestChangeKind.grow) payload.remove("digest")
        if (kind == GuestChangeKind.rollback) payload.remove("snapname")
        val method = if (kind == GuestChangeKind.edit || kind == GuestChangeKind.grow) "PUT" else "POST"
        return request(address, token, certificate, listOf(path), method = method, body = payload)[path]
    }

    override suspend fun consoleTicket(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        mode: ConsoleMode,
    ): Any? {
        if (!target.valid) {
            throw ConnectionFailure(ConnectionProblem.address, "Select a valid VM or LXC and node.")
        }
        if (mode == ConsoleMode.terminal && target.kind == com.prady.proxmie.domain.companion.GuestKind.container) {
            // LXC has no VNC; its terminal is the only console.
        }
        val path = "${target.apiPath}/${if (mode == ConsoleMode.terminal) "termproxy" else "vncproxy"}"
        return request(address, token, certificate, listOf(path), method = "POST", body = emptyMap())[path]
    }

    override suspend fun spiceProxy(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        proxyOrigin: String,
    ): Any? {
        // SPICE is a VM display; asking for a container would only be refused.
        if (!target.valid || target.kind != com.prady.proxmie.domain.companion.GuestKind.vm) {
            throw ConnectionFailure(
                ConnectionProblem.unsupported,
                "SPICE is a VM's own display; an LXC container has a terminal console instead.",
            )
        }
        val path = "${target.apiPath}/spiceproxy"
        // `proxy` is a bare host name, not a URL: the GUI sends the page's own
        // hostname, and Proxmox rejects a scheme or port with HTTP 400.
        val proxy = plainHostOf(proxyOrigin)
        return request(
            address,
            token,
            certificate,
            listOf(path),
            method = "POST",
            body = proxy?.let { mapOf("proxy" to it) } ?: emptyMap(),
        )[path]
    }

    override suspend fun nodeShellTicket(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
    ): Any? {
        val path = "nodes/${requireNode(node)}/termproxy"
        return request(address, token, certificate, listOf(path), method = "POST", body = emptyMap())[path]
    }

    override suspend fun deleteGuestSnapshot(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        name: String,
    ): Any? {
        // `current` is the live state, not a snapshot, and a malformed name
        // must never reach the path.
        if (!target.valid || !com.prady.proxmie.domain.changes.validSnapshotName(name)) {
            throw ConnectionFailure(
                ConnectionProblem.response,
                "This snapshot cannot be deleted: review the list and pick it again.",
            )
        }
        val path = "${target.apiPath}/snapshot/${encodeComponent(name)}"
        return request(address, token, certificate, listOf(path), method = "DELETE")[path]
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
        TaskLogParser.taskId(node, taskId)
        TaskLogParser.pageParameters(start, limit)
        val request = TaskLogRequests.page(node, taskId, start, limit)
        val envelope = requestEnvelopes(
            address,
            token,
            certificate,
            listOf(request.path),
        )[request.path] ?: throw TaskLogParser.invalid
        return mapOf(
            "lines" to envelope.data.toPlain(),
            "total" to envelope.total,
        )
    }

    override suspend fun changeTaskStatus(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        taskId: String,
    ): Any? {
        val path = "nodes/${requireNode(node)}/tasks/${encodeComponent(taskId)}/status"
        return request(address, token, certificate, listOf(path))[path]
    }

    override suspend fun createGuest(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        kind: GuestKind,
        body: Map<String, Any?>,
    ): Any? {
        ChangeParser.validateProvision(requireNode(node), kind, body)
        val path = "nodes/$node/${if (kind == GuestKind.vm) "qemu" else "lxc"}"
        return request(address, token, certificate, listOf(path), method = "POST", body = body)[path]
    }

    override suspend fun restoreGuest(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        kind: com.prady.proxmie.domain.storage.RestoreKind,
        body: Map<String, Any?>,
    ): Any? {
        com.prady.proxmie.domain.storage.RestoreRules.validateBody(node, kind, body)
        val safeNode = requireNode(node)
        val path = "nodes/$safeNode/${if (kind == com.prady.proxmie.domain.storage.RestoreKind.vm) "qemu" else "lxc"}"
        return request(address, token, certificate, listOf(path), method = "POST", body = body)[path]
    }

    /** Node names are interpolated into paths, so validate before building one. */
    private fun requireNode(node: String): String {
        if (!NODE_SEGMENT.matches(node)) {
            throw ConnectionFailure(ConnectionProblem.address, "Select a valid node.")
        }
        return node
    }

    private suspend fun request(
        address: ServerAddress,
        token: RequestAuthentication?,
        certificate: CertificateDetails,
        paths: List<String>,
        method: String = "GET",
        body: Map<String, Any?>? = null,
    ): Map<String, Any?> = requestElements(address, token, certificate, paths, method, body)
        .mapValues { (_, value) -> value.toPlain() }

    private data class ApiEnvelope(val data: JsonElement, val total: Long?)

    private suspend fun requestElements(
        address: ServerAddress,
        token: RequestAuthentication?,
        certificate: CertificateDetails,
        paths: List<String>,
        method: String = "GET",
        body: Map<String, Any?>? = null,
    ): Map<String, JsonElement> = requestEnvelopes(
        address,
        token,
        certificate,
        paths,
        method,
        body,
    ).mapValues { (_, envelope) -> envelope.data }

    private suspend fun requestEnvelopes(
        address: ServerAddress,
        token: RequestAuthentication?,
        certificate: CertificateDetails,
        paths: List<String>,
        method: String = "GET",
        body: Map<String, Any?>? = null,
    ): Map<String, ApiEnvelope> {
        if (address.scheme != "https") {
            throw ConnectionFailure(
                ConnectionProblem.address,
                "Real connections require HTTPS.",
            )
        }
        if (token != null && !token.usableAt(nowInstant())) {
            throw ConnectionFailure(
                ConnectionProblem.authentication,
                "Your sign-in session expired. Reconnect before continuing.",
            )
        }
        val (host, port) = endpointOf(address.url)
        val extraHeaders = token?.headersFor(method).orEmpty()
        val allHeaders = headersOf(
            HttpHeaders.Accept to listOf(ContentType.Application.Json.toString()),
            *extraHeaders.map { (name, value) -> name to listOf(value) }.toTypedArray(),
        )
        val client = HttpClient(engineFactory(host, port, certificate.fingerprint)) {
            install(ContentNegotiation) { json(json) }
            install(HttpTimeout) {
                requestTimeoutMillis = PROXMOX_TIMEOUT_MILLIS
                connectTimeoutMillis = PROXMOX_TIMEOUT_MILLIS
                socketTimeoutMillis = PROXMOX_TIMEOUT_MILLIS
            }
            defaultRequest {
                url(address.url)
                headers.appendAll(allHeaders)
            }
        }
        suspend fun get(path: String): ApiEnvelope {
            val response: HttpResponse = client.request("/api2/json/$path") {
                this.method = HttpMethod.parse(method)
                if (body != null) {
                    contentType(ContentType.Application.FormUrlEncoded)
                    setBody(FormDataContent(Parameters.build {
                        body.forEach { (name, value) -> append(name, value.toString()) }
                    }))
                }
            }
            return readEnvelope(response)
        }
        try {
            val result = LinkedHashMap<String, ApiEnvelope>()
            for (path in paths) result[path] = get(path)
            return result
        } catch (e: CancellationException) {
            throw e
        } catch (e: ConnectionFailure) {
            throw e
        } catch (e: HttpRequestTimeoutException) {
            throw ConnectionFailure(
                ConnectionProblem.unreachable,
                "The connection was interrupted. Check your network and retry.",
            )
        } catch (e: Exception) {
            throw classifyEngineError(e)
        } finally {
            client.close()
        }
    }

    private suspend fun readEnvelope(response: HttpResponse): ApiEnvelope {
        val status = response.status.value
        if (status == 401) {
            throw ConnectionFailure(
                ConnectionProblem.authentication,
                "Sign-in was rejected or expired. Check your credentials, realm and enabled user status.",
                httpStatus = status,
            )
        }
        if (status == 403) {
            throw ConnectionFailure(
                ConnectionProblem.permission,
                "The server denied this request. Review the permissions assigned to this sign-in.",
                httpStatus = status,
            )
        }
        if (status in 300..399) {
            throw ConnectionFailure(
                ConnectionProblem.address,
                "This address redirects elsewhere. Enter the final HTTPS address; credentials will not follow redirects.",
                httpStatus = status,
            )
        }
        if (status != 200) {
            throw ConnectionFailure(
                ConnectionProblem.response,
                "The server did not return a valid Proxmox VE response. Check the address and reverse proxy.",
                httpStatus = status,
            )
        }
        val element = try {
            Json.parseToJsonElement(response.bodyAsText())
        } catch (_: Exception) {
            throw ConnectionFailure(
                ConnectionProblem.response,
                "The server did not return a valid Proxmox VE response. Check the address and reverse proxy.",
            )
        }
        val body = element as? JsonObject
            ?: throw ConnectionFailure(
                ConnectionProblem.response,
                "The server did not return a valid Proxmox VE response. Check the address and reverse proxy.",
            )
        val data = body["data"]
            ?: throw ConnectionFailure(
                ConnectionProblem.response,
                "The server did not return a valid Proxmox VE response. Check the address and reverse proxy.",
            )
        val total = (body["total"] as? JsonPrimitive)?.longOrNull
        return ApiEnvelope(data, total)
    }

    private fun com.prady.proxmie.core.network.TlsLeaf.toDetails(): CertificateDetails =
        CertificateDetails(
            fingerprint = fingerprint,
            subject = subject,
            issuer = issuer,
            validFrom = Instant.fromEpochMilliseconds(validFromMillis),
            validUntil = Instant.fromEpochMilliseconds(validUntilMillis),
        )

    private fun com.prady.proxmie.core.network.TlsLeaf.isCurrent(now: Instant): Boolean =
        now.toEpochMilliseconds() in validFromMillis until validUntilMillis

    private companion object {
        private val NODE_SEGMENT = Regex("""^[A-Za-z0-9][A-Za-z0-9-]{0,63}$""")
        private val VM_DEVICE = Regex("""^(scsi|ide|sata|virtio)\d+$""")
        private val NET = Regex("""^net\d+$""")
        private val BRIDGE = Regex("""(?:^|,)bridge=([^,]+)""")
        private val DEVICE_PATH = Regex("""^/dev/[A-Za-z0-9][A-Za-z0-9._/-]{0,119}$""")
        private val BACKUP_JOB_ID = Regex("""^[A-Za-z0-9][A-Za-z0-9_.-]{0,127}$""")
    }
}
