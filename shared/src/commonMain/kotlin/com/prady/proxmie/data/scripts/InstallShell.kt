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
import com.prady.proxmie.domain.scripts.InstallPlan
import com.prady.proxmie.domain.scripts.UpstreamTerminalExecution
import com.prady.proxmie.domain.scripts.UpstreamTerminalPhase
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
                    // A closed or failed socket is reported to the runner by the
                    // closed channel; the attempt is never replayed.
                } finally {
                    frames.close()
                }
            }
            val first = try {
                withTimeout(HANDSHAKE_TIMEOUT) { frames.receive() }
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

    companion object {
        private val HANDSHAKE_TIMEOUT = 15.seconds
    }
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

/**
 * Drives one Community Scripts attempt through the node shell. The command is
 * sent once, only after the shell acknowledged readiness, and no input is
 * replayed on a timeout, drop or failure.
 */
interface InstallRunner {
    suspend fun run(
        open: suspend () -> InstallShell,
        command: String,
        onPhase: (UpstreamTerminalPhase) -> Unit,
        onOutput: (String) -> Unit,
    ): InstallOutcome
}

class CommunityScriptInstallRunner : InstallRunner {

    override suspend fun run(
        open: suspend () -> InstallShell,
        command: String,
        onPhase: (UpstreamTerminalPhase) -> Unit,
        onOutput: (String) -> Unit,
    ): InstallOutcome {
        val shell = try {
            open()
        } catch (failure: ConnectionFailure) {
            onPhase(UpstreamTerminalPhase.interrupted)
            return InstallOutcome(
                phase = UpstreamTerminalPhase.interrupted,
                exitCode = null,
                message = failure.message ?: openFailure,
            )
        } catch (error: Throwable) {
            onPhase(UpstreamTerminalPhase.interrupted)
            return InstallOutcome(
                phase = UpstreamTerminalPhase.interrupted,
                exitCode = null,
                message = openFailure,
            )
        }

        var execution: UpstreamTerminalExecution? = null
        try {
            val attempt = UpstreamTerminalExecution(
                submit = { text -> runCatching { shell.sendText(text) }.isSuccess },
                onChange = onPhase,
            )
            execution = attempt
            if (!attempt.prepare()) return interrupted()

            val ready = try {
                withTimeoutOrNull(ACKNOWLEDGMENT_TIMEOUT) {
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
            if (!ready || attempt.phase != UpstreamTerminalPhase.ready) {
                attempt.interrupt()
                return InstallOutcome(
                    phase = UpstreamTerminalPhase.interrupted,
                    exitCode = null,
                    message = "The shell did not respond. No installer command was sent. " +
                        "Check the terminal and sign in if prompted, then try Install again.",
                )
            }

            if (!attempt.start(command)) return interrupted()

            while (attempt.phase != UpstreamTerminalPhase.exited &&
                attempt.phase != UpstreamTerminalPhase.interrupted
            ) {
                val waitingForStart = attempt.phase == UpstreamTerminalPhase.submitted
                val frame = try {
                    withTimeoutOrNull(
                        if (waitingForStart) ACKNOWLEDGMENT_TIMEOUT else KEEP_ALIVE_INTERVAL,
                    ) { shell.receive() }
                } catch (_: Throwable) {
                    break
                }
                if (frame == null) {
                    // The timeout itself is the missing-acknowledgment signal.
                    // The installer may still be running; no input is replayed.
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
                    phase = UpstreamTerminalPhase.exited,
                    exitCode = code,
                    message = if (code == 0) {
                        "Script finished — check the result."
                    } else {
                        "Installer reported an error (exit code $code)."
                    },
                )
            }
            return InstallOutcome(
                phase = UpstreamTerminalPhase.interrupted,
                exitCode = null,
                message = "Installer connection lost. Any submitted installation may still " +
                    "be running; nothing was resent.",
            )
        } finally {
            execution?.interrupt()
            runCatching { shell.close() }
        }
    }

    private fun interrupted() = InstallOutcome(
        phase = UpstreamTerminalPhase.interrupted,
        exitCode = null,
        message = "Installer was interrupted before it could start. No installer command " +
            "was sent.",
    )

    companion object {
        private val ACKNOWLEDGMENT_TIMEOUT = 15.seconds
        private val KEEP_ALIVE_INTERVAL = 30.seconds
        private const val openFailure =
            "The node shell could not be opened. No installer command was sent."
    }
}
