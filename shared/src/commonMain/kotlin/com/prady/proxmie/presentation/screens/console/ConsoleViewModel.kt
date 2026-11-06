package com.prady.proxmie.presentation.screens.console

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.console.ConsoleRepository
import com.prady.proxmie.data.console.ConsoleSocket
import com.prady.proxmie.data.console.ConsoleSocketFactory
import com.prady.proxmie.data.console.ConsoleSocketFailure
import com.prady.proxmie.data.console.ConsoleSocketRequest
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.console.ConsoleFraming
import com.prady.proxmie.domain.console.ConsoleMode
import com.prady.proxmie.domain.console.ConsoleOutputCeiling
import com.prady.proxmie.domain.console.ConsoleProtocol
import com.prady.proxmie.domain.console.ConsoleSession
import com.prady.proxmie.domain.console.ConsoleTranscript
import com.prady.proxmie.domain.console.Utf8Stream
import com.prady.proxmie.domain.console.consoleBlockedReason
import com.prady.proxmie.domain.console.consoleModeFor
import com.prady.proxmie.domain.console.invalidConsole
import com.prady.proxmie.domain.console.unsupportedConsole
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.operations.GuestTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration.Companion.seconds

/** The visible life of one console attempt, matching Flutter's phases. */
enum class ConsolePhase { idle, checking, connecting, connected, ended, failed, unavailable }

val ConsolePhase.label: String
    get() = when (this) {
        ConsolePhase.idle -> "Not connected"
        ConsolePhase.checking -> "Checking this VM or LXC"
        ConsolePhase.connecting -> "Connecting"
        ConsolePhase.connected -> "Connected"
        ConsolePhase.ended -> "Session ended"
        ConsolePhase.failed -> "Could not start"
        ConsolePhase.unavailable -> "Console unavailable"
    }

/** Everything the console screen shows about the attempt itself. */
data class ConsoleUiState(
    val mode: ConsoleMode = ConsoleMode.terminal,
    val phase: ConsolePhase = ConsolePhase.idle,
    val failure: String? = null,
    val message: String? = null,
    val blockedReason: String? = null,
    val guestName: String? = null,
) {
    val active: Boolean
        get() = phase == ConsolePhase.checking ||
            phase == ConsolePhase.connecting ||
            phase == ConsolePhase.connected

    val canOpen: Boolean
        get() = blockedReason == null &&
            (phase == ConsolePhase.idle ||
                phase == ConsolePhase.ended ||
                phase == ConsolePhase.failed ||
                phase == ConsolePhase.unavailable)
}

/** The rendered terminal lines, versioned so the view scrolls on new output. */
data class ConsoleOutput(
    val lines: List<String> = emptyList(),
    val revision: Long = 0,
)

/**
 * Owns exactly one short-lived console session. It never polls, never keeps a
 * transcript after close, never persists a ticket and never replays input.
 *
 * The socket is the documented Proxmox termproxy channel: login first
 * (`user:ticket`), then the server's `OK`, then input/resize/keepalive frames.
 */
class ConsoleViewModel(
    private val console: ConsoleRepository,
    private val live: LiveConnectionController,
    private val sockets: ConsoleSocketFactory,
) : ViewModel() {

    private val _state = MutableStateFlow(ConsoleUiState())
    val state: StateFlow<ConsoleUiState> = _state.asStateFlow()

    private val _output = MutableStateFlow(ConsoleOutput())
    val output: StateFlow<ConsoleOutput> = _output.asStateFlow()

    private var guest: LiveGuest? = null
    private var fresh = false
    private var generation = 0
    private var opening = false
    private var written = 0
    private var socket: ConsoleSocket? = null
    private var reader: Job? = null
    private var keepAlive: Job? = null
    private var firstFrame: CompletableDeferred<ByteArray>? = null
    private var lastColumns = 0
    private var lastRows = 0
    private var transcript = ConsoleTranscript()
    private var decoder = Utf8Stream()

    init {
        // A reconnect or a connection change must update an idle console's
        // reason without ever touching a live session.
        viewModelScope.launch {
            live.state.collect { if (!_state.value.active) recompute() }
        }
    }

    /** Called by the screen whenever the guest or inventory freshness changes. */
    fun sync(guest: LiveGuest?, fresh: Boolean) {
        this.guest = guest
        this.fresh = fresh
        _state.update {
            it.copy(
                mode = guest?.let(::consoleModeFor) ?: it.mode,
                guestName = guest?.name ?: it.guestName,
            )
        }
        recompute()
    }

    private fun recompute() {
        val current = _state.value
        if (current.active) return
        val liveState = live.state.value
        val mode = guest?.let(::consoleModeFor) ?: current.mode
        val reason = consoleBlockedReason(
            guest = guest,
            fresh = fresh,
            ownedConnectionId = liveState.saved?.id,
            connected = liveState.connected,
            verification = liveState.verification,
            mode = mode,
        )
        _state.value = current.copy(mode = mode, blockedReason = reason)
    }

    /**
     * Asks the server for a fresh ticket, dials the socket and completes the
     * termproxy login. Every attempt starts from nothing: no ticket, port or
     * byte is reused after a close or a failure.
     */
    fun open(guest: LiveGuest) {
        if (opening || _state.value.active) return
        sync(guest, fresh)
        val liveState = live.state.value
        val verification = liveState.verification ?: return
        val token = live.activeSession ?: return
        val certificate = live.activeCertificate ?: return
        val mode = consoleModeFor(guest)
        if (_state.value.blockedReason != null) return
        val target = GuestTarget.fromGuest(guest)
        opening = true
        val generation = ++this.generation
        transcript = ConsoleTranscript()
        decoder = Utf8Stream()
        written = 0
        lastColumns = 0
        lastRows = 0
        _output.value = ConsoleOutput()
        _state.value = _state.value.copy(
            mode = mode,
            phase = ConsolePhase.checking,
            failure = null,
            message = null,
            blockedReason = null,
            guestName = guest.name,
        )
        viewModelScope.launch {
            try {
                val session = withTimeout(CONNECT_TIMEOUT) {
                    console.openGuest(
                        ServerAddress.parse(verification.activeUrl),
                        token,
                        certificate,
                        target,
                        mode,
                    )
                }
                if (!current(generation, verification)) return@launch
                if (mode == ConsoleMode.graphical) throw unsupportedConsole
                if (!session.usableAt(nowInstant())) throw ticketExpired
                _state.value = _state.value.copy(phase = ConsolePhase.connecting)
                val request = ConsoleSocketRequest(
                    url = ConsoleProtocol.socketUrl(verification.activeUrl, session),
                    headers = ConsoleProtocol.handshakeHeaders(
                        token,
                        verification.activeUrl,
                    ),
                )
                val dialed = withTimeout(CONNECT_TIMEOUT) { sockets.open(request, certificate) }
                if (!current(generation, verification)) {
                    runCatching { dialed.close() }
                    return@launch
                }
                socket = dialed
                val first = CompletableDeferred<ByteArray>()
                firstFrame = first
                reader = viewModelScope.launch { readFrames(generation, dialed, first) }
                val user = session.user ?: throw invalidConsole
                // termproxy expects the login before it answers OK; waiting
                // first would let the server give up on a silent channel.
                dialed.send(ConsoleFraming.login(user, session.ticket))
                val frame = withTimeout(HANDSHAKE_TIMEOUT) { first.await() }
                val handshake = ConsoleFraming.handshake(frame)
                if (!handshake.connected) throw unsupportedConsole
                if (!current(generation, verification)) return@launch
                _state.value = _state.value.copy(phase = ConsolePhase.connected)
                if (handshake.rest.isNotEmpty()) emit(generation, handshake.rest)
                startKeepAlive(generation)
            } catch (e: TimeoutCancellationException) {
                fail(
                    generation,
                    ConnectionFailure(
                        ConnectionProblem.unreachable,
                        "The console did not answer in time. Check the server and try again.",
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: ConsoleSocketFailure) {
                fail(generation, e.failure)
            } catch (e: ConnectionFailure) {
                fail(generation, e)
            } catch (_: Throwable) {
                fail(generation, ticketExpired)
            } finally {
                opening = false
            }
        }
    }

    private suspend fun readFrames(
        generation: Int,
        socket: ConsoleSocket,
        first: CompletableDeferred<ByteArray>,
    ) {
        try {
            socket.incoming.collect { frame ->
                if (generation != this.generation) return@collect
                if (!first.isCompleted) {
                    first.complete(frame)
                    return@collect
                }
                emit(generation, frame)
            }
            ended(generation, "The console session ended on the server.")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            ended(
                generation,
                "The console connection was interrupted. Reopen it to continue; " +
                    "nothing was resent.",
            )
        }
    }

    private fun startKeepAlive(generation: Int) {
        keepAlive?.cancel()
        keepAlive = viewModelScope.launch {
            while (true) {
                delay(KEEP_ALIVE)
                if (generation != this@ConsoleViewModel.generation) return@launch
                if (_state.value.phase != ConsolePhase.connected) return@launch
                runCatching { socket?.send(ConsoleFraming.keepAlive) }
            }
        }
    }

    private fun emit(generation: Int, bytes: ByteArray) {
        if (generation != this.generation || bytes.isEmpty()) return
        written += bytes.size
        if (written > ConsoleOutputCeiling) {
            ended(
                generation,
                "This console produced more output than Proxmie keeps in one session, " +
                    "so it was closed. Open it again for a fresh one.",
            )
            return
        }
        val text = decoder.append(bytes)
        if (text.isEmpty()) return
        if (!transcript.append(text)) return
        _output.value = ConsoleOutput(
            lines = transcript.lines,
            revision = _output.value.revision + 1,
        )
    }

    private fun fail(generation: Int, failure: ConnectionFailure) {
        if (generation != this.generation) return
        this.generation++
        teardown()
        val phase = when (failure.problem) {
            ConnectionProblem.unsupported -> ConsolePhase.unavailable
            ConnectionProblem.cancelled -> ConsolePhase.idle
            else -> ConsolePhase.failed
        }
        _state.value = _state.value.copy(
            phase = phase,
            failure = failure.message,
            message = null,
            blockedReason = null,
        )
    }

    private fun ended(generation: Int, message: String) {
        if (generation != this.generation) return
        this.generation++
        teardown()
        _state.value = _state.value.copy(
            phase = ConsolePhase.ended,
            message = message,
            failure = null,
        )
    }

    private fun teardown() {
        reader?.cancel()
        reader = null
        keepAlive?.cancel()
        keepAlive = null
        firstFrame = null
        val closing = socket
        socket = null
        if (closing != null) {
            viewModelScope.launch { runCatching { closing.close() } }
        }
    }

    private fun current(generation: Int, verification: ConnectionVerification): Boolean =
        generation == this.generation && live.state.value.verification === verification

    /** Explicit user input only. Nothing is ever sent automatically. */
    fun sendText(text: String): Boolean {
        if (text.isEmpty()) return false
        if (_state.value.mode != ConsoleMode.terminal) return false
        if (_state.value.phase != ConsolePhase.connected) return false
        val open = socket ?: return false
        viewModelScope.launch { runCatching { open.send(ConsoleFraming.input(text)) } }
        return true
    }

    /** Reports the terminal size; duplicates are dropped, invalid sizes refused. */
    fun resize(columns: Int, rows: Int) {
        if (columns !in 1..1000 || rows !in 1..1000) return
        if (_state.value.mode != ConsoleMode.terminal) return
        if (_state.value.phase != ConsolePhase.connected) return
        if (columns == lastColumns && rows == lastRows) return
        lastColumns = columns
        lastRows = rows
        val open = socket ?: return
        viewModelScope.launch { runCatching { open.send(ConsoleFraming.resize(columns, rows)) } }
    }

    /** Ends the session on purpose. The next Open asks for a fresh ticket. */
    fun close() {
        if (!_state.value.active) return
        generation++
        teardown()
        _state.value = _state.value.copy(
            phase = ConsolePhase.ended,
            message = "You closed this console. Open it again for a new session.",
            failure = null,
        )
    }

    private companion object {
        val CONNECT_TIMEOUT = 15.seconds
        val HANDSHAKE_TIMEOUT = 15.seconds
        val KEEP_ALIVE = 30.seconds
    }
}

private val ticketExpired = ConnectionFailure(
    ConnectionProblem.response,
    "The console ticket expired before it could be used. Reopen the console for a fresh one.",
)
