package com.prady.proxmie.domain.storage

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.monitoring.StorageVolume
import com.prady.proxmie.domain.operations.OperationPhase
import kotlin.time.Instant

/**
 * A Proxmox restore rebuilds one guest from one archive. The archive's own
 * format decides the endpoint: `vma*` is a VM, `tar*`/`tgz` is a container.
 * Anything else is not offered, never guessed at.
 */
enum class RestoreKind(
    val guestKind: GuestKind,
    val label: String,
    val taskType: String,
    val requiredContent: String,
    val what: String,
) {
    vm(
        guestKind = GuestKind.vm,
        label = "VM",
        taskType = "qmrestore",
        requiredContent = "images",
        what = "This archive holds a virtual machine, so the server creates a VM.",
    ),
    container(
        guestKind = GuestKind.container,
        label = "LXC",
        taskType = "vzrestore",
        requiredContent = "rootdir",
        what = "This archive holds a container, so the server creates an LXC.",
    ),
}

/** `local:backup/x.vma.zst` lives on `local`; an unusable ID answers empty. */
fun archiveStorage(volume: String): String {
    val separator = volume.indexOf(':')
    if (separator <= 0) return ""
    val storage = volume.substring(0, separator)
    return if (StorageTarget.validSegment(storage)) storage else ""
}

/** The format names the guest kind, or names nothing this app can restore. */
fun restoreKindFor(volume: StorageVolume): RestoreKind? {
    val format = volume.format?.lowercase()?.trim().orEmpty()
    if (format.isEmpty()) return null
    if (format.startsWith("vma")) return RestoreKind.vm
    if (format.startsWith("tar") || format == "tgz") return RestoreKind.container
    return null
}

/**
 * Every check shared by the review and the single POST. The transport calls
 * [validateBody] too, so a different caller cannot skip the body contract.
 */
object RestoreRules {
    val invalid = ConnectionFailure(
        ConnectionProblem.response,
        "This restore request is incomplete. Refresh the archive and review it again.",
    )

    private val CONTROL = Regex("""[\x00-\x20\x7f]""")
    private val PATH_PARTS = Regex("""^[^/]+(?:/[^/]+)*$""")

    fun validVolume(value: String): Boolean {
        if (value.isEmpty() || value.length > 512 || CONTROL.containsMatchIn(value)) return false
        val separator = value.indexOf(':')
        if (separator <= 0 || separator == value.lastIndex) return false
        val storage = value.substring(0, separator)
        val path = value.substring(separator + 1)
        return StorageTarget.validSegment(storage) &&
            path.length <= 480 &&
            PATH_PARTS.matches(path) &&
            path.split('/').none { it == "." || it == ".." }
    }

    fun targets(kind: RestoreKind, node: String, storages: List<StorageMount>): List<StorageMount> =
        storages.filter {
            it.target.node == node &&
                it.status == StorageStatus.available &&
                it.content.contains(kind.requiredContent)
        }

    fun conflict(inventory: LiveInventory?, vmid: Long): LiveGuest? =
        inventory?.guests?.firstOrNull { it.id == vmid }

    /** The row must still be a backup archive, not just a volume with a format. */
    fun isBackupArchive(volume: StorageVolume): Boolean =
        volume.content == "backup" ||
            (volume.content == null && volume.displayName.startsWith("backup/"))

    /** A target mount still exists, is available and accepts this guest kind. */
    fun targetStillUsable(
        inventory: LiveInventory,
        connectionId: String,
        node: String,
        kind: RestoreKind,
        storage: String,
    ): Boolean {
        if (inventory.connectionId != connectionId) return false
        return inventory.storages.any {
            it.target.node == node &&
                it.target.storage == storage &&
                it.status == StorageStatus.available &&
                it.content.contains(kind.requiredContent)
        }
    }

    fun review(
        archive: StorageVolume,
        kind: RestoreKind,
        vmid: Long,
        overwrite: Boolean,
        start: Boolean,
        targetStorage: String,
        sourceStorage: String,
        node: String,
    ): List<String> = listOf(
        "${archive.displayName} from $sourceStorage",
        kind.what,
        "The restored ${kind.label} is created as ID $vmid on $node.",
        if (overwrite) {
            "An existing ${kind.label} with ID $vmid is replaced (force)."
        } else {
            "No existing ID $vmid is replaced; the server refuses if it is taken."
        },
        "Its disks are placed on $targetStorage.",
        if (start) {
            "The server starts it after the restore finishes."
        } else {
            "It is left stopped after the restore."
        },
    )

    /**
     * The documented create endpoint body. A VM passes `archive`; a container
     * passes the same volume as `ostemplate` with `restore=1`.
     */
    fun body(
        kind: RestoreKind,
        vmid: Long,
        volume: String,
        storage: String,
        overwrite: Boolean,
        start: Boolean,
    ): Map<String, Any?> = buildMap {
        put("vmid", vmid)
        if (kind == RestoreKind.vm) {
            put("archive", volume)
        } else {
            put("ostemplate", volume)
            put("restore", 1)
        }
        put("storage", storage)
        if (overwrite) put("force", 1)
        if (start) put("start", 1)
    }

    fun validateBody(node: String, kind: RestoreKind, body: Map<String, Any?>) {
        if (!StorageTarget.validSegment(node) || body.isEmpty()) throw invalid
        val allowed = if (kind == RestoreKind.vm) {
            setOf("vmid", "archive", "storage", "force", "start")
        } else {
            setOf("vmid", "ostemplate", "restore", "storage", "force", "start")
        }
        if (body.keys.any { it !in allowed }) throw invalid
        val vmid = (body["vmid"] as? Number)?.toLong()
            ?: (body["vmid"] as? String)?.toLongOrNull()
            ?: throw invalid
        if (vmid < 100 || vmid > 999_999_999L) throw invalid
        val storage = body["storage"] as? String ?: throw invalid
        if (!StorageTarget.validSegment(storage)) throw invalid
        val volume = when (kind) {
            RestoreKind.vm -> body["archive"] as? String
            RestoreKind.container -> body["ostemplate"] as? String
        } ?: throw invalid
        if (!validVolume(volume)) throw invalid
        if (kind == RestoreKind.container && !isOne(body["restore"])) throw invalid
        body["force"]?.let { if (!isOne(it)) throw invalid }
        body["start"]?.let { if (!isOne(it)) throw invalid }
    }

    private fun isOne(value: Any?): Boolean =
        value == true || (value as? Number)?.toDouble() == 1.0
}

/**
 * A reviewed restore that has not been submitted. It carries only what the
 * request needs and is held in memory until the user confirms it.
 */
data class PreparedRestore(
    val connectionId: String,
    val serverName: String,
    val node: String,
    val kind: RestoreKind,
    val volume: String,
    val archiveName: String,
    val vmid: Long,
    val storage: String,
    val overwrite: Boolean,
    val start: Boolean,
    val archiveGuestId: Long?,
    val review: List<String>,
    val verification: ConnectionVerification,
    val createdAt: Instant,
) {
    val body: Map<String, Any?>
        get() = RestoreRules.body(kind, vmid, volume, storage, overwrite, start)
}

/**
 * One submitted restore, written before the POST leaves the device. It never
 * carries the request body: a lost answer is reconciled, never replayed.
 */
data class RestoreRecord(
    val id: String,
    val connectionId: String,
    val serverName: String,
    val node: String,
    val kind: RestoreKind,
    val volume: String,
    val vmid: Long,
    val storage: String,
    val overwrite: Boolean,
    val phase: OperationPhase,
    val submittedAt: Instant,
    val fingerprint: String,
    val routes: List<String>,
    val taskId: String? = null,
    val checkedAt: Instant? = null,
    val message: String? = null,
) {
    val tracking: Boolean
        get() = phase == OperationPhase.accepted || phase == OperationPhase.running

    val blocks: Boolean
        get() = phase in setOf(
            OperationPhase.submitting,
            OperationPhase.accepted,
            OperationPhase.running,
            OperationPhase.uncertain,
        )

    val label: String
        get() = when (phase) {
            OperationPhase.submitting -> "Submitting the restore…"
            OperationPhase.accepted, OperationPhase.running -> "Restoring on the server…"
            OperationPhase.succeeded -> "Restore task finished"
            OperationPhase.failed -> "Restore task reported an error"
            OperationPhase.rejected -> "The restore was not accepted"
            OperationPhase.uncertain -> "The restore outcome is unconfirmed"
            OperationPhase.resolved -> "You marked this restore reviewed"
        }

    val warning: Boolean
        get() = phase != OperationPhase.succeeded && phase != OperationPhase.resolved

    fun copyWith(
        phase: OperationPhase = this.phase,
        taskId: String? = this.taskId,
        checkedAt: Instant? = this.checkedAt,
        message: String? = this.message,
        clearMessage: Boolean = false,
    ): RestoreRecord = copy(
        phase = phase,
        taskId = taskId,
        checkedAt = checkedAt,
        message = if (clearMessage) null else message,
    )
}
