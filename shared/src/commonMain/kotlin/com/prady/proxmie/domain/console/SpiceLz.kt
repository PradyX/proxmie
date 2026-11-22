package com.prady.proxmie.domain.console

/**
 * Decodes SPICE's single-frame LZ images (`SPICE_IMAGE_TYPE_LZ_RGB` and
 * `SPICE_IMAGE_TYPE_LZ_PLT`).
 *
 * The format is the LZF-style coder from spice-common's `lz.c`: a big-endian
 * header naming the pixel type and size, then a byte stream of literal runs and
 * back-references into the pixels already decoded. The pixel type in that header
 * decides how many bytes one pixel takes, which is why a single loop serves
 * every type.
 *
 * A pixel type this build cannot turn into pixels is refused by name rather
 * than guessed at; a stream that reads past its own buffer, or a back-reference
 * that points before the picture, is a broken message.
 */
internal object SpiceLz {

    /** `LZ_MAGIC`, as spice-common writes it: the bytes `"  ZL"`, big-endian. */
    private const val magic = 0x20205a4cL

    /** `LZ_VERSION` from lz_common.h: the major number is the high half. */
    private const val versionMajor = 1L

    /** magic, version, type, width, height, stride, top_down. */
    private const val headerBytes = 28

    /** Beyond 4K a console picture is not worth the memory this would ask for. */
    private const val maximumPixels = 16 * 1024 * 1024

    // `LzImageType`, in the order lz_common.h declares it.
    private const val typePlt1Le = 1
    private const val typePlt1Be = 2
    private const val typePlt4Le = 3
    private const val typePlt4Be = 4
    private const val typePlt8 = 5
    private const val typeRgb16 = 6
    private const val typeRgb24 = 7
    private const val typeRgb32 = 8
    private const val typeRgba = 9

    /**
     * One decoded LZ image as packed ARGB. [hasAlpha] is true only for `RGBA`,
     * whose separate alpha plane is merged in; every other type is opaque.
     */
    class Image(
        val width: Int,
        val height: Int,
        val pixels: IntArray,
        val hasAlpha: Boolean,
    )

    /**
     * Decodes the LZ stream that starts at [offset] and runs for [length] bytes
     * of [data]. A palette is needed for `LZ_PLT` and ignored otherwise.
     *
     * Returns null for a pixel type this build does not decode, so the caller
     * can name it; throws [spiceHandshakeBroken] for a malformed stream.
     */
    fun decode(
        data: ByteArray,
        offset: Int,
        length: Int,
        palette: IntArray? = null,
    ): Image? {
        if (offset < 0 || length < headerBytes || offset + length > data.size) {
            throw spiceHandshakeBroken
        }
        val stream = Stream(data, offset, offset + length)
        if (stream.word() != magic) throw spiceHandshakeBroken
        if (stream.word() ushr 16 != versionMajor) throw spiceHandshakeBroken
        val type = stream.word().toInt()
        val width = stream.word().toInt()
        val height = stream.word().toInt()
        val stride = stream.word().toInt()
        val topDown = stream.word() != 0L
        if (width !in 1..16_384 || height !in 1..16_384) throw spiceHandshakeBroken
        if (stride !in 1..16_384) throw spiceHandshakeBroken
        if (width.toLong() * height > maximumPixels) throw spiceHandshakeBroken

        // One stream byte widens to a pixel unit of one to four bytes; the
        // back-reference length is biased per pixel type, exactly as lz.c does.
        val pixelBytes: Int
        val unitBytes: Int
        val lengthBias: Int
        when (type) {
            typePlt8 -> {
                if (palette == null) return null
                pixelBytes = 1
                unitBytes = 1
                lengthBias = 3
            }
            typeRgb16 -> {
                pixelBytes = 2
                unitBytes = 2
                lengthBias = 2
            }
            typeRgb24 -> {
                pixelBytes = 3
                unitBytes = 3
                lengthBias = 1
            }
            typeRgb32, typeRgba -> {
                pixelBytes = 3
                unitBytes = 4
                lengthBias = 1
            }
            typePlt1Le, typePlt1Be, typePlt4Le, typePlt4Be -> return null
            else -> return null
        }

        // A palette image is one byte per pixel across the stride, which may be
        // wider than the visible width.
        val units = if (type == typePlt8) height * stride else width * height
        if (units <= 0 || units > maximumPixels) throw spiceHandshakeBroken
        val packed = decodeUnits(stream, units, lengthBias, pixelBytes)
        val alphas = if (type == typeRgba) decodeUnits(stream, units, 3, 1) else null
        return build(packed, alphas, type, width, height, stride, topDown, palette)
    }

    /**
     * The decoding loop shared by every pixel type: a control byte below
     * `MAX_COPY` is a literal run of `ctrl + 1` pixels, anything larger is a
     * back-reference whose length and distance lz.c biases by pixel kind.
     */
    private fun decodeUnits(
        stream: Stream,
        count: Int,
        lengthBias: Int,
        pixelBytes: Int,
    ): IntArray {
        val units = IntArray(count)
        var out = 0
        var ctrl = stream.byte()
        while (true) {
            if (ctrl >= 32) {
                var length = (ctrl shr 5) - 1
                var offset = (ctrl and 31) shl 8
                if (length == 6) {
                    var code: Int
                    do {
                        code = stream.byte()
                        length += code
                    } while (code == 255)
                }
                val code = stream.byte()
                offset += code
                // A far reference stores its distance in the next two bytes.
                if (code == 255 && offset - code == (31 shl 8)) {
                    offset = stream.byte() shl 8
                    offset += stream.byte()
                    offset += 8191
                }
                length += lengthBias
                offset += 1
                val from = out - offset
                if (from < 0 || length < 1 || out + length > count) throw spiceHandshakeBroken
                if (from == out - 1) {
                    // A run of one repeated pixel is the common case.
                    val value = units[from]
                    repeat(length) { units[out++] = value }
                } else {
                    var at = from
                    repeat(length) { units[out++] = units[at++] }
                }
            } else {
                val literals = ctrl + 1
                if (out + literals > count) throw spiceHandshakeBroken
                repeat(literals) {
                    var unit = 0
                    repeat(pixelBytes) { index -> unit = unit or (stream.byte() shl (index * 8)) }
                    units[out++] = unit
                }
            }
            if (out >= count) break
            ctrl = stream.byte()
        }
        return units
    }

    /** Turns the packed pixel units into ARGB, flipping bottom-up images. */
    private fun build(
        units: IntArray,
        alphas: IntArray?,
        type: Int,
        width: Int,
        height: Int,
        stride: Int,
        topDown: Boolean,
        palette: IntArray?,
    ): Image {
        val pixels = IntArray(width * height)
        for (index in pixels.indices) {
            val row = index / width
            val column = index % width
            val unit = when (type) {
                typePlt8 -> units[row * stride + column]
                else -> units[index]
            }
            val pixel = when (type) {
                typePlt8 -> palette?.getOrNull(unit and 0xff) ?: 0xFF000000.toInt()
                typeRgb16 -> {
                    // 16-bit pixels are big-endian 5-6-5 across their two bytes.
                    val value = ((unit and 0xff) shl 8) or ((unit ushr 8) and 0xff)
                    val red = (value shr 11) and 0x1f
                    val green = (value shr 5) and 0x3f
                    val blue = value and 0x1f
                    (0xFF shl 24) or (widen(red, 5) shl 16) or (widen(green, 6) shl 8) or widen(blue, 5)
                }
                else -> {
                    val alpha = alphas?.let { (it[index] and 0xff) shl 24 } ?: (0xFF shl 24)
                    alpha or (unit and 0xFFFFFF)
                }
            }
            val target = if (topDown) index else (height - 1 - row) * width + column
            pixels[target] = pixel
        }
        return Image(
            width = width,
            height = height,
            pixels = pixels,
            hasAlpha = type == typeRgba,
        )
    }

    /** Widens an n-bit channel to eight bits by repeating its top bits. */
    private fun widen(value: Int, bits: Int): Int {
        val shift = 8 - bits
        return (value shl shift) or (value ushr (bits - shift))
    }

    /** A big-endian, bounds-checked reader over one image's bytes. */
    private class Stream(private val data: ByteArray, private var at: Int, private val end: Int) {

        fun byte(): Int {
            if (at >= end) throw spiceHandshakeBroken
            return data[at++].toInt() and 0xff
        }

        fun word(): Long {
            var value = 0L
            repeat(4) { value = (value shl 8) or byte().toLong() }
            return value
        }
    }
}
