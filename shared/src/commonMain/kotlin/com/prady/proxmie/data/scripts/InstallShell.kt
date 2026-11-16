package com.prady.proxmie.data.scripts

import com.prady.proxmie.data.console.ConsoleRepository
import com.prady.proxmie.data.console.ConsoleSocket
import com.prady.proxmie.data.console.ConsoleSocketFactory
import com.prady.proxmie.data.console.ConsoleSocketRequest
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.console.ConsoleFraming
import com.prady.proxmie.domain.console.ConsoleProtocol
import com.prady.proxmie.domain.scripts.ShellTimings
import com.prady.proxmie.domain.scripts.UpstreamResult
import com.prady.proxmie.domain.scripts.UpstreamTerminalExecution
import com.prady.proxmie.domain.scripts.UpstreamTerminalPhase
import com.prady.proxmie.domain.scripts.UpstreamTmux
import com.prady.proxmie.domain.scripts.shellQuote
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** One live node shell, framed exactly like termproxy expects. */
interface InstallShell {
    /** The next console frame. Throws when the shell closed or failed. */
    suspend fun receive(): ByteArray

    suspend fun sendText(text: String)

    suspend fun keepAlive()

    suspend fun close()
}

/**
 * Opens a short-lived root node shell. The ticket is issued for this attempt,
 * the socket is pinned to the connection's certificate, and the login is sent
 * before the server's OK is awaited, matching the console transport.
 */
class ConsoleInstallShellOpener(
    private val console: ConsoleRepository,
    private val sockets: ConsoleSocketFactory,
    private val address: ServerAddress,
    private val token: RequestAuthentication,
    private val certificate: CertificateDetails,
    private val verification: ConnectionVerification,
    private val connectionId: String,
) {
    suspend fun open(node: String): InstallShell {
        val session = console.openNodeShell(
            address, token, certificate, node, connectionId,
        )
        if (!session.nodeShell) throw shellFailure
        val user = session.user ?: throw shellFailure
        if (user != "root@pam") {
            throw ConnectionFailure(
                ConnectionProblem.unsupported,
                "Installation needs a root@pam password sign-in inside Proxmie. " +
                    "API tokens cannot provide this node shell.",
            )
        }
        val socket = try {
            sockets.open(
                ConsoleSocketRequest(
                    url = ConsoleProtocol.socketUrl(verification.activeUrl, session),
                    headers = ConsoleProtocol.handshakeHeaders(token, verification.activeUrl),
                ),
                certificate,
            )
        } catch (failure: ConnectionFailure) {
            throw failure
        }
        try {
            socket.send(ConsoleFraming.login(user, session.ticket))
            val frames = Channel<ByteArray>(Channel.UNLIMITED)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            scope.launch {
                try {
                    socket.incoming.collect { frames.send(it) }
                } catch (_: Throwable) {
                    // A closed or failed socket reaches the runner as a closed
                    // channel; the attempt is never replayed.
                } finally {
                    frames.close()
                }
            }
            val first = try {
                withTimeout(ShellTimings.Handshake) { frames.receive() }
            } catch (_: Throwable) {
                scope.cancel()
                runCatching { socket.close() }
                throw ConnectionFailure(
                    ConnectionProblem.unreachable,
                    "The node shell did not answer in time. No installer command was sent.",
                )
            }
            val handshake = ConsoleFraming.handshake(first)
            if (!handshake.connected) {
                scope.cancel()
                runCatching { socket.close() }
                throw ConnectionFailure(
                    ConnectionProblem.response,
                    "The server refused this node shell. No installer command was sent.",
                )
            }
            return ConsoleInstallShell(socket, frames, scope, handshake.rest)
        } catch (e: Throwable) {
            runCatching { socket.close() }
            throw e
        }
    }

    private val shellFailure = ConnectionFailure(
        ConnectionProblem.response,
        "This sign-in cannot open the node shell an installer needs. " +
            "Sign in with root@pam and Sys.Console, then try again.",
    )
}

private class ConsoleInstallShell(
    private val socket: ConsoleSocket,
    private val frames: Channel<ByteArray>,
    private val scope: CoroutineScope,
    rest: ByteArray,
) : InstallShell {
    private val pending = ArrayDeque<ByteArray>().apply {
        if (rest.isNotEmpty()) addLast(rest)
    }

    override suspend fun receive(): ByteArray {
        pending.removeFirstOrNull()?.let { return it }
        return frames.receive()
    }

    override suspend fun sendText(text: String) {
        socket.send(ConsoleFraming.input(text))
    }

    override suspend fun keepAlive() {
        socket.send(ConsoleFraming.keepAlive)
    }

    override suspend fun close() {
        scope.cancel()
        frames.close()
        runCatching { socket.close() }
    }
}

/** What one install attempt observed. Success only means the script exited 0. */
data class InstallOutcome(
    val phase: UpstreamTerminalPhase,
    val exitCode: Int?,
    val message: String,
) {
    val succeeded: Boolean get() = exitCode == 0
}

/** One read-only receipt lookup. It never opens the installer's PTY. */
data class SavedResultOutcome(
    val found: Boolean,
    val exitCode: Int?,
    val message: String,
)

/** The durable identity a launch is allowed to use, created after readiness. */
data class PersistentRun(val id: String, val digest: String)

/**
 * Drives Community Scripts attempts through the node shell. A durable attempt
 * is launched inside its own tmux PTY and wrapped with the private receipt
 * writer; reattachment only attaches to that existing PTY.
 */
interface InstallRunner {
    /**
     * [onAttach] hands the caller a way to type into the live shell while the
     * installer runs its prompts; it is null when the runner has no shell to
     * give, and must not be used as a second write path before that.
     */
    suspend fun run(
        open: suspend () -> InstallShell,
        command: String,
        onPhase: (UpstreamTerminalPhase) -> Unit,
        onOutput: (String) -> Unit,
        onAttach: ((suspend (String) -> Boolean) -> Unit)? = null,
    ): InstallOutcome

    suspend fun runPersistent(
        open: suspend () -> InstallShell,
        command: String,
        reserve: suspend () -> PersistentRun,
        onPhase: (UpstreamTerminalPhase) -> Unit,
        onOutput: (String) -> Unit,
        onAttach: ((suspend (String) -> Boolean) -> Unit)? = null,
    ): InstallOutcome

    suspend fun reattach(
        open: suspend () -> InstallShell,
        runId: String,
        digest: String,
        onPhase: (UpstreamTerminalPhase) -> Unit,
        onOutput: (String) -> Unit,
        onAttach: ((suspend (String) -> Boolean) -> Unit)? = null,
    ): InstallOutcome

    suspend fun checkSavedResult(
        open: suspend () -> InstallShell,
        runId: String,
        digest: String,
        guestId: Int? = null,
    ): SavedResultOutcome
}

class CommunityScriptInstallRunner : InstallRunner {

    override suspend fun run(
        open: suspend () -> InstallShell,
        command: String,
        onPhase: (UpstreamTerminalPhase) -> Unit,
        onOutput: (String) -> Unit,
        onAttach: ((suspend (String) -> Boolean) -> Unit)?,
    ): InstallOutcome = execute(
        open = open,
        command = command,
        runId = null,
        digest = null,
        persistent = false,
        reattach = false,
        reserve = null,
        onPhase = onPhase,
        onOutput = onOutput,
        onAttach = onAttach,
    )

    override suspend fun runPersistent(
        open: suspend () -> InstallShell,
        command: String,
        reserve: suspend () -> PersistentRun,
        onPhase: (UpstreamTerminalPhase) -> Unit,
        onOutput: (String) -> Unit,
        onAttach: ((suspend (String) -> Boolean) -> Unit)?,
    ): InstallOutcome = execute(
        open = open,
        command = command,
        runId = null,
        digest = null,
        persistent = true,
        reattach = false,
        reserve = reserve,
        onPhase = onPhase,
        onOutput = onOutput,
        onAttach = onAttach,
    )

    override suspend fun reattach(
        open: suspend () -> InstallShell,
        runId: String,
        digest: String,
        onPhase: (UpstreamTerminalPhase) -> Unit,
        onOutput: (String) -> Unit,
        onAttach: ((suspend (String) -> Boolean) -> Unit)?,
    ): InstallOutcome = execute(
        open = open,
        command = null,
        runId = runId,
        digest = digest,
        persistent = true,
        reattach = true,
        reserve = null,
        onPhase = onPhase,
        onOutput = onOutput,
        onAttach = onAttach,
    )

    private suspend fun execute(
        open: suspend () -> InstallShell,
        command: String?,
        runId: String?,
        digest: String?,
        persistent: Boolean,
        reattach: Boolean,
        reserve: (suspend () -> PersistentRun)?,
        onPhase: (UpstreamTerminalPhase) -> Unit,
        onOutput: (String) -> Unit,
        onAttach: ((suspend (String) -> Boolean) -> Unit)?,
    ): InstallOutcome {
        val shell = try {
            open()
        } catch (failure: ConnectionFailure) {
            onPhase(UpstreamTerminalPhase.interrupted)
            return InstallOutcome(
                UpstreamTerminalPhase.interrupted,
                null,
                failure.message ?: openFailure,
            )
        } catch (_: Throwable) {
            onPhase(UpstreamTerminalPhase.interrupted)
            return InstallOutcome(UpstreamTerminalPhase.interrupted, null, openFailure)
        }

        onAttach?.invoke { text -> runCatching { shell.sendText(text) }.isSuccess }
        var execution: UpstreamTerminalExecution? = null
        try {
            val attempt = UpstreamTerminalExecution(
                submit = { text -> runCatching { shell.sendText(text) }.isSuccess },
                onChange = onPhase,
            )
            execution = attempt
            // A reattached attempt needs tmux as much as a new one: without it
            // there is no session to return to, so the same check runs on both
            // paths and only ever installs the package.
            val prepared = if (persistent) {
                val tmux = UpstreamTmux.prepare(attempt.readyProbe(), attempt.unavailableProbe())
                awaitReady(
                    shell,
                    attempt,
                    probe = "bash -c ${shellQuote(tmux)}",
                    timeoutSeconds = ShellTimings.TmuxPrepare.inWholeSeconds,
                    onOutput = onOutput,
                )
            } else {
                awaitReady(shell, attempt, null, ShellTimings.Acknowledgment.inWholeSeconds, onOutput)
            }
            if (!prepared) return preparedFailure(attempt)

            if (reattach) {
                if (!attempt.resume(requireNotNull(runId), requireNotNull(digest))) {
                    return InstallOutcome(
                        UpstreamTerminalPhase.interrupted,
                        null,
                        "The installer session could not be reattached. Nothing was rerun.",
                    )
                }
            } else {
                val identity = when {
                    reserve != null -> try {
                        reserve()
                    } catch (failure: ConnectionFailure) {
                        return InstallOutcome(
                            UpstreamTerminalPhase.interrupted,
                            null,
                            failure.message ?: reservationFailure,
                        )
                    } catch (_: Throwable) {
                        return InstallOutcome(
                            UpstreamTerminalPhase.interrupted,
                            null,
                            reservationFailure,
                        )
                    }
                    runId != null && digest != null -> PersistentRun(runId, digest)
                    else -> null
                }
                if (!attempt.start(
                        requireNotNull(command),
                        resultId = identity?.id,
                        resultDigest = identity?.digest,
                        persistentTerminal = persistent,
                    )
                ) {
                    return preparedFailure(attempt)
                }
            }
            return follow(shell, attempt, onOutput)
        } finally {
            execution?.interrupt()
            runCatching { shell.close() }
        }
    }

    private suspend fun awaitReady(
        shell: InstallShell,
        attempt: UpstreamTerminalExecution,
        probe: String?,
        timeoutSeconds: Long,
        onOutput: (String) -> Unit,
    ): Boolean {
        if (!attempt.prepare(probe)) return false
        return try {
            withTimeoutOrNull(timeoutSeconds.seconds) {
                while (attempt.phase == UpstreamTerminalPhase.checking) {
                    val frame = shell.receive()
                    val text = frame.decodeToString()
                    onOutput(text)
                    attempt.acceptOutput(text)
                }
                true
            } ?: false
        } catch (_: Throwable) {
            false
        }
    }

    private suspend fun follow(
        shell: InstallShell,
        attempt: UpstreamTerminalExecution,
        onOutput: (String) -> Unit,
    ): InstallOutcome {
        while (attempt.phase != UpstreamTerminalPhase.exited &&
            attempt.phase != UpstreamTerminalPhase.interrupted
        ) {
            val waitingForStart = attempt.phase == UpstreamTerminalPhase.submitted
            val frame = try {
                withTimeoutOrNull(
                    if (waitingForStart) {
                        ShellTimings.Acknowledgment
                    } else {
                        ShellTimings.KeepAlive
                    },
                ) { shell.receive() }
            } catch (_: Throwable) {
                break
            }
            if (frame == null) {
                if (attempt.phase == UpstreamTerminalPhase.submitted) {
                    attempt.markUnconfirmed()
                }
                runCatching { shell.keepAlive() }
                continue
            }
            val text = frame.decodeToString()
            onOutput(text)
            attempt.acceptOutput(text)
        }
        if (attempt.phase == UpstreamTerminalPhase.exited) {
            val code = attempt.exitCode
            return InstallOutcome(
                UpstreamTerminalPhase.exited,
                code,
                if (code == 0) {
                    "Script finished — check the result."
                } else {
                    "Installer reported an error (exit code $code)."
                },
            )
        }
        val message = attempt.preparationFailure
            ?: "Installer connection lost. Any submitted installation may still be " +
            "running; nothing was resent."
        return InstallOutcome(UpstreamTerminalPhase.interrupted, null, message)
    }

    private fun preparedFailure(attempt: UpstreamTerminalExecution): InstallOutcome {
        val message = attempt.preparationFailure
            ?: "The shell did not respond. No installer command was sent. " +
            "Check the terminal and sign in if prompted, then try Install again."
        return InstallOutcome(UpstreamTerminalPhase.interrupted, null, message)
    }

    override suspend fun checkSavedResult(
        open: suspend () -> InstallShell,
        runId: String,
        digest: String,
        guestId: Int?,
    ): SavedResultOutcome {
        val shell = try {
            open()
        } catch (failure: ConnectionFailure) {
            return SavedResultOutcome(false, null, failure.message ?: readFailure)
        } catch (_: Throwable) {
            return SavedResultOutcome(false, null, readFailure)
        }
        val transcript = StringBuilder()
        var execution: UpstreamTerminalExecution? = null
        try {
            val attempt = UpstreamTerminalExecution(
                submit = { text -> runCatching { shell.sendText(text) }.isSuccess },
            )
            execution = attempt
            if (!awaitReady(shell, attempt, null, ShellTimings.Acknowledgment.inWholeSeconds) { }) {
                return SavedResultOutcome(false, null, readFailure)
            }
            if (!attempt.start(UpstreamResult.read(runId, digest, guestId))) {
                return SavedResultOutcome(false, null, readFailure)
            }
            val completed = try {
                withTimeoutOrNull(ShellTimings.SavedResult) {
                    while (attempt.phase != UpstreamTerminalPhase.exited &&
                        attempt.phase != UpstreamTerminalPhase.interrupted
                    ) {
                        val frame = shell.receive()
                        val text = frame.decodeToString()
                        transcript.append(text)
                        attempt.acceptOutput(text)
                    }
                    attempt.phase == UpstreamTerminalPhase.exited
                } ?: false
            } catch (_: Throwable) {
                false
            }
            if (!completed || attempt.exitCode != 0) {
                return SavedResultOutcome(false, null, readFailure)
            }
            val row = transcript.lineSequence()
                .map { it.trim().trim('\r') }
                .filter { it.startsWith("{") && it.endsWith("}") }
                .lastOrNull()
                ?: return SavedResultOutcome(false, null, readFailure)
            val code = try {
                UpstreamResult.parse(row, runId, digest)
            } catch (_: Throwable) {
                return SavedResultOutcome(false, null, readFailure)
            }
            return SavedResultOutcome(
                found = true,
                exitCode = code,
                message = when (code) {
                    null -> "The saved receipt says the script is still running. " +
                        "Reconnect to the installer session or check again later; nothing was resent."
                    0 -> "The saved receipt reports exit code 0. Check the target before " +
                        "marking this attempt reviewed."
                    else -> "The saved receipt reports exit code $code."
                },
            )
        } finally {
            execution?.interrupt()
            runCatching { shell.close() }
        }
    }

    companion object {
        private const val openFailure =
            "The node shell could not be opened. No installer command was sent."
        private const val reservationFailure =
            "The script attempt could not be recorded in secure storage. " +
                "No installer command was sent."
        private const val readFailure =
            "The saved command result is unavailable or does not match this attempt. " +
                "Inspect the target; nothing was resent."
    }
}
