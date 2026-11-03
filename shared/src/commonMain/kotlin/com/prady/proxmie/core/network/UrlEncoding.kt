package com.prady.proxmie.core.network

private const val UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.!~*'()"
private val HEX = "0123456789ABCDEF".toCharArray()

/**
 * Mirrors Dart's `Uri.encodeComponent`: leaves unreserved characters as-is,
 * percent-encodes every UTF-8 byte of the rest with uppercase hex.
 * `+` is never produced and never decoded to a space.
 */
fun encodeComponent(value: String): String {
    val bytes = value.toByteArray(Charsets.UTF_8)
    val out = StringBuilder(bytes.size)
    for (b in bytes) {
        val c = b.toInt() and 0xFF
        if (c < 128 && UNRESERVED.indexOf(c.toChar()) >= 0) {
            out.append(c.toChar())
        } else {
            out.append('%').append(HEX[c ushr 4]).append(HEX[c and 0x0F])
        }
    }
    return out.toString()
}

/** Inverse of [encodeComponent]; `+` stays a plus. */
fun decodeComponent(value: String): String {
    val bytes = ArrayList<Byte>(value.length)
    var i = 0
    while (i < value.length) {
        val c = value[i]
        if (c == '%' && i + 2 < value.length + 1) {
            val hex = value.substring(i + 1, i + 3)
            val parsed = hex.toIntOrNull(16)
            if (parsed != null) {
                bytes.add(parsed.toByte())
                i += 3
                continue
            }
        }
        val charBytes = c.toString().toByteArray(Charsets.UTF_8)
        for (b in charBytes) bytes.add(b)
        i++
    }
    return bytes.toByteArray().toString(Charsets.UTF_8)
}
