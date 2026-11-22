package com.prady.proxmie.domain.console

/** One decoded guest cursor, drawn by the surface at its reported position. */
class SpiceCursorImage(
    val width: Int,
    val height: Int,
    val pixels: IntArray,
    val hotX: Int,
    val hotY: Int,
)

/** Where the guest cursor is, whether it is visible, and its shape if known. */
data class SpiceCursorState(
    val image: SpiceCursorImage? = null,
    val x: Int = 0,
    val y: Int = 0,
    val visible: Boolean = false,
)

/**
 * The cursor channel: position, visibility and the 32-bit alpha and
 * monochrome shapes. SPICE sends the pointer separately from the framebuffer,
 * so without this channel a QXL guest would move a pointer nothing draws.
 * Paletted cursor shapes are named and skipped rather than approximated.
 */
class SpiceCursorChannel {

    var state: SpiceCursorState = SpiceCursorState()
        private set

    private val seenNotes = mutableSetOf<String>()

    fun reset() {
        state = SpiceCursorState()
    }

    fun write(type: Int, body: ByteArray, note: (String) -> Unit): Boolean {
        val notes = SpiceNotes(note, seenNotes)
        return when (type) {
            SpiceProtocol.msgCursorInit -> {
                val reader = SpiceBody(body)
                val x = reader.i16()
                val y = reader.i16()
                reader.u16()
                reader.u16()
                val visible = reader.u8() != 0
                val image = readCursor(reader, notes)
                state = SpiceCursorState(image, x, y, visible)
                true
            }
            SpiceProtocol.msgCursorSet -> {
                val reader = SpiceBody(body)
                val x = reader.i16()
                val y = reader.i16()
                val visible = reader.u8() != 0
                val image = readCursor(reader, notes)
                state = SpiceCursorState(image, x, y, visible)
                true
            }
            SpiceProtocol.msgCursorMove -> {
                val reader = SpiceBody(body)
                val x = reader.i16()
                val y = reader.i16()
                state = state.copy(x = x, y = y)
                true
            }
            SpiceProtocol.msgCursorHide -> {
                state = state.copy(visible = false)
                true
            }
            SpiceProtocol.msgCursorReset -> {
                reset()
                true
            }
            else -> false
        }
    }

    private fun readCursor(reader: SpiceBody, note: SpiceNotes): SpiceCursorImage? {
        val flags = reader.u16()
        // SPICE_CURSOR_FLAGS_NONE means "no shape": the guest has hidden the
        // pointer's shape but may still move it.
        if (flags and 1 != 0) return null
        if (flags and 4 != 0) {
            note(
                "This SPICE cursor is sent from the server's cache, which this build does not " +
                    "keep, so the pointer is drawn without its shape.",
            )
            return null
        }
        reader.u64()
        val type = reader.u8()
        val width = reader.u16()
        val height = reader.u16()
        val hotX = reader.u16()
        val hotY = reader.u16()
        if (width !in 1..1024 || height !in 1..1024) return null
        return when (type) {
            SpiceProtocol.cursorTypeAlpha -> {
                val needed = width * height * 4
                if (reader.remaining < needed) return null
                val data = reader.take(needed)
                val pixels = IntArray(width * height) { index ->
                    val at = index * 4
                    val blue = data[at].toInt() and 0xff
                    val green = data[at + 1].toInt() and 0xff
                    val red = data[at + 2].toInt() and 0xff
                    val alpha = data[at + 3].toInt() and 0xff
                    if (alpha == 0) {
                        0
                    } else {
                        // SPICE cursor pixels are premultiplied; the surface
                        // draws straight ARGB.
                        val r = (red * 255 / alpha).coerceAtMost(255)
                        val g = (green * 255 / alpha).coerceAtMost(255)
                        val b = (blue * 255 / alpha).coerceAtMost(255)
                        (alpha shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
                SpiceCursorImage(width, height, pixels, hotX, hotY)
            }
            SpiceProtocol.cursorTypeMono -> {
                val stride = ((width + 7) / 8 + 3) and 3.inv()
                val needed = stride * height * 2
                if (reader.remaining < needed) return null
                val data = reader.take(needed)
                val pixels = IntArray(width * height)
                for (row in 0 until height) {
                    for (column in 0 until width) {
                        val byte = row * stride + column / 8
                        val bit = 7 - (column % 8)
                        val andBit = (data[byte].toInt() shr bit) and 1
                        val xorBit = (data[stride * height + byte].toInt() shr bit) and 1
                        pixels[row * width + column] = when {
                            andBit == 0 && xorBit == 0 -> 0xFF000000.toInt()
                            andBit == 0 && xorBit == 1 -> 0xFFFFFFFF.toInt()
                            andBit == 1 && xorBit == 0 -> 0
                            else -> 0
                        }
                    }
                }
                SpiceCursorImage(width, height, pixels, hotX, hotY)
            }
            else -> {
                note(
                    "This build draws 32-bit and monochrome SPICE cursors; the guest cursor " +
                        "shape was skipped, but clicks and typing still reach it.",
                )
                null
            }
        }
    }

    private fun SpiceBody.i16(): Int = u16().let { if (it >= 0x8000) it - 0x10000 else it }
}
