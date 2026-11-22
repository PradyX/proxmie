package com.prady.proxmie.domain.console

import com.prady.proxmie.domain.connections.ConnectionFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpiceLzTest {

    private fun be32(value: Int) = byteArrayOf(
        (value ushr 24).toByte(),
        (value ushr 16).toByte(),
        (value ushr 8).toByte(),
        value.toByte(),
    )

    /** `LZ_MAGIC` plus the version word spice-common writes for these streams. */
    private val magic = "  ZL".encodeToByteArray() + be32(0x00010001)

    private fun header(type: Int, width: Int, height: Int, stride: Int, topDown: Int = 1) =
        magic + be32(type) + be32(width) + be32(height) + be32(stride) + be32(topDown)

    /** One 32-bit pixel as the three BGR bytes the LZ stream carries. */
    private fun bgr(argb: Int) = byteArrayOf(
        (argb and 0xff).toByte(),
        ((argb shr 8) and 0xff).toByte(),
        ((argb shr 16) and 0xff).toByte(),
    )

    private fun literals(pixels: List<Int>) =
        byteArrayOf((pixels.size - 1).toByte()) + pixels.fold(ByteArray(0)) { acc, argb -> acc + bgr(argb) }

    @Test
    fun literalRunsBecomeOpaqueBgrPixels() {
        val stream = header(type = 8, width = 2, height = 1, stride = 8) +
            literals(listOf(0xFF302010.toInt(), 0xFF605040.toInt()))
        val image = assertNotNull(SpiceLz.decode(stream, 0, stream.size))
        assertEquals(2, image.width)
        assertEquals(1, image.height)
        assertEquals(0xFF302010.toInt(), image.pixels[0])
        assertEquals(0xFF605040.toInt(), image.pixels[1])
        assertEquals(false, image.hasAlpha)
    }

    @Test
    fun aRunRepeatsThePreviousPixel() {
        // Two literals, then a reference of length two at distance one: the run
        // case, which is what a flat background compresses to.
        val stream = header(type = 8, width = 4, height = 1, stride = 16) +
            literals(listOf(0xFF302010.toInt(), 0xFF605040.toInt())) +
            byteArrayOf((2 shl 5).toByte(), 0)
        val image = assertNotNull(SpiceLz.decode(stream, 0, stream.size))
        assertEquals(0xFF302010.toInt(), image.pixels[0])
        assertEquals(0xFF605040.toInt(), image.pixels[1])
        assertEquals(0xFF605040.toInt(), image.pixels[2])
        assertEquals(0xFF605040.toInt(), image.pixels[3])
    }

    @Test
    fun aReferenceCanReachFurtherBack() {
        // Distance two copies the pair already decoded.
        val stream = header(type = 8, width = 4, height = 1, stride = 16) +
            literals(listOf(0xFF302010.toInt(), 0xFF605040.toInt())) +
            byteArrayOf((2 shl 5).toByte(), 1)
        val image = assertNotNull(SpiceLz.decode(stream, 0, stream.size))
        assertEquals(0xFF302010.toInt(), image.pixels[2])
        assertEquals(0xFF605040.toInt(), image.pixels[3])
    }

    @Test
    fun bottomUpImagesAreFlippedIntoPlace() {
        val stream = header(type = 8, width = 1, height = 2, stride = 4, topDown = 0) +
            literals(listOf(0xFF302010.toInt(), 0xFF605040.toInt()))
        val image = assertNotNull(SpiceLz.decode(stream, 0, stream.size))
        assertEquals(0xFF605040.toInt(), image.pixels[0])
        assertEquals(0xFF302010.toInt(), image.pixels[1])
    }

    @Test
    fun sixteenBitPixelsWidenToOpaqueArgb() {
        // Big-endian 5-6-5: pure red is 0xF800.
        val stream = header(type = 6, width = 1, height = 1, stride = 2) +
            byteArrayOf(0, 0xF8.toByte(), 0)
        val image = assertNotNull(SpiceLz.decode(stream, 0, stream.size))
        assertEquals(0xFFFF0000.toInt(), image.pixels[0])
    }

    @Test
    fun aPaletteImageUsesItsTable() {
        val palette = intArrayOf(0xFF000000.toInt(), 0xFFFF0000.toInt())
        val stream = header(type = 5, width = 2, height = 1, stride = 2) +
            byteArrayOf(1, 1, 0)
        val image = assertNotNull(SpiceLz.decode(stream, 0, stream.size, palette))
        assertEquals(0xFFFF0000.toInt(), image.pixels[0])
        assertEquals(0xFF000000.toInt(), image.pixels[1])
    }

    @Test
    fun anRgbaImageMergesItsAlphaPlane() {
        val stream = header(type = 9, width = 1, height = 1, stride = 4) +
            literals(listOf(0xFF302010.toInt())) +
            byteArrayOf(0, 128.toByte())
        val image = assertNotNull(SpiceLz.decode(stream, 0, stream.size))
        assertEquals(0x80302010.toInt(), image.pixels[0])
        assertTrue(image.hasAlpha)
    }

    @Test
    fun aPaletteLayoutThisBuildDoesNotDecodeIsRefusedByName() {
        // 1-bit palette images are legal, but decoding them is not implemented.
        val stream = header(type = 2, width = 8, height = 1, stride = 1) + byteArrayOf(0, 0)
        assertNull(SpiceLz.decode(stream, 0, stream.size, intArrayOf(0xFF000000.toInt())))
    }

    @Test
    fun aPaletteImageWithoutItsTableIsRefused() {
        val stream = header(type = 5, width = 1, height = 1, stride = 1) + byteArrayOf(0, 0)
        assertNull(SpiceLz.decode(stream, 0, stream.size, palette = null))
    }

    @Test
    fun aStreamWithTheWrongMagicIsBroken() {
        val stream = ("XXXX".encodeToByteArray() + be32(0x00010001) + be32(8) +
            be32(1) + be32(1) + be32(4) + be32(1) + byteArrayOf(0, 1, 2, 3))
        assertFailsWith<ConnectionFailure> { SpiceLz.decode(stream, 0, stream.size) }
    }

    @Test
    fun aReferenceBeforeThePictureIsBroken() {
        val stream = header(type = 8, width = 2, height = 1, stride = 8, topDown = 1) +
            byteArrayOf((2 shl 5).toByte(), 40)
        assertFailsWith<ConnectionFailure> { SpiceLz.decode(stream, 0, stream.size) }
    }

    @Test
    fun aTruncatedRunIsBrokenRatherThanZeroFilled() {
        val stream = header(type = 8, width = 4, height = 1, stride = 16) +
            byteArrayOf(3, 1, 2, 3)
        assertFailsWith<ConnectionFailure> { SpiceLz.decode(stream, 0, stream.size) }
    }
}
