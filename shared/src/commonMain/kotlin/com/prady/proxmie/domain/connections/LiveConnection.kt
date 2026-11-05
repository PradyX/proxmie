package com.prady.proxmie.domain.connections

enum class LivePhase {
    idle,
    restoring,
    connecting,
    secondFactor,
    connected,
    disconnected,
    failed,
}

/** The saved route a connection check used. */
enum class ConnectionRoute {
    primary,
    localBackup,
}

/** Result of an in-place shell recheck, kept after the probe finishes. */
data class ConnectionRecheckResult(
    val route: ConnectionRoute,
    val success: Boolean,
    val failure: String? = null,
    val backupAttempted: Boolean = false,
)

data class LiveConnectionState(
    val saved: SavedConnection? = null,
    val phase: LivePhase = LivePhase.idle,
    val verification: ConnectionVerification? = null,
    val failure: ConnectionFailure? = null,
    val backupNote: String? = null,
    val secondFactor: SecondFactorPrompt? = null,
    val factorSubmitting: Boolean = false,
    val factorError: String? = null,
) {
    val busy: Boolean
        get() = phase == LivePhase.connecting ||
            phase == LivePhase.restoring ||
            phase == LivePhase.secondFactor

    val connected: Boolean get() = phase == LivePhase.connected && verification != null

    val label: String
        get() = when {
            connected -> "Connected"
            phase == LivePhase.secondFactor -> "Verify sign-in"
            busy -> "Connecting"
            else -> when (failure?.problem) {
                ConnectionProblem.authentication -> "Sign-in needed"
                ConnectionProblem.permission -> "Access limited"
                ConnectionProblem.certificate,
                ConnectionProblem.certificateChanged -> "Review certificate"
                else -> "Disconnected"
            }
        }
}
