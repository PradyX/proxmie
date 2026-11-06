package com.prady.proxmie.data.console

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.console.RfbBell
import com.prady.proxmie.domain.console.RfbCutText
import com.prady.proxmie.domain.console.RfbKeys
import com.prady.proxmie.domain.console.RfbServerEvent
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun u16(value: Int): ByteArray =
    byteArrayOf(((value shr 8) and 0xff).toByte(), (value and 0xff).toByte())

private fun u32(value: Int): ByteArray = u32(value.toLong() and 0xFFFFFFFFL)

private fun u32(value: Long): ByteArray = byteArrayOf(
    ((value ushr 24) and 0xff).toByte(),
    ((value ushr 16) and 0xff).toByte(),
    ((value ushr 8) and 0xff).toByte(),
    (value and 0xff).toByte(),
)

private fun concat(vararg parts: ByteArray): ByteArray {
    val out = ByteArray(parts.sumOf { it.size })
    var at = 0
    for (part in parts) {
        part.copyInto(out, at)
        at += part.size
    }
    return out
}

private fun pixelFormat(
    bitsPerPixel: Int = 32,
    depth: Int = 24,
    bigEndian: Boolean = false,
    trueColour: Boolean = true,
    redMax: Int = 255,
    greenMax: Int = 255,
    blueMax: Int = 255,
    redShift: Int = 0,
    greenShift: Int = 8,
    blueShift: Int = 16,
): ByteArray = byteArrayOf(
    bitsPerPixel.toByte(),
    depth.toByte(),
    (if (bigEndian) 1 else 0).toByte(),
    (if (trueColour) 1 else 0).toByte(),
    ((redMax shr 8) and 0xff).toByte(),
    (redMax and 0xff).toByte(),
    ((greenMax shr 8) and 0xff).toByte(),
    (greenMax and 0xff).toByte(),
    ((blueMax shr 8) and 0xff).toByte(),
    (blueMax and 0xff).toByte(),
    redShift.toByte(),
    greenShift.toByte(),
    blueShift.toByte(),
    0,
    0,
    0,
)

private fun serverInit(
    width: Int,
    height: Int,
    format: ByteArray? = null,
    name: String = "fixture-vm",
): ByteArray {
    val nameBytes = name.encodeToByteArray()
    return concat(
        u16(width),
        u16(height),
        format ?: pixelFormat(),
        u32(nameBytes.size),
        nameBytes,
    )
}

private fun rect(
    x: Int,
    y: Int,
    width: Int,
    height: Int,
    encoding: Int,
    extra: ByteArray = ByteArray(0),
): ByteArray = concat(u16(x), u16(y), u16(width), u16(height), u32(encoding), extra)

private fun framebufferUpdate(vararg rects: ByteArray): ByteArray =
    concat(byteArrayOf(0, 0), u16(rects.size), *rects)

private class Harness(password: String? = "password") {
    val outgoing = mutableListOf<ByteArray>()
    val events = mutableListOf<RfbServerEvent>()
    var failure: ConnectionFailure? = null
    var ready = false
    var updates = 0

    val client = RfbClient(
        password = password,
        outgoing = { outgoing += it },
        ready = { ready = true },
        failed = { failure = it },
        updated = { updates++ },
        onEvent = { events += it },
    )

    fun feed(bytes: ByteArray, split: Boolean = false) {
        if (!split) {
            client.write(bytes)
            return
        }
        for (byte in bytes) client.write(byteArrayOf(byte))
    }

    /** Drives the handshake up to (but not including) ServerInit. */
    fun handshake(
        format: ByteArray? = null,
        security: Int = RfbProtocol.vncSecurity,
        width: Int = 4,
        height: Int = 2,
    ) {
        feed("RFB 003.008\n".encodeToByteArray())
        feed(byteArrayOf(1, security.toByte()))
        if (security == RfbProtocol.vncSecurity) {
            feed(ByteArray(16) { it.toByte() })
        }
        feed(u32(0))
        feed(serverInit(width, height, format))
    }

    val sentVersion: ByteArray get() = outgoing[0]
    val securityChoice: ByteArray get() = outgoing[1]
    val authResponse: ByteArray get() = outgoing[2]
}

class RfbClientTest {

    @Test
    fun vncAuthenticationMatchesAnIndependentDesReferenceVector() {
        // Reference ciphertext generated with LibreSSL: key 0E86CECEEEF64E26 is
        // the bit-reversed "password"; the challenge is 0x00, 0x11 .. 0xFF.
        val challenge = ByteArray(16) { (it * 17).toByte() }
        val response = RfbProtocol.vncResponse("password", challenge)
        assertNotNull(response)
        assertEquals(
            "b7b9c87777661a7a2299733209bfdfce",
            response.joinToString("") { byte ->
                (byte.toInt() and 0xff).toString(16).padStart(2, '0')
            },
        )
    }

    @Test
    fun aShortPasswordIsZeroPaddedAndAnEmptyPasswordIsRefused() {
        val challenge = ByteArray(16)
        assertNull(RfbProtocol.vncResponse("", challenge))
        assertNull(RfbProtocol.vncResponse(null, challenge))
        assertNotNull(RfbProtocol.vncResponse("p", challenge))
    }

    @Test
    fun theHandshakeNegotiatesVncAuthAndCompletesOnServerInit() {
        val harness = Harness()
        harness.handshake()
        assertContentEquals("RFB 003.008\n".encodeToByteArray(), harness.sentVersion)
        assertContentEquals(byteArrayOf(RfbProtocol.vncSecurity.toByte()), harness.securityChoice)
        assertEquals(16, harness.authResponse.size)
        assertNull(harness.failure)
        assertTrue(harness.ready)
        assertEquals(4, harness.client.display!!.width)
        assertEquals(2, harness.client.display!!.height)
        // The last two messages advertise Raw/DesktopSize and request the screen.
        assertEquals(2, harness.outgoing[harness.outgoing.size - 2][0].toInt())
        assertContentEquals(
            RfbProtocol.framebufferUpdateRequest(incremental = false, x = 0, y = 0, width = 4, height = 2),
            harness.outgoing.last(),
        )
    }

    @Test
    fun theHandshakeSurvivesAByteAtATimeTransport() {
        val harness = Harness()
        harness.feed("RFB 003.008\n".encodeToByteArray(), split = true)
        harness.feed(byteArrayOf(1, RfbProtocol.vncSecurity.toByte()), split = true)
        harness.feed(ByteArray(16), split = true)
        harness.feed(u32(0), split = true)
        harness.feed(serverInit(3, 3), split = true)
        assertTrue(harness.ready)
        assertNull(harness.failure)
    }

    @Test
    fun anUnofferedSecurityTypeFailsHonestlyInsteadOfGuessing() {
        val harness = Harness()
        harness.feed("RFB 003.008\n".encodeToByteArray())
        harness.feed(byteArrayOf(1, 19))
        assertEquals(RfbClient.unsupportedSecurity, harness.failure)
        assertFalse(harness.ready)
    }

    @Test
    fun aRefusedVncResultNeverBecomesASession() {
        val harness = Harness()
        harness.feed("RFB 003.008\n".encodeToByteArray())
        harness.feed(byteArrayOf(1, RfbProtocol.vncSecurity.toByte()))
        harness.feed(ByteArray(16))
        harness.feed(u32(1))
        assertEquals(RfbClient.refused, harness.failure)
        assertFalse(harness.ready)
    }

    @Test
    fun aNoneSecuritySessionStillExpectsTheThreeEightSecurityResult() {
        val harness = Harness(password = null)
        harness.feed("RFB 003.008\n".encodeToByteArray())
        harness.feed(byteArrayOf(1, RfbProtocol.noneSecurity.toByte()))
        assertContentEquals(byteArrayOf(RfbProtocol.noneSecurity.toByte()), harness.outgoing.last())
        assertFalse(harness.ready)
        harness.feed(u32(0))
        harness.feed(serverInit(2, 2))
        assertTrue(harness.ready)
    }

    @Test
    fun rawPixelsAreConvertedFromTheServerFormatNotAGuess() {
        // PVE's common layout: 32bpp little-endian with red at shift 16.
        val harness = Harness()
        harness.handshake(format = pixelFormat(redShift = 16, greenShift = 8, blueShift = 0))
        harness.feed(
            framebufferUpdate(
                rect(
                    0, 0, 2, 1, RfbProtocol.rawEncoding,
                    byteArrayOf(
                        0x00, 0x00, 0xff.toByte(), 0x00, // red
                        0x00, 0xff.toByte(), 0x00, 0x00, // green
                    ),
                ),
            ),
        )
        val pixels = harness.client.display!!.pixels
        assertEquals(0xFFFF0000.toInt(), pixels[0])
        assertEquals(0xFF00FF00.toInt(), pixels[1])
        assertEquals(1, harness.updates)
    }

    @Test
    fun sixteenBitAndBigEndianFormatsDecodeCorrectly() {
        val harness = Harness(password = null)
        harness.handshake(
            security = RfbProtocol.noneSecurity,
            format = pixelFormat(
                bitsPerPixel = 16,
                depth = 16,
                bigEndian = true,
                redMax = 31,
                greenMax = 63,
                blueMax = 31,
                redShift = 11,
                greenShift = 5,
                blueShift = 0,
            ),
        )
        // Pure red in big-endian RGB565 is 0xF800.
        harness.feed(
            framebufferUpdate(
                rect(0, 0, 1, 1, RfbProtocol.rawEncoding, byteArrayOf(0xf8.toByte(), 0x00)),
            ),
        )
        assertEquals(0xFFFF0000.toInt(), harness.client.display!!.pixels[0])
    }

    @Test
    fun anEightBitColourMapIsAppliedToMappedPixels() {
        val harness = Harness(password = null)
        harness.handshake(
            security = RfbProtocol.noneSecurity,
            format = pixelFormat(
                bitsPerPixel = 8,
                depth = 8,
                trueColour = false,
                redMax = 255,
                greenMax = 255,
                blueMax = 255,
            ),
        )
        // Index 1 becomes pure blue through SetColourMapEntries.
        harness.feed(
            byteArrayOf(1, 0, 0, 1, 0, 1, 0x00, 0x00, 0x00, 0x00, 0xff.toByte(), 0xff.toByte()),
        )
        harness.feed(
            framebufferUpdate(rect(0, 0, 1, 1, RfbProtocol.rawEncoding, byteArrayOf(1))),
        )
        assertEquals(0xFF0000FF.toInt(), harness.client.display!!.pixels[0])
    }

    @Test
    fun aDesktopResizeReallocatesAndAsksForAFullRefresh() {
        val harness = Harness()
        harness.handshake()
        harness.outgoing.clear()
        harness.feed(framebufferUpdate(rect(0, 0, 6, 3, RfbProtocol.desktopSizeEncoding)))
        assertEquals(6, harness.client.display!!.width)
        assertEquals(3, harness.client.display!!.height)
        assertEquals(1, harness.outgoing.size)
        assertContentEquals(
            RfbProtocol.framebufferUpdateRequest(incremental = false, x = 0, y = 0, width = 6, height = 3),
            harness.outgoing.single(),
        )
    }

    @Test
    fun anUnadvertisedEncodingFailsHonestly() {
        val harness = Harness()
        harness.handshake()
        harness.feed(framebufferUpdate(rect(0, 0, 1, 1, 5)))
        assertEquals(RfbClient.unsupportedEncoding, harness.failure)
    }

    @Test
    fun anUnsupportedPixelFormatIsRefusedBeforeAnyPixelsDecode() {
        val harness = Harness()
        harness.feed("RFB 003.008\n".encodeToByteArray())
        harness.feed(byteArrayOf(1, RfbProtocol.noneSecurity.toByte()))
        harness.feed(u32(0))
        harness.feed(serverInit(2, 2, pixelFormat(bitsPerPixel = 24, depth = 24)))
        assertEquals(RfbClient.unsupportedFormat, harness.failure)
        assertFalse(harness.ready)
    }

    @Test
    fun anOversizedDisplayIsRefusedInsteadOfAllocated() {
        val harness = Harness()
        harness.feed("RFB 003.008\n".encodeToByteArray())
        harness.feed(byteArrayOf(1, RfbProtocol.noneSecurity.toByte()))
        harness.feed(u32(0))
        harness.feed(serverInit(4096, 3000))
        assertEquals(RfbClient.tooLarge, harness.failure)
    }

    @Test
    fun bellAndRemoteClipboardMessagesSurfaceAsEvents() {
        val harness = Harness()
        harness.handshake()
        harness.feed(byteArrayOf(2))
        val text = "copied".encodeToByteArray()
        harness.feed(concat(byteArrayOf(3, 0, 0, 0), u32(text.size), text))
        assertEquals(1, harness.events.filterIsInstance<RfbBell>().size)
        assertEquals("copied", harness.events.filterIsInstance<RfbCutText>().single().text)
    }

    @Test
    fun inputMessagesUseTheDocumentedRfbWireForm() {
        val harness = Harness()
        harness.handshake()
        harness.outgoing.clear()
        harness.client.pointer(x = 2, y = 1, buttons = 1)
        harness.client.key(keysym = RfbKeys.enter, down = true)
        harness.client.key(keysym = RfbKeys.enter, down = false)
        // A wheel notch carries whatever buttons are currently held...
        harness.client.scroll(up = true)
        // ...and the released state once the user lets go.
        harness.client.pointer(x = 2, y = 1, buttons = 0)
        harness.client.scroll(up = true)
        assertContentEquals(byteArrayOf(5, 1, 0, 2, 0, 1), harness.outgoing[0])
        assertContentEquals(byteArrayOf(4, 1, 0, 0, 0, 0, 0xff.toByte(), 0x0d), harness.outgoing[1])
        assertContentEquals(byteArrayOf(4, 0, 0, 0, 0, 0, 0xff.toByte(), 0x0d), harness.outgoing[2])
        assertContentEquals(byteArrayOf(5, 0x09, 0, 2, 0, 1), harness.outgoing[3])
        assertContentEquals(byteArrayOf(5, 0x01, 0, 2, 0, 1), harness.outgoing[4])
        assertContentEquals(byteArrayOf(5, 0, 0, 2, 0, 1), harness.outgoing[5])
        assertContentEquals(byteArrayOf(5, 0x08, 0, 2, 0, 1), harness.outgoing[6])
        assertContentEquals(byteArrayOf(5, 0, 0, 2, 0, 1), harness.outgoing[7])
    }

    @Test
    fun inputIsRefusedUntilTheSessionIsReady() {
        val harness = Harness()
        harness.feed("RFB 003.008\n".encodeToByteArray())
        harness.outgoing.clear()
        harness.client.pointer(x = 0, y = 0, buttons = 1)
        harness.client.key(keysym = 65, down = true)
        assertTrue(harness.outgoing.isEmpty())
    }
}
