package com.prady.proxmie.domain.console

import com.prady.proxmie.domain.connections.RequestAuthentication

/**
 * The WebSocket side of a console: the documented `vncwebsocket` URL and the
 * headers the upgrade carries. Everything is pure so the handshake shape is
 * testable without a server, and the ticket only ever lives in the query string
 * where Proxmox expects it.
 */
object ConsoleProtocol {

    /**
     * `wss://host[:port]/api2/json/nodes/<node>/<qemu|lxc>/<id>/vncwebsocket`
     * with the issued port and ticket. A node shell uses the node-level path.
     */
    fun socketUrl(serverUrl: String, session: ConsoleSession): String {
        val scheme = if (serverUrl.startsWith("https://", ignoreCase = true)) "wss" else "ws"
        val authority = serverUrl.substringAfter("://", "")
            .substringBefore("/")
            .substringBefore("?")
            .substringBefore("#")
        require(authority.isNotEmpty()) { "The server URL has no host" }
        val target = session.target
        val path = if (session.nodeShell) {
            "/api2/json/nodes/${encode(target.node)}/vncwebsocket"
        } else {
            "/api2/json/nodes/${encode(target.node)}/${target.apiKind}/${target.id}/vncwebsocket"
        }
        return "$scheme://$authority$path" +
            "?port=${session.port}&vncticket=${encode(session.ticket)}"
    }

    /**
     * The connection's own headers plus the Origin Proxmox checks for a browser
     * upgrade. A ticket profile contributes its cookie; a token profile its
     * authorization header. CSRF is not part of a GET/upgrade.
     */
    fun handshakeHeaders(
        authentication: RequestAuthentication,
        origin: String,
    ): Map<String, String> = buildMap {
        putAll(authentication.headersFor("GET"))
        put("Origin", origin)
    }

    /** RFC 3986 percent-encoding for one query value. */
    fun encode(value: String): String = buildString {
        for (byte in value.encodeToByteArray()) {
            val char = byte.toInt() and 0xff
            val unreserved = char in 'a'.code..'z'.code ||
                char in 'A'.code..'Z'.code ||
                char in '0'.code..'9'.code ||
                char == '-'.code || char == '.'.code || char == '_'.code || char == '~'.code
            if (unreserved) {
                append(char.toChar())
            } else {
                append('%')
                append(HEX[char shr 4])
                append(HEX[char and 0x0f])
            }
        }
    }

    private const val HEX = "0123456789ABCDEF"
}

/**
 * Sticky Ctrl/Alt for a soft keyboard, exactly like Flutter's `ConsoleModifiers`
 * applies it at the one place a keystroke leaves the app.
 */
fun applyConsoleModifiers(text: String, ctrl: Boolean, alt: Boolean): String {
    if (!ctrl && !alt) return text
    var out = if (ctrl) controlCharacters(text) else text
    if (alt) out = "\u001b$out"
    return out
}

private fun controlCharacters(text: String): String = buildString {
    for (rune in text.unicodePoints()) {
        when {
            rune == 0x20 || rune == 0x40 -> append(0.toChar())
            rune == 0x3f -> append(0x7f.toChar())
            rune in 0x41..0x7e -> append((rune and 0x1f).toChar())
            else -> appendCodePoint(rune)
        }
    }
}

private fun String.unicodePoints(): IntArray {
    val points = ArrayList<Int>(length)
    var index = 0
    while (index < length) {
        val high = this[index]
        if (high.isHighSurrogate() && index + 1 < length && this[index + 1].isLowSurrogate()) {
            points += 0x10000 + ((high.code - 0xD800) shl 10) +
                (this[index + 1].code - 0xDC00)
            index += 2
        } else {
            points += high.code
            index++
        }
    }
    return points.toIntArray()
}

private fun StringBuilder.appendCodePoint(point: Int) {
    if (point <= 0xffff) {
        append(point.toChar())
    } else {
        val adjusted = point - 0x10000
        append((0xD800 + (adjusted shr 10)).toChar())
        append((0xDC00 + (adjusted and 0x3ff)).toChar())
    }
}
