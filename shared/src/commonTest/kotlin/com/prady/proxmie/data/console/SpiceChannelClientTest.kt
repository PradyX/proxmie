package com.prady.proxmie.data.console

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.console.SpiceProtocol
import com.prady.proxmie.domain.console.SpiceTicket
import com.prady.proxmie.domain.console.SpiceTicketEncryptor
import com.prady.proxmie.domain.console.SpiceBody
import com.prady.proxmie.domain.console.frameTypeOrNull
import com.prady.proxmie.domain.console.le16
import com.prady.proxmie.domain.console.le32
import com.prady.proxmie.domain.console.linkResultPacket
import com.prady.proxmie.domain.console.replyPacket
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.ResourceMetrics
import com.prady.proxmie.domain.operations.GuestTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private class FakeSpiceSocket(handshake: ByteArray) : SpiceSocket {

    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)
    val written = mutableListOf<ByteArray>()
    var reads = 0
        private set
    private var closed = false

    init {
        if (handshake.isNotEmpty()) incoming.trySend(handshake)
    }

    fun feed(bytes: ByteArray) {
        incoming.trySend(bytes)
    }

    override suspend fun read(max: Int): ByteArray {
        reads++
        if (closed) return ByteArray(0)
        val chunk = incoming.receiveCatching().getOrNull() ?: return ByteArray(0)
        if (chunk.size <= max) return chunk
        incoming.trySend(chunk.copyOfRange(max, chunk.size))
        return chunk.copyOf(max)
    }

    override suspend fun write(bytes: ByteArray) {
        written += bytes
    }

    override suspend fun startTls(serverName: String?): SpiceCertificate =
        throw UnsupportedOperationException("the fake tunnel is already verified")

    override suspend fun readTimeout(millis: Int) = Unit

    override suspend fun close() {
        closed = true
        incoming.close()
    }
}

private class FakeTunnel(private val handshakes: List<ByteArray>) : SpiceTunnel {
    val sockets = mutableListOf<FakeSpiceSocket>()
    val proxies = mutableListOf<String>()

    override suspend fun open(ticket: SpiceTicket, proxyHost: String): SpiceSocket {
        proxies += proxyHost
        val socket = FakeSpiceSocket(handshakes.getOrElse(sockets.size) { ByteArray(0) })
        sockets += socket
        return socket
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SpiceChannelClientTest {

    private val ticket = SpiceTicket(
        target = GuestTarget.fromGuest(
            LiveGuest(
                connectionId = "conn-1",
                id = 120,
                kind = GuestKind.vm,
                node = "pve1",
                name = "alpine",
                status = GuestStatus.running,
                template = false,
                metrics = ResourceMetrics(),
            ),
        ),
        host = "pvespiceproxy:synthetic",
        port = 61000,
        tls = true,
        hostSubject = "CN=pve1",
        password = "synthetic-ticket",
        issuedAt = Instant.fromEpochSeconds(0),
    )

    private val encryptor = SpiceTicketEncryptor { _, plain ->
        assertEquals("synthetic-ticket".encodeToByteArray().toList(), plain.dropLast(1))
        assertEquals(0, plain.last())
        ByteArray(SpiceProtocol.ticketBytes) { 0x2A }
    }

    /** The channel writer runs on its own thread, so wait for it to land. */
    private suspend fun waitFor(condition: () -> Boolean) {
        withContext(Dispatchers.Default) {
            withTimeout(2_000) {
                while (!condition()) delay(1)
            }
        }
    }

    private fun mainInit(sessionId: Int): ByteArray = SpiceProtocol.frame(
        SpiceProtocol.msgMainInit,
        le32(sessionId) + le32(1) + le32(3) + le32(1) + le32(0) + le32(0) + le32(0) + le32(0),
        serial = 1,
    )

    @Test
    fun aSessionOpensEveryChannelAndDecodesTheFirstFrame() = runTest {
        val tunnel = FakeTunnel(
            listOf(
                replyPacket() + linkResultPacket() + mainInit(42),
                replyPacket(channelCaps = setOf(SpiceProtocol.displayCapPrefCompression)) +
                    linkResultPacket(),
                replyPacket(channelCaps = setOf(SpiceProtocol.inputsCapScancode)) + linkResultPacket(),
                replyPacket() + linkResultPacket(),
            ),
        )
        val client = SpiceChannelClient(tunnel, encryptor)
        var info: SpiceConnectionInfo? = null
        var failure: ConnectionFailure? = null
        var note: String? = null
        val callbacks = SpiceCallbacks(
            connected = { info = it },
            display = {},
            cursor = {},
            note = { note = it },
            ended = {},
            failed = { failure = it },
        )

        val session = try {
            client.open(ticket, "pve.lab", backgroundScope, callbacks)
        } catch (failure: Throwable) {
            println("open failed: ${failure::class.simpleName} ${failure.message}")
            failure.printStackTrace()
            throw failure
        }

        assertEquals(4, tunnel.sockets.size)
        assertEquals(listOf("pve.lab", "pve.lab", "pve.lab", "pve.lab"), tunnel.proxies)
        assertEquals(42, assertNotNull(info).sessionId)
        assertTrue(info?.mouseAbsolute == true)

        // Each channel: the link request, then — because the server offers auth
        // selection — the mechanism and the 128-byte encrypted ticket.
        for (socket in tunnel.sockets) {
            val link = SpiceBody(socket.written.first())
            assertEquals(SpiceProtocol.magic.toLong(), link.u32())
            assertTrue(socket.written.any { it.size == 4 }, "auth mechanism")
            assertTrue(socket.written.any { it.size == SpiceProtocol.ticketBytes }, "ticket")
        }
        // The display channel asked for uncompressed bitmaps and no caches.
        val display = tunnel.sockets[1]
        assertTrue(
            display.written.any {
                frameTypeOrNull(it) == SpiceProtocol.msgcDisplayPreferredCompression
            },
        )
        assertTrue(
            display.written.any { frameTypeOrNull(it) == SpiceProtocol.msgcDisplayInit },
        )
        // The main channel asked for absolute pointer mode.
        assertTrue(
            tunnel.sockets[0].written.any {
                frameTypeOrNull(it) == SpiceProtocol.msgcMainMouseModeRequest
            },
        )

        // Let the readers attach to their sockets before feeding one.
        runCurrent()
        tunnel.sockets[1].feed(
            SpiceProtocol.frame(SpiceProtocol.msgDisplayMode, le32(6) + le32(4) + le32(32), 2) +
                SpiceProtocol.frame(
                    SpiceProtocol.msgDisplayDrawFill,
                    le32(0) + le32(0) + le32(0) + le32(4) + le32(6) + byteArrayOf(0) +
                        byteArrayOf(1) + le32(0x00FF00) + le16(0x20) +
                        byteArrayOf(0) + le32(0) + le32(0) + le32(0),
                    3,
                ),
        )
        runCurrent()
        advanceUntilIdle()
        runCurrent()

        val frame = assertNotNull(
            session.display.framebuffer,
            "reads=${tunnel.sockets.map { it.reads }} failure=${failure?.message}",
        )
        assertEquals(6, frame.width)
        assertEquals(4, frame.height)
        assertEquals(0xFF00FF00.toInt(), frame.pixels[0])
        assertEquals(null, failure)
        assertEquals(null, note)
    }

    @Test
    fun aRefusedLinkNamesTheServerError() = runTest {
        val tunnel = FakeTunnel(
            listOf(
                replyPacket(error = SpiceProtocol.linkErrChannelNotAvailable) + linkResultPacket(),
            ),
        )
        val client = SpiceChannelClient(tunnel, encryptor)
        val failure = assertFailsWith<ConnectionFailure> {
            client.open(
                ticket,
                "pve.lab",
                backgroundScope,
                SpiceCallbacks({}, {}, {}, {}, {}, {}),
            )
        }
        assertTrue(failure.message.orEmpty().contains("not available"))
        assertTrue(failure.message.orEmpty().contains("VNC"))
    }

    @Test
    fun pointerKeysAndWheelBecomeInputMessages() = runTest {
        val tunnel = FakeTunnel(
            listOf(
                replyPacket() + linkResultPacket() + mainInit(7),
                replyPacket() + linkResultPacket(),
                replyPacket() + linkResultPacket(),
                replyPacket() + linkResultPacket(),
            ),
        )
        val client = SpiceChannelClient(tunnel, encryptor)
        val session = client.open(
            ticket,
            "pve.lab",
            backgroundScope,
            SpiceCallbacks({}, {}, {}, {}, {}, {}),
        )
        val inputs = tunnel.sockets[2]
        val before = inputs.written.size

        session.pointer(120, 40, 1)
        session.pointer(120, 40, 0)
        session.scroll(up = true)
        session.key(0xFF0D, down = true)
        session.key(0xFF0D, down = false)
        session.character('A'.code)
        fun currentTypes(): List<Int> =
            inputs.written.toList().drop(before).mapNotNull { frameTypeOrNull(it) }
        waitFor {
            val seen = currentTypes()
            SpiceProtocol.msgcInputsKeyScancode in seen &&
                SpiceProtocol.msgcInputsMouseRelease in seen
        }

        val sent = inputs.written.toList().drop(before)
        val types = sent.mapNotNull { frameTypeOrNull(it) }
        assertTrue(SpiceProtocol.msgcInputsMousePosition in types, "types=$types")
        assertTrue(SpiceProtocol.msgcInputsMousePress in types, "types=$types")
        assertTrue(SpiceProtocol.msgcInputsMouseRelease in types)
        assertTrue(SpiceProtocol.msgcInputsKeyScancode in types)

        // Absolute position keeps the guest's coordinates and the button mask.
        val position = sent.first {
            frameTypeOrNull(it) == SpiceProtocol.msgcInputsMousePosition
        }
        val body = SpiceBody(position, SpiceProtocol.dataHeaderBytes)
        assertEquals(120L, body.u32())
        assertEquals(40L, body.u32())
        assertEquals(1, body.u16())

        // Enter goes down as 0x1c and up as 0x9c.
        val scancodes = sent
            .filter { frameTypeOrNull(it) == SpiceProtocol.msgcInputsKeyScancode }
            .map { it.last() }
        assertTrue(scancodes.contains(0x1c.toByte()), "scancodes=$scancodes")
        assertTrue(scancodes.contains(0x9c.toByte()), "scancodes=$scancodes")
    }

    @Test
    fun closingTheDisplayChannelStopsTheSession() = runTest {
        val tunnel = FakeTunnel(
            listOf(
                replyPacket() + linkResultPacket() + mainInit(9),
                replyPacket() + linkResultPacket(),
                replyPacket() + linkResultPacket(),
                replyPacket() + linkResultPacket(),
            ),
        )
        val client = SpiceChannelClient(tunnel, encryptor)
        var ended: String? = null
        var failure: ConnectionFailure? = null
        client.open(
            ticket,
            "pve.lab",
            backgroundScope,
            SpiceCallbacks({}, {}, {}, {}, { ended = it }, { failure = it }),
        )
        runCurrent()
        tunnel.sockets[1].close()
        runCurrent()
        advanceUntilIdle()
        runCurrent()
        assertTrue(
            ended != null || failure != null,
            "ended=$ended failure=${failure?.message} reads=${tunnel.sockets.map { it.reads }}",
        )
    }

    @Test
    fun aRejectedTicketIsNamedAndTheVncConsoleIsOffered() = runTest {
        val tunnel = FakeTunnel(
            listOf(replyPacket() + linkResultPacket(SpiceProtocol.linkErrPermissionDenied)),
        )
        val client = SpiceChannelClient(tunnel, encryptor)
        val failure = assertFailsWith<ConnectionFailure> {
            client.open(
                ticket,
                "pve.lab",
                backgroundScope,
                SpiceCallbacks({}, {}, {}, {}, {}, {}),
            )
        }
        assertTrue(failure.message.orEmpty().contains("ticket"))
        assertTrue(failure.message.orEmpty().contains("VNC"))
    }
}
