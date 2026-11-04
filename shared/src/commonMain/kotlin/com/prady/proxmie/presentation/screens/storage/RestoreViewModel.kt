package com.prady.proxmie.presentation.screens.storage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.data.connections.toPlain
import com.prady.proxmie.data.monitoring.NodeStatusParser
import com.prady.proxmie.data.storage.RestoreJournal
import com.prady.proxmie.data.storage.RestoreParser
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.monitoring.StorageVolume
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.storage.PreparedRestore
import com.prady.proxmie.domain.storage.RestoreKind
import com.prady.proxmie.domain.storage.RestoreRecord
import com.prady.proxmie.domain.storage.RestoreRules
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.storage.archiveStorage
import com.prady.proxmie.domain.storage.restoreKindFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

data class RestoreUiState(
    val records: List<RestoreRecord> = emptyList(),
    val ready: Boolean = false,
    val busy: Boolean = false,
    val failure: String? = null,
    val refreshRevision: Int = 0,
) {
    fun forArchive(connectionId: String, node: String, volume: String): List<RestoreRecord> =
        records.filter {
            it.connectionId == connectionId && it.node == node && it.volume == volume
        }

    fun active(connectionId: String, node: String, volume: String): RestoreRecord? =
        forArchive(connectionId, node, volume).firstOrNull()

    fun blocking(connectionId: String): RestoreRecord? =
        records.firstOrNull { it.connectionId == connectionId && it.blocks }
}

/**
 * One guarded restore at a time for the signed-in connection. A durable
 * reservation is written before the single POST, so a lost response can be
 * reconciled on the server but is never replayed from this app.
 */
class RestoreViewModel(
    private val live: LiveConnectionController,
    private val transport: ProxmoxTransport,
    private val journal: RestoreJournal,
    private val parser: NodeStatusParser,
) : ViewModel() {

    private val _state = MutableStateFlow(RestoreUiState())
    val state: StateFlow<RestoreUiState> = _state.asStateFlow()

    private val journalLock = Mutex()
    private var checking = false
    private var visible = false
    private var trackingJob: Job? = null

    init {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        try {
            val records = journalLock.withLock { journal.load() }
            _state.update {
                it.copy(records = records, ready = true, failure = null)
            }
        } catch (failure: ConnectionFailure) {
            _state.update {
                it.copy(
                    ready = false,
                    failure = failure.message ?: JOURNAL_FAILURE,
                )
            }
        }
    }

    /** Only the visible storage screen polls; leaving it leaves the task alone. */
    fun setVisible(value: Boolean) {
        visible = value
        trackingJob?.cancel()
        trackingJob = null
        if (!value) return
        trackingJob = viewModelScope.launch {
            while (visible) {
                delay(TrackInterval)
                if (!visible) break
                val pending = _state.value.records.firstOrNull { it.tracking && canCheck(it) }
                if (pending != null) check(pending.id)
            }
        }
    }

    /**
     * Reviews one archive against the current inventory. Nothing is sent.
     */
    suspend fun prepare(
        archive: StorageVolume,
        vmid: Long,
        storage: String,
        overwrite: Boolean,
        start: Boolean,
        inventory: LiveInventory?,
        fresh: Boolean,
    ): PreparedRestore {
        val state = _state.value
        if (!state.ready) throw ConnectionFailure(ConnectionProblem.storage, state.failure ?: JOURNAL_FAILURE)
        if (state.busy) throw ConnectionFailure(ConnectionProblem.response, "Another restore is being submitted.")
        val saved = live.state.value.saved
        val verification = verification()
        if (saved == null || saved.id.isEmpty()) {
            throw ConnectionFailure(ConnectionProblem.cancelled, "Reconnect this server before restoring.")
        }
        if (!RestoreRules.isBackupArchive(archive)) {
            throw ConnectionFailure(ConnectionProblem.response, "This row is not a backup archive.")
        }
        val kind = restoreKindFor(archive)
            ?: throw ConnectionFailure(
                ConnectionProblem.unsupported,
                "Proxmie cannot tell from this archive’s format whether it holds a VM or a container, so it will not guess.",
            )
        if (vmid < 100 || vmid > 999_999_999L) {
            throw ConnectionFailure(ConnectionProblem.response, "Enter a VM/LXC ID from 100 to 999999999.")
        }
        if (!RestoreRules.validVolume(archive.volumeId)) {
            throw ConnectionFailure(ConnectionProblem.response, "This archive’s volume ID is not usable.")
        }
        val sourceStorage = archiveStorage(archive.volumeId)
        if (sourceStorage.isEmpty()) {
            throw ConnectionFailure(ConnectionProblem.response, "This archive’s volume ID names no storage.")
        }
        eligible(
            connectionId = saved.id,
            node = archive.node,
            vmid = vmid,
            kind = kind,
            storage = storage,
            overwrite = overwrite,
            inventory = inventory,
            fresh = fresh,
            verification = verification,
            ignoredRecord = null,
        )
        val target = inventory?.storages?.firstOrNull {
            it.target.node == archive.node && it.target.storage == storage
        }
        if (target == null || !target.content.contains(kind.requiredContent)) {
            throw ConnectionFailure(
                ConnectionProblem.response,
                "Storage $storage is not visible on ${archive.node} with the content type this restore needs.",
            )
        }
        return PreparedRestore(
            connectionId = saved.id,
            serverName = saved.name,
            node = archive.node,
            kind = kind,
            volume = archive.volumeId,
            archiveName = archive.displayName,
            vmid = vmid,
            storage = storage,
            overwrite = overwrite,
            start = start,
            archiveGuestId = archive.guestId,
            review = RestoreRules.review(
                archive = archive,
                kind = kind,
                vmid = vmid,
                overwrite = overwrite,
                start = start,
                targetStorage = storage,
                sourceStorage = sourceStorage,
                node = archive.node,
            ),
            verification = verification,
            createdAt = nowInstant(),
        )
    }

    /**
     * The single POST for one reviewed restore, after a durable reservation.
     * A failure after the POST is recorded as uncertain and is never retried.
     */
    suspend fun submit(
        ticket: PreparedRestore,
        inventory: LiveInventory?,
        fresh: Boolean,
    ): RestoreRecord {
        val state = _state.value
        if (!state.ready) throw ConnectionFailure(ConnectionProblem.storage, state.failure ?: JOURNAL_FAILURE)
        if (state.busy) throw ConnectionFailure(ConnectionProblem.response, "Another restore is being submitted.")
        if (nowInstant() - ticket.createdAt > ConfirmFor) {
            throw ConnectionFailure(
                ConnectionProblem.cancelled,
                "This confirmation expired. Review the restore again.",
            )
        }
        val saved = live.state.value.saved
        if (saved == null || saved.id != ticket.connectionId) {
            throw ConnectionFailure(ConnectionProblem.cancelled, "The connection changed. Review this restore again.")
        }
        val verification = verificationFor(ticket)
        eligible(
            connectionId = ticket.connectionId,
            node = ticket.node,
            vmid = ticket.vmid,
            kind = ticket.kind,
            storage = ticket.storage,
            overwrite = ticket.overwrite,
            inventory = inventory,
            fresh = fresh,
            verification = verification,
            ignoredRecord = null,
        )

        val now = nowInstant()
        var record = RestoreRecord(
            id = "restore-${hex(16)}",
            connectionId = ticket.connectionId,
            serverName = ticket.serverName,
            node = ticket.node,
            kind = ticket.kind,
            volume = ticket.volume,
            vmid = ticket.vmid,
            storage = ticket.storage,
            overwrite = ticket.overwrite,
            phase = OperationPhase.submitting,
            submittedAt = now,
            fingerprint = verification.certificate.fingerprint,
            routes = buildList {
                add(verification.activeUrl)
                if (saved.backupVerified) saved.localBackup?.url?.let(::add)
            },
        )
        val existing = _state.value.records
        if (existing.size >= MaxRecords && existing.none { !it.blocks }) {
            throw ConnectionFailure(
                ConnectionProblem.response,
                "Resolve the existing restore records before adding another.",
            )
        }
        val retained = if (existing.size >= MaxRecords) {
            existing.toMutableList().apply {
                removeAt(indexOfLast { !it.blocks })
            }
        } else {
            existing
        }
        _state.update {
            it.copy(records = listOf(record) + retained, busy = true, failure = null)
        }
        if (!persist(reservation = true)) {
            _state.update {
                it.copy(
                    records = it.records.filterNot { row -> row.id == record.id },
                    busy = false,
                    ready = false,
                    failure = JOURNAL_FAILURE,
                )
            }
            throw ConnectionFailure(ConnectionProblem.storage, JOURNAL_FAILURE)
        }

        var posted = false
        try {
            revalidate(ticket)
            eligible(
                connectionId = ticket.connectionId,
                node = ticket.node,
                vmid = ticket.vmid,
                kind = ticket.kind,
                storage = ticket.storage,
                overwrite = ticket.overwrite,
                inventory = inventory,
                fresh = fresh,
                verification = verificationFor(ticket),
                ignoredRecord = record.id,
            )
            val token = live.activeSession
            val certificate = live.activeCertificate
            if (token == null || certificate == null) {
                throw ConnectionFailure(ConnectionProblem.cancelled, "The connection changed before submission.")
            }
            posted = true
            val raw = transport.restoreGuest(
                address = saved.primary,
                token = token,
                certificate = certificate,
                node = ticket.node,
                kind = ticket.kind,
                body = ticket.body,
            )
            val task = RestoreParser.taskId(raw, ticket.node, ticket.kind, ticket.vmid)
            record = record.copyWith(
                phase = OperationPhase.accepted,
                taskId = task,
                message = "The server accepted the restore. The guest is not verified until its task reports stopped/OK.",
            )
            replace(record)
            persist()
        } catch (failure: ConnectionFailure) {
            val denied = failure.problem == ConnectionProblem.permission ||
                failure.problem == ConnectionProblem.authentication
            val phase = if (!posted || denied) OperationPhase.rejected else OperationPhase.uncertain
            val message = when {
                !posted -> "The restore was not submitted. Review the connection and try again."
                denied -> "The server rejected this restore. Review the sign-in’s permissions; Proxmie never changes ACLs."
                else -> "The request may have reached the server. Proxmie will not resend it. Check the node’s tasks in Proxmox before trying again."
            }
            record = record.copyWith(phase = phase, message = message)
            replace(record)
            persist()
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                record = record.copyWith(
                    phase = if (posted) OperationPhase.uncertain else OperationPhase.rejected,
                    message = if (posted) {
                        "The request may have reached the server. Proxmie will not resend it. Check the node’s tasks in Proxmox before trying again."
                    } else {
                        "The restore was not submitted. Review the connection and try again."
                    },
                )
                replace(record)
                persist()
            }
            throw cancelled
        } catch (_: Exception) {
            record = record.copyWith(
                phase = if (posted) OperationPhase.uncertain else OperationPhase.rejected,
                message = if (posted) {
                    "The request may have reached the server. Proxmie will not resend it. Check the node’s tasks in Proxmox before trying again."
                } else {
                    "The restore was not submitted. Review the connection and try again."
                },
            )
            replace(record)
            persist()
        } finally {
            _state.update { it.copy(busy = false) }
        }
        return record
    }

    fun check(id: String) {
        val matches = _state.value.records.filter { it.id == id }
        if (checking || matches.size != 1) return
        val record = matches.single()
        if (!record.blocks || !canCheck(record)) return
        checking = true
        viewModelScope.launch {
            val verification = runCatching { verification() }.getOrNull()
            try {
                if (verification == null) return@launch
                val token = live.activeSession
                val certificate = live.activeCertificate
                if (token == null || certificate == null) return@launch
                val raw = transport.changeTaskStatus(
                    address = savedAddress(),
                    token = token,
                    certificate = certificate,
                    node = record.node,
                    taskId = record.taskId ?: return@launch,
                )
                val plain = if (raw is JsonElement) raw.toPlain() else raw
                val phase = RestoreParser.taskStatus(plain, record)
                val now = nowInstant()
                val expired = phase == OperationPhase.running && now - record.submittedAt > TrackFor
                val next = if (expired) OperationPhase.uncertain else phase
                val message = when {
                    expired -> "This restore task is taking longer than expected. Check its status in Proxmox; Proxmie will not resend it."
                    phase == OperationPhase.failed -> "The server task reported an error. Check the node’s task log in Proxmox: a partial ${record.kind.label} may exist."
                    phase == OperationPhase.succeeded -> "The server task completed. Confirm the ${record.kind.label} reads back before relying on it."
                    else -> null
                }
                replace(
                    record.copyWith(
                        phase = next,
                        checkedAt = now,
                        message = message,
                        clearMessage = message == null,
                    ),
                )
                persist()
                if (next == OperationPhase.succeeded || next == OperationPhase.failed) {
                    _state.update { it.copy(refreshRevision = it.refreshRevision + 1) }
                }
            } catch (failure: ConnectionFailure) {
                replace(
                    record.copyWith(
                        phase = OperationPhase.uncertain,
                        message = "The task status could not be confirmed. The server may still be restoring. Reconnect and check; the request is never resent.",
                    ),
                )
                persist()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                replace(
                    record.copyWith(
                        phase = OperationPhase.uncertain,
                        message = "The task status could not be confirmed. The server may still be restoring. Reconnect and check; the request is never resent.",
                    ),
                )
                persist()
            } finally {
                checking = false
            }
        }
    }

    fun resolve(id: String) {
        viewModelScope.launch {
            if (!_state.value.ready || _state.value.busy || checking) return@launch
            val record = _state.value.records.singleOrNull { it.id == id } ?: return@launch
            if (record.phase != OperationPhase.uncertain) return@launch
            replace(
                record.copyWith(
                    phase = OperationPhase.resolved,
                    message = "You marked this restore reviewed in Proxmox. Proxmie did not verify the guest.",
                ),
            )
            persist()
        }
    }

    private suspend fun revalidate(ticket: PreparedRestore) {
        val saved = live.state.value.saved ?: throw ConnectionFailure(
            ConnectionProblem.cancelled,
            "The connection changed. Review this restore again.",
        )
        val token = live.activeSession ?: throw ConnectionFailure(
            ConnectionProblem.cancelled,
            "The connection changed. Review this restore again.",
        )
        val certificate = live.activeCertificate ?: throw ConnectionFailure(
            ConnectionProblem.cancelled,
            "The connection changed. Review this restore again.",
        )
        val sourceStorage = archiveStorage(ticket.volume)
        if (sourceStorage.isEmpty()) throw RestoreParser.invalid
        val raw = transport.storageContent(
            address = saved.primary,
            token = token,
            certificate = certificate,
            node = ticket.node,
            storage = sourceStorage,
        )
        val plain = if (raw is JsonElement) raw.toPlain() else raw
        val content = parser.storageContent(plain, ticket.node, sourceStorage)
        if (content.volumes.none { it.volumeId == ticket.volume }) {
            throw ConnectionFailure(
                ConnectionProblem.response,
                "This archive is no longer visible on its storage. Refresh the list before restoring it.",
            )
        }
        val listed = content.volumes.first { it.volumeId == ticket.volume }
        if (!RestoreRules.isBackupArchive(listed) || restoreKindFor(listed) != ticket.kind) {
            throw ConnectionFailure(
                ConnectionProblem.response,
                "This archive’s format changed or could not be confirmed. Refresh the list before restoring it.",
            )
        }
    }

    private fun eligible(
        connectionId: String,
        node: String,
        vmid: Long,
        kind: RestoreKind,
        storage: String,
        overwrite: Boolean,
        inventory: LiveInventory?,
        fresh: Boolean,
        verification: ConnectionVerification,
        ignoredRecord: String?,
    ) {
        val state = _state.value
        if (!state.ready) throw ConnectionFailure(ConnectionProblem.storage, state.failure ?: JOURNAL_FAILURE)
        val conflict = state.records.any {
            it.id != ignoredRecord &&
                it.connectionId == connectionId &&
                (it.tracking || it.phase == OperationPhase.submitting ||
                    (it.vmid == vmid && it.node == node && it.blocks))
        }
        if (conflict) {
            throw ConnectionFailure(
                ConnectionProblem.response,
                "Finish or resolve the restore already in progress before another one.",
            )
        }
        if (!fresh || inventory == null ||
            inventory.connectionId != connectionId ||
            inventory.sourceUrl != verification.activeUrl ||
            nowInstant() - inventory.checkedAt > FreshFor
        ) {
            throw ConnectionFailure(
                ConnectionProblem.response,
                "Refresh the storage inventory before restoring a backup.",
            )
        }
        if (!inventory.nodes.any { it.name == node && it.status == NodeStatus.online }) {
            throw ConnectionFailure(
                ConnectionProblem.response,
                "This node is not confirmed online. Refresh the inventory.",
            )
        }
        if (!RestoreRules.targetStillUsable(inventory, connectionId, node, kind, storage)) {
            throw ConnectionFailure(
                ConnectionProblem.response,
                "Storage $storage is not visible on $node. Choose another target storage.",
            )
        }
        if (!overwrite && RestoreRules.conflict(inventory, vmid) != null) {
            throw ConnectionFailure(
                ConnectionProblem.response,
                "ID $vmid is already used in this cluster. Choose another ID, or confirm that the existing ${kind.label} is replaced.",
            )
        }
    }

    private fun verification(): ConnectionVerification {
        val connection = live.state.value
        if (!connection.connected || connection.saved == null) {
            throw ConnectionFailure(
                ConnectionProblem.cancelled,
                "Select and reconnect this server before restoring a backup.",
            )
        }
        return connection.verification ?: throw ConnectionFailure(
            ConnectionProblem.cancelled,
            "Select and reconnect this server before restoring a backup.",
        )
    }

    private fun verificationFor(ticket: PreparedRestore): ConnectionVerification {
        val verification = verification()
        val saved = live.state.value.saved
        if (saved?.id != ticket.connectionId ||
            verification !== ticket.verification ||
            verification.certificate.fingerprint != ticket.verification.certificate.fingerprint ||
            !ticket.routes().contains(verification.activeUrl)
        ) {
            throw ConnectionFailure(
                ConnectionProblem.cancelled,
                "The connection changed. Review this restore again.",
            )
        }
        return verification
    }

    /** The reviewed ticket keeps its routes in the same verification object. */
    private fun PreparedRestore.routes(): List<String> = buildList {
        add(verification.activeUrl)
        live.state.value.saved?.takeIf { it.backupVerified }?.localBackup?.url?.let(::add)
    }

    private fun canCheck(record: RestoreRecord): Boolean {
        if (!_state.value.ready || record.taskId == null) return false
        val saved = live.state.value.saved ?: return false
        val verification = live.state.value.verification ?: return false
        return saved.id == record.connectionId &&
            verification.certificate.fingerprint == record.fingerprint &&
            record.routes.contains(verification.activeUrl)
    }

    private fun savedAddress() = live.state.value.saved?.primary
        ?: throw ConnectionFailure(ConnectionProblem.cancelled, "Reconnect this server to check the restore.")

    private fun replace(record: RestoreRecord) {
        _state.update { state ->
            state.copy(records = state.records.map { if (it.id == record.id) record else it })
        }
    }

    private suspend fun persist(reservation: Boolean = false): Boolean {
        val rows = _state.value.records.map {
            if (reservation && it.phase == OperationPhase.submitting) {
                it.copyWith(phase = OperationPhase.uncertain)
            } else {
                it
            }
        }
        return try {
            journalLock.withLock { journal.save(rows) }
            true
        } catch (_: Exception) {
            _state.update { it.copy(ready = false, failure = JOURNAL_FAILURE) }
            false
        }
    }

    private fun hex(bytes: Int): String {
        val data = ByteArray(bytes)
        Random.nextBytes(data)
        return data.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    private companion object {
        val ConfirmFor: Duration = 60.seconds
        val TrackInterval: Duration = 5.seconds
        val TrackFor: Duration = 60.minutes
        val FreshFor: Duration = 3.minutes
        const val MaxRecords = 50
        const val JOURNAL_FAILURE =
            "The restore journal could not be verified. Existing records were preserved. Restores are disabled until it can be read and saved."
    }
}
