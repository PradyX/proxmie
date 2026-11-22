package com.prady.proxmie.domain.console

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun le16(value: Int): ByteArray = byteArrayOf(value.toByte(), (value shr 8).toByte())

internal fun le32(value: Int): ByteArray = byteArrayOf(
    value.toByte(),
    (value shr 8).toByte(),
    (value shr 16).toByte(),
    (value shr 24).toByte(),
)

internal fun le64(value: Long): ByteArray = le32(value.toInt()) + le32((value ushr 32).toInt())

/** The message id of one client or server frame, or null for a partial write. */
internal fun frameTypeOrNull(frame: ByteArray): Int? {
    if (frame.size < SpiceProtocol.dataHeaderBytes) return null
    val reader = SpiceBody(frame)
    reader.u64()
    return reader.u16()
}

internal fun bytes(vararg parts: ByteArray): ByteArray {
    val out = ByteArray(parts.sumOf { it.size })
    var at = 0
    parts.forEach { part ->
        part.copyInto(out, at)
        at += part.size
    }
    return out
}

class SpiceProtocolTest {

    @Test
    fun aLinkRequestCarriesTheMagicChannelAndCaps() {
        val request = SpiceProtocol.linkRequest(
            connectionId = 7,
            channelType = SpiceProtocol.channelDisplay,
            channelId = 0,
            commonCaps = listOf(SpiceProtocol.commonCapAuthSelection, SpiceProtocol.commonCapAuthSpice),
            channelCaps = listOf(SpiceProtocol.displayCapPrefCompression),
        )
        assertEquals(SpiceProtocol.linkHeaderBytes + SpiceProtocol.linkMessBytes + 8, request.size)
        val reader = SpiceBody(request)
        assertEquals(SpiceProtocol.magic.toLong(), reader.u32())
        assertEquals(2L, reader.u32())
        assertEquals(2L, reader.u32())
        assertEquals((SpiceProtocol.linkMessBytes + 8).toLong(), reader.u32())
        assertEquals(7L, reader.u32())
        assertEquals(SpiceProtocol.channelDisplay, reader.u8())
        assertEquals(0, reader.u8())
        assertEquals(1L, reader.u32())
        assertEquals(1L, reader.u32())
        assertEquals(SpiceProtocol.linkMessBytes.toLong(), reader.u32())
        // Common caps word: bits 0 and 1. Channel caps: bit 6.
        assertEquals(0b11L, reader.u32())
        assertEquals(1L shl 6, reader.u32())
    }

    @Test
    fun aReplyIsReadWithItsPublicKeyAndCapabilityBits() {
        val reply = replyPacket(
            commonCaps = setOf(SpiceProtocol.commonCapAuthSelection, SpiceProtocol.commonCapAuthSpice),
            channelCaps = setOf(SpiceProtocol.displayCapPrefCompression),
        )
        val header = reply.copyOfRange(0, 16)
        val size = SpiceProtocol.parseLinkHeader(header)
        val parsed = SpiceProtocol.parseLinkReply(reply.copyOfRange(16, 16 + size))

        assertEquals(SpiceProtocol.linkErrOk, parsed.error)
        assertEquals(SpiceProtocol.publicKeyBytes, parsed.publicKey.size)
        assertTrue(SpiceProtocol.commonCapAuthSelection in parsed.commonCaps)
        assertTrue(SpiceProtocol.commonCapAuthSpice in parsed.commonCaps)
        assertTrue(SpiceProtocol.displayCapPrefCompression in parsed.channelCaps)
    }

    @Test
    fun theFixturesTheChannelTestServesAreReadable() {
        listOf(
            replyPacket(),
            replyPacket(channelCaps = setOf(SpiceProtocol.displayCapPrefCompression)),
            replyPacket(channelCaps = setOf(SpiceProtocol.inputsCapScancode)),
        ).forEach { packet ->
            val size = SpiceProtocol.parseLinkHeader(packet.copyOfRange(0, 16))
            val parsed = SpiceProtocol.parseLinkReply(packet.copyOfRange(16, 16 + size))
            assertEquals(SpiceProtocol.linkErrOk, parsed.error)
        }
        val result = linkResultPacket()
        assertEquals(4, SpiceProtocol.parseLinkHeader(result.copyOfRange(0, 16)))
    }

    @Test
    fun aDifferentMagicIsRefused() {
        val header = replyPacket().copyOfRange(0, 16)
        header[0] = 'X'.code.toByte()
        assertFailsWith<com.prady.proxmie.domain.connections.ConnectionFailure> {
            SpiceProtocol.parseLinkHeader(header)
        }
    }

    @Test
    fun aTruncatedReplyIsRefusedInsteadOfGuessed() {
        assertFailsWith<com.prady.proxmie.domain.connections.ConnectionFailure> {
            SpiceProtocol.parseLinkReply(ByteArray(40))
        }
    }

    @Test
    fun framesAreQueuedWholeAndInOrder() {
        val queue = SpiceFrameQueue()
        val first = SpiceProtocol.frame(SpiceProtocol.msgDisplayMode, le32(800) + le32(600) + le32(32), 1)
        val second = SpiceProtocol.frame(SpiceProtocol.msgDisplayMark, ByteArray(0), 2)
        // A frame split across two reads is held until its last byte arrives.
        queue.add(first.copyOfRange(0, 10))
        assertNull(queue.next())
        queue.add(first.copyOfRange(10, first.size) + second)
        val one = queue.next()!!
        assertEquals(SpiceProtocol.msgDisplayMode, one.type)
        assertEquals(12, one.body.size)
        val two = queue.next()!!
        assertEquals(SpiceProtocol.msgDisplayMark, two.type)
        assertEquals(0, two.body.size)
        assertNull(queue.next())
    }

    @Test
    fun aSubMessageListIsExpandedIntoItsFrames() {
        // Offsets are counted from the end of the data header, so they are body
        // offsets: the list sits at 10 and its two sub-messages follow it.
        val firstBody = le32(5)
        val secondBody = le32(9)
        val listAt = 10
        val firstAt = listAt + 2 + 8
        val secondAt = firstAt + 6 + firstBody.size
        val body = bytes(
            ByteArray(listAt),
            le16(2),
            le32(firstAt),
            le32(secondAt),
            le16(301),
            le32(firstBody.size),
            firstBody,
            le16(301),
            le32(secondBody.size),
            secondBody,
        )
        val frame = bytes(le64(1), le16(SpiceProtocol.msgList), le32(body.size), le32(listAt), body)
        val queue = SpiceFrameQueue()
        queue.add(frame)
        val one = queue.next()!!
        val two = queue.next()!!
        assertEquals(301, one.type)
        assertEquals(301, two.type)
        assertEquals(5L, SpiceBody(one.body).u32())
        assertEquals(9L, SpiceBody(two.body).u32())
    }

    @Test
    fun capsRoundTripThroughTheirWords() {
        val bits = listOf(0, 1, 6, 31, 32, 40)
        val words = SpiceProtocol.capWords(bits)
        assertEquals(2, words.size)
        assertEquals(bits.toSet(), SpiceProtocol.capsFrom(words.map { it.toLong() }))
    }

    @Test
    fun inputMessagesHaveTheDocumentedSizesAndOrder() {
        assertEquals(11, SpiceProtocol.mousePosition(10, 20, 1, 0).size)
        assertEquals(10, SpiceProtocol.mouseMotion(3, -4, 0).size)
        assertEquals(3, SpiceProtocol.mousePress(4, 0).size)
        assertEquals(14, SpiceProtocol.displayInit().size)
        assertContentEquals(byteArrayOf(1), SpiceProtocol.preferredCompression(1))
        assertEquals(2, SpiceProtocol.mouseModeRequest(SpiceProtocol.mouseModeClient).size)

        val position = SpiceBody(SpiceProtocol.mousePosition(640, 480, 5, 0))
        assertEquals(640L, position.u32())
        assertEquals(480L, position.u32())
        assertEquals(5, position.u16())
        assertEquals(0, position.u8())

        val motion = SpiceBody(SpiceProtocol.mouseMotion(3, -4, 0))
        assertEquals(3, motion.i32())
        assertEquals(-4, motion.i32())
    }

    @Test
    fun aPongEchoesThePingItAnswers() {
        val ping = bytes(le32(77), le64(1_000_000L), le32(0))
        assertEquals(77L, SpiceProtocol.pingId(ping))
        val pong = SpiceBody(SpiceProtocol.pong(77, 1_000_000L))
        assertEquals(77L, pong.u32())
        assertEquals(1_000_000L, pong.u64())
    }

    @Test
    fun aFrameHeaderCarriesItsSerialTypeAndSize() {
        val frame = SpiceProtocol.frame(SpiceProtocol.msgcInputsKeyScancode, byteArrayOf(0x1c.toByte()), 9)
        val reader = SpiceBody(frame)
        assertEquals(9L, reader.u64())
        assertEquals(SpiceProtocol.msgcInputsKeyScancode, reader.u16())
        assertEquals(1L, reader.u32())
        assertEquals(0L, reader.u32())
        assertEquals(0x1c, reader.u8())
    }
}

/** A server reply packet: the link header plus a 178-byte reply and its caps. */
internal fun replyPacket(
    error: Int = 0,
    commonCaps: Set<Int> = setOf(SpiceProtocol.commonCapAuthSelection, SpiceProtocol.commonCapAuthSpice),
    channelCaps: Set<Int> = emptySet(),
    publicKey: ByteArray = ByteArray(SpiceProtocol.publicKeyBytes) { 0x5A },
): ByteArray {
    val common = SpiceProtocol.capWords(commonCaps)
    val channel = SpiceProtocol.capWords(channelCaps)
    val body = bytes(
        le32(error),
        publicKey,
        le32(common.size),
        le32(channel.size),
        le32(SpiceProtocol.linkReplyBytes),
        common.map { le32(it) }.reduceOrNull { a, b -> a + b } ?: ByteArray(0),
        channel.map { le32(it) }.reduceOrNull { a, b -> a + b } ?: ByteArray(0),
    )
    return bytes(
        le32(SpiceProtocol.magic),
        le32(2),
        le32(2),
        le32(body.size),
        body,
    )
}

/** The bare link result: a header of size 4 and an error word. */
internal fun linkResultPacket(error: Int = 0): ByteArray = bytes(
    le32(SpiceProtocol.magic),
    le32(2),
    le32(2),
    le32(4),
    le32(error),
)
