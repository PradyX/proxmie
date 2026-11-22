package com.prady.proxmie.data.console

import com.prady.proxmie.domain.console.SpiceBody
import com.prady.proxmie.domain.console.SpiceCursorChannel
import com.prady.proxmie.domain.console.SpiceCursorState
import com.prady.proxmie.domain.console.SpiceDisplay
import com.prady.proxmie.domain.console.SpiceFrame
import com.prady.proxmie.domain.console.SpiceFrameQueue
import com.prady.proxmie.domain.console.SpiceLinkInit
import com.prady.proxmie.domain.console.SpiceProtocol
import com.prady.proxmie.domain.console.SpiceScanCodes
import com.prady.proxmie.domain.console.SpiceTicket
import com.prady.proxmie.domain.console.SpiceTicketEncryptor
import com.prady.proxmie.domain.console.spiceHandshakeBroken
import com.prady.proxmie.domain.console.spiceLinkRefused
import com.prady.proxmie.domain.console.spiceTicketEncryptor
import com.prady.proxmie.domain.console.spiceTicketPlatformGap
import com.prady.proxmie.domain.console.spiceTicketRejected
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.withTimeout

/**
 * One verified, TLS-wrapped tunnel to the node's spiceproxy. SPICE opens a
 * separate tunnelled connection per channel, so this is called once for each
 * of main, display, inputs and cursor with the same two-minute ticket.
 */
fun interface SpiceTunnel {
    suspend fun open(ticket: SpiceTicket, proxyHost: String): SpiceSocket
}

/** What the console learns from a running SPICE session. */
class SpiceCallbacks(
    val connected: (SpiceConnectionInfo) -> Unit,
    val display: () -> Unit,
    val cursor: (SpiceCursorState) -> Unit,
    val note: (String) -> Unit,
    val ended: (String) -> Unit,
    val failed: (ConnectionFailure) -> Unit,
)

/** The channels that came up, and whether the pointer is absolute. */
data class SpiceConnectionInfo(
    val sessionId: Int,
    val mouseAbsolute: Boolean,
    val channels: List<Int>,
)

/** The seam the console view model drives; tests supply a fake session. */
fun interface SpiceSessionOpener {
    suspend fun open(
        ticket: SpiceTicket,
        proxyHost: String,
        scope: CoroutineScope,
        callbacks: SpiceCallbacks,
    ): SpiceSession
}

/**
 * Opens a VM's SPICE display: the main channel for the session id, the display
 * channel for pixels, the inputs channel for keyboard and pointer, and the
 * cursor channel for the guest pointer's shape. Every channel reuses the
 * already-verified spiceproxy tunnel, so no certificate check is skipped: the
 * tunnel hands back a socket whose TLS is anchored on the ticket's
 * `host-subject`.
 *
 * The display channel asks for uncompressed images and no caches, which is what
 * makes a self-contained decoder honest: the server sends bitmaps that either
 * decode exactly or are named as skipped.
 */
class SpiceChannelClient(
    private val tunnels: SpiceTunnel,
    private val encryptor: SpiceTicketEncryptor = spiceTicketEncryptor(),
) : SpiceSessionOpener {

    override suspend fun open(
        ticket: SpiceTicket,
        proxyHost: String,
        scope: CoroutineScope,
        callbacks: SpiceCallbacks,
    ): SpiceSession {
        // Main first: every other channel must carry the session id it reports.
        val main = connect(
            ticket,
            proxyHost,
            SpiceProtocol.channelMain,
            connectionId = 0,
            scope = scope,
        )
        try {
            val init = try {
                withTimeout(SPICE_HANDSHAKE) { awaitInit(main) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                throw spiceSessionNotStarted
            }
            return start(ticket, proxyHost, scope, callbacks, main, init)
        } catch (failure: Throwable) {
            runCatching { main.socket.close() }
            main.writer.close()
            throw failure
        }
    }

    private suspend fun start(
        ticket: SpiceTicket,
        proxyHost: String,
        scope: CoroutineScope,
        callbacks: SpiceCallbacks,
        main: Linked,
        init: SpiceLinkInit,
    ): SpiceSession {
        val sessionId = init.sessionId
        // Advertising preferred compression is what lets the server honour the
        // compression-off request below; without the cap it keeps sending LZ.
        val display = connect(
            ticket,
            proxyHost,
            SpiceProtocol.channelDisplay,
            sessionId,
            channelCaps = listOf(SpiceProtocol.displayCapPrefCompression),
            scope = scope,
        )
        val inputs = connect(ticket, proxyHost, SpiceProtocol.channelInputs, sessionId, scope = scope)
        // A cursor channel is optional on the server; without it the guest still
        // takes input, it just has no shape drawn here.
        val cursor = runCatching {
            connect(ticket, proxyHost, SpiceProtocol.channelCursor, sessionId, scope = scope)
        }.getOrNull()

        val absolute = init.supportedMouseModes and SpiceProtocol.mouseModeClient != 0
        val decoder = SpiceDisplay()
        val cursorChannel = SpiceCursorChannel()

        display.writer.send(SpiceProtocol.msgcDisplayInit, SpiceProtocol.displayInit())
        if (SpiceProtocol.displayCapPrefCompression in display.channelCaps) {
            display.writer.send(
                SpiceProtocol.msgcDisplayPreferredCompression,
                SpiceProtocol.preferredCompression(SpiceProtocol.imageCompressionOff),
            )
        }
        if (absolute) {
            main.writer.send(
                SpiceProtocol.msgcMainMouseModeRequest,
                SpiceProtocol.mouseModeRequest(SpiceProtocol.mouseModeClient),
            )
        }

        val jobs = mutableListOf<Job>()
        readLoop(
            channel = "display",
            linked = display,
            scope = scope,
            callbacks = callbacks,
            onClosed = callbacks.ended,
            onChanged = callbacks.display,
        ) { type, body ->
            // Frames are length-delimited, so one message this build cannot read
            // is skipped without shifting anything after it.
            try {
                decoder.write(type, body, callbacks.note)
            } catch (_: ConnectionFailure) {
                callbacks.note(
                    "A display message this build could not read (type $type) was skipped; " +
                        "the rest of the picture still updates.",
                )
                false
            }
        }?.let { jobs += it } ?: run {
            runCatching { display.socket.close() }
            throw spiceSessionNotStarted
        }

        readLoop(
            channel = "cursor",
            linked = cursor,
            scope = scope,
            callbacks = callbacks,
            onClosed = callbacks.ended,
            onChanged = { callbacks.cursor(cursorChannel.state) },
        ) { type, body ->
            try {
                cursorChannel.write(type, body, callbacks.note)
            } catch (_: ConnectionFailure) {
                callbacks.note(
                    "A cursor message this build could not read (type $type) was skipped, so " +
                        "the guest pointer may keep its last shape.",
                )
                false
            }
        }?.let { jobs += it }

        // Inputs and main carry no picture: their frames are only ACK/PING and
        // channel bookkeeping, which the loop answers.
        readLoop(
            channel = "inputs",
            linked = inputs,
            scope = scope,
            callbacks = callbacks,
            onClosed = callbacks.ended,
            onChanged = {},
        ) { _, _ -> false }?.let { jobs += it }
        readLoop(
            channel = "main",
            linked = main,
            scope = scope,
            callbacks = callbacks,
            onClosed = callbacks.ended,
            onChanged = {},
        ) { _, _ -> false }?.let { jobs += it }

        val session = SpiceSession(
            display = decoder,
            cursorChannel = cursorChannel,
            main = main.writer,
            inputs = inputs.writer,
            sockets = listOfNotNull(main, display, inputs, cursor).map { it.socket },
            jobs = jobs,
            absolutePointer = absolute,
            scope = scope,
        )
        callbacks.connected(
            SpiceConnectionInfo(
                sessionId = init.sessionId,
                mouseAbsolute = absolute,
                channels = listOfNotNull(
                    SpiceProtocol.channelMain,
                    SpiceProtocol.channelDisplay,
                    SpiceProtocol.channelInputs,
                    cursor?.let { SpiceProtocol.channelCursor },
                ),
            ),
        )
        callbacks.display()
        return session
    }

    /** One channel's link handshake, including ticketing, on its own tunnel. */
    private suspend fun connect(
        ticket: SpiceTicket,
        proxyHost: String,
        channelType: Int,
        connectionId: Int,
        channelCaps: List<Int> = emptyList(),
        scope: CoroutineScope,
    ): Linked {
        val socket = tunnels.open(ticket, proxyHost)
        try {
            socket.write(
                SpiceProtocol.linkRequest(
                    connectionId = connectionId,
                    channelType = channelType,
                    channelId = 0,
                    commonCaps = listOf(
                        SpiceProtocol.commonCapAuthSelection,
                        SpiceProtocol.commonCapAuthSpice,
                    ),
                    channelCaps = channelCaps,
                ),
            )
            val header = readExactly(socket, SpiceProtocol.linkHeaderBytes)
            val replySize = SpiceProtocol.parseLinkHeader(header)
            val reply = SpiceProtocol.parseLinkReply(readExactly(socket, replySize))
            if (reply.error != SpiceProtocol.linkErrOk) {
                throw spiceLinkRefused(reply.error, channelType)
            }
            if (SpiceProtocol.commonCapAuthSelection in reply.commonCaps) {
                socket.write(SpiceProtocol.authMechanism(SpiceProtocol.authMechanismSpice))
            }
            val encrypted = encryptor.encrypt(
                reply.publicKey,
                ticket.password.encodeToByteArray() + 0,
            ) ?: throw spiceTicketPlatformGap
            socket.write(encrypted)
            // The answer to the ticket is a bare uint32 error word with no link
            // header in front of it: spice-server's reds_send_link_result writes
            // exactly four bytes, while only pre-auth errors carry a header.
            val result = readExactly(socket, 4)
            when (val error = SpiceBody(result).u32().toInt()) {
                SpiceProtocol.linkErrOk -> Unit
                SpiceProtocol.linkErrPermissionDenied -> throw spiceTicketRejected
                else -> throw spiceLinkRefused(error, channelType)
            }
            val writer = SpiceChannelWriter(socket, scope)
            return Linked(
                socket = socket,
                writer = writer,
                channelCaps = reply.channelCaps,
                queue = SpiceFrameQueue(),
            )
        } catch (failure: Throwable) {
            runCatching { socket.close() }
            throw failure
        }
    }

    /** Waits for `SPICE_MSG_MAIN_INIT`, answering the base messages on the way. */
    private suspend fun awaitInit(linked: Linked): SpiceLinkInit {
        val ack = AckState()
        while (true) {
            val frame = linked.queue.next()
            if (frame != null) {
                when (ack.observe(frame, linked.writer)) {
                    AckState.Answer.Disconnecting -> throw spiceSessionNotStarted
                    AckState.Answer.Handled -> continue
                    AckState.Answer.Ignored -> Unit
                }
                if (frame.type == SpiceProtocol.msgMainInit) {
                    return SpiceProtocol.parseLinkInit(frame.body)
                }
                continue
            }
            val chunk = linked.socket.read(READ_CHUNK)
            if (chunk.isEmpty()) throw spiceSessionNotStarted
            linked.queue.add(chunk)
        }
    }

    /**
     * Reads one channel until it closes. The display decoder and the cursor
     * decoder both report change by return value, so a repaint happens once per
     * batch of messages rather than once per draw.
     */
    private fun readLoop(
        channel: String,
        linked: Linked?,
        scope: CoroutineScope,
        callbacks: SpiceCallbacks,
        onClosed: (String) -> Unit,
        onChanged: () -> Unit,
        onFrame: (Int, ByteArray) -> Boolean,
    ): Job? {
        if (linked == null) return null
        return scope.launch {
            val ack = AckState()
            try {
                linked.socket.readTimeout(0)
                while (true) {
                    val changed = drain(linked, ack, onFrame)
                    if (changed) onChanged()
                    val chunk = linked.socket.read(READ_CHUNK)
                    if (chunk.isEmpty()) {
                        onClosed("The SPICE $channel channel closed on the server.")
                        return@launch
                    }
                    linked.queue.add(chunk)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ConnectionFailure) {
                callbacks.failed(failure)
            } catch (_: Throwable) {
                callbacks.failed(
                    ConnectionFailure(
                        ConnectionProblem.unreachable,
                        "The SPICE $channel channel was interrupted, so the display stopped. " +
                            "The VNC console is still available.",
                    ),
                )
            }
        }
    }

    /** Applies every complete frame already buffered; true when the picture changed. */
    private fun drain(
        linked: Linked,
        ack: AckState,
        onFrame: (Int, ByteArray) -> Boolean,
    ): Boolean {
        var changed = false
        while (true) {
            val frame = linked.queue.next() ?: return changed
            when (ack.observe(frame, linked.writer)) {
                AckState.Answer.Handled -> continue
                AckState.Answer.Disconnecting -> {
                    linked.writer.close()
                    return changed
                }
                AckState.Answer.Ignored -> Unit
            }
            if (onFrame(frame.type, frame.body)) changed = true
        }
    }

    private suspend fun readExactly(socket: SpiceSocket, count: Int): ByteArray {
        val out = ByteArray(count)
        var filled = 0
        while (filled < count) {
            val chunk = socket.read(count - filled)
            if (chunk.isEmpty()) throw spiceSessionNotStarted
            chunk.copyInto(out, filled)
            filled += chunk.size
        }
        return out
    }

    private class Linked(
        val socket: SpiceSocket,
        val writer: SpiceChannelWriter,
        val channelCaps: Set<Int>,
        val queue: SpiceFrameQueue,
    )

    private companion object {
        val SPICE_HANDSHAKE = 20.seconds
        const val READ_CHUNK = 64 * 1024
    }
}

/** Answers the base-channel flow control and keepalive every channel shares. */
private class AckState {

    enum class Answer { Ignored, Handled, Disconnecting }

    private var generation: Long? = null

    fun observe(frame: SpiceFrame, writer: SpiceChannelWriter): Answer {
        // Once the server opens a window, every message must be acknowledged or
        // it stops sending after the window is used up.
        generation?.let { writer.send(SpiceProtocol.msgcAck, SpiceProtocol.ack()) }
        return when (frame.type) {
            SpiceProtocol.msgSetAck -> {
                val reader = SpiceBody(frame.body)
                val next = reader.u32()
                generation = next
                writer.send(
                    SpiceProtocol.msgcAckSync,
                    SpiceProtocol.ackSync(next),
                )
                Answer.Handled
            }
            SpiceProtocol.msgPing -> {
                val reader = SpiceBody(frame.body)
                val id = reader.u32()
                val timestamp = reader.u64()
                writer.send(SpiceProtocol.msgcPong, SpiceProtocol.pong(id, timestamp))
                Answer.Handled
            }
            SpiceProtocol.msgDisconnecting -> Answer.Disconnecting
            else -> Answer.Ignored
        }
    }
}

/**
 * Serialises one channel's outgoing messages on a single writer, so a pointer
 * move and a key press can never interleave their bytes.
 */
internal class SpiceChannelWriter(
    private val socket: SpiceSocket,
    scope: CoroutineScope,
) {

    private val queue = Channel<ByteArray>(Channel.UNLIMITED)
    private var serial = 0L
    private val writer = scope.launch(Dispatchers.Default) {
        for (bytes in queue) {
            runCatching { socket.write(bytes) }
        }
    }

    fun send(type: Int, body: ByteArray) {
        serial++
        queue.trySend(SpiceProtocol.frame(type, body, serial))
    }

    fun close() {
        queue.close()
        writer.cancel()
    }
}

/**
 * A live SPICE display. Input is sent only from the user's own gestures; the
 * session never moves the pointer or types on its own.
 */
class SpiceSession internal constructor(
    val display: SpiceDisplay,
    val cursorChannel: SpiceCursorChannel,
    private val main: SpiceChannelWriter,
    private val inputs: SpiceChannelWriter,
    private val sockets: List<SpiceSocket>,
    private val jobs: List<Job>,
    private val absolutePointer: Boolean,
    private val scope: CoroutineScope,
) {

    private var lastX = 0
    private var lastY = 0

    fun pointer(x: Int, y: Int, buttons: Int) {
        if (absolutePointer) {
            lastX = x
            lastY = y
            inputs.send(
                SpiceProtocol.msgcInputsMousePosition,
                SpiceProtocol.mousePosition(x, y, buttons and 0x07, 0),
            )
        } else {
            // Server mouse mode is relative; send the movement since the last
            // position rather than pretending an absolute move works.
            val dx = x - lastX
            val dy = y - lastY
            lastX = x
            lastY = y
            inputs.send(
                SpiceProtocol.msgcInputsMouseMotion,
                SpiceProtocol.mouseMotion(dx, dy, buttons and 0x07),
            )
        }
    }

    /** A right-button click at the guest's last pointer position. */
    fun rightClick() {
        pointer(lastX, lastY, 0x04)
        pointer(lastX, lastY, 0x00)
    }

    /** One wheel notch as the two buttons SPICE defines for it. */
    fun scroll(up: Boolean) {
        val button = if (up) 4 else 5
        inputs.send(SpiceProtocol.msgcInputsMousePress, SpiceProtocol.mousePress(button, 0))
        inputs.send(SpiceProtocol.msgcInputsMouseRelease, SpiceProtocol.mouseRelease(button, 0))
    }

    /** A named key from the key bar, as its set-1 make or break code. */
    fun key(keysym: Int, down: Boolean) {
        val make = SpiceScanCodes.forKeysym(keysym) ?: return
        inputs.send(
            SpiceProtocol.msgcInputsKeyScancode,
            if (down) make else SpiceScanCodes.release(make),
        )
    }

    /** One printable character, with Shift held around it when it needs one. */
    fun character(code: Int): Boolean {
        val stroke = SpiceScanCodes.forCharacter(code) ?: return false
        if (stroke.shift) {
            inputs.send(SpiceProtocol.msgcInputsKeyScancode, SpiceScanCodes.shiftMake)
        }
        inputs.send(SpiceProtocol.msgcInputsKeyScancode, stroke.make)
        inputs.send(
            SpiceProtocol.msgcInputsKeyScancode,
            SpiceScanCodes.release(stroke.make),
        )
        if (stroke.shift) {
            inputs.send(
                SpiceProtocol.msgcInputsKeyScancode,
                SpiceScanCodes.release(SpiceScanCodes.shiftMake),
            )
        }
        return true
    }

    fun close() {
        jobs.forEach { it.cancel() }
        main.close()
        inputs.close()
        scope.launch {
            sockets.forEach { socket -> runCatching { socket.close() } }
        }
    }
}

private val spiceSessionNotStarted = ConnectionFailure(
    ConnectionProblem.response,
    "The SPICE session did not start: the node's proxy accepted the ticket but no display " +
        "channel came up. The VNC console is still available.",
)
