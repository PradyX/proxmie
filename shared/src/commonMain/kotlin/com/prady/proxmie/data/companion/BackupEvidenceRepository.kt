package com.prady.proxmie.data.companion

import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.data.connections.toPlain
import com.prady.proxmie.data.storage.BackupActivityParser
import com.prady.proxmie.domain.companion.BackupEvidence
import com.prady.proxmie.domain.companion.toBackupEvidence
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.storage.BackupActivity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement

/** Seam for the Home brief so its evidence flow can be tested without a server. */
interface BackupEvidenceSource {
    /** Null means this connection is no longer the live one. */
    suspend fun read(connectionId: String): BackupEvidence?
}

/**
 * Reads the cluster task cache and audits per-node backup coverage for the
 * brief. Only the selected connection's live session can answer. The audit's
 * paging cursor is shared, so concurrent Home and monitor reads are serialized
 * instead of advancing the same window twice.
 */
class BackupEvidenceRepository(
    private val live: LiveConnectionController,
    private val transport: ProxmoxTransport,
    private val parser: BackupActivityParser,
    /** The coordinator's latest inventory, used only to scope node coverage. */
    private val currentInventory: () -> LiveInventory? = { null },
) : BackupEvidenceSource {
    private val coverageAuditor = BackupCoverageAuditor(transport, parser)
    private val readGate = Mutex()

    override suspend fun read(connectionId: String): BackupEvidence? = readGate.withLock {
        val saved = live.state.value.saved
        val token = live.activeSession
        val certificate = live.activeCertificate
        if (saved == null || saved.id != connectionId || token == null || certificate == null) {
            return@withLock null
        }
        val raw = transport.backupTasks(saved.primary, token, certificate)
        val plain = if (raw is JsonElement) raw.toPlain() else raw
        val checkedAt = nowInstant()
        val report = parser.parse(plain)
        val inventory = currentInventory()?.takeIf { it.connectionId == connectionId }
        val audit = coverageAuditor.audit(
            connectionId = connectionId,
            address = saved.primary,
            token = token,
            certificate = certificate,
            inventory = inventory,
            checkedAt = checkedAt,
        )
        // Flutter's observer keeps tasks discovered while paging each node.
        // Merge those with the cluster cache before reducing to brief evidence.
        val tasksById = linkedMapOf<String, BackupActivity>()
        report.activities.forEach { tasksById[it.taskId] = it }
        audit.tasks.forEach { tasksById[it.taskId] = it }
        report.copy(
            activities = tasksById.values
                .sortedWith(
                    compareByDescending<BackupActivity> {
                        it.startedAt?.toEpochMilliseconds() ?: -1L
                    }.thenBy { it.taskId },
                )
                .take(128),
        ).toBackupEvidence(connectionId, checkedAt).copy(coverage = audit.coverage)
    }
}
