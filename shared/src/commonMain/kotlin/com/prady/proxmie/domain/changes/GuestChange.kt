package com.prady.proxmie.domain.changes

import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import kotlin.time.Instant

/**
 * The lifecycle changes a guest can be asked for, 1:1 with Flutter's
 * `GuestChangeKind`. There is no destructive default: every change is prepared
 * against a live read, submitted once, and then followed by its task receipt.
 */
enum class GuestChangeKind {
    edit,
    grow,
    snapshot,
    rollback,
    backup,
}

/** The task type Proxmox reports for each change, used to validate the receipt. */
fun GuestChangeKind.taskType(target: GuestTarget): String {
    val prefix = if (target.apiKind == "qemu") "qm" else "vz"
    return when (this) {
        GuestChangeKind.backup -> "vzdump"
        GuestChangeKind.edit -> "config"
        GuestChangeKind.grow -> "resize"
        GuestChangeKind.snapshot -> "${prefix}snapshot"
        GuestChangeKind.rollback -> "${prefix}rollback"
    }
}

val GuestChangeKind.label: String
    get() = when (this) {
        GuestChangeKind.edit -> "Edit configuration"
        GuestChangeKind.grow -> "Grow disk"
        GuestChangeKind.snapshot -> "Take snapshot"
        GuestChangeKind.rollback -> "Roll back"
        GuestChangeKind.backup -> "Back up now"
    }

/**
 * One submitted change. Same receipt discipline as a power action: a POST that
 * may have landed is `uncertain`, never `failed`, and never retried on its own.
 */
data class GuestChange(
    val id: String,
    val target: GuestTarget,
    val guestName: String,
    val serverName: String,
    val kind: GuestChangeKind,
    val phase: OperationPhase,
    val submittedAt: Instant,
    val fingerprint: String,
    val routes: List<String>,
    val taskId: String? = null,
    val message: String? = null,
) {
    val blocksTarget: Boolean
        get() = phase in setOf(
            OperationPhase.submitting,
            OperationPhase.accepted,
            OperationPhase.running,
            OperationPhase.uncertain,
        )

    val tracking: Boolean
        get() = phase == OperationPhase.accepted || phase == OperationPhase.running
}

/**
 * A change checked against the live guest just before submission: the digest
 * pins the configuration the user reviewed, so a server-side edit in between
 * makes Proxmox reject the write instead of silently overwriting it.
 */
data class PreparedGuestChange(
    val target: GuestTarget,
    val guestName: String,
    val serverName: String,
    val kind: GuestChangeKind,
    val body: Map<String, Any?>,
    val digest: String,
    val verification: ConnectionVerification,
    val createdAt: Instant,
)

/** A clone request, validated before any POST is attempted. */
data class PreparedClone(
    val source: GuestTarget,
    val serverName: String,
    val description: String,
    val body: Map<String, Any?>,
    val verification: ConnectionVerification,
    val createdAt: Instant,
    val cloudInit: Map<String, String> = emptyMap(),
    val presetName: String? = null,
) {
    /** The new guest the clone task should create. */
    val destination: GuestTarget?
        get() {
            val node = body["node"] as? String ?: return null
            val id = (body["newid"] as? Number)?.toLong()
                ?: (body["newid"] as? String)?.toLongOrNull()
                ?: return null
            return GuestTarget(source.connectionId, node, source.kind, id)
        }
}
