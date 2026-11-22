package com.prady.proxmie.domain.console

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpiceDisplayTest {

    private fun mode(width: Int, height: Int, bits: Int = 32) =
        le32(width) + le32(height) + le32(bits)

    private fun rect(top: Int, left: Int, bottom: Int, right: Int) =
        le32(top) + le32(left) + le32(bottom) + le32(right)

    private fun base(box: ByteArray): ByteArray = le32(0) + box + byteArrayOf(0)

    private fun mask(): ByteArray = byteArrayOf(0) + le32(0) + le32(0) + le32(0)

    private fun fillBody(box: ByteArray, colour: Int): ByteArray =
        base(box) + byteArrayOf(1) + le32(colour) + le16(0x20) + mask()

    private fun plainBody(box: ByteArray): ByteArray = base(box) + mask()

    /** A 32-bit BGRX image, top-down, one byte per channel. */
    private fun bitmapImage(width: Int, height: Int, pixels: List<Int>): ByteArray {
        val header = le64(1) + byteArrayOf(
            SpiceProtocol.imageTypeBitmap.toByte(),
            0,
        ) + le32(width) + le32(height) + byteArrayOf(
            SpiceProtocol.bitmapFmt32Bit.toByte(),
            SpiceProtocol.bitmapFlagTopDown.toByte(),
        ) + le32(width) + le32(height) + le32(width * 4) + le32(0)
        val data = ByteArray(width * height * 4)
        pixels.forEachIndexed { index, argb ->
            val at = index * 4
            data[at] = (argb and 0xff).toByte()
            data[at + 1] = ((argb shr 8) and 0xff).toByte()
            data[at + 2] = ((argb shr 16) and 0xff).toByte()
            data[at + 3] = 0
        }
        return header + data
    }

    private fun copyBody(
        box: ByteArray,
        source: ByteArray,
        image: ByteArray,
        rop: Int = 0x08,
    ): ByteArray {
        val head = base(box) + le32(0) + source + le16(rop) + byteArrayOf(0) + mask()
        val imageOffset = head.size
        val patched = head.copyOf()
        le32(imageOffset).copyInto(patched, 21)
        return patched + image
    }

    private fun display(): SpiceDisplay {
        val display = SpiceDisplay()
        val notes = mutableListOf<String>()
        display.write(SpiceProtocol.msgDisplayMode, mode(4, 4), notes::add)
        return display
    }

    @Test
    fun aModeCreatesThePictureAtTheReportedSize() {
        val display = display()
        val frame = assertNotNull(display.framebuffer)
        assertEquals(4, frame.width)
        assertEquals(4, frame.height)
        assertEquals(0xFF000000.toInt(), frame.pixels[0])
    }

    private fun surfaceBody(id: Int, width: Int, height: Int, flags: Int) =
        le32(id) + le32(width) + le32(height) + le32(32) + le32(flags)

    @Test
    fun aPrimarySurfaceIsThePictureNotAnOffScreenOne() {
        val display = SpiceDisplay()
        val notes = mutableListOf<String>()
        val changed = display.write(
            SpiceProtocol.msgDisplaySurfaceCreate,
            surfaceBody(0, 6, 4, SpiceProtocol.surfaceFlagPrimary),
            notes::add,
        )
        assertTrue(changed)
        val frame = assertNotNull(display.framebuffer)
        assertEquals(6, frame.width)
        assertEquals(4, frame.height)
        assertTrue(notes.isEmpty(), notes.toString())
        assertEquals(0, display.skipped)
    }

    @Test
    fun anOffScreenSurfaceIsNamedOnceAndSkipped() {
        val display = SpiceDisplay()
        val notes = mutableListOf<String>()
        val changed = display.write(
            SpiceProtocol.msgDisplaySurfaceCreate,
            surfaceBody(7, 6, 4, 0),
            notes::add,
        )
        assertEquals(false, changed)
        assertNull(display.framebuffer)
        assertEquals(1, notes.size, notes.toString())
        assertTrue(notes.single().contains("off-screen"))
        assertEquals(1, display.skipped)
    }

    @Test
    fun destroyingThePrimarySurfaceClearsThePicture() {
        val display = display()
        assertNotNull(display.framebuffer)
        display.write(SpiceProtocol.msgDisplaySurfaceDestroy, le32(0)) {}
        assertNull(display.framebuffer)
    }

    @Test
    fun aSolidFillPaintsItsBox() {
        val display = display()
        val notes = mutableListOf<String>()
        val changed = display.write(
            SpiceProtocol.msgDisplayDrawFill,
            fillBody(rect(1, 1, 3, 3), 0x00FF00),
            notes::add,
        )
        assertTrue(changed)
        val frame = display.framebuffer!!
        assertEquals(0xFF00FF00.toInt(), frame.pixels[1 * 4 + 1])
        assertEquals(0xFF00FF00.toInt(), frame.pixels[2 * 4 + 2])
        // Outside the box the picture is untouched.
        assertEquals(0xFF000000.toInt(), frame.pixels[0])
        assertTrue(notes.isEmpty())
    }

    @Test
    fun blacknessAndWhitenessPaintTheirBox() {
        val display = display()
        val notes = mutableListOf<String>()
        display.write(SpiceProtocol.msgDisplayDrawWhiteness, plainBody(rect(0, 0, 2, 2)), notes::add)
        assertEquals(0xFFFFFFFF.toInt(), display.framebuffer!!.pixels[0])
        display.write(SpiceProtocol.msgDisplayDrawBlackness, plainBody(rect(0, 0, 2, 2)), notes::add)
        assertEquals(0xFF000000.toInt(), display.framebuffer!!.pixels[0])
    }

    @Test
    fun inversFlipsTheBoxWithoutTouchingItsAlpha() {
        val display = display()
        val notes = mutableListOf<String>()
        display.write(SpiceProtocol.msgDisplayDrawFill, fillBody(rect(0, 0, 4, 4), 0xFFFFFF), notes::add)
        display.write(SpiceProtocol.msgDisplayDrawInvers, plainBody(rect(0, 0, 1, 1)), notes::add)
        assertEquals(0xFF000000.toInt(), display.framebuffer!!.pixels[0])
        assertEquals(0xFFFFFFFF.toInt(), display.framebuffer!!.pixels[1])
    }

    @Test
    fun aBitmapCopyLandsInItsDestinationBox() {
        val display = display()
        val notes = mutableListOf<String>()
        // Two pixels: red at 0,0 and green at 1,0.
        val image = bitmapImage(2, 1, listOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt()))
        val changed = display.write(
            SpiceProtocol.msgDisplayDrawCopy,
            copyBody(rect(1, 1, 2, 3), rect(0, 0, 1, 2), image),
            notes::add,
        )
        assertTrue(changed)
        val frame = display.framebuffer!!
        assertEquals(0xFFFF0000.toInt(), frame.pixels[1 * 4 + 1])
        assertEquals(0xFF00FF00.toInt(), frame.pixels[1 * 4 + 2])
        assertTrue(notes.isEmpty(), notes.toString())
    }

    @Test
    fun anLzRgbCopyLandsInItsDestinationBox() {
        val display = display()
        val notes = mutableListOf<String>()
        val changed = display.write(
            SpiceProtocol.msgDisplayDrawCopy,
            copyBody(
                rect(1, 1, 2, 3),
                rect(0, 0, 1, 2),
                lzImage(2, 1, listOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt())),
            ),
            notes::add,
        )
        assertTrue(changed)
        val frame = display.framebuffer!!
        assertEquals(0xFFFF0000.toInt(), frame.pixels[1 * 4 + 1])
        assertEquals(0xFF00FF00.toInt(), frame.pixels[1 * 4 + 2])
        assertTrue(notes.isEmpty(), notes.toString())
        assertEquals(0, display.skipped)
    }

    @Test
    fun oneBrokenDrawIsNotedAndTheNextOneStillPaints() {
        val display = display()
        val notes = mutableListOf<String>()
        // An LZ image whose stream is truncated: the draw is skipped, not guessed at.
        val truncated = le64(1) + byteArrayOf(
            SpiceProtocol.imageTypeLzRgb.toByte(),
            0,
        ) + le32(2) + le32(1) + le32(40) + "  ZL".encodeToByteArray()
        display.write(
            SpiceProtocol.msgDisplayDrawCopy,
            copyBody(rect(0, 0, 2, 1), rect(0, 0, 1, 2), truncated),
            notes::add,
        )
        assertEquals(1, display.skipped, notes.toString())
        val changed = display.write(
            SpiceProtocol.msgDisplayDrawFill,
            fillBody(rect(0, 0, 1, 1), 0x00FF00),
            notes::add,
        )
        assertTrue(changed)
        assertEquals(0xFF00FF00.toInt(), display.framebuffer!!.pixels[0])
    }

    private fun be32(value: Int) = byteArrayOf(
        (value ushr 24).toByte(),
        (value ushr 16).toByte(),
        (value ushr 8).toByte(),
        value.toByte(),
    )

    /** An `LZ_RGB` image: its descriptor, the stream's length, then the stream. */
    private fun lzImage(width: Int, height: Int, pixels: List<Int>): ByteArray {
        val descriptor = le64(1) + byteArrayOf(
            SpiceProtocol.imageTypeLzRgb.toByte(),
            0,
        ) + le32(width) + le32(height)
        val stream = "  ZL".encodeToByteArray() + be32(0x00010001) + be32(8) +
            be32(width) + be32(height) + be32(width * 4) + be32(1) +
            byteArrayOf((pixels.size - 1).toByte()) +
            pixels.fold(ByteArray(0)) { acc, argb ->
                acc + byteArrayOf(
                    (argb and 0xff).toByte(),
                    ((argb shr 8) and 0xff).toByte(),
                    ((argb shr 16) and 0xff).toByte(),
                )
            }
        return descriptor + le32(stream.size) + stream
    }

    @Test
    fun copyBitsMovesPixelsInsideThePicture() {
        val display = display()
        val notes = mutableListOf<String>()
        display.write(SpiceProtocol.msgDisplayDrawFill, fillBody(rect(0, 0, 1, 1), 0x123456), notes::add)
        // COPY_BITS: base plus the source position.
        val body = base(rect(0, 1, 1, 2)) + le32(0) + le32(0)
        display.write(SpiceProtocol.msgDisplayCopyBits, body, notes::add)
        assertEquals(0xFF123456.toInt(), display.framebuffer!!.pixels[1])
    }

    @Test
    fun aCompressedImageIsNamedOnceAndSkipped() {
        val display = display()
        val notes = mutableListOf<String>()
        val image = le64(1) + byteArrayOf(
            SpiceProtocol.imageTypeQuic.toByte(),
            0,
        ) + le32(2) + le32(2) + le32(4) + le32(16)
        val changed = display.write(
            SpiceProtocol.msgDisplayDrawCopy,
            copyBody(rect(0, 0, 2, 2), rect(0, 0, 2, 2), image),
            notes::add,
        )
        assertEquals(false, changed)
        assertEquals(1, notes.size, notes.toString())
        assertTrue(notes.single().contains("QUIC"))
        assertEquals(1, display.skipped)
        // Repeating the same unsupported image does not repeat the note.
        display.write(
            SpiceProtocol.msgDisplayDrawCopy,
            copyBody(rect(0, 0, 2, 2), rect(0, 0, 2, 2), image),
            notes::add,
        )
        assertEquals(1, notes.size, notes.toString())
        assertEquals(2, display.skipped, notes.toString())
    }

    @Test
    fun anUnknownDrawIsNamedInsteadOfIgnoredSilently() {
        val display = display()
        val notes = mutableListOf<String>()
        display.write(SpiceProtocol.msgDisplayDrawRop3, base(rect(0, 0, 1, 1)) + mask(), notes::add)
        assertEquals(1, notes.size)
        assertTrue(notes.single().contains("rop3"))
        assertEquals(1, display.skipped)
    }

    @Test
    fun aRgbaCopyBlendsItsAlpha() {
        val display = display()
        val notes = mutableListOf<String>()
        // Opaque white behind, then half-transparent black over it.
        display.write(SpiceProtocol.msgDisplayDrawWhiteness, plainBody(rect(0, 0, 1, 1)), notes::add)
        val image = le64(1) + byteArrayOf(
            SpiceProtocol.imageTypeBitmap.toByte(),
            0,
        ) + le32(1) + le32(1) + byteArrayOf(
            SpiceProtocol.bitmapFmtRgba.toByte(),
            SpiceProtocol.bitmapFlagTopDown.toByte(),
        ) + le32(1) + le32(1) + le32(4) + le32(0) + byteArrayOf(0, 0, 0, 128.toByte())
        display.write(
            SpiceProtocol.msgDisplayDrawCopy,
            copyBody(rect(0, 0, 1, 1), rect(0, 0, 1, 1), image),
            notes::add,
        )
        val pixel = display.framebuffer!!.pixels[0]
        val red = (pixel shr 16) and 0xff
        assertTrue(red in 120..135, "expected a blended grey, got $red")
    }
}
