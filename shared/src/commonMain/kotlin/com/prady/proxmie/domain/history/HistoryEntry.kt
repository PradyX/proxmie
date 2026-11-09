package com.prady.proxmie.domain.history

import com.prady.proxmie.domain.changes.GuestChange
import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.operations.GuestAction
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import kotlin.time.Instant

/**
 * One line in the history timeline: a guarded mutation this app submitted,
 * with the phase it actually ended in. `uncertain` stays `uncertain` here —
 * the timeline never rewrites a receipt it did not re-read.
 *
 * A guest change also keeps the live Proxmox task identity while it is still
 * blocking. That lets the history card check the task later instead of
 * offering a button with no server call behind it.
 */
data class HistoryEntry(
    val id: String,
    val at: Instant,
    val serverName: String,
    val guestName: String,
    val summary: String,
    val section: HistorySection,
    val phase: OperationPhase,
    val message: String? = null,
    /** The guest's numeric id, as Flutter's change card displays it. */
    val guestId: Long? = null,
    /** The Proxmox task receipt, present only when the server returned one. */
    val taskId: String? = null,
    val targetNode: String? = null,
    val guestKind: GuestKind? = null,
    val connectionId: String? = null,
    val changeKind: GuestChangeKind? = null,
    /** The reviewed request body, without its digest, for a fresh readback. */
    val expected: Map<String, Any?> = emptyMap(),
    /** The last readback verdict; null until a check has produced one. */
    val checkVerdict: ChangeCheckVerdict? = null,
) {
    /** Flutter's `blocks`: the record still reserves the guest until reviewed. */
    val blocks: Boolean
        get() = phase == OperationPhase.submitting ||
            phase == OperationPhase.accepted ||
            phase == OperationPhase.running ||
            phase == OperationPhase.uncertain

    /** The exact target needed to ask Proxmox for the task's status. */
    val target: GuestTarget?
        get() {
            val node = targetNode ?: return null
            val connection = connectionId ?: return null
            val kind = guestKind ?: return null
            val id = guestId ?: return null
            return GuestTarget(connection, node, kind, id)
        }

    /**
     * A check is offered only when every field for a real track call exists.
     * A missing reviewed body still allows the task check, but its verdict is
     * deliberately unconfirmed rather than applied.
     */
    val canCheck: Boolean
        get() = blocks && taskId != null && target != null && changeKind != null

    companion object {
        fun power(
            id: String,
            at: Instant,
            serverName: String,
            guestName: String,
            action: GuestAction,
            phase: OperationPhase,
            message: String? = null,
        ) = HistoryEntry(
            id = id,
            at = at,
            serverName = serverName,
            guestName = guestName,
            summary = actionLabel(action),
            section = HistorySection.power,
            phase = phase,
            message = message,
        )

        fun change(
            id: String,
            at: Instant,
            serverName: String,
            guestName: String,
            kind: GuestChangeKind,
            phase: OperationPhase,
            message: String? = null,
            guestId: Long? = null,
            taskId: String? = null,
            targetNode: String? = null,
            guestKind: GuestKind? = null,
            connectionId: String? = null,
            expected: Map<String, Any?> = emptyMap(),
            checkVerdict: ChangeCheckVerdict? = null,
        ) = HistoryEntry(
            id = id,
            at = at,
            serverName = serverName,
            guestName = guestName,
            summary = changeLabel(kind),
            section = HistorySection.changes,
            phase = phase,
            message = message,
            guestId = guestId,
            taskId = taskId,
            targetNode = targetNode,
            guestKind = guestKind,
            connectionId = connectionId,
            changeKind = kind,
            expected = expected,
            checkVerdict = checkVerdict,
        )

        /** Keep every identity field the live receipt still has. */
        fun fromChange(
            source: GuestChange,
            at: Instant = source.submittedAt,
            message: String? = source.message,
        ) = change(
            id = source.id,
            at = at,
            serverName = source.serverName,
            guestName = source.guestName,
            kind = source.kind,
            phase = source.phase,
            message = message,
            guestId = source.target.id,
            taskId = source.taskId,
            targetNode = source.target.node,
            guestKind = source.target.kind,
            connectionId = source.target.connectionId,
            expected = source.expected,
        )

        /** Clone, provisioning and other receipts without their own change kind. */
        fun custom(
            id: String,
            at: Instant,
            serverName: String,
            guestName: String,
            summary: String,
            section: HistorySection,
            phase: OperationPhase,
            message: String? = null,
        ) = HistoryEntry(
            id = id,
            at = at,
            serverName = serverName,
            guestName = guestName,
            summary = summary,
            section = section,
            phase = phase,
            message = message,
        )

        /** A clone reviewed and cancelled locally, before its POST was sent. */
        fun cancelledClone(
            id: String,
            at: Instant,
            serverName: String,
            guestName: String,
        ) = HistoryEntry(
            id = id,
            at = at,
            serverName = serverName,
            guestName = guestName,
            summary = "Clone guest",
            section = HistorySection.copies,
            phase = OperationPhase.rejected,
            message = "Cancelled locally before submission; no server request was sent.",
        )

        private fun actionLabel(action: GuestAction): String = when (action) {
            GuestAction.start -> "Start"
            GuestAction.shutdown -> "Graceful shutdown"
            GuestAction.reboot -> "Reboot"
        }

        private fun changeLabel(kind: GuestChangeKind): String = when (kind) {
            GuestChangeKind.edit -> "Edit configuration"
            GuestChangeKind.grow -> "Grow disk"
            GuestChangeKind.snapshot -> "Take snapshot"
            GuestChangeKind.rollback -> "Roll back"
            GuestChangeKind.backup -> "Back up now"
        }
    }
}
