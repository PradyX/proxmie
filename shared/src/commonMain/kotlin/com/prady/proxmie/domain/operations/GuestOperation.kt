package com.prady.proxmie.domain.operations

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.storage.StorageTarget
import kotlin.time.Instant

/**
 * Power actions. There is deliberately no force-stop: Proxmie asks the guest
 * to stop cleanly and never cuts power behind the user's back.
 */
enum class GuestAction {
    start,
    shutdown,
    reboot,
}

val GuestAction.label: String
    get() = when (this) {
        GuestAction.start -> "Start"
        GuestAction.shutdown -> "Graceful shutdown"
        GuestAction.reboot -> "Reboot"
    }

val GuestAction.consequence: String
    get() = when (this) {
        GuestAction.start -> "This starts the VM or LXC and its services."
        GuestAction.shutdown ->
            "This asks the VM or LXC to shut down cleanly. Its services will become " +
                "unavailable. If it does not respond, Proxmie will not force it off."
        GuestAction.reboot ->
            "This asks the guest to reboot and can apply pending configuration changes. " +
                "Its services will be interrupted while it restarts. Proxmie tracks the " +
                "server task and refreshes its status; if it does not respond, no forced " +
                "reset is sent."
    }

val GuestAction.requiredStatus: GuestStatus
    get() = if (this == GuestAction.start) GuestStatus.stopped else GuestStatus.running

/** One addressable guest. Identity is connection + node + kind + id. */
data class GuestTarget(
    val connectionId: String,
    val node: String,
    val kind: GuestKind,
    val id: Long,
) {
    val apiKind: String get() = if (kind == GuestKind.vm) "qemu" else "lxc"

    val key: String get() = "$connectionId/${kind.name}/$id"

    val apiPath: String get() = "nodes/$node/$apiKind/$id"

    val valid: Boolean get() = StorageTarget.validSegment(node) && id > 0 && id <= 999_999_999L

    fun taskType(action: GuestAction): String =
        "${if (kind == GuestKind.vm) "qm" else "vz"}${action.name}"

    companion object {
        fun fromGuest(guest: LiveGuest): GuestTarget = GuestTarget(
            connectionId = guest.connectionId,
            node = guest.node,
            kind = guest.kind,
            id = guest.id,
        )
    }
}

enum class OperationPhase {
    submitting,
    accepted,
    running,
    succeeded,
    failed,
    rejected,
    uncertain,
    resolved,
}

/**
 * One submitted guest action. [taskId] is an opaque server reference: it is
 * never logged and never shown to the user as an identifier.
 */
data class GuestOperation(
    val id: String,
    val target: GuestTarget,
    val guestName: String,
    val serverName: String,
    val action: GuestAction,
    val phase: OperationPhase,
    val submittedAt: Instant,
    val fingerprint: String,
    val routes: List<String>,
    val taskId: String? = null,
    val checkedAt: Instant? = null,
    val message: String? = null,
) {
    /** While blocking, another action on this guest must not be offered. */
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

/** A short-lived confirmation: one verified target, action and route. */
data class PreparedGuestAction(
    val target: GuestTarget,
    val guestName: String,
    val serverName: String,
    val action: GuestAction,
    val verification: ConnectionVerification,
    val createdAt: Instant,
)