package com.prady.proxmie.domain.inventory

import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.LiveConnectionState
import kotlin.time.Instant

/**
 * App-wide state for the shell's manual inventory refresh. It is separate
 * from a screen's [InventoryUiState] because the action lives in the shell and
 * must report its own progress even when no inventory screen is mounted.
 */
data class ResourceRefreshState(
    val running: Boolean = false,
    val lastReadAt: Instant? = null,
    val stale: Boolean = false,
    val failure: String? = null,
)

/**
 * Flutter re-checks access when the server refused a permission or when the
 * audit privileges needed to read the cluster are not present. A disconnected
 * session is handled by reconnecting, not by this check.
 */
fun needsResourceAccessRecheck(connection: LiveConnectionState): Boolean {
    if (!connection.connected) return false
    if (connection.failure?.problem == ConnectionProblem.permission) return true
    val granted = connection.verification?.permissions?.values?.flatten()?.toSet()
        ?: return false
    return "VM.Audit" !in granted || "Sys.Audit" !in granted
}
