package com.prady.proxmie.domain.console

/**
 * Decodes one SPICE display channel into a packed ARGB framebuffer.
 *
 * Bitmaps arrive either raw or LZ-compressed, because the guest's QXL driver
 * picks the compression and the server does not override it; both are decoded.
 * A draw this build cannot read is named once and then skipped rather than
 * guessed at: QUIC, GLZ, JPEG, cached and off-screen-surface images all arrive
 * only from servers that choose them. Video streams and multi-surface output
 * are named for the same reason.
 *
 * [write] returns true when the picture changed; the caller decides when to
 * publish a frame, so one screen update made of many draw messages costs one
 * repaint.
 */
class SpiceDisplay {

    var framebuffer: RfbFramebuffer? = null
        private set

    /** The number of messages that could not be drawn, for an honest status line. */
    var skipped: Int = 0
        private set

    private val seenNotes = mutableSetOf<String>()

    fun reset() {
        framebuffer = null
        skipped = 0
    }

    fun write(type: Int, body: ByteArray, note: (String) -> Unit): Boolean {
        val notes = SpiceNotes(note, seenNotes)
        when (type) {
            SpiceProtocol.msgDisplayMode -> return mode(body)
            SpiceProtocol.msgDisplayMark -> return false
            SpiceProtocol.msgDisplayReset -> {
                framebuffer = null
                return true
            }
            SpiceProtocol.msgDisplayCopyBits -> return copyBits(body)
            SpiceProtocol.msgDisplayDrawFill -> return fill(body, notes)
            SpiceProtocol.msgDisplayDrawBlackness -> return plainFill(body, 0xFF000000.toInt())
            SpiceProtocol.msgDisplayDrawWhiteness -> return plainFill(body, 0xFFFFFFFF.toInt())
            SpiceProtocol.msgDisplayDrawInvers -> return invert(body)
            SpiceProtocol.msgDisplayDrawCopy, SpiceProtocol.msgDisplayDrawBlend ->
                return copy(body, notes)
            SpiceProtocol.msgDisplayDrawOpaque -> return opaque(body, notes)
            SpiceProtocol.msgDisplayDrawRop3 -> {
                skipped++
                notes(
                    "This SPICE build does not draw raster operations (rop3), so part of the " +
                        "picture may be missing. The VNC console draws every operation.",
                )
                return false
            }
            SpiceProtocol.msgDisplayInvalList,
            SpiceProtocol.msgDisplayInvalAllPixmaps,
            SpiceProtocol.msgDisplayInvalPalette,
            SpiceProtocol.msgDisplayInvalAllPalettes, SpiceProtocol.msgDisplayMonitorsConfig ->
                return false
            SpiceProtocol.msgDisplaySurfaceCreate -> return surface(body, notes)
            SpiceProtocol.msgDisplaySurfaceDestroy -> return destroy(body)
            SpiceProtocol.msgDisplayStreamCreate,
            SpiceProtocol.msgDisplayStreamData,
            SpiceProtocol.msgDisplayStreamClip,
            SpiceProtocol.msgDisplayStreamDestroy -> {
                skipped++
                notes(
                    "This SPICE server is sending a video stream, which this build does not " +
                        "decode. Text and static windows still update; the VNC console shows " +
                        "the whole picture.",
                )
                return false
            }
            else -> {
                skipped++
                notes(
                    "This SPICE server sent a display message this build does not know " +
                        "(type $type). The rest of the picture keeps updating.",
                )
                return false
            }
        }
    }

    private fun mode(body: ByteArray): Boolean {
        val reader = SpiceBody(body)
        val width = reader.u32().toInt()
        val height = reader.u32().toInt()
        reader.u32()
        return resize(width, height)
    }

    /**
     * A QXL server describes the screen with a surface instead of a mode: id,
     * size, format and flags. The primary surface is the guest's screen and
     * becomes the picture; any other surface really is off-screen.
     */
    private fun surface(body: ByteArray, note: SpiceNotes): Boolean {
        val reader = SpiceBody(body)
        val id = reader.u32().toInt()
        val width = reader.u32().toInt()
        val height = reader.u32().toInt()
        reader.u32()
        val flags = reader.u32().toInt()
        if (flags and SpiceProtocol.surfaceFlagPrimary == 0 && id != 0) {
            skipped++
            note(
                "This SPICE server is drawing into an off-screen surface, which this build " +
                    "does not render. The VNC console renders it.",
            )
            return false
        }
        return resize(width, height)
    }

    /** A destroyed primary surface means there is no screen to draw into. */
    private fun destroy(body: ByteArray): Boolean {
        if (SpiceBody(body).u32().toInt() != 0) return false
        if (framebuffer == null) return false
        framebuffer = null
        return true
    }

    private fun resize(width: Int, height: Int): Boolean {
        if (width !in 1..16_384 || height !in 1..16_384) throw spiceHandshakeBroken
        val current = framebuffer
        if (current != null && current.width == width && current.height == height) return false
        // Every SPICE surface is decoded into one ARGB buffer regardless of the
        // announced depth; the bitmap format carries the real pixel layout.
        val next = RfbFramebuffer(width, height)
        next.pixels.fill(0xFF000000.toInt())
        next.advanceRevision()
        framebuffer = next
        return true
    }

    private fun copyBits(body: ByteArray): Boolean {
        val frame = surface() ?: return false
        val reader = SpiceBody(body)
        val box = readBase(reader)
        val sourceX = reader.pointX()
        val sourceY = reader.pointY()
        val left = box.left.coerceIn(0, frame.width)
        val top = box.top.coerceIn(0, frame.height)
        val right = box.right.coerceIn(0, frame.width)
        val bottom = box.bottom.coerceIn(0, frame.height)
        if (right <= left || bottom <= top) return false
        val copy = frame.pixels.copyOf()
        for (y in top until bottom) {
            val fromY = sourceY + (y - top)
            if (fromY !in 0 until frame.height) continue
            for (x in left until right) {
                val fromX = sourceX + (x - left)
                if (fromX !in 0 until frame.width) continue
                frame.pixels[y * frame.width + x] = copy[fromY * frame.width + fromX]
            }
        }
        frame.advanceRevision()
        return true
    }

    private fun fill(body: ByteArray, note: SpiceNotes): Boolean {
        val frame = surface() ?: return false
        val reader = SpiceBody(body)
        val box = readBase(reader)
        val brushType = reader.u8()
        if (brushType != 1) {
            note(
                "This SPICE build draws solid fills only, so a patterned fill was skipped.",
            )
            skipped++
            return false
        }
        val colour = reader.u32().toInt()
        return paintBox(frame, box, 0xFF000000.toInt() or (colour and 0xFFFFFF))
    }

    private fun plainFill(body: ByteArray, colour: Int): Boolean {
        val frame = surface() ?: return false
        val reader = SpiceBody(body)
        val box = readBase(reader)
        return paintBox(frame, box, colour)
    }

    private fun invert(body: ByteArray): Boolean {
        val frame = surface() ?: return false
        val reader = SpiceBody(body)
        val box = readBase(reader)
        val (left, top, right, bottom) = clamp(frame, box)
        if (right <= left || bottom <= top) return false
        for (y in top until bottom) {
            for (x in left until right) {
                val index = y * frame.width + x
                val pixel = frame.pixels[index]
                val alpha = pixel and 0xFF000000.toInt()
                frame.pixels[index] = alpha or (pixel.inv() and 0xFFFFFF)
            }
        }
        frame.advanceRevision()
        return true
    }

    private fun copy(body: ByteArray, note: SpiceNotes): Boolean {
        val frame = surface() ?: return false
        val reader = SpiceBody(body)
        val box = readBase(reader)
        val imageOffset = reader.u32().toInt()
        val source = reader.rect()
        val rop = reader.u16()
        reader.u8()
        readMask(reader, note)
        return blit(frame, box, source, decodeImage(body, imageOffset, note), rop)
    }

    private fun opaque(body: ByteArray, note: SpiceNotes): Boolean {
        val frame = surface() ?: return false
        val reader = SpiceBody(body)
        val box = readBase(reader)
        val imageOffset = reader.u32().toInt()
        val source = reader.rect()
        val brushType = reader.u8()
        if (brushType == 1) reader.u32()
        if (brushType == 2) {
            reader.u32()
            reader.pointX()
            reader.pointY()
        }
        val rop = reader.u16()
        reader.u8()
        readMask(reader, note)
        return blit(frame, box, source, decodeImage(body, imageOffset, note), rop)
    }

    private fun readMask(reader: SpiceBody, note: SpiceNotes) {
        val flags = reader.u8()
        reader.pointX()
        reader.pointY()
        val bitmap = reader.u32()
        if (bitmap != 0L || flags != 0) {
            // A mask narrows the draw; ignoring it would paint outside the
            // intended shape, so the caller is told instead of guessing.
            note("This SPICE build ignores draw masks, so a masked draw may cover more area.")
        }
    }

    /**
     * The base every draw starts with: the surface id (this build only has the
     * primary one), the destination box, and the clip. A `RECTS` clip is a
     * pointer to rectangles, which are not applied: the box is already the
     * bounded area, and ignoring a clip only ever draws inside it.
     */
    private fun readBase(reader: SpiceBody): SpiceRect {
        reader.u32()
        val box = reader.rect()
        val clip = reader.u8()
        if (clip == 1) reader.u32()
        return box
    }

    private fun blit(
        frame: RfbFramebuffer,
        box: SpiceRect,
        source: SpiceRect,
        image: SpiceBitmap?,
        rop: Int,
    ): Boolean {
        if (image == null) return false
        val (left, top, right, bottom) = clamp(frame, box)
        if (right <= left || bottom <= top) return false
        val destWidth = (box.right - box.left).coerceAtLeast(1)
        val destHeight = (box.bottom - box.top).coerceAtLeast(1)
        val sourceWidth = (source.right - source.left).coerceAtLeast(1)
        val sourceHeight = (source.bottom - source.top).coerceAtLeast(1)
        for (y in top until bottom) {
            val imageY = source.top +
                (((y - box.top) * sourceHeight) / destHeight).coerceIn(0, image.height - 1)
            if (imageY < 0 || imageY >= image.height) continue
            for (x in left until right) {
                val imageX = source.left +
                    (((x - box.left) * sourceWidth) / destWidth).coerceIn(0, image.width - 1)
                if (imageX < 0 || imageX >= image.width) continue
                val pixel = image.pixels[imageY * image.width + imageX]
                val index = y * frame.width + x
                frame.pixels[index] = when {
                    rop and 0x80 != 0 -> 0xFF000000.toInt()
                    rop and 0x100 != 0 -> 0xFFFFFFFF.toInt()
                    rop and 0x200 != 0 -> frame.pixels[index].inv()
                    else -> if (image.hasAlpha) blend(frame.pixels[index], pixel) else pixel
                }
            }
        }
        frame.advanceRevision()
        return true
    }

    private fun paintBox(frame: RfbFramebuffer, box: SpiceRect, colour: Int): Boolean {
        val (left, top, right, bottom) = clamp(frame, box)
        if (right <= left || bottom <= top) return false
        for (y in top until bottom) {
            for (x in left until right) {
                frame.pixels[y * frame.width + x] = colour
            }
        }
        frame.advanceRevision()
        return true
    }

    private fun clamp(frame: RfbFramebuffer, box: SpiceRect): IntArray {
        val left = box.left.coerceIn(0, frame.width)
        val right = box.right.coerceIn(0, frame.width)
        val top = box.top.coerceIn(0, frame.height)
        val bottom = box.bottom.coerceIn(0, frame.height)
        return intArrayOf(left, top, right, bottom)
    }

    private fun surface(): RfbFramebuffer? = framebuffer

    /**
     * One decoded image. Alpha survives only for `RGBA`; every other bitmap
     * format is opaque, matching the reference client.
     */
    class SpiceBitmap(
        val width: Int,
        val height: Int,
        val pixels: IntArray,
        val hasAlpha: Boolean,
    )

    /**
     * Reads the `SpiceImage` a draw points at. Anything that needs a codec this
     * build does not carry is a named skip, never a wrong picture.
     */
    private fun decodeImage(
        body: ByteArray,
        offset: Int,
        note: SpiceNotes,
    ): SpiceBitmap? {
        if (offset <= 0 || offset >= body.size) return null
        val reader = SpiceBody(body).at(offset)
        reader.u64()
        val type = reader.u8()
        reader.u8()
        val width = reader.u32().toInt()
        val height = reader.u32().toInt()
        if (width !in 1..16_384 || height !in 1..16_384) {
            skipped++
            note("This SPICE server sent an image with an impossible size, so it was skipped.")
            return null
        }
        return when (type) {
            SpiceProtocol.imageTypeBitmap -> bitmap(body, reader, width, height, note)
            SpiceProtocol.imageTypeLzRgb -> lz(body, reader, note, palette = null)
            SpiceProtocol.imageTypeLzPlt -> lzPlt(body, reader, note)
            else -> {
                skipped++
                note(
                    "${imageTypeName(type)} images need a codec this build does not carry, so " +
                        "that part of the picture was skipped. The VNC console renders it.",
                )
                null
            }
        }
    }

    /** The raw bitmap a server that skips compression sends. */
    private fun bitmap(
        body: ByteArray,
        reader: SpiceBody,
        width: Int,
        height: Int,
        note: SpiceNotes,
    ): SpiceBitmap? {
        val format = reader.u8()
        val flags = reader.u8()
        reader.u32()
        reader.u32()
        val stride = reader.u32().toInt()
        var palette: IntArray? = null
        if (flags and SpiceProtocol.bitmapFlagPaletteFromCache != 0) {
            reader.u64()
        } else {
            val paletteOffset = reader.u32().toInt()
            if (paletteOffset > 0) palette = readPalette(body, paletteOffset)
        }
        val bpp = when (format) {
            SpiceProtocol.bitmapFmt32Bit, SpiceProtocol.bitmapFmtRgba -> 4
            SpiceProtocol.bitmapFmt24Bit -> 3
            SpiceProtocol.bitmapFmt16Bit -> 2
            SpiceProtocol.bitmapFmt8Bit -> 1
            else -> {
                skipped++
                note(
                    "${bitmapFormatName(format)} bitmaps are not decoded by this build, so that " +
                        "part of the picture was skipped. The VNC console renders it.",
                )
                return null
            }
        }
        if (stride.toLong() < width.toLong() * bpp) {
            skipped++
            note("This SPICE server sent an image whose rows are too short, so it was skipped.")
            return null
        }
        val needed = stride.toLong() * height
        if (needed > reader.remaining) {
            skipped++
            note(
                "This SPICE image arrived without all of its pixels, so it was skipped. " +
                    "The VNC console renders it.",
            )
            return null
        }
        if (format == SpiceProtocol.bitmapFmt8Bit && palette == null) {
            skipped++
            note("This SPICE image needs a colour table this build does not have, so it was skipped.")
            return null
        }
        val data = reader.take(needed.toInt())
        val pixels = IntArray(width * height)
        val topDown = flags and SpiceProtocol.bitmapFlagTopDown != 0
        for (row in 0 until height) {
            val sourceRow = if (topDown) row else height - 1 - row
            val rowStart = sourceRow * stride
            for (column in 0 until width) {
                val at = rowStart + column * bpp
                val value = when (format) {
                    SpiceProtocol.bitmapFmt32Bit -> 0xFF000000.toInt() or
                        ((data[at + 2].toInt() and 0xff) shl 16) or
                        ((data[at + 1].toInt() and 0xff) shl 8) or
                        (data[at].toInt() and 0xff)
                    SpiceProtocol.bitmapFmtRgba -> ((data[at + 3].toInt() and 0xff) shl 24) or
                        ((data[at + 2].toInt() and 0xff) shl 16) or
                        ((data[at + 1].toInt() and 0xff) shl 8) or
                        (data[at].toInt() and 0xff)
                    SpiceProtocol.bitmapFmt24Bit -> 0xFF000000.toInt() or
                        ((data[at + 2].toInt() and 0xff) shl 16) or
                        ((data[at + 1].toInt() and 0xff) shl 8) or
                        (data[at].toInt() and 0xff)
                    SpiceProtocol.bitmapFmt16Bit -> {
                        // 5-5-5, each channel widened by repeating its top bits.
                        val packed = (data[at].toInt() and 0xff) or
                            ((data[at + 1].toInt() and 0xff) shl 8)
                        val red = (packed shr 10) and 0x1f
                        val green = (packed shr 5) and 0x1f
                        val blue = packed and 0x1f
                        val red8 = (red shl 3) or (red shr 2)
                        val green8 = (green shl 3) or (green shr 2)
                        val blue8 = (blue shl 3) or (blue shr 2)
                        (0xFF shl 24) or (red8 shl 16) or (green8 shl 8) or blue8
                    }
                    else -> palette?.getOrNull(data[at].toInt() and 0xff)
                        ?: 0xFF000000.toInt()
                }
                pixels[row * width + column] = value
            }
        }
        return SpiceBitmap(
            width = width,
            height = height,
            pixels = pixels,
            hasAlpha = format == SpiceProtocol.bitmapFmtRgba,
        )
    }

    /**
     * An LZ image: a length, then the LZ stream itself. `LZ_RGB` names its own
     * pixel type inside that stream, so only `LZ_PLT` needs the palette here.
     */
    private fun lz(
        body: ByteArray,
        reader: SpiceBody,
        note: SpiceNotes,
        palette: IntArray?,
    ): SpiceBitmap? {
        val size = reader.u32().toInt()
        return lz(body, size, reader.position, note, palette)
    }

    private fun lz(
        body: ByteArray,
        size: Int,
        at: Int,
        note: SpiceNotes,
        palette: IntArray?,
    ): SpiceBitmap? {
        if (size <= 0 || at + size > body.size) {
            skipped++
            note(
                "This SPICE server sent an LZ image without all of its data, so it was skipped. " +
                    "The VNC console renders it.",
            )
            return null
        }
        val image = SpiceLz.decode(body, at, size, palette)
        if (image == null) {
            skipped++
            note(
                "This SPICE server sent an LZ image in a pixel layout this build does not " +
                    "decode, so it was skipped. The VNC console renders it.",
            )
            return null
        }
        return SpiceBitmap(image.width, image.height, image.pixels, image.hasAlpha)
    }

    /** `LZ_PLT`: the palette (or its cache id) sits in front of the LZ stream. */
    private fun lzPlt(body: ByteArray, reader: SpiceBody, note: SpiceNotes): SpiceBitmap? {
        val flags = reader.u8()
        val size = reader.u32().toInt()
        var palette: IntArray? = null
        if (flags and SpiceProtocol.bitmapFlagPaletteFromCache != 0) {
            reader.u64()
        } else {
            val paletteOffset = reader.u32().toInt()
            if (paletteOffset > 0 && paletteOffset < body.size) {
                palette = readPalette(body, paletteOffset)
            }
        }
        return lz(body, size, reader.position, note, palette)
    }

    private fun readPalette(body: ByteArray, offset: Int): IntArray? {
        val reader = SpiceBody(body).at(offset)
        reader.u64()
        val count = reader.u16()
        if (count == 0 || reader.remaining < count * 4) return null
        return IntArray(count) { reader.u32().toInt() or 0xFF000000.toInt() }
    }

    private fun blend(destination: Int, source: Int): Int {
        val alpha = (source ushr 24) and 0xff
        if (alpha == 0) return destination
        if (alpha == 255) return source
        fun mix(from: Int, to: Int): Int = ((from * (255 - alpha)) + (to * alpha)) / 255
        val red = mix((destination shr 16) and 0xff, (source shr 16) and 0xff)
        val green = mix((destination shr 8) and 0xff, (source shr 8) and 0xff)
        val blue = mix(destination and 0xff, source and 0xff)
        return (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
    }

    private fun imageTypeName(type: Int): String = when (type) {
        SpiceProtocol.imageTypeQuic -> "QUIC-compressed"
        SpiceProtocol.imageTypeLzPlt -> "LZ palette"
        SpiceProtocol.imageTypeLzRgb -> "LZ RGB"
        SpiceProtocol.imageTypeGlzRgb -> "GLZ RGB"
        SpiceProtocol.imageTypeFromCache, SpiceProtocol.imageTypeFromCacheLossless -> "Cached"
        SpiceProtocol.imageTypeSurface -> "Off-screen surface"
        SpiceProtocol.imageTypeJpeg -> "JPEG"
        SpiceProtocol.imageTypeJpegAlpha -> "JPEG with alpha"
        SpiceProtocol.imageTypeZlibGlzRgb -> "zlib GLZ"
        SpiceProtocol.imageTypeLz4 -> "LZ4"
        else -> "Image type $type"
    }

    private fun bitmapFormatName(format: Int): String = when (format) {
        SpiceProtocol.bitmapFmt1BitLe, SpiceProtocol.bitmapFmt1BitBe -> "1-bit"
        SpiceProtocol.bitmapFmt4BitLe, SpiceProtocol.bitmapFmt4BitBe -> "4-bit"
        SpiceProtocol.bitmapFmt8BitAlpha -> "Alpha-only"
        else -> "Format $format"
    }
}
