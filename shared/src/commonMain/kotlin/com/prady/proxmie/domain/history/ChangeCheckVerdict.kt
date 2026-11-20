package com.prady.proxmie.domain.history

import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.changes.GuestConfiguration

/**
 * What a fresh guest readback proves about a submitted change. `applied` is
 * only returned when the reviewed body is present in the current configuration;
 * a successful task alone is never enough.
 */
enum class ChangeCheckVerdict {
    applied,
    mismatch,
    unconfirmed,
}

/** Copy shared by the live check and the debug fixture. */
object ChangeCheckCopy {
    const val applied = "Server configuration verified. Changes are applied."
    const val mismatch =
        "The expected configuration was not confirmed: the guest body differs. " +
            "Review Proxmox; this action will not be repeated."
    const val unreadable =
        "The expected configuration was not confirmed: the guest body could not be read " +
            "back. Review Proxmox; this action will not be repeated."
    const val unverifiable =
        "The expected configuration was not confirmed: this change cannot be read back " +
            "from the guest body. Review Proxmox; this action will not be repeated."
    const val noExpected =
        "The expected configuration was not confirmed: this record has no reviewed body " +
            "to compare. Review Proxmox; this action will not be repeated."
    const val connectionMismatch =
        "The saved connection for this record is not active. Reconnect it and check again; " +
            "the action will not be resent."
}

/**
 * Compares the reviewed body with a fresh readback. Only configuration edits
 * and disk growth carry a body that the guest configuration can prove; other
 * change kinds are deliberately `unconfirmed` rather than treating their task
 * receipt as verification.
 */
fun readbackVerdict(
    kind: GuestChangeKind,
    expected: Map<String, Any?>,
    configuration: GuestConfiguration,
): ChangeCheckVerdict {
    val fields = expected.filterKeys { it != "digest" && it != "delete" }
    if (fields.isEmpty()) return ChangeCheckVerdict.unconfirmed

    return when (kind) {
        GuestChangeKind.edit -> {
            // A running guest keeps a write it cannot take yet in `pending` until
            // its next start. That is the change being applied, so only a pending
            // value that disagrees with the reviewed body is a mismatch.
            val conflicting = fields.filter { (key, value) ->
                configuration.pending.containsKey(key) &&
                    configuration.pending[key]?.toString().orEmpty() != value?.toString().orEmpty()
            }
            if (conflicting.isNotEmpty()) {
                ChangeCheckVerdict.mismatch
            } else if (fields.all { (key, value) ->
                    val actual = when (key) {
                        "name", "hostname" -> configuration.config[key]
                            ?: configuration.current["name"]
                        else -> configuration.config[key]
                    }
                    actual?.toString().orEmpty() == value?.toString().orEmpty()
                }
            ) {
                ChangeCheckVerdict.applied
            } else {
                ChangeCheckVerdict.mismatch
            }
        }

        GuestChangeKind.grow -> {
            val disk = expected["disk"] as? String ?: return ChangeCheckVerdict.unconfirmed
            val size = expected["size"] as? String ?: return ChangeCheckVerdict.unconfirmed
            val gib = Regex("""^(\d{1,5})G$""").matchEntire(size)
                ?.groupValues?.get(1)?.toLongOrNull()
                ?: return ChangeCheckVerdict.unconfirmed
            val required = gib * 1_073_741_824L
            val actual = configuration.disks[disk] ?: return ChangeCheckVerdict.mismatch
            if (configuration.pending.containsKey(disk)) {
                ChangeCheckVerdict.mismatch
            } else if (actual >= required) {
                ChangeCheckVerdict.applied
            } else {
                ChangeCheckVerdict.mismatch
            }
        }

        GuestChangeKind.snapshot,
        GuestChangeKind.rollback,
        GuestChangeKind.backup,
        -> ChangeCheckVerdict.unconfirmed
    }
}
