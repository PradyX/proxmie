package com.prady.proxmie.data.console

/**
 * The RFB wire messages Proxmie sends and the VNC authentication key
 * derivation (RFC 6143 §7.1.2, §7.2.2). Everything here is byte-only so it can
 * be exercised against fixtures without a socket.
 */
object RfbProtocol {

    /** The version Proxmie offers; the server's own version wins if it is lower. */
    const val version = "RFB 003.008\n"

    const val noneSecurity = 1
    const val vncSecurity = 2

    const val rawEncoding = 0
    const val copyRectEncoding = 1
    const val desktopSizeEncoding = -223

    fun clientInit(shared: Boolean = true): ByteArray = byteArrayOf(if (shared) 1 else 0)

    /**
     * The encodings Proxmie can decode. Only Raw and DesktopSize are advertised
     * so the server never sends a compressed encoding this build cannot read.
     */
    fun setEncodings(encodings: List<Int>): ByteArray {
        val out = ByteArray(4 + encodings.size * 4)
        out[0] = 2
        u16(out, 2, encodings.size)
        encodings.forEachIndexed { index, encoding -> u32(out, 4 + index * 4, encoding) }
        return out
    }

    fun framebufferUpdateRequest(
        incremental: Boolean,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
    ): ByteArray {
        val out = ByteArray(10)
        out[0] = 3
        out[1] = if (incremental) 1 else 0
        u16(out, 2, x)
        u16(out, 4, y)
        u16(out, 6, width)
        u16(out, 8, height)
        return out
    }

    /** A key press or release. [keysym] is an X11 keysym. */
    fun keyEvent(keysym: Int, down: Boolean): ByteArray {
        val out = ByteArray(8)
        out[0] = 4
        out[1] = if (down) 1 else 0
        u32(out, 4, keysym)
        return out
    }

    /**
     * An absolute pointer position plus the button mask. Bits 0-2 are the left,
     * middle and right buttons; bits 3-4 are wheel up and wheel down.
     */
    fun pointerEvent(x: Int, y: Int, buttons: Int): ByteArray {
        val out = ByteArray(6)
        out[0] = 5
        out[1] = (buttons and 0xff).toByte()
        u16(out, 2, x)
        u16(out, 4, y)
        return out
    }

    fun clientCutText(text: String): ByteArray {
        val bytes = text.encodeToByteArray()
        val out = ByteArray(8 + bytes.size)
        out[0] = 6
        u32(out, 4, bytes.size)
        bytes.copyInto(out, 8)
        return out
    }

    /**
     * VNC authentication: the password is truncated to eight bytes, each byte's
     * bits are reversed to form the DES key (RFC 6143 §7.2.2), and the 16-byte
     * challenge is DES-ECB encrypted with that key. Returns null when no usable
     * password exists, so the caller can refuse instead of guessing.
     */
    fun vncResponse(password: String?, challenge: ByteArray): ByteArray? {
        if (password.isNullOrEmpty() || challenge.size != 16) return null
        val raw = password.encodeToByteArray()
        val key = ByteArray(8)
        for (index in 0 until 8) {
            if (index >= raw.size) break
            var value = raw[index].toInt() and 0xff
            var flipped = 0
            repeat(8) {
                flipped = (flipped shl 1) or (value and 1)
                value = value shr 1
            }
            key[index] = flipped.toByte()
        }
        val out = ByteArray(16)
        return try {
            DesEcb.encryptBlock(key, challenge, 0, out, 0)
            DesEcb.encryptBlock(key, challenge, 8, out, 8)
            out
        } catch (_: Throwable) {
            null
        }
    }

    private fun u16(out: ByteArray, at: Int, value: Int) {
        out[at] = ((value shr 8) and 0xff).toByte()
        out[at + 1] = (value and 0xff).toByte()
    }

    private fun u32(out: ByteArray, at: Int, value: Int) {
        out[at] = ((value ushr 24) and 0xff).toByte()
        out[at + 1] = ((value ushr 16) and 0xff).toByte()
        out[at + 2] = ((value ushr 8) and 0xff).toByte()
        out[at + 3] = (value and 0xff).toByte()
    }
}
