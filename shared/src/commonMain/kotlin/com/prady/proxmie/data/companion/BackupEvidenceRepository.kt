package com.prady.proxmie.data.companion

import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.data.connections.toPlain
import com.prady.proxmie.data.storage.BackupActivityParser
import com.prady.proxmie.domain.companion.BackupEvidence
import com.prady.proxmie.domain.companion.toBackupEvidence
import kotlinx.serialization.json.JsonElement

/** Seam for the Home brief so its evidence flow can be tested without a server. */
interface BackupEvidenceSource {
    /** Null means this connection is no longer the live one. */
    suspend fun read(connectionId: String): BackupEvidence?
}

/**
 * Reads the cluster's recent task cache for the brief. This is the existing
 * `/cluster/tasks` read the Backups screen uses, not a second server path:
 * only the selected connection's live session can answer, and the report is
 * reduced to backup tasks and its own partial-coverage flag.
 */
class BackupEvidenceRepository(
    private val live: LiveConnectionController,
    private val transport: ProxmoxTransport,
    private val parser: BackupActivityParser,
) : BackupEvidenceSource {
    override suspend fun read(connectionId: String): BackupEvidence? {
        val saved = live.state.value.saved
        val token = live.activeSession
        val certificate = live.activeCertificate
        if (saved == null || saved.id != connectionId || token == null || certificate == null) {
            return null
        }
        val raw = transport.backupTasks(saved.primary, token, certificate)
        val plain = if (raw is JsonElement) raw.toPlain() else raw
        return parser.parse(plain).toBackupEvidence(connectionId, nowInstant())
    }
}
