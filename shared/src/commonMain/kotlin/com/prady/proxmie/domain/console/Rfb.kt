package com.prady.proxmie.domain.console

/**
 * The wire pixel format the server announced in its ServerInit (RFC 6143
 * §7.4). Proxmie interprets whatever the server sends instead of assuming a
 * layout, so an unusual or refused format cannot silently corrupt the picture.
 */
data class RfbPixelFormat(
    val bitsPerPixel: Int,
    val depth: Int,
    val bigEndian: Boolean,
    val trueColour: Boolean,
    val redMax: Int,
    val greenMax: Int,
    val blueMax: Int,
    val redShift: Int,
    val greenShift: Int,
    val blueShift: Int,
) {
    val bytesPerPixel: Int get() = bitsPerPixel / 8

    /**
     * True-colour 8/16/32-bit and mapped 8-bit colour are supported. Anything
     * else is refused honestly rather than decoded into a wrong picture.
     */
    val supported: Boolean
        get() = (trueColour && (bitsPerPixel == 8 || bitsPerPixel == 16 || bitsPerPixel == 32)) ||
            (!trueColour && bitsPerPixel == 8)
}

/**
 * One mutable framebuffer in packed ARGB8888. The client owns it and updates it
 * in place; [revision] increases on every completed change so a renderer can
 * coalesce repaints, and never decreases.
 */
class RfbFramebuffer(width: Int, height: Int) {
    var width: Int = width
        private set

    var height: Int = height
        private set

    var pixels: IntArray = IntArray(width * height)
        private set

    var revision: Long = 0
        private set

    fun resize(newWidth: Int, newHeight: Int) {
        if (newWidth == width && newHeight == height) return
        width = newWidth
        height = newHeight
        pixels = IntArray(width * height)
    }

    /** Called by the client once a complete update has landed. */
    fun advanceRevision() {
        revision++
    }
}

/** A server-pushed event that is not part of the picture itself. */
sealed interface RfbServerEvent

data object RfbBell : RfbServerEvent

data class RfbCutText(val text: String) : RfbServerEvent

data class RfbResized(val width: Int, val height: Int) : RfbServerEvent

/**
 * The X11 keysyms (RFC 6143 §7.5.4) Proxmie sends for named keys. Printable
 * characters use their latin-1 code point directly.
 */
object RfbKeys {
    const val backspace = 0xff08
    const val tab = 0xff09
    const val enter = 0xff0d
    const val escape = 0xff1b
    const val insert = 0xff63
    const val delete = 0xffff
    const val home = 0xff50
    const val end = 0xff57
    const val pageUp = 0xff55
    const val pageDown = 0xff56
    const val left = 0xff51
    const val up = 0xff52
    const val right = 0xff53
    const val down = 0xff54
    const val shiftLeft = 0xffe1
    const val controlLeft = 0xffe3
    const val altLeft = 0xffe9
    const val metaLeft = 0xffeb
    const val f1 = 0xffbe

    /**
     * The keysym for one character. Newline and tab become their named keys;
     * anything outside latin-1 is refused so a stray glyph never becomes a
     * random keystroke on the remote guest.
     */
    fun keysymForCharacter(codeUnit: Int): Int? = when {
        codeUnit == 0x0a || codeUnit == 0x0d -> enter
        codeUnit == 0x09 -> tab
        codeUnit in 0x20..0xff -> codeUnit
        else -> null
    }
}
