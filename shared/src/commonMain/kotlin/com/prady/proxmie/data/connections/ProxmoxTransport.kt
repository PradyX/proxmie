package com.prady.proxmie.data.connections

import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.console.ConsoleMode
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionCredential
import com.prady.proxmie.domain.connections.PasswordCredential
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.connections.SecondFactor
import com.prady.proxmie.domain.connections.SecondFactorChallenge
import com.prady.proxmie.domain.connections.TicketAuthentication

/**
 * 1:1 with Flutter's `ProxmoxTransport` core (auth + reads). Feature
 * endpoints (backups, guests, tasks, consoles, scripts) join per slice.
 * Kotlin coroutine cancellation replaces Dio's `CancelToken`.
 */
interface ProxmoxTransport {
    suspend fun inspect(
        address: ServerAddress,
        expectedFingerprint: String? = null,
    ): CertificateDetails

    suspend fun login(
        address: ServerAddress,
        credential: PasswordCredential,
        certificate: CertificateDetails,
    ): TicketAuthentication

    suspend fun completeSecondFactor(
        address: ServerAddress,
        challenge: SecondFactorChallenge,
        factor: SecondFactor,
        code: String,
        certificate: CertificateDetails,
    ): TicketAuthentication

    suspend fun renew(
        address: ServerAddress,
        session: TicketAuthentication,
        certificate: CertificateDetails,
    ): TicketAuthentication

    suspend fun read(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Map<String, Any?>

    /**
     * `GET /cluster/nextid`, optionally with `vmid` to assert one id is still
     * free. Flutter's clone inspection uses the same assertion.
     */
    suspend fun nextId(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        requestedId: Long? = null,
    ): Any?

    /** Authenticated, read-only inventory. The origin and leaf are already verified. */
    suspend fun resources(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Any?

    /**
     * The same inventory before decoding, so the offline cache can store the
     * server's own payload instead of a lossy model round-trip.
     */
    suspend fun resourcesJson(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): kotlinx.serialization.json.JsonElement

    /** `/nodes/{node}/network` — bridges and vnets for the creation wizard. */
    suspend fun nodeNetworks(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
    ): Any?

    /** `/nodes/{node}/status` — one node's live counters. */
    suspend fun nodeStatus(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
    ): Any?

    /**
     * `GET /nodes/{node}/rrddata` or `/nodes/{node}/{qemu|lxc}/{vmid}/rrddata`
     * with one validated range. The element is returned untouched so the
     * offline cache holds the server's own payload.
     */
    suspend fun rrdData(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        guest: com.prady.proxmie.domain.operations.GuestTarget?,
        timeframe: com.prady.proxmie.domain.monitoring.RrdTimeframe,
    ): kotlinx.serialization.json.JsonElement

    /**
     * `GET /nodes/{node}/{qemu|lxc}/{vmid}/status/current` — one guest's live
     * counters. The detail page polls this; it is intentionally uncached.
     */
    suspend fun guestStatus(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: com.prady.proxmie.domain.operations.GuestTarget,
    ): Any?

    /**
     * `access/permissions?path=/nodes/{node}` — the effective permissions for
     * one node. The journal uses it to distinguish "not monitored" from an
     * empty log, never to infer that zero errors were logged.
     */
    suspend fun nodePermissions(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
    ): Any?

    /**
     * `GET nodes/{node}/journal?…` — one bounded, read-only journal window.
     * The query is already validated and encoded; nothing here mutates.
     */
    suspend fun nodeJournal(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        query: String,
    ): Any?

    /** `/nodes/{node}/storage/{storage}/content` — the volumes in one mount. */
    suspend fun storageContent(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        storage: String,
    ): Any?

    /** `/nodes/{node}/disks/list` — the node's physical disks, read on demand. */
    suspend fun nodeDisks(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
    ): Any?

    /** `/nodes/{node}/disks/smart?disk=…` — one device's SMART report. */
    suspend fun diskSmart(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        device: String,
    ): Any?

    /** `/cluster/tasks` — the server-wide recent task cache, filtered by the parser. */
    suspend fun backupTasks(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Any?

    /**
     * `GET nodes/{node}/tasks?typefilter=vzdump&source=…` — one bounded page
     * of this node's backup task history. Read-only; no task is changed.
     */
    suspend fun nodeBackupTasks(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        source: String,
        start: Int,
        limit: Int,
        since: kotlin.time.Instant,
        until: kotlin.time.Instant,
    ): Any?

    /**
     * `GET nodes/{node}/tasks?vmid=…&start=…&limit=…` — one bounded page of
     * this guest's recent task cache. Read-only; no task is started or changed.
     */
    suspend fun guestActivity(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        guestId: Long,
        start: Int,
        limit: Int,
    ): Any?

    /** `/cluster/backup` — server-owned backup schedules. */
    suspend fun clusterBackupJobs(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Any?

    /** `/cluster/backup/{id}` — one schedule's full configuration. */
    suspend fun clusterBackupJob(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        id: String,
    ): Any?

    /** `POST /cluster/backup` — create one reviewed schedule. */
    suspend fun createClusterBackupJob(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        body: Map<String, Any?>,
    ): Any?

    /** `PUT /cluster/backup/{id}` — one reviewed changed-fields update. */
    suspend fun updateClusterBackupJob(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        id: String,
        body: Map<String, Any?>,
    ): Any?

    /** `DELETE /cluster/backup/{id}` — remove only the schedule. */
    suspend fun deleteClusterBackupJob(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        id: String,
    ): Any?

    /** `POST /nodes/{node}/vzdump` — the Proxmox GUI's Run now. */
    suspend fun runNodeBackup(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        body: Map<String, Any?>,
    ): Any?

    /**
     * Permission and current-state check for a power action. Read before the
     * POST so a refused action never reaches the server.
     */
    suspend fun guestPreflight(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: com.prady.proxmie.domain.operations.GuestTarget,
    ): Any?

    /** One POST to `status/{action}`. Never retried, never redirected. */
    suspend fun guestAction(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: com.prady.proxmie.domain.operations.GuestTarget,
        action: com.prady.proxmie.domain.operations.GuestAction,
    ): Any?

    /** `/nodes/{node}/tasks/{upid}/status` — the receipt for a submitted task. */
    suspend fun taskStatus(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        operation: com.prady.proxmie.domain.operations.GuestOperation,
    ): Any?

    /**
     * `agent/network-get-interfaces` for a VM or `interfaces` for an LXC.
     * Read-only, credential-scoped, and validated against one guest target.
     */
    suspend fun guestInterfaces(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
    ): Any?

    /** Snapshots for one guest, plus whether the server exposes the feature. */
    suspend fun guestSnapshots(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
    ): Any?

    /** Config, pending changes, current status and permissions, read before a change. */
    suspend fun guestConfiguration(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
    ): Any?

    /**
     * Reads every live value Flutter's `CloneInspection.parse` checks: the
     * selected source config, clone feature, free id, nodes, ACLs, storage and
     * sharing. Read-only; one failed read blocks the clone.
     */
    suspend fun inspectClone(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        source: GuestTarget,
        body: Map<String, Any?>,
    ): Any?

    /** Clones [source] with an already validated body. One POST, no retries. */
    suspend fun cloneGuest(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        source: GuestTarget,
        body: Map<String, Any?>,
    ): Any?

    /** One PUT to the created guest's config, after its clone task reports OK. */
    suspend fun configureClone(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        body: Map<String, Any?>,
    ): Any?

    /** Snapshot, rollback, backup, edit or grow. One request, no retries. */
    suspend fun submitGuestChange(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        kind: GuestChangeKind,
        body: Map<String, Any?>,
    ): Any?

    /** Issues a console ticket for one guest: termproxy (LXC/VM terminal) or vncproxy. */
    suspend fun consoleTicket(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        mode: ConsoleMode,
    ): Any?

    /**
     * Asks for one VM's SPICE endpoint (`spiceproxy`), which carries the host,
     * port, host-subject and a per-ticket password. A container has none.
     */
    suspend fun spiceProxy(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        proxyOrigin: String,
    ): Any?

    /** Issues a node shell ticket, which a Community Scripts install runs in. */
    suspend fun nodeShellTicket(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
    ): Any?

    /**
     * Deletes one snapshot by name. One DELETE, no retries — the name is
     * validated before it reaches the path.
     */
    suspend fun deleteGuestSnapshot(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        name: String,
    ): Any?

    /**
     * Reads one page of a node task's log. The response preserves Proxmox's
     * top-level `total` result attribute so the caller can page honestly.
     */
    suspend fun taskLog(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        taskId: String,
        start: Int,
        limit: Int,
    ): Any?

    /** Reads a change task's status by node and task id. */
    suspend fun changeTaskStatus(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        taskId: String,
    ): Any?

    /** Creates a new VM or LXC from an already validated provisioning body. */
    suspend fun createGuest(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        kind: GuestKind,
        body: Map<String, Any?>,
    ): Any?

    /**
     * POSTs one reviewed restore to the create endpoint. A VM uses the qemu
     * create endpoint with `archive`; a container uses lxc with `ostemplate`
     * and `restore=1`. One request, no retries.
     */
    suspend fun restoreGuest(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        kind: com.prady.proxmie.domain.storage.RestoreKind,
        body: Map<String, Any?>,
    ): Any?
}
