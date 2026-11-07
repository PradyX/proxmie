package com.prady.proxmie.presentation.screens.operations

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.data.connections.toPlain
import com.prady.proxmie.data.monitoring.NodeStatusParser
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.monitoring.StorageVolume
import com.prady.proxmie.domain.storage.StorageStatus
import com.prady.proxmie.domain.storage.backupVolumes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlin.time.Instant

/**
 * Archives can outlive a VMID, so the read identity is the connection plus the
 * guest and its node, never just a number.
 */
data class GuestBackupQuery(
    val connectionId: String,
    val node: String,
    val kind: GuestKind,
    val id: Long,
)

data class GuestBackupsUiState(
    val query: GuestBackupQuery? = null,
    val files: List<StorageVolume> = emptyList(),
    /** The mounts that were actually read, and the ones that could not be. */
    val checked: List<String> = emptyList(),
    val skipped: List<String> = emptyList(),
    val loading: Boolean = false,
    val checkedAt: Instant? = null,
    val failure: String? = null,
    val blockedReason: String? = null,
) {
    val canRead: Boolean get() = blockedReason == null
}

/**
 * Port of Flutter's `GuestBackupsController`: at most four available,
 * backup-capable mounts on this guest's node are read one after another; only
 * this guest's archives are kept; a failed mount is labelled while the others
 * still report. Nothing is summed across shared storage and no extra
 * permission is requested to fill an empty list.
 */
class GuestBackupsViewModel(
    private val live: LiveConnectionController,
    private val transport: ProxmoxTransport,
    private val parser: NodeStatusParser,
) : ViewModel() {
    private val _state = MutableStateFlow(GuestBackupsUiState())
    val state: StateFlow<GuestBackupsUiState> = _state.asStateFlow()

    private var guest: LiveGuest? = null
    private var snapshot: LiveInventory? = null
    private var generation = 0
    private var lastVerification: ConnectionVerification? = null

    /**
     * Rebinds to the guest on screen. [force] clears a previous answer for the
     * same guest, matching the reference's auto-disposed panel opening afresh.
     */
    fun bind(guest: LiveGuest, snapshot: LiveInventory?, fresh: Boolean, force: Boolean = false) {
        val query = GuestBackupQuery(guest.connectionId, guest.node, guest.kind, guest.id)
        val saved = live.state.value.saved
        val verification = live.state.value.verification
        val reason = when {
            saved == null || saved.id != guest.connectionId ->
                "Select the server that owns this VM or LXC."
            !live.state.value.connected || verification == null ->
                "Reconnect this server to read its backup archives."
            !fresh || snapshot?.connectionId != guest.connectionId ->
                "Refresh the inventory to read this VM or LXC’s backups."
            snapshot.storages.none { it.target.node == guest.node && it.supportsBackups } ->
                "No backup-capable storage is visible on this node. " +
                    "An empty list never proves there are no backups."
            else -> null
        }
        this.guest = guest
        this.snapshot = snapshot
        val unchanged = query == _state.value.query &&
            reason == _state.value.blockedReason &&
            verification === lastVerification
        if (unchanged && !force) return
        lastVerification = verification
        generation++
        val keep = query == _state.value.query && !force
        _state.value = GuestBackupsUiState(
            query = query,
            files = if (keep) _state.value.files else emptyList(),
            checked = if (keep) _state.value.checked else emptyList(),
            skipped = if (keep) _state.value.skipped else emptyList(),
            checkedAt = if (keep) _state.value.checkedAt else null,
            blockedReason = reason,
        )
        if (reason == null) refresh()
    }

    fun refresh() {
        if (_state.value.loading || !_state.value.canRead) return
        val guest = guest ?: return
        val snapshot = snapshot ?: return
        val saved = live.state.value.saved ?: return
        val token = live.activeSession ?: return
        val certificate = live.activeCertificate ?: return
        val mounts = snapshot.storages
            .filter {
                it.target.node == guest.node &&
                    it.status == StorageStatus.available &&
                    it.supportsBackups
            }
            .take(MaxMounts)
        val current = ++generation
        _state.update { it.copy(loading = true, failure = null) }
        viewModelScope.launch {
            val files = mutableListOf<StorageVolume>()
            val checked = mutableListOf<String>()
            val skipped = mutableListOf<String>()
            var firstFailure: ConnectionFailure? = null
            try {
                for (mount in mounts) {
                    if (current != generation) return@launch
                    try {
                        val raw = transport.storageContent(
                            address = saved.primary,
                            token = token,
                            certificate = certificate,
                            node = mount.target.node,
                            storage = mount.target.storage,
                        )
                        val plain = if (raw is JsonElement) raw.toPlain() else raw
                        val content = parser.storageContent(
                            plain,
                            mount.target.node,
                            mount.target.storage,
                        )
                        // Only this guest's own archives. A VMID can be reused
                        // after a deletion, so each row keeps its storage/date.
                        files += content.backupVolumes().filter { it.guestId == guest.id }
                        checked += mount.target.storage
                    } catch (failure: ConnectionFailure) {
                        if (failure.problem == ConnectionProblem.cancelled) return@launch
                        if (firstFailure == null) firstFailure = failure
                        skipped += mount.target.storage
                    }
                }
                if (current != generation) return@launch
                val message = if (checked.isEmpty()) firstFailure?.message else null
                _state.update {
                    it.copy(
                        files = files,
                        checked = checked,
                        skipped = skipped,
                        checkedAt = nowInstant(),
                        loading = false,
                        failure = message,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ConnectionFailure) {
                if (current != generation) return@launch
                _state.update { it.copy(loading = false, failure = failure.message) }
            } catch (_: Exception) {
                if (current != generation) return@launch
                _state.update {
                    it.copy(
                        loading = false,
                        failure = "I couldn’t read this VM or LXC’s backups. Refresh to try again.",
                    )
                }
            }
        }
    }

    companion object {
        const val MaxMounts = 4
    }
}
