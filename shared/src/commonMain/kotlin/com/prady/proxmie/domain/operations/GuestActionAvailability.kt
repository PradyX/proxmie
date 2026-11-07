package com.prady.proxmie.domain.operations

import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest

/**
 * One power action's compact-row state. The server is still the authority:
 * [enabled] only decides whether the button looks actionable, and the prepare
 * request rechecks permission, lock and current state before anything is sent.
 */
data class GuestActionAvailability(
    val enabled: Boolean,
    val hint: String,
)

/**
 * Flutter's compact guest-row rules, shared by the node roster and guest detail
 * so an action cannot be offered in one place and refused in another. The hint
 * order mirrors the reference: freshness, template, lock and unknown state win
 * over a missing grant; a missing grant wins over a busy journal; only then
 * does the guest's current power state make an action redundant.
 */
object GuestActionRules {

    /** Whether the cached verification grants VM.PowerMgmt on this guest's path. */
    fun powerGranted(verification: ConnectionVerification?, guestId: Long): Boolean {
        val permissions = verification?.permissions ?: return false
        val grants = permissions["/vms/$guestId"]
            ?: permissions["/vms"]
            ?: permissions["/"]
        return grants?.contains("VM.PowerMgmt") == true
    }

    /** Why every action on this guest is unavailable, before per-action status. */
    fun blocker(
        guest: LiveGuest,
        fresh: Boolean,
        hasPower: Boolean,
        busy: Boolean,
        blocked: Boolean,
    ): String? = when {
        !fresh -> "Refresh the VM or LXC first."
        guest.template -> "Templates cannot use power actions."
        guest.lock != null -> "Locked by the server."
        guest.status == GuestStatus.unknown -> "Current state is unknown."
        !hasPower -> "VM.PowerMgmt is required for this VM or LXC."
        busy || blocked -> "Wait for the current check or review Activity."
        else -> null
    }

    /** The full panel's longer guidance, shown once under the badges/buttons. */
    fun detailIssue(
        guest: LiveGuest,
        fresh: Boolean,
        hasPower: Boolean,
    ): String? = when {
        !fresh -> "Refresh the VM or LXC before a power action."
        guest.template -> "Templates cannot use these power actions."
        guest.lock != null ->
            "This VM or LXC is locked by the server. Power actions are unavailable."
        guest.status == GuestStatus.unknown -> "Current state is unknown."
        !hasPower ->
            "Your sign-in is read-only. Power actions require VM.PowerMgmt on this VM " +
                "or LXC’s path for the user, and its token if using one. Keep read-only " +
                "access unless you want to allow power changes."
        else -> null
    }

    fun availability(
        guest: LiveGuest,
        action: GuestAction,
        fresh: Boolean,
        hasPower: Boolean,
        busy: Boolean,
        blocked: Boolean,
    ): GuestActionAvailability {
        val blocker = blocker(guest, fresh, hasPower, busy, blocked)
        val statusMismatch = when {
            action.requiredStatus == GuestStatus.running &&
                guest.status == GuestStatus.stopped -> "Already stopped."
            action.requiredStatus == GuestStatus.stopped &&
                guest.status == GuestStatus.running -> "Already running."
            else -> null
        }
        val reason = blocker ?: statusMismatch
        return GuestActionAvailability(
            enabled = reason == null,
            hint = if (reason == null) action.label else "${action.label} · $reason",
        )
    }
}
