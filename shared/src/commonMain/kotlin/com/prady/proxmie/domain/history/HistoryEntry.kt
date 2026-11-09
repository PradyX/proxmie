package com.prady.proxmie.domain.history

import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.operations.GuestAction
import com.prady.proxmie.domain.operations.OperationPhase
import kotlin.time.Instant

/**
 * One line in the history timeline: a guarded mutation this app submitted,
 * with the phase it actually ended in. `uncertain` stays `uncertain` here —
 * the timeline never rewrites a receipt it did not re-read.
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
) {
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
