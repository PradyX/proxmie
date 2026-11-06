package com.prady.proxmie.domain.console

/**
 * The documented Proxmox termproxy WebSocket framing, matching the upstream
 * xterm.js client and Flutter's `ConsoleFraming` exactly:
 *
 * * the server's first binary frame is `OK`, optionally followed by data;
 * * client input is `0:<byteLength>:<utf8 bytes>`;
 * * a resize is `1:<cols>:<rows>:`;
 * * a keepalive is `2`;
 * * the login the server expects before its OK is `<user>:<ticket>\n`.
 *
 * The declared length is the UTF-8 byte length, never the UTF-16 length.
 */
object ConsoleFraming {
    private val okBytes = byteArrayOf(0x4f, 0x4b) // "OK"

    /** The server's first frame: whether it is OK, and any output after it. */
    class Handshake(val connected: Boolean, val rest: ByteArray)

    fun handshake(frame: ByteArray): Handshake {
        if (frame.size >= 2 && frame[0] == okBytes[0] && frame[1] == okBytes[1]) {
            return Handshake(connected = true, rest = frame.copyOfRange(2, frame.size))
        }
        return Handshake(connected = false, rest = ByteArray(0))
    }

    fun input(text: String): ByteArray {
        val bytes = text.encodeToByteArray()
        val header = "0:${bytes.size}:".encodeToByteArray()
        return header + bytes
    }

    fun resize(columns: Int, rows: Int): ByteArray {
        require(columns in 1..1000 && rows in 1..1000) { "Invalid terminal size" }
        return "1:$columns:$rows:".encodeToByteArray()
    }

    val keepAlive: ByteArray get() = "2".encodeToByteArray()

    /** The login handshake the client sends once the socket opens. */
    fun login(username: String, ticket: String): ByteArray =
        "$username:$ticket\n".encodeToByteArray()
}
