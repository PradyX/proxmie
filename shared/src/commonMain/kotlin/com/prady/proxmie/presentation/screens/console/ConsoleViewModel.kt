package com.prady.proxmie.presentation.screens.console

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.core.network.plainHostOf
import com.prady.proxmie.data.console.ConsoleRepository
import com.prady.proxmie.data.console.ConsoleSocket
import com.prady.proxmie.data.console.ConsoleSocketFactory
import com.prady.proxmie.data.console.ConsoleSocketFailure
import com.prady.proxmie.data.console.ConsoleSocketRequest
import com.prady.proxmie.data.console.RfbClient
import com.prady.proxmie.data.console.SpiceCallbacks
import com.prady.proxmie.data.console.SpiceChannelClient
import com.prady.proxmie.data.console.SpiceConnectionInfo
import com.prady.proxmie.data.console.SpiceLinkClient
import com.prady.proxmie.data.console.SpiceSession
import com.prady.proxmie.data.console.SpiceSessionOpener
import com.prady.proxmie.data.console.spiceLinkEngine
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.console.ConsoleFraming
import com.prady.proxmie.domain.console.ConsoleMode
import com.prady.proxmie.domain.console.ConsoleOutputCeiling
import com.prady.proxmie.domain.console.ConsoleProtocol
import com.prady.proxmie.domain.console.ConsoleSession
import com.prady.proxmie.domain.console.ConsoleTranscript
import com.prady.proxmie.domain.console.RfbFramebuffer
import com.prady.proxmie.domain.console.RfbKeys
import com.prady.proxmie.domain.console.SpiceCursorState
import com.prady.proxmie.domain.console.SpiceLink
import com.prady.proxmie.domain.console.SpiceLinker
import com.prady.proxmie.domain.console.SpiceTicket
import com.prady.proxmie.domain.console.Utf8Stream
import com.prady.proxmie.domain.console.consoleBlockedReason
import com.prady.proxmie.domain.console.consoleModeFor
import com.prady.proxmie.domain.console.spiceConnectionChanged
import com.prady.proxmie.domain.console.spiceEndpointTimeout
import com.prady.proxmie.domain.console.spiceLinkTimeout
import com.prady.proxmie.domain.console.spiceTicketEncryptor
import com.prady.proxmie.domain.console.invalidConsole
import com.prady.proxmie.domain.console.unsupportedConsole
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.operations.GuestTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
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

/** The live VM picture, versioned so the surface repaints only when it changed. */
data class RfbDisplay(
    val framebuffer: RfbFramebuffer,
    val revision: Long,
    val width: Int,
    val height: Int,
)

/**
 * The SPICE endpoint's life on this screen: the ticket, the proven tunnel, and
 * then the channels that carry a picture. A session that fails leaves the VNC
 * console untouched and available.
 */
enum class SpicePhase { idle, checking, ready, linking, linked, opening, streaming, ended, failed }

/**
 * The VM's SPICE endpoint, as the server reports it. The ticket password is
 * deliberately not part of this state: it never reaches the screen.
 */
data class SpiceUiState(
    val phase: SpicePhase = SpicePhase.idle,
    val endpoint: String? = null,
    val tls: Boolean = false,
    val subject: String? = null,
    val link: SpiceLink? = null,
    val failure: String? = null,
    /** Something this build skipped, stated once instead of guessing. */
    val note: String? = null,
    val cursor: SpiceCursorState? = null,
    val sessionId: Int? = null,
    val mouseAbsolute: Boolean = false,
) {
    val canCheck: Boolean
        get() = phase == SpicePhase.idle ||
            phase == SpicePhase.ready ||
            phase == SpicePhase.failed ||
            phase == SpicePhase.linked ||
            phase == SpicePhase.ended

    val canLink: Boolean get() = phase == SpicePhase.ready || phase == SpicePhase.linked

    val streaming: Boolean get() = phase == SpicePhase.streaming

    val active: Boolean get() = phase == SpicePhase.opening || phase == SpicePhase.streaming
}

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
    private val links: SpiceLinker = SpiceLinkClient(spiceLinkEngine()),
    private val spiceSessions: SpiceSessionOpener = SpiceChannelClient(
        SpiceLinkClient(spiceLinkEngine()),
        spiceTicketEncryptor(),
    ),
) : ViewModel() {

    private val _state = MutableStateFlow(ConsoleUiState())
    val state: StateFlow<ConsoleUiState> = _state.asStateFlow()

    private val _output = MutableStateFlow(ConsoleOutput())
    val output: StateFlow<ConsoleOutput> = _output.asStateFlow()

    private val _display = MutableStateFlow<RfbDisplay?>(null)
    val display: StateFlow<RfbDisplay?> = _display.asStateFlow()

    private val _spice = MutableStateFlow(SpiceUiState())
    val spice: StateFlow<SpiceUiState> = _spice.asStateFlow()

    private var guest: LiveGuest? = null
    // Held only long enough to test the link; never copied into UI state.
    private var ticket: SpiceTicket? = null
    // A ticket belongs to the connection it was read on; linking checks identity.
    private var spiceVerification: ConnectionVerification? = null
    private var spiceConnectionId: String? = null
    // The live SPICE channels, held only while they stream a picture.
    private var spiceSession: SpiceSession? = null
    private var spiceJob: Job? = null
    private var pendingSpiceOpen = false
    private var fresh = false
    private var generation = 0
    private var opening = false
    private var written = 0
    private var socket: ConsoleSocket? = null
    private var reader: Job? = null
    private var keepAlive: Job? = null
    private var writer: Job? = null
    private var connectedWatchdog: Job? = null
    private var rfb: RfbClient? = null
    private var outbound: Channel<ByteArray>? = null
    private var firstFrame: CompletableDeferred<ByteArray>? = null
    private var lastColumns = 0
    private var lastRows = 0
    private var transcript = ConsoleTranscript()
    private var decoder = Utf8Stream()
    private var activeVerification: ConnectionVerification? = null
    private var activeConnectionId: String? = null

    init {
        // A reconnect or a connection change updates an idle console's reason.
        // An active session is bound to the exact verified connection it was
        // opened with; if that identity changes, the stream is closed rather
        // than left running against a server the app no longer owns.
        viewModelScope.launch {
            live.state.collect { current ->
                if (!_state.value.active) {
                    recompute()
                    return@collect
                }
                val expected = activeVerification ?: return@collect
                if (current.verification !== expected ||
                    current.saved?.id != activeConnectionId
                ) {
                    connectionChanged()
                }
            }
        }
    }

    /** Called by the screen whenever the guest or inventory freshness changes. */
    fun sync(guest: LiveGuest?, fresh: Boolean) {
        // An endpoint belongs to one guest; moving to another drops it.
        if (this.guest?.key != guest?.key) {
            closeSpiceSession(message = null)
            dropSpiceTicket()
            _spice.value = SpiceUiState()
        }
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

    /**
     * Asks the server for this VM's SPICE endpoint. The answer is validated and
     * kept only as host:port plus its TLS subject: the embedded SPICE display is
     * not built yet, so nothing dials it and nothing is handed to another app.
     */
    fun checkSpice() {
        if (!_spice.value.canCheck) return
        val guest = guest ?: return
        if (guest.kind != GuestKind.vm) return
        val liveState = live.state.value
        val verification = liveState.verification ?: return
        val token = live.activeSession ?: return
        val certificate = live.activeCertificate ?: return
        if (_state.value.blockedReason != null) return
        dropSpiceTicket()
        _spice.value = SpiceUiState(phase = SpicePhase.checking)
        viewModelScope.launch {
            try {
                val ticket = withTimeout(CONNECT_TIMEOUT) {
                    console.spiceTicket(
                        ServerAddress.parse(verification.activeUrl),
                        token,
                        certificate,
                        GuestTarget.fromGuest(guest),
                        verification.activeUrl,
                    )
                }
                this@ConsoleViewModel.ticket = ticket
                spiceVerification = verification
                spiceConnectionId = liveState.saved?.id
                _spice.value = SpiceUiState(
                    phase = SpicePhase.ready,
                    endpoint = ticket.endpoint,
                    tls = ticket.tls,
                    subject = ticket.hostSubject,
                )
                if (pendingSpiceOpen) {
                    pendingSpiceOpen = false
                    beginSpice()
                }
            } catch (timeout: TimeoutCancellationException) {
                pendingSpiceOpen = false
                dropSpiceTicket()
                _spice.value = SpiceUiState(
                    phase = SpicePhase.failed,
                    failure = spiceFailure(spiceEndpointTimeout),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                pendingSpiceOpen = false
                dropSpiceTicket()
                _spice.value = SpiceUiState(
                    phase = SpicePhase.failed,
                    failure = spiceFailure(failure),
                )
            }
        }
    }

    /**
     * Opens the VM's SPICE display: endpoint, channels and first frame, or a
     * named reason beside the still-working VNC console. One tap, because the
     * user asked for the display, not for three separate checks.
     */
    fun openSpice() {
        val phase = _spice.value.phase
        if (phase == SpicePhase.checking ||
            phase == SpicePhase.linking ||
            phase == SpicePhase.opening ||
            phase == SpicePhase.streaming
        ) {
            return
        }
        if (guest?.kind != GuestKind.vm) return
        if (_state.value.blockedReason != null) return
        if (ticket != null && (phase == SpicePhase.ready || phase == SpicePhase.linked)) {
            beginSpice()
            return
        }
        pendingSpiceOpen = true
        checkSpice()
    }

    /** Ends the SPICE picture; the VNC console becomes the next Open console. */
    fun closeSpice() {
        if (!_spice.value.active) return
        generation++
        closeSpiceSession(message = null)
        // The last SPICE frame belongs to a session that no longer exists, so it
        // is dropped rather than left as a picture the user could mistake for live.
        _display.value = null
        _spice.value = _spice.value.copy(phase = SpicePhase.ended, cursor = null)
        _state.value = _state.value.copy(
            phase = ConsolePhase.ended,
            message = "You closed the SPICE session. The VNC console is one tap away.",
            failure = null,
        )
    }

    /**
     * Starts the channels for the ticket already read. Nothing is dialled twice:
     * every channel reuses the verified spiceproxy tunnel and the same ticket.
     */
    private fun beginSpice() {
        val ticket = ticket ?: return
        if (!_spice.value.canLink) return
        val verification = spiceVerification ?: return
        val liveState = live.state.value
        if (liveState.verification !== verification || liveState.saved?.id != spiceConnectionId) {
            dropSpiceTicket()
            _spice.value = SpiceUiState(
                phase = SpicePhase.failed,
                failure = spiceFailure(spiceConnectionChanged),
            )
            return
        }
        val currentGuest = guest ?: return
        if (currentGuest.kind != GuestKind.vm) return
        // One picture at a time: a VNC session is closed before SPICE starts, so
        // the two streams never fight over the same framebuffer.
        generation++
        teardown()
        closeSpiceSession(message = null)
        _state.value = _state.value.copy(
            mode = ConsoleMode.graphical,
            phase = ConsolePhase.connecting,
            failure = null,
            message = null,
            blockedReason = null,
            guestName = currentGuest.name,
        )
        _spice.value = _spice.value.copy(
            phase = SpicePhase.opening,
            failure = null,
            note = null,
            cursor = null,
        )
        val generation = this.generation
        val proxyHost = plainHostOf(verification.activeUrl)
        var opened: SpiceSession? = null
        val callbacks = SpiceCallbacks(
            connected = { info ->
                if (generation == this.generation) spiceConnected(generation, info)
            },
            display = { if (generation == this.generation) publishDisplay(generation) },
            cursor = { state ->
                if (generation == this.generation) {
                    _spice.value = _spice.value.copy(cursor = state)
                }
            },
            note = { text ->
                if (generation == this.generation) {
                    _spice.value = _spice.value.copy(note = text)
                }
            },
            ended = { message ->
                if (generation == this.generation) spiceEnded(generation, message)
            },
            failed = { failure ->
                if (generation == this.generation) spiceFailed(generation, failure)
            },
        )
        spiceJob = viewModelScope.launch {
            val scope = this
            try {
                val session = withTimeout(CONNECT_TIMEOUT) {
                    spiceSessions.open(ticket, proxyHost, scope, callbacks)
                }
                opened = session
                if (generation != this@ConsoleViewModel.generation) {
                    runCatching { session.close() }
                    return@launch
                }
                spiceSession = session
                publishDisplay(generation)
            } catch (timeout: TimeoutCancellationException) {
                opened?.let { runCatching { it.close() } }
                spiceFailed(
                    generation,
                    ConnectionFailure(
                        ConnectionProblem.unreachable,
                        "The SPICE display did not start in time. The VNC console is still " +
                            "available.",
                    ),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ConnectionFailure) {
                opened?.let { runCatching { it.close() } }
                spiceFailed(generation, failure)
            } catch (_: Throwable) {
                opened?.let { runCatching { it.close() } }
                spiceFailed(
                    generation,
                    ConnectionFailure(
                        ConnectionProblem.response,
                        "The SPICE display could not start. The VNC console is still available.",
                    ),
                )
            }
        }
    }

    private fun spiceConnected(generation: Int, info: SpiceConnectionInfo) {
        if (generation != this.generation) return
        _spice.value = _spice.value.copy(
            phase = SpicePhase.streaming,
            failure = null,
            sessionId = info.sessionId,
            mouseAbsolute = info.mouseAbsolute,
        )
        _state.value = _state.value.copy(
            phase = ConsolePhase.connected,
            failure = null,
            message = null,
        )
    }

    private fun spiceFailed(generation: Int, failure: ConnectionFailure) {
        if (generation != this.generation) return
        this.generation++
        closeSpiceSession(message = null)
        _display.value = null
        _spice.value = _spice.value.copy(
            phase = SpicePhase.failed,
            failure = failure.message,
            cursor = null,
        )
        _state.value = _state.value.copy(
            phase = ConsolePhase.failed,
            failure = failure.message,
            message = null,
        )
    }

    private fun spiceEnded(generation: Int, message: String) {
        if (generation != this.generation) return
        this.generation++
        closeSpiceSession(message = null)
        _display.value = null
        _spice.value = _spice.value.copy(phase = SpicePhase.ended, cursor = null)
        _state.value = _state.value.copy(
            phase = ConsolePhase.ended,
            message = message,
            failure = null,
        )
    }

    /** Closes the channels and the work that reads them, leaving the ticket alone. */
    private fun closeSpiceSession(message: String?) {
        spiceJob?.cancel()
        spiceJob = null
        val session = spiceSession
        spiceSession = null
        if (session != null) viewModelScope.launch { runCatching { session.close() } }
        if (message != null) {
            _spice.value = _spice.value.copy(phase = SpicePhase.ended, failure = null)
        }
    }

    /**
     * Tests the path the ticket describes: CONNECT to the node's spiceproxy,
     * TLS on that tunnel, and the certificate against the ticket's subject.
     * The link is closed afterwards because no SPICE channel is opened yet.
     */
    fun linkSpice() {
        val ticket = ticket ?: return
        if (!_spice.value.canLink) return
        // The ticket, its proxy and its subject belong to one verified
        // connection. If that identity moved, nothing from this ticket is used.
        val verification = spiceVerification
        val liveState = live.state.value
        if (verification == null ||
            liveState.verification !== verification ||
            liveState.saved?.id != spiceConnectionId
        ) {
            dropSpiceTicket()
            _spice.value = SpiceUiState(
                phase = SpicePhase.failed,
                failure = spiceFailure(spiceConnectionChanged),
            )
            return
        }
        val proxyHost = plainHostOf(verification.activeUrl)
        _spice.value = _spice.value.copy(
            phase = SpicePhase.linking,
            link = null,
            failure = null,
        )
        viewModelScope.launch {
            try {
                val link = withTimeout(CONNECT_TIMEOUT) { links.establish(ticket, proxyHost) }
                // A Clear or a new check while this ran leaves the link alone.
                if (_spice.value.phase != SpicePhase.linking) return@launch
                _spice.value = _spice.value.copy(
                    phase = SpicePhase.linked,
                    link = link,
                    failure = null,
                )
            } catch (timeout: TimeoutCancellationException) {
                if (_spice.value.phase != SpicePhase.linking) return@launch
                _spice.value = _spice.value.copy(
                    phase = SpicePhase.failed,
                    link = null,
                    failure = spiceFailure(spiceLinkTimeout),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (_spice.value.phase != SpicePhase.linking) return@launch
                _spice.value = _spice.value.copy(
                    phase = SpicePhase.failed,
                    link = null,
                    failure = spiceFailure(failure),
                )
            }
        }
    }

    /** Drops the endpoint this screen asked for. */
    fun clearSpice() {
        dropSpiceTicket()
        _spice.value = SpiceUiState()
    }

    private fun dropSpiceTicket() {
        ticket = null
        spiceVerification = null
        spiceConnectionId = null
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
        activeVerification = verification
        activeConnectionId = liveState.saved?.id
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
                if (mode == ConsoleMode.graphical) {
                    startDisplay(generation, dialed, session)
                } else {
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
                }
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

    /**
     * A VM display speaks RFB over the same socket and never gets the terminal
     * login. The client owns pixel decoding; this view model owns the socket and
     * the writer that keeps the client's replies ordered.
     */
    private fun startDisplay(generation: Int, dialed: ConsoleSocket, session: ConsoleSession) {
        val channel = Channel<ByteArray>(Channel.UNLIMITED)
        outbound = channel
        writer = viewModelScope.launch {
            for (bytes in channel) {
                if (generation != this@ConsoleViewModel.generation) return@launch
                try {
                    dialed.send(bytes)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    ended(
                        generation,
                        "The console connection was interrupted. Reopen it to continue; " +
                            "nothing was resent.",
                    )
                    return@launch
                }
            }
        }
        val client = RfbClient(
            password = session.password,
            outgoing = { bytes -> channel.trySend(bytes) },
            ready = {
                if (generation == this.generation) {
                    publishDisplay(generation)
                    _state.value = _state.value.copy(
                        phase = ConsolePhase.connected,
                        failure = null,
                        message = null,
                    )
                }
            },
            failed = { failure -> fail(generation, failure) },
            updated = { publishDisplay(generation) },
        )
        rfb = client
        reader = viewModelScope.launch { readDisplayFrames(generation, dialed, client) }
        connectedWatchdog = viewModelScope.launch {
            delay(HANDSHAKE_TIMEOUT)
            if (generation == this@ConsoleViewModel.generation &&
                _state.value.phase != ConsolePhase.connected
            ) {
                fail(
                    generation,
                    ConnectionFailure(
                        ConnectionProblem.response,
                        "The VM display did not start in time. It may be disabled for this " +
                            "VM or blocked by your sign-in.",
                    ),
                )
            }
        }
    }

    private suspend fun readDisplayFrames(
        generation: Int,
        socket: ConsoleSocket,
        client: RfbClient,
    ) {
        try {
            socket.incoming.collect { frame ->
                if (generation != this.generation) return@collect
                client.write(frame)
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

    private fun publishDisplay(generation: Int) {
        if (generation != this.generation) return
        val framebuffer = rfb?.display ?: spiceSession?.display?.framebuffer ?: return
        _display.value = RfbDisplay(
            framebuffer = framebuffer,
            revision = framebuffer.revision,
            width = framebuffer.width,
            height = framebuffer.height,
        )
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

    /** A live socket belongs to one connection; a different one must not use it. */
    private fun connectionChanged() {
        if (!_state.value.active) return
        generation++
        teardown()
        closeSpiceSession(message = null)
        if (_spice.value.active) {
            _spice.value = _spice.value.copy(phase = SpicePhase.ended, cursor = null)
        }
        _state.value = _state.value.copy(
            phase = ConsolePhase.ended,
            message = "This console closed because the connection changed. " +
                "Open it again for a new session.",
            failure = null,
        )
    }

    private fun teardown() {
        activeVerification = null
        activeConnectionId = null
        reader?.cancel()
        reader = null
        keepAlive?.cancel()
        keepAlive = null
        connectedWatchdog?.cancel()
        connectedWatchdog = null
        firstFrame = null
        rfb?.dispose()
        rfb = null
        outbound?.close()
        outbound = null
        writer?.cancel()
        writer = null
        _display.value = null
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

    /** Absolute pointer position and button mask for a VM display. */
    fun pointer(x: Int, y: Int, buttons: Int) {
        if (!displayReady()) return
        val spice = spiceStream()
        if (spice != null) {
            spice.pointer(x, y, buttons)
        } else {
            rfb?.pointer(x, y, buttons)
        }
    }

    /** One wheel notch at the guest's last pointer position. */
    fun scroll(up: Boolean) {
        if (!displayReady()) return
        val spice = spiceStream()
        if (spice != null) {
            spice.scroll(up)
        } else {
            rfb?.scroll(up)
        }
    }

    /** One named key, pressed or released, for the surface's key bar. */
    fun sendKey(keysym: Int, down: Boolean) {
        if (!displayReady()) return
        val spice = spiceStream()
        if (spice != null) {
            spice.key(keysym, down)
        } else {
            rfb?.key(keysym, down)
        }
    }

    /** A complete press-and-release for one named key. */
    fun tapKey(keysym: Int) {
        if (!displayReady()) return
        val spice = spiceStream()
        if (spice != null) {
            spice.key(keysym, true)
            spice.key(keysym, false)
            return
        }
        val client = rfb ?: return
        client.key(keysym, true)
        client.key(keysym, false)
    }

    /** A right-button click at the guest's last pointer position. */
    fun rightClick() {
        if (!displayReady()) return
        val spice = spiceStream()
        if (spice != null) {
            spice.rightClick()
        } else {
            rfb?.click(2)
        }
    }

    /** Reviewed text sent as individual key presses; nothing is kept. */
    fun typeText(text: String): Boolean {
        if (text.isEmpty() || !displayReady()) return false
        val spice = spiceStream()
        if (spice != null) {
            var sent = false
            for (character in text) {
                if (spice.character(character.code)) sent = true
            }
            return sent
        }
        val client = rfb ?: return false
        for (character in text) {
            val keysym = RfbKeys.keysymForCharacter(character.code) ?: continue
            client.key(keysym, true)
            client.key(keysym, false)
        }
        return true
    }

    /** The SPICE session only while it is actually streaming a picture. */
    private fun spiceStream(): SpiceSession? =
        spiceSession?.takeIf { _spice.value.phase == SpicePhase.streaming }

    private fun displayReady(): Boolean =
        _state.value.mode == ConsoleMode.graphical &&
            _state.value.phase == ConsolePhase.connected &&
            (rfb != null || spiceStream() != null)

    /** Ends the session on purpose. The next Open asks for a fresh ticket. */
    fun close() {
        if (!_state.value.active) return
        generation++
        teardown()
        closeSpiceSession(message = null)
        if (_spice.value.active) {
            _spice.value = _spice.value.copy(phase = SpicePhase.ended, cursor = null)
        }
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

/**
 * Turns a failed SPICE attempt into copy that names what was seen. A status is
 * reported as a status: HTTP 500 is Proxmox's usual answer for a VM without a
 * SPICE-compatible display, but the server uses it for other errors too, so the
 * screen does not assert a cause it was not told.
 */
internal fun spiceFailure(failure: Exception): String {
    val status = (failure as? ConnectionFailure)?.httpStatus
    if (status == 500) {
        return "The server refused the SPICE request (HTTP 500). Proxmox answers 500 when a VM " +
            "has no SPICE-compatible display (qxl or virtio), but it reports other server " +
            "errors the same way, so the status alone does not name the cause."
    }
    if (status != null) {
        return "The server refused the SPICE request (HTTP $status)."
    }
    return (failure as? ConnectionFailure)?.message
        ?: failure.message
        ?: "The server did not return a SPICE endpoint."
}

private val ticketExpired = ConnectionFailure(
    ConnectionProblem.response,
    "The console ticket expired before it could be used. Reopen the console for a fresh one.",
)
