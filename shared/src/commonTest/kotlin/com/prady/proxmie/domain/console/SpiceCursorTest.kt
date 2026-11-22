package com.prady.proxmie.domain.console

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpiceCursorTest {

    private fun alphaCursor(width: Int, height: Int, hotX: Int, hotY: Int): ByteArray {
        val header = le16(0) + le64(7) + byteArrayOf(SpiceProtocol.cursorTypeAlpha.toByte()) +
            le16(width) + le16(height) + le16(hotX) + le16(hotY)
        // One premultiplied red pixel per pixel, BGRA.
        val data = ByteArray(width * height * 4)
        for (index in 0 until width * height) {
            val at = index * 4
            data[at + 2] = 0xFF.toByte()
            data[at + 3] = 0xFF.toByte()
        }
        return header + data
    }

    private fun initBody(x: Int, y: Int, visible: Boolean, cursor: ByteArray): ByteArray =
        le16(x) + le16(y) + le16(0) + le16(0) + byteArrayOf(if (visible) 1 else 0) + cursor

    @Test
    fun anAlphaCursorKeepsItsShapeAndHotSpot() {
        val channel = SpiceCursorChannel()
        val notes = mutableListOf<String>()
        channel.write(
            SpiceProtocol.msgCursorInit,
            initBody(x = 120, y = 80, visible = true, cursor = alphaCursor(2, 2, 1, 1)),
            notes::add,
        )
        val state = channel.state
        assertEquals(120, state.x)
        assertEquals(80, state.y)
        assertTrue(state.visible)
        val image = assertNotNull(state.image)
        assertEquals(2, image.width)
        assertEquals(1, image.hotX)
        assertEquals(1, image.hotY)
        assertEquals(0xFFFF0000.toInt(), image.pixels[0])
        assertTrue(notes.isEmpty())
    }

    @Test
    fun movingAndHidingTheCursorKeepsTheShape() {
        val channel = SpiceCursorChannel()
        val notes = mutableListOf<String>()
        channel.write(
            SpiceProtocol.msgCursorInit,
            initBody(10, 10, true, alphaCursor(1, 1, 0, 0)),
            notes::add,
        )
        channel.write(SpiceProtocol.msgCursorMove, le16(30) + le16(40), notes::add)
        assertEquals(30, channel.state.x)
        assertEquals(40, channel.state.y)
        assertNotNull(channel.state.image)
        channel.write(SpiceProtocol.msgCursorHide, ByteArray(0), notes::add)
        assertEquals(false, channel.state.visible)
        assertNotNull(channel.state.image)
    }

    @Test
    fun aResetForgetsTheShape() {
        val channel = SpiceCursorChannel()
        val notes = mutableListOf<String>()
        channel.write(
            SpiceProtocol.msgCursorInit,
            initBody(1, 2, true, alphaCursor(1, 1, 0, 0)),
            notes::add,
        )
        channel.write(SpiceProtocol.msgCursorReset, ByteArray(0), notes::add)
        assertNull(channel.state.image)
        assertEquals(false, channel.state.visible)
    }

    @Test
    fun aMonochromeCursorBecomesBlackAndWhitePixels() {
        val channel = SpiceCursorChannel()
        val notes = mutableListOf<String>()
        // 2x1 mono cursor: stride 4 bytes, AND mask then XOR mask.
        // Left pixel: AND 0 XOR 0 -> black; right: AND 0 XOR 1 -> white.
        val header = le16(0) + le64(3) + byteArrayOf(SpiceProtocol.cursorTypeMono.toByte()) +
            le16(2) + le16(1) + le16(0) + le16(0)
        val masks = byteArrayOf(
            0b00000000,
            0,
            0,
            0,
            0b01000000,
            0,
            0,
            0,
        )
        channel.write(
            SpiceProtocol.msgCursorInit,
            initBody(0, 0, true, header + masks),
            notes::add,
        )
        val image = assertNotNull(channel.state.image)
        assertEquals(0xFF000000.toInt(), image.pixels[0])
        assertEquals(0xFFFFFFFF.toInt(), image.pixels[1])
        assertTrue(notes.isEmpty())
    }
}
