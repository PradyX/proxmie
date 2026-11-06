package com.prady.proxmie.data.console

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.console.RfbBell
import com.prady.proxmie.domain.console.RfbCutText
import com.prady.proxmie.domain.console.RfbFramebuffer
import com.prady.proxmie.domain.console.RfbPixelFormat
import com.prady.proxmie.domain.console.RfbResized
import com.prady.proxmie.domain.console.RfbServerEvent

/**
 * A bounded RFB 3.8 client that turns one already-authenticated byte channel
 * into a live framebuffer plus input messages. It never opens its own socket
 * and never sees the connection's TLS pin or API token: the console view model
 * owns the transport and this class only reads and writes bytes.
 */
class RfbClient(
    private val password: String?,
    private val outgoing: (ByteArray) -> Unit,
    private val ready: () -> Unit,
    private val failed: (ConnectionFailure) -> Unit,
    private val updated: () -> Unit,
    private val onEvent: (RfbServerEvent) -> Unit = {},
) {

    private val queue = RfbByteQueue()
    private var stage = RfbStage.VERSION
    private var framebuffer: RfbFramebuffer? = null
    private var format: RfbPixelFormat? = null
    private var colourMap: Array<IntArray>? = null
    private var minor = 8
    private var security = 0
    private var rectsRemaining = 0
    private var inRect = false
    private var needsFullRefresh = false
    private var done = false
    private var rectX = 0
    private var rectY = 0
    private var rectWidth = 0
    private var rectHeight = 0
    private var rectEncoding = 0
    private var pointerX = 0
    private var pointerY = 0
    private var buttons = 0

    /**
     * The live framebuffer, or null until the server has sent its display
     * geometry. Its revision increases on every completed change.
     */
    val display: RfbFramebuffer? get() = framebuffer

    val isReady: Boolean get() = stage == RfbStage.READY

    /**
     * Feeds the next chunk of the console WebSocket into the state machine.
     * Nothing is ever sent back until the handshake reaches the server-init
     * stage, and a failed session stays failed.
     */
    fun write(chunk: ByteArray) {
        if (done || chunk.isEmpty()) return
        queue.add(chunk)
        try {
            parse()
        } catch (error: ConnectionFailure) {
            fail(error)
        } catch (_: Throwable) {
            fail(protocolFailure)
        }
    }

    fun pointer(x: Int, y: Int, buttons: Int) {
        val fb = framebuffer ?: return
        if (stage != RfbStage.READY) return
        pointerX = x.coerceIn(0, fb.width - 1)
        pointerY = y.coerceIn(0, fb.height - 1)
        this.buttons = buttons and 0xff
        outgoing(RfbProtocol.pointerEvent(pointerX, pointerY, this.buttons))
    }

    /**
     * One wheel notch. Bit 3 is wheel up and bit 4 is wheel down; the server
     * treats the press-and-clear pair as a single click.
     */
    fun scroll(up: Boolean, notches: Int = 1) {
        if (stage != RfbStage.READY) return
        repeat(notches.coerceIn(1, 8)) {
            val bit = if (up) 0x08 else 0x10
            outgoing(RfbProtocol.pointerEvent(pointerX, pointerY, buttons or bit))
            outgoing(RfbProtocol.pointerEvent(pointerX, pointerY, buttons))
        }
    }

    fun key(keysym: Int, down: Boolean) {
        if (stage != RfbStage.READY) return
        outgoing(RfbProtocol.keyEvent(keysym, down))
    }

    /** A press-and-release of [buttons] at the guest's last pointer position. */
    fun click(buttons: Int) {
        pointer(pointerX, pointerY, buttons)
        pointer(pointerX, pointerY, 0)
    }

    fun dispose() {
        if (done) return
        done = true
        queue.clear()
    }

    private fun fail(failure: ConnectionFailure) {
        if (done) return
        done = true
        queue.clear()
        failed(failure)
    }

    private fun parse() {
        while (!done) {
            val progressed = when (stage) {
                RfbStage.VERSION -> readVersion()
                RfbStage.SECURITY_TYPES -> readSecurityTypes()
                RfbStage.AUTH -> readAuth()
                RfbStage.RESULT -> readSecurityResult()
                RfbStage.INIT -> readServerInit()
                RfbStage.READY -> readMessage()
            }
            if (!progressed) return
        }
    }

    private fun readVersion(): Boolean {
        if (queue.length < 12) return false
        val text = queue.copyRange(0, 12).decodeToString()
        val match = VERSION.matchEntire(text) ?: throw protocolFailure
        val major = match.groupValues[1].toIntOrNull() ?: throw protocolFailure
        val parsedMinor = match.groupValues[2].toIntOrNull() ?: throw protocolFailure
        if (major != 3 || parsedMinor < 3) throw unsupportedVersion
        minor = parsedMinor
        queue.consume(12)
        outgoing((if (minor >= 7) "RFB 003.008\n" else "RFB 003.003\n").encodeToByteArray())
        stage = RfbStage.SECURITY_TYPES
        return true
    }

    private fun readSecurityTypes(): Boolean {
        if (minor <= 3) {
            // RFB 3.3 sends one uint32 security type; 0 means the server refused
            // and a reason string follows, which this build does not need.
            if (queue.length < 4) return false
            val type = queue.u32(0).toInt()
            queue.consume(4)
            if (type == 0) throw refused
            beginSecurity(type)
            return true
        }
        if (queue.length < 1) return false
        val count = queue.peek8(0)
        if (count == 0) {
            // The server refused and sent a length-prefixed reason it selected.
            if (queue.length < 4) return false
            val reasonLength = queue.u32(0)
            if (reasonLength > 4096) throw refused
            if (queue.length < 4 + reasonLength) return false
            queue.consume((4 + reasonLength).toInt())
            throw refused
        }
        if (queue.length < 1 + count) return false
        val offered = queue.copyRange(1, 1 + count).map { it.toInt() and 0xff }
        queue.consume(1 + count)
        val chosen = when {
            offered.contains(RfbProtocol.vncSecurity) && password != null -> RfbProtocol.vncSecurity
            offered.contains(RfbProtocol.noneSecurity) -> RfbProtocol.noneSecurity
            offered.contains(19) || offered.contains(20) -> throw unsupportedSecurity
            else -> throw refused
        }
        outgoing(byteArrayOf(chosen.toByte()))
        beginSecurity(chosen)
        return true
    }

    private fun beginSecurity(type: Int) {
        security = type
        when (type) {
            RfbProtocol.vncSecurity -> stage = RfbStage.AUTH
            RfbProtocol.noneSecurity -> afterAuthentication()
            else -> throw unsupportedSecurity
        }
    }

    private fun readAuth(): Boolean {
        if (queue.length < 16) return false
        val challenge = queue.copyRange(0, 16)
        queue.consume(16)
        val response = RfbProtocol.vncResponse(password, challenge)
        // The challenge is private material: it is never logged or retained.
        if (response == null) throw refused
        outgoing(response)
        stage = RfbStage.RESULT
        return true
    }

    private fun readSecurityResult(): Boolean {
        if (queue.length < 4) return false
        val result = queue.u32(0)
        queue.consume(4)
        if (result != 0L) throw refused
        sendClientInit()
        return true
    }

    private fun afterAuthentication() {
        // RFB 3.7 only sends a SecurityResult for VNC authentication; 3.8 always
        // sends one. After it, the client announces itself with ClientInit.
        if (security == RfbProtocol.noneSecurity && minor < 8) {
            sendClientInit()
        } else {
            stage = RfbStage.RESULT
        }
    }

    private fun sendClientInit() {
        outgoing(RfbProtocol.clientInit())
        stage = RfbStage.INIT
    }

    private fun readServerInit(): Boolean {
        if (queue.length < 24) return false
        val width = queue.u16(0)
        val height = queue.u16(2)
        val announced = readPixelFormat(4)
        val nameLength = queue.u32(20)
        if (nameLength > 1 shl 16) throw protocolFailure
        if (queue.length < 24 + nameLength) return false
        queue.consume((24 + nameLength).toInt())
        if (width <= 0 || height <= 0 || width.toLong() * height > MAX_PIXELS) throw tooLarge
        if (!announced.supported) throw unsupportedFormat
        format = announced
        framebuffer = RfbFramebuffer(width, height)
        if (!announced.trueColour && announced.bitsPerPixel == 8) {
            colourMap = Array(256) { index -> intArrayOf(index, index, index) }
        }
        stage = RfbStage.READY
        outgoing(
            RfbProtocol.setEncodings(
                listOf(RfbProtocol.rawEncoding, RfbProtocol.desktopSizeEncoding),
            ),
        )
        needsFullRefresh = true
        ready()
        requestUpdate(incremental = false)
        return true
    }

    private fun readPixelFormat(at: Int) = RfbPixelFormat(
        bitsPerPixel = queue.peek8(at),
        depth = queue.peek8(at + 1),
        bigEndian = queue.peek8(at + 2) != 0,
        trueColour = queue.peek8(at + 3) != 0,
        redMax = queue.u16(at + 4),
        greenMax = queue.u16(at + 6),
        blueMax = queue.u16(at + 8),
        redShift = queue.peek8(at + 10),
        greenShift = queue.peek8(at + 11),
        blueShift = queue.peek8(at + 12),
    )

    private fun readMessage(): Boolean {
        if (queue.length < 1) return false
        return when (queue.peek8(0)) {
        0 -> readFramebufferUpdate()
        1 -> readColourMap()
        2 -> {
            queue.consume(1)
            emit(RfbBell)
            true
        }
            3 -> readCutText()
            else -> throw protocolFailure
        }
    }

    private fun readFramebufferUpdate(): Boolean {
        if (rectsRemaining == 0 && !inRect) {
            if (queue.length < 4) return false
            rectsRemaining = queue.u16(2)
            queue.consume(4)
            if (rectsRemaining == 0) {
                completeUpdate()
                return true
            }
        }
        while (rectsRemaining > 0) {
            if (!readRect()) return false
            rectsRemaining--
        }
        completeUpdate()
        return true
    }

    private fun readRect(): Boolean {
        if (!inRect) {
            if (queue.length < 12) return false
            rectX = queue.u16(0)
            rectY = queue.u16(2)
            rectWidth = queue.u16(4)
            rectHeight = queue.u16(6)
            rectEncoding = queue.i32(8)
            queue.consume(12)
            if (rectWidth.toLong() * rectHeight > MAX_PIXELS) throw tooLarge
            inRect = true
        }
        when (rectEncoding) {
            RfbProtocol.rawEncoding -> {
                val fb = framebuffer ?: throw protocolFailure
                val pixelFormat = format ?: throw protocolFailure
                val needed = rectWidth.toLong() * rectHeight * pixelFormat.bytesPerPixel
                if (queue.length < needed) return false
                blitRaw(fb, pixelFormat)
                queue.consume(needed.toInt())
            }
            RfbProtocol.desktopSizeEncoding -> resize(rectWidth, rectHeight)
            else -> throw unsupportedEncoding
        }
        inRect = false
        return true
    }

    private fun resize(width: Int, height: Int) {
        if (width <= 0 || height <= 0 || width.toLong() * height > MAX_PIXELS) throw tooLarge
        val fb = framebuffer ?: throw protocolFailure
        fb.resize(width, height)
        needsFullRefresh = true
        emit(RfbResized(width, height))
    }

    private fun completeUpdate() {
        val fb = framebuffer ?: throw protocolFailure
        fb.advanceRevision()
        updated()
        requestUpdate(incremental = !needsFullRefresh)
        needsFullRefresh = false
    }

    private fun requestUpdate(incremental: Boolean) {
        val fb = framebuffer ?: return
        if (stage != RfbStage.READY) return
        outgoing(
            RfbProtocol.framebufferUpdateRequest(
                incremental = incremental,
                x = 0,
                y = 0,
                width = fb.width,
                height = fb.height,
            ),
        )
    }

    private fun readColourMap(): Boolean {
        if (queue.length < 6) return false
        val first = queue.u16(2)
        val count = queue.u16(4)
        if (count > 256) throw protocolFailure
        val needed = 6 + count * 6
        if (queue.length < needed) return false
        val map = colourMap ?: Array(256) { index -> intArrayOf(index, index, index) }.also { colourMap = it }
        for (index in 0 until count) {
            val at = 6 + index * 6
            val target = first + index
            if (target in map.indices) {
                map[target] = intArrayOf(
                    queue.u16(at) shr 8,
                    queue.u16(at + 2) shr 8,
                    queue.u16(at + 4) shr 8,
                )
            }
        }
        queue.consume(needed)
        return true
    }

    private fun readCutText(): Boolean {
        if (queue.length < 8) return false
        val length = queue.u32(4)
        if (length > 1 shl 20) throw protocolFailure
        if (queue.length < 8 + length) return false
        val bytes = queue.copyRange(8, (8 + length).toInt())
        queue.consume((8 + length).toInt())
        emit(RfbCutText(bytes.decodeToString()))
        return true
    }

    private fun blitRaw(fb: RfbFramebuffer, pixelFormat: RfbPixelFormat) {
        val bytesPerPixel = pixelFormat.bytesPerPixel
        for (row in 0 until rectHeight) {
            val y = rectY + row
            if (y < 0 || y >= fb.height) continue
            var source = row * rectWidth * bytesPerPixel
            for (column in 0 until rectWidth) {
                val x = rectX + column
                if (x >= 0 && x < fb.width) {
                    fb.pixels[y * fb.width + x] = pixel(queue, source, pixelFormat)
                }
                source += bytesPerPixel
            }
        }
    }

    private fun pixel(queue: RfbByteQueue, at: Int, pixelFormat: RfbPixelFormat): Int {
        val value: Int
        when (pixelFormat.bitsPerPixel) {
            32 -> {
                val b0 = queue.byteAt(at)
                val b1 = queue.byteAt(at + 1)
                val b2 = queue.byteAt(at + 2)
                val b3 = queue.byteAt(at + 3)
                value = if (pixelFormat.bigEndian) {
                    (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
                } else {
                    b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
                }
            }
            16 -> {
                val b0 = queue.byteAt(at)
                val b1 = queue.byteAt(at + 1)
                value = if (pixelFormat.bigEndian) (b0 shl 8) or b1 else b0 or (b1 shl 8)
            }
            else -> {
                val index = queue.byteAt(at)
                if (!pixelFormat.trueColour) {
                    val map = colourMap ?: throw protocolFailure
                    if (index >= map.size) throw protocolFailure
                    val entry = map[index]
                    return argb(entry[0], entry[1], entry[2])
                }
                value = index
            }
        }
        fun channel(max: Int, shift: Int): Int {
            if (max <= 0) return 0
            val raw = (value ushr shift) and max
            return if (max == 255) raw else (raw * 255) / max
        }
        return argb(
            channel(pixelFormat.redMax, pixelFormat.redShift),
            channel(pixelFormat.greenMax, pixelFormat.greenShift),
            channel(pixelFormat.blueMax, pixelFormat.blueShift),
        )
    }

    private fun emit(event: RfbServerEvent) {
        if (!done) onEvent(event)
    }

    private enum class RfbStage { VERSION, SECURITY_TYPES, AUTH, RESULT, INIT, READY }

    companion object {
        /**
         * The largest display this build will allocate, about 33 MB of ARGB. A
         * larger framebuffer is refused honestly instead of exhausting phone
         * memory.
         */
        const val MAX_PIXELS: Long = 8L * 1024 * 1024

        private val VERSION = Regex("""RFB (\d{3})\.(\d{3})\n""")

        val protocolFailure = ConnectionFailure(
            ConnectionProblem.response,
            "The VM display stream did not follow the expected format, so no picture " +
                "was shown. Reopen the console for a fresh session.",
        )

        val unsupportedVersion = ConnectionFailure(
            ConnectionProblem.unsupported,
            "This VM display uses a console protocol version Proxmie does not support yet.",
        )

        val unsupportedSecurity = ConnectionFailure(
            ConnectionProblem.unsupported,
            "This VM display requires an encryption mode Proxmie does not support yet, " +
                "so the picture cannot be shown.",
        )

        val refused = ConnectionFailure(
            ConnectionProblem.response,
            "The server refused the password for this VM display. Reopen the console " +
                "for a fresh session; nothing from this attempt was kept.",
        )

        val unsupportedEncoding = ConnectionFailure(
            ConnectionProblem.unsupported,
            "This VM display sent a picture format Proxmie does not support yet, so the " +
                "picture cannot be shown.",
        )

        val unsupportedFormat = ConnectionFailure(
            ConnectionProblem.unsupported,
            "This VM display uses a pixel format Proxmie does not support yet, so the " +
                "picture cannot be shown.",
        )

        val tooLarge = ConnectionFailure(
            ConnectionProblem.unsupported,
            "This VM display is larger than Proxmie can render in memory on a phone.",
        )
    }
}

private fun argb(red: Int, green: Int, blue: Int): Int =
    (0xFF shl 24) or ((red and 0xff) shl 16) or ((green and 0xff) shl 8) or (blue and 0xff)

/**
 * A compact growable byte buffer with absolute reads, so a partial message is
 * never copied or consumed until it is complete.
 */
internal class RfbByteQueue {
    private var data = ByteArray(4096)
    private var start = 0
    private var end = 0

    val length: Int get() = end - start

    fun add(chunk: ByteArray) {
        if (start > 0 && start == end) {
            start = 0
            end = 0
        }
        val needed = length + chunk.size
        if (end + chunk.size > data.size) {
            if (needed <= data.size) {
                data.copyInto(data, 0, start, end)
                start = 0
                end = length
            } else {
                var capacity = if (data.isEmpty()) 4096 else data.size
                while (capacity < needed) capacity *= 2
                val bigger = ByteArray(capacity)
                data.copyInto(bigger, 0, start, end)
                data = bigger
                start = 0
                end = length
            }
        }
        chunk.copyInto(data, end)
        end += chunk.size
    }

    fun clear() {
        start = 0
        end = 0
        data = ByteArray(0)
    }

    fun consume(count: Int) {
        start += count
        if (start >= end) {
            start = 0
            end = 0
        } else if (start > 4096 && start * 2 >= end) {
            val remaining = length
            data.copyInto(data, 0, start, end)
            start = 0
            end = remaining
        }
    }

    fun peek8(at: Int): Int = byteAt(at)

    fun byteAt(at: Int): Int = data[start + at].toInt() and 0xff

    fun u16(at: Int): Int = (byteAt(at) shl 8) or byteAt(at + 1)

    fun u32(at: Int): Long =
        (byteAt(at).toLong() shl 24) or
            (byteAt(at + 1).toLong() shl 16) or
            (byteAt(at + 2).toLong() shl 8) or
            byteAt(at + 3).toLong()

    fun i32(at: Int): Int {
        val value = u32(at)
        return if (value >= 0x80000000L) (value - 0x100000000L).toInt() else value.toInt()
    }

    fun copyRange(from: Int, until: Int): ByteArray =
        data.copyOfRange(start + from, start + until)
}
