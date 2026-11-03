package com.prady.proxmie.data.operations

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.operations.GuestAction
import com.prady.proxmie.domain.operations.GuestOperation
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.operations.requiredStatus

/**
 * Validates what the server says about a guest action, 1:1 with Flutter's
 * `OperationParser`. Nothing is trusted by shape alone: a task must name the
 * same node, guest and action that was submitted, and a preflight must show
 * the exact state the action requires.
 */
object OperationParser {
    val invalid = ConnectionFailure(
        ConnectionProblem.response,
        "The server returned incomplete operation information. Check Proxmox before trying another action.",
    )

    private val CONTROL = Regex("""[\x00-\x20\x7f]""")
    private val HEX = Regex("""^[A-Fa-f0-9]{8,16}$""")

    fun taskId(value: Any?, target: GuestTarget, action: GuestAction): String {
        if (value !is String || value.length > 1024 || CONTROL.containsMatchIn(value)) throw invalid
        val parts = value.split(':')
        val shapeOk = parts.size == 9 &&
            parts[0] == "UPID" &&
            parts[1] == target.node &&
            parts[5] == target.taskType(action) &&
            parts[6] == target.id.toString() &&
            parts[7].isNotEmpty() &&
            parts[8].isEmpty() &&
            parts.subList(2, 5).all { HEX.matches(it) }
        if (!shapeOk) throw invalid
        return value
    }

    /**
     * Checks permission and current state before any POST is sent, so a
     * refused action never reaches the server at all.
     */
    fun preflight(value: Any?, target: GuestTarget, action: GuestAction, name: String) {
        val map = value as? Map<*, *> ?: throw invalid
        val permissions = map["permissions"] as? Map<*, *> ?: throw invalid
        val current = map["current"] as? Map<*, *> ?: throw invalid

        val granted = permissions["/vms/${target.id}"]
        // Values describe propagation: zero is an exact-path grant, not denial.
        val power = (granted as? Map<*, *>)?.get("VM.PowerMgmt")
        val powerOk = power == 0 || power == 1 || power == false || power == true
        if (!powerOk) {
            throw ConnectionFailure(
                ConnectionProblem.permission,
                "This sign-in cannot change this VM or LXC’s power state. Read-only access still " +
                    "works. VM.PowerMgmt must be granted to the user, and to its token if using one, " +
                    "on this VM or LXC’s path.",
            )
        }

        val ha = current["ha"]
        if (ha != null) {
            val haMap = ha as? Map<*, *> ?: throw ConnectionFailure(
                ConnectionProblem.unsupported,
                HA_UNSUPPORTED,
            )
            val managed = haMap["managed"]
            if (managed != null && managed != 0 && managed != false) {
                throw ConnectionFailure(ConnectionProblem.unsupported, HA_UNSUPPORTED)
            }
        }

        val vmid = (current["vmid"] as? Number)?.toLong()
        val template = when (val raw = current["template"]) {
            is Boolean -> raw
            is Number -> raw.toDouble() == 1.0
            else -> false
        }
        val declaredName = current["name"]
        val stateOk = vmid == target.id &&
            current["status"] == action.requiredStatus.name &&
            current["lock"] == null &&
            !template &&
            (declaredName == null || declaredName == name)
        if (!stateOk) {
            throw ConnectionFailure(
                ConnectionProblem.response,
                "The VM or LXC changed, is locked, or is not in the expected state. Refresh its " +
                    "details before another action.",
            )
        }
    }

    fun taskStatus(value: Any?, operation: GuestOperation): OperationPhase {
        val map = value as? Map<*, *> ?: throw invalid
        val matchesSubmission = map["upid"] == operation.taskId &&
            map["node"] == operation.target.node &&
            map["id"].toString() == operation.target.id.toString() &&
            map["type"] == operation.target.taskType(operation.action)
        if (!matchesSubmission) throw invalid
        val exit = map["exitstatus"]
        return when (map["status"]) {
            "running" -> if (exit == null) OperationPhase.running else throw invalid
            "stopped" -> when {
                exit == "OK" -> OperationPhase.succeeded
                exit is String && exit.isNotEmpty() -> OperationPhase.failed
                else -> throw invalid
            }
            else -> throw invalid
        }
    }

    private const val HA_UNSUPPORTED =
        "HA-managed VMs and LXCs are not supported by these first power actions. Use Proxmox’s HA " +
            "controls for this VM or LXC."
}