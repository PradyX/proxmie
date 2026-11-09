package com.prady.proxmie.domain.changes

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.storage.StorageTarget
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
    /** The reviewed request body without its digest, for a fresh readback. */
    val expected: Map<String, Any?> = emptyMap(),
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

/** Structural equality for Proxmox maps and nested LXC arrays. */
fun cloneValuesEqual(left: Any?, right: Any?): Boolean {
    if (left is Map<*, *> && right is Map<*, *>) {
        return left.size == right.size && left.entries.all { (key, value) ->
            right.containsKey(key) && cloneValuesEqual(value, right[key])
        }
    }
    if (left is List<*> && right is List<*>) {
        return left.size == right.size && left.indices.all { i ->
            cloneValuesEqual(left[i], right[i])
        }
    }
    return left == right
}

/** Flutter's clone name rule: 1–63 alphanumerics/hyphens, alphanumeric ends. */
fun validCloneName(name: String): Boolean =
    Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$").matches(name)

/** Flutter truncates the source name to 48 characters, then appends "-copy". */
fun defaultCloneName(sourceName: String): String = sourceName.take(48) + "-copy"

/** The validated clone options used by the request and its inspections. */
data class CloneRequest(
    val source: GuestTarget,
    val newId: Long,
    val name: String,
    val node: String,
    val full: Boolean,
    val storage: String?,
    val snapshot: String?,
    val format: String?,
) {
    val destination: GuestTarget
        get() = GuestTarget(source.connectionId, node, source.kind, newId)
}

/** The live source, selected snapshot and copied disk sizes reviewed before a clone. */
data class CloneInspection(
    val source: GuestConfiguration,
    val selected: Map<String, Any?>,
    val disks: Map<String, String>,
    val sizes: Map<String, Long>,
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
    val request: CloneRequest? = null,
    val inspection: CloneInspection? = null,
) {
    /**
     * The new guest the clone task should create. Flutter sends `target` only
     * for a cross-node clone, so the source node is the default.
     */
    val destination: GuestTarget?
        get() {
            val node = (body["target"] ?: body["node"]) as? String ?: source.node
            if (!StorageTarget.validSegment(node)) return null
            val id = (body["newid"] as? Number)?.toLong()
                ?: (body["newid"] as? String)?.toLongOrNull()
                ?: return null
            return GuestTarget(source.connectionId, node, source.kind, id)
        }

    /** The requested guest name, using Proxmox's per-kind name key. */
    val destinationName: String?
        get() = body[if (source.kind == GuestKind.vm) "name" else "hostname"] as? String
}
