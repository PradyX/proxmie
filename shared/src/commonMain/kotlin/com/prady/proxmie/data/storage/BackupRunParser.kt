package com.prady.proxmie.data.storage

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem

/** What one node's `vzdump` POST actually returned. */
sealed interface BackupRunReceipt {
    /** A task was submitted; this is not completion. */
    data class Accepted(val taskId: String) : BackupRunReceipt

    /** The GUI treats `OK` as "no local guests matched". */
    data object NoLocalGuests : BackupRunReceipt
}

/**
 * `POST /nodes/{node}/vzdump` returns a task UPID, or `OK` when that node has
 * no matching local guest. Anything else is not a receipt, so it is an error
 * rather than a claimed run.
 */
object BackupRunParser {
    private val CONTROL = Regex("""[\x00-\x1f\x7f]""")

    fun parse(value: Any?): BackupRunReceipt {
        if (value !is String || value.isEmpty() || value.length > 1024 || CONTROL.containsMatchIn(value)) {
            throw invalid()
        }
        if (value == "OK") return BackupRunReceipt.NoLocalGuests
        if (value.startsWith("UPID:")) return BackupRunReceipt.Accepted(value)
        throw invalid()
    }

    private fun invalid() = ConnectionFailure(
        ConnectionProblem.response,
        "The node returned no usable backup task receipt. Check the node's tasks in Proxmox before retrying.",
    )
}
