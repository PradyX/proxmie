package com.prady.proxmie.domain.console

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem

/**
 * The SPICE wire format Proxmie speaks on a channel, after the spiceproxy
 * CONNECT tunnel and TLS have been verified. Every constant comes from
 * spice-protocol's `protocol.h`/`enums.h` and spice-common's `spice.proto`;
 * unlike RFB, every multi-byte value is little-endian.
 *
 * Only the parts this client implements are named here. A message id that is
 * absent is decoded as an unknown frame by its channel, so a newer server
 * cannot make the parser guess.
 */
object SpiceProtocol {

    /** `SPICE_MAGIC_CONST("REDQ")`, as the little-endian word spice-server reads. */
    const val magic = 0x51444552
    const val versionMajor = 2
    const val versionMinor = 2

    const val linkHeaderBytes = 16

    /** `sizeof(SpiceLinkMess)`: the fixed part before the capability words. */
    const val linkMessBytes = 18

    /** `sizeof(SpiceLinkReply)`: error, a 1024-bit public key, and the cap counts. */
    const val linkReplyBytes = 178

    /** `SPICE_TICKET_PUBKEY_BYTES` for the 1024-bit ticketing key. */
    const val publicKeyBytes = 162

    /** `SPICE_TICKET_KEY_PAIR_LENGTH / 8`: the encrypted ticket's exact size. */
    const val ticketBytes = 128

    /** `sizeof(SpiceDataHeader)`, used because this client never negotiates MINI_HEADER. */
    const val dataHeaderBytes = 18

    /** A frame larger than this is refused as malformed instead of buffered. */
    const val maximumMessageBytes = 64 * 1024 * 1024

    /** The whole buffer a quiet server may build up before it is refused. */
    const val maximumBufferedBytes = 96 * 1024 * 1024

    const val channelMain = 1
    const val channelDisplay = 2
    const val channelInputs = 3
    const val channelCursor = 4
    const val channelPlayback = 5

    /** Common capability bit numbers, as spice-protocol numbers them. */
    const val commonCapAuthSelection = 0
    const val commonCapAuthSpice = 1
    const val commonCapMiniHeader = 3

    /** Display capability: the client may ask for a compression it can decode. */
    const val displayCapPrefCompression = 6

    /** Inputs capability: keyboard messages carry raw set-1 scancodes. */
    const val inputsCapScancode = 0

    const val linkErrOk = 0
    const val linkErrError = 1
    const val linkErrInvalidMagic = 2
    const val linkErrInvalidData = 3
    const val linkErrVersionMismatch = 4
    const val linkErrNeedSecured = 5
    const val linkErrNeedUnsecured = 6
    const val linkErrPermissionDenied = 7
    const val linkErrBadConnectionId = 8
    const val linkErrChannelNotAvailable = 9

    /** The only authentication mechanism Proxmox's ticketing key offers. */
    const val authMechanismSpice = 1

    /** `SpiceMouseMode`, a bit mask: server mode is relative, client mode absolute. */
    const val mouseModeServer = 1
    const val mouseModeClient = 2

    // Base channel messages every channel may receive.
    const val msgSetAck = 3
    const val msgPing = 4
    const val msgDisconnecting = 6
    const val msgNotify = 7
    const val msgList = 8

    const val msgcAckSync = 1
    const val msgcAck = 2
    const val msgcPong = 3

    const val msgMainInit = 103
    const val msgMainChannelsList = 104
    const val msgMainMouseMode = 105
    const val msgcMainMouseModeRequest = 105

    const val msgDisplayMode = 101
    const val msgDisplayMark = 102
    const val msgDisplayReset = 103
    const val msgDisplayCopyBits = 104
    const val msgDisplayInvalList = 105
    const val msgDisplayInvalAllPixmaps = 106
    const val msgDisplayInvalPalette = 107
    const val msgDisplayInvalAllPalettes = 108
    const val msgDisplayStreamCreate = 122
    const val msgDisplayStreamData = 123
    const val msgDisplayStreamClip = 124
    const val msgDisplayStreamDestroy = 125
    const val msgDisplayDrawFill = 302
    const val msgDisplayDrawOpaque = 303
    const val msgDisplayDrawCopy = 304
    const val msgDisplayDrawBlend = 305
    const val msgDisplayDrawBlackness = 306
    const val msgDisplayDrawWhiteness = 307
    const val msgDisplayDrawInvers = 308
    const val msgDisplayDrawRop3 = 309
    const val msgDisplaySurfaceCreate = 314
    const val msgDisplaySurfaceDestroy = 315

    /** `SPICE_SURFACE_FLAGS_PRIMARY`: this surface is the guest's screen. */
    const val surfaceFlagPrimary = 1
    const val msgDisplayMonitorsConfig = 318

    const val msgcDisplayInit = 101
    const val msgcDisplayPreferredCompression = 103

    const val msgInputsInit = 101
    const val msgInputsKeyModifiers = 102
    const val msgInputsMouseMotionAck = 111

    const val msgcInputsKeyDown = 101
    const val msgcInputsKeyUp = 102
    const val msgcInputsKeyScancode = 104
    const val msgcInputsMouseMotion = 111
    const val msgcInputsMousePosition = 112
    const val msgcInputsMousePress = 113
    const val msgcInputsMouseRelease = 114

    const val msgCursorInit = 101
    const val msgCursorReset = 102
    const val msgCursorSet = 103
    const val msgCursorMove = 104
    const val msgCursorHide = 105

    /** `SpiceImageCompression`: OFF makes the server send bitmaps this build decodes. */
    const val imageCompressionOff = 1

    /** `SpiceImageType` values the decoder names, so a refusal can name what it saw. */
    const val imageTypeBitmap = 0
    const val imageTypeQuic = 1
    const val imageTypeLzPlt = 100
    const val imageTypeLzRgb = 101
    const val imageTypeGlzRgb = 102
    const val imageTypeFromCache = 103
    const val imageTypeSurface = 104
    const val imageTypeJpeg = 105
    const val imageTypeFromCacheLossless = 106
    const val imageTypeZlibGlzRgb = 107
    const val imageTypeJpegAlpha = 108
    const val imageTypeLz4 = 109

    /** `SpiceBitmapFmt` values the decoder accepts or names in a refusal. */
    const val bitmapFmt1BitLe = 1
    const val bitmapFmt1BitBe = 2
    const val bitmapFmt4BitLe = 3
    const val bitmapFmt4BitBe = 4
    const val bitmapFmt8Bit = 5
    const val bitmapFmt16Bit = 6
    const val bitmapFmt24Bit = 7
    const val bitmapFmt32Bit = 8
    const val bitmapFmtRgba = 9
    const val bitmapFmt8BitAlpha = 10

    /** `SpiceBitmapFlags.PAL_FROM_CACHE` and `TOP_DOWN`. */
    const val bitmapFlagPaletteFromCache = 2
    const val bitmapFlagTopDown = 4

    /** `SpiceCursorType` values named in a refusal. */
    const val cursorTypeAlpha = 0
    const val cursorTypeMono = 1
    const val cursorTypeColor4 = 2

    /** A capability bit list packed into 32-bit words, LSB first, as SPICE sends it. */
    fun capWords(bits: Collection<Int>): IntArray {
        if (bits.isEmpty()) return IntArray(0)
        val words = IntArray((bits.max() / 32) + 1)
        bits.forEach { bit -> words[bit / 32] = words[bit / 32] or (1 shl (bit % 32)) }
        return words
    }

    /** The inverse of [capWords]; trailing empty words are irrelevant. */
    fun capsFrom(words: List<Long>): Set<Int> = buildSet {
        words.forEachIndexed { index, word ->
            repeat(32) { bit ->
                if (word and (1L shl bit) != 0L) add(index * 32 + bit)
            }
        }
    }

    /**
     * The first message a channel sends: a link header plus the fixed link
     * message and its capability words. `caps_offset` is counted from the start
     * of the link message itself (after the 16-byte header), which is what
     * spice-server's `reds_handle_link` reads.
     */
    fun linkRequest(
        connectionId: Int,
        channelType: Int,
        channelId: Int,
        commonCaps: List<Int> = emptyList(),
        channelCaps: List<Int> = emptyList(),
    ): ByteArray {
        val common = capWords(commonCaps)
        val channel = capWords(channelCaps)
        val sink = SpiceSink(64)
        sink.u32(magic)
        sink.u32(versionMajor)
        sink.u32(versionMinor)
        sink.u32(linkMessBytes + (common.size + channel.size) * 4)
        sink.u32(connectionId)
        sink.u8(channelType)
        sink.u8(channelId)
        sink.u32(common.size)
        sink.u32(channel.size)
        sink.u32(linkMessBytes)
        common.forEach { sink.u32(it) }
        channel.forEach { sink.u32(it) }
        return sink.toByteArray()
    }

    /** The 16-byte header a server sends before its reply, verified not trusted. */
    fun parseLinkHeader(bytes: ByteArray): Int {
        if (bytes.size < linkHeaderBytes) throw spiceHandshakeBroken
        val body = SpiceBody(bytes)
        if (body.u32() != magic.toLong()) throw spiceHandshakeBroken
        val major = body.u32()
        val minor = body.u32()
        if (major != versionMajor.toLong() || minor < versionMinor.toLong()) {
            throw spiceHandshakeBroken
        }
        val size = body.u32()
        if (size < 4 || size > maximumMessageBytes) throw spiceHandshakeBroken
        return size.toInt()
    }

    /** The server's answer to a link request, including its ticketing public key. */
    fun parseLinkReply(body: ByteArray): SpiceLinkReply {
        if (body.size < linkReplyBytes) throw spiceHandshakeBroken
        val reader = SpiceBody(body)
        val error = reader.u32().toInt()
        val key = reader.take(publicKeyBytes)
        val commonWords = reader.u32().toInt()
        val channelWords = reader.u32().toInt()
        val capsOffset = reader.u32().toInt()
        if (commonWords !in 0..64 || channelWords !in 0..64) throw spiceHandshakeBroken
        if (capsOffset < linkReplyBytes || capsOffset > body.size) throw spiceHandshakeBroken
        val words = mutableListOf<Long>()
        val needed = (commonWords + channelWords) * 4
        if (capsOffset + needed > body.size) throw spiceHandshakeBroken
        var at = capsOffset
        repeat(commonWords + channelWords) {
            words += SpiceBody(body).u32At(at)
            at += 4
        }
        val common = capsFrom(words.take(commonWords))
        val channel = capsFrom(words.drop(commonWords))
        return SpiceLinkReply(error, key, common, channel)
    }

    /** The main channel's first message: the session id later channels must reuse. */
    fun parseLinkInit(body: ByteArray): SpiceLinkInit {
        if (body.size < 20) throw spiceHandshakeBroken
        val reader = SpiceBody(body)
        return SpiceLinkInit(
            sessionId = reader.u32().toInt(),
            displayChannelsHint = reader.u32().toInt(),
            supportedMouseModes = reader.u32().toInt(),
            currentMouseMode = reader.u32().toInt(),
            agentConnected = reader.u32() != 0L,
        )
    }

    /** One client message wrapped in the 18-byte data header. */
    fun frame(type: Int, body: ByteArray, serial: Long): ByteArray {
        val sink = SpiceSink(dataHeaderBytes + body.size)
        sink.u64(serial)
        sink.u16(type)
        sink.u32(body.size)
        sink.u32(0)
        sink.bytes(body)
        return sink.toByteArray()
    }

    /** `SpiceLinkAuthMechanism`: sent only when the server offers auth selection. */
    fun authMechanism(mechanism: Int): ByteArray = SpiceSink(4).apply { u32(mechanism) }.toByteArray()

    /**
     * `SPICE_MSGC_DISPLAY_INIT` with every cache at zero: this client keeps no
     * pixmap or GLZ cache, so the server must not send `FROM_CACHE` images.
     */
    fun displayInit(): ByteArray = SpiceSink(14).apply {
        u8(0)
        u64(0)
        u8(0)
        u32(0)
    }.toByteArray()

    fun preferredCompression(compression: Int): ByteArray =
        SpiceSink(1).apply { u8(compression) }.toByteArray()

    fun mouseModeRequest(mode: Int): ByteArray = SpiceSink(2).apply { u16(mode) }.toByteArray()

    fun mousePosition(x: Int, y: Int, buttons: Int, displayId: Int): ByteArray = SpiceSink(11).apply {
        u32(x)
        u32(y)
        u16(buttons)
        u8(displayId)
    }.toByteArray()

    /** Server mouse mode's relative movement, with the held buttons. */
    fun mouseMotion(dx: Int, dy: Int, buttons: Int): ByteArray = SpiceSink(10).apply {
        u32(dx)
        u32(dy)
        u16(buttons)
    }.toByteArray()

    fun mousePress(button: Int, buttons: Int): ByteArray = SpiceSink(3).apply {
        u8(button)
        u16(buttons)
    }.toByteArray()

    fun mouseRelease(button: Int, buttons: Int): ByteArray = mousePress(button, buttons)

    fun ackSync(generation: Long): ByteArray = SpiceSink(4).apply {
        u32(generation.toInt())
    }.toByteArray()

    fun ack(): ByteArray = ByteArray(0)

    /** Answers `SPICE_MSG_PING` with the same id and timestamp, as the server expects. */
    fun pong(id: Long, timestamp: Long): ByteArray = SpiceSink(12).apply {
        u32(id.toInt())
        u64(timestamp)
    }.toByteArray()

    fun pingId(body: ByteArray): Long = SpiceBody(body).u32()
}

/** The validated link reply: an error code, the ticketing key and the server's caps. */
class SpiceLinkReply(
    val error: Int,
    val publicKey: ByteArray,
    val commonCaps: Set<Int>,
    val channelCaps: Set<Int>,
)

/** What the main channel reports once the ticket is accepted. */
data class SpiceLinkInit(
    val sessionId: Int,
    val displayChannelsHint: Int,
    val supportedMouseModes: Int,
    val currentMouseMode: Int,
    val agentConnected: Boolean,
)

/** One server message, read out of the stream with its own serial. */
class SpiceFrame(
    val serial: Long,
    val type: Int,
    val body: ByteArray,
)

/**
 * Buffers the byte stream and yields whole frames. A frame is only taken when
 * its declared size is fully present, and a size beyond the ceiling is refused
 * so a hostile or broken server cannot make the app allocate without bound.
 */
class SpiceFrameQueue {

    private var data = ByteArray(4096)
    private var start = 0
    private var end = 0
    private val pending = ArrayDeque<SpiceFrame>()

    val buffered: Int get() = end - start

    fun add(chunk: ByteArray) {
        if (chunk.isEmpty()) return
        val needed = buffered + chunk.size
        if (needed > SpiceProtocol.maximumBufferedBytes) throw spiceHandshakeBroken
        if (end + chunk.size > data.size) {
            if (needed <= data.size) {
                data.copyInto(data, 0, start, end)
                start = 0
                end = buffered
            } else {
                var capacity = if (data.isEmpty()) 4096 else data.size
                while (capacity < needed) capacity *= 2
                val bigger = ByteArray(capacity)
                data.copyInto(bigger, 0, start, end)
                data = bigger
                start = 0
                end = buffered
            }
        }
        chunk.copyInto(data, end)
        end += chunk.size
    }

    fun next(): SpiceFrame? {
        pending.removeFirstOrNull()?.let { return it }
        if (buffered < SpiceProtocol.dataHeaderBytes) return null
        val header = SpiceBody(data, start, end)
        val serial = header.u64()
        val type = header.u16()
        val size = header.u32()
        val subList = header.u32()
        if (size > SpiceProtocol.maximumMessageBytes) throw spiceHandshakeBroken
        if (buffered < SpiceProtocol.dataHeaderBytes + size) return null
        val bodyStart = start + SpiceProtocol.dataHeaderBytes
        val body = data.copyOfRange(bodyStart, bodyStart + size.toInt())
        start += SpiceProtocol.dataHeaderBytes + size.toInt()
        if (start >= end) {
            start = 0
            end = 0
        }
        if (subList != 0L) {
            expand(serial, body, subList.toInt())
            return pending.removeFirstOrNull()
        }
        return SpiceFrame(serial, type, body)
    }

    fun clear() {
        data = ByteArray(0)
        start = 0
        end = 0
        pending.clear()
    }

    /**
     * `sub_list` points at a `SpiceSubMessageList` of `{uint16 count, uint32
     * offsets[count]}`; each offset names a `SpiceSubMessage` (`{uint16 type,
     * uint32 size}`) followed by its own body. They are yielded as ordinary
     * frames so no caller has to know about the envelope.
     */
    private fun expand(serial: Long, body: ByteArray, subList: Int) {
        if (subList < 0 || subList + 2 > body.size) throw spiceHandshakeBroken
        val reader = SpiceBody(body)
        val count = reader.u16At(subList)
        if (count > 1024) throw spiceHandshakeBroken
        repeat(count) { index ->
            val at = reader.u32At(subList + 2 + index * 4).toInt()
            if (at < 0 || at + 6 > body.size) throw spiceHandshakeBroken
            val type = reader.u16At(at)
            val size = reader.u32At(at + 2).toInt()
            if (size < 0 || size > SpiceProtocol.maximumMessageBytes) throw spiceHandshakeBroken
            val from = at + 6
            if (from + size > body.size) throw spiceHandshakeBroken
            pending += SpiceFrame(
                serial = serial,
                type = type,
                body = body.copyOfRange(from, from + size),
            )
        }
    }
}

/** `SpiceRect`: the wire order is top, left, bottom, right. */
data class SpiceRect(val top: Int, val left: Int, val bottom: Int, val right: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/** A bounds-checked reader; running off the end is a broken message, not a guess. */
class SpiceBody(
    private val bytes: ByteArray,
    private var at: Int = 0,
    private val limit: Int = bytes.size,
) {

    val remaining: Int get() = limit - at
    val position: Int get() = at

    fun u8(): Int {
        need(1)
        return bytes[at++].toInt() and 0xff
    }

    fun u16(): Int {
        need(2)
        val value = (bytes[at].toInt() and 0xff) or ((bytes[at + 1].toInt() and 0xff) shl 8)
        at += 2
        return value
    }

    fun u32(): Long {
        need(4)
        val value =
            (bytes[at].toLong() and 0xff) or
                ((bytes[at + 1].toLong() and 0xff) shl 8) or
                ((bytes[at + 2].toLong() and 0xff) shl 16) or
                ((bytes[at + 3].toLong() and 0xff) shl 24)
        at += 4
        return value
    }

    fun i32(): Int = u32().toInt()

    fun u64(): Long {
        need(8)
        val low = u32()
        val high = u32()
        return low or (high shl 32)
    }

    fun rect(): SpiceRect {
        val top = i32()
        val left = i32()
        val bottom = i32()
        val right = i32()
        return SpiceRect(top, left, bottom, right)
    }

    fun pointX(): Int = i32()

    fun pointY(): Int = i32()

    fun take(count: Int): ByteArray {
        if (count < 0) throw spiceHandshakeBroken
        need(count)
        val out = bytes.copyOfRange(at, at + count)
        at += count
        return out
    }

    fun skip(count: Int) {
        need(count)
        at += count
    }

    fun u16At(offset: Int): Int {
        if (offset < 0 || offset + 2 > limit) throw spiceHandshakeBroken
        return (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)
    }

    fun u32At(offset: Int): Long {
        if (offset < 0 || offset + 4 > limit) throw spiceHandshakeBroken
        return (bytes[offset].toLong() and 0xff) or
            ((bytes[offset + 1].toLong() and 0xff) shl 8) or
            ((bytes[offset + 2].toLong() and 0xff) shl 16) or
            ((bytes[offset + 3].toLong() and 0xff) shl 24)
    }

    /** A reader over the same message starting at an absolute offset. */
    fun at(offset: Int): SpiceBody {
        if (offset < 0 || offset > limit) throw spiceHandshakeBroken
        return SpiceBody(bytes, offset, limit)
    }

    private fun need(count: Int) {
        if (count < 0 || at + count > limit) throw spiceHandshakeBroken
    }
}

/** A growable little-endian writer for the small client messages. */
internal class SpiceSink(initial: Int) {
    private var data = ByteArray(if (initial > 0) initial else 16)
    private var size = 0

    fun u8(value: Int) {
        ensure(1)
        data[size++] = value.toByte()
    }

    fun u16(value: Int) {
        ensure(2)
        data[size++] = value.toByte()
        data[size++] = (value shr 8).toByte()
    }

    fun u32(value: Int) {
        ensure(4)
        data[size++] = value.toByte()
        data[size++] = (value shr 8).toByte()
        data[size++] = (value shr 16).toByte()
        data[size++] = (value shr 24).toByte()
    }

    fun u64(value: Long) {
        u32(value.toInt())
        u32((value ushr 32).toInt())
    }

    fun bytes(value: ByteArray) {
        ensure(value.size)
        value.copyInto(data, size)
        size += value.size
    }

    fun toByteArray(): ByteArray = data.copyOf(size)

    private fun ensure(count: Int) {
        if (size + count <= data.size) return
        var capacity = if (data.isEmpty()) 16 else data.size
        while (capacity < size + count) capacity *= 2
        data = data.copyOf(capacity)
    }
}

/**
 * Delivers each distinct reason once. A server that keeps sending the same
 * unsupported draw would otherwise repeat its note on every frame.
 */
internal class SpiceNotes(
    private val emit: (String) -> Unit,
    private val seen: MutableSet<String> = mutableSetOf(),
) {

    operator fun invoke(text: String) {
        if (seen.add(text)) emit(text)
    }
}

internal val spiceHandshakeBroken: ConnectionFailure
    get() = ConnectionFailure(
        ConnectionProblem.response,
        "The SPICE server answered with something this build cannot read safely, so the " +
            "display was closed. Nothing was retried.",
    )

internal fun spiceLinkRefused(error: Int, channelType: Int): ConnectionFailure {
    val name = when (error) {
        SpiceProtocol.linkErrInvalidMagic -> "an invalid protocol magic"
        SpiceProtocol.linkErrInvalidData -> "invalid data"
        SpiceProtocol.linkErrVersionMismatch -> "a protocol version mismatch"
        SpiceProtocol.linkErrNeedSecured -> "a secured connection was required"
        SpiceProtocol.linkErrNeedUnsecured -> "an unsecured connection was required"
        SpiceProtocol.linkErrPermissionDenied -> "the ticket was refused"
        SpiceProtocol.linkErrBadConnectionId -> "an unknown session id"
        SpiceProtocol.linkErrChannelNotAvailable -> "that channel is not available"
        else -> "error $error"
    }
    val channel = when (channelType) {
        SpiceProtocol.channelMain -> "session"
        SpiceProtocol.channelDisplay -> "display"
        SpiceProtocol.channelInputs -> "input"
        SpiceProtocol.channelCursor -> "pointer"
        else -> "channel"
    }
    return ConnectionFailure(
        ConnectionProblem.response,
        "The SPICE $channel channel was refused: $name. The VNC console is still available.",
    )
}

internal val spiceTicketPlatformGap = ConnectionFailure(
    ConnectionProblem.unsupported,
    "This platform cannot encrypt a SPICE ticket yet, so the display was not opened. " +
        "The VNC console is still available.",
)

internal val spiceTicketRejected = ConnectionFailure(
    ConnectionProblem.authentication,
    "The SPICE ticket was not accepted by the guest. Proxmox issues a new one for every " +
        "attempt; ask for a fresh endpoint and try again. The VNC console still works.",
)
