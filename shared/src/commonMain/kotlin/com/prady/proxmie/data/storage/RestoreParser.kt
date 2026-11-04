package com.prady.proxmie.data.storage

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.storage.RestoreKind
import com.prady.proxmie.domain.storage.RestoreRecord

/**
 * Reads only what a restore task must prove: that the UPID belongs to this
 * node, kind and VM/LXC ID, and that its outcome is one of the documented
 * terminal values. Exit text is never retained.
 */
object RestoreParser {
    val invalid = ConnectionFailure(
        ConnectionProblem.response,
        "The restore task could not be confirmed. Check the node’s tasks in Proxmox before " +
            "trying anything else; Proxmie never resends a restore.",
    )

    private val CONTROL = Regex("""[\x00-\x20\x7f/]""")
    private val HEX = Regex("""^[a-fA-F0-9]{8,9}$""")

    fun taskId(value: Any?, node: String, kind: RestoreKind, vmid: Long): String {
        if (value !is String || value.length > 1024 || CONTROL.containsMatchIn(value)) {
            throw invalid
        }
        val parts = value.split(':')
        val shapeOk = parts.size == 9 &&
            parts[0] == "UPID" &&
            parts[1] == node &&
            parts.subList(2, 5).all { HEX.matches(it) } &&
            parts[5] == kind.taskType &&
            parts[6] == vmid.toString() &&
            parts[7].isNotEmpty() &&
            parts[8].isEmpty()
        if (!shapeOk) throw invalid
        return value
    }

    fun taskStatus(value: Any?, record: RestoreRecord): OperationPhase {
        val map = value as? Map<*, *> ?: throw invalid
        if (map["upid"] != record.taskId ||
            map["node"] != record.node ||
            map["type"] != record.kind.taskType
        ) {
            throw invalid
        }
        return when (map["status"]) {
            "running" -> if (map["exitstatus"] == null) {
                OperationPhase.running
            } else {
                throw invalid
            }

            "stopped" -> when (val exit = map["exitstatus"]) {
                "OK" -> OperationPhase.succeeded
                is String -> if (exit.isNotEmpty()) OperationPhase.failed else throw invalid
                else -> throw invalid
            }

            else -> throw invalid
        }
    }
}
